"""
Мост «бот сообщества ВК» <-> рабочая папка CC Watchdog.

  python -I tools/vk_bridge.py check            — проверить ключ, показать сообщество
  python -I tools/vk_bridge.py poll             — забрать новые сообщения и файлы в logs/inbox/
  python -I tools/vk_bridge.py watch            — опрос раз в минуту, выход при новом сообщении
  python -I tools/vk_bridge.py send --file F    — отправить текст файла владельцу (длинный текст режется)
  python -I tools/vk_bridge.py send --text "…"  — отправить короткий текст владельцу

Ключ сообщества (права: сообщения сообщества, документы) — в .secrets/vk_token.txt (не в git).
Владелец — .secrets/vk_owner_id.txt: принимаются сообщения только от него и отвечать можно только ему.
Пока владелец не задан, poll только показывает, кто писал, и ничего не сохраняет.
Только стандартная библиотека Python.
"""
import argparse
import json
import os
import random
import re
import sys
import time
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SECRETS = os.path.join(ROOT, ".secrets")
INBOX = os.path.join(ROOT, "logs", "inbox")
STATE = os.path.join(ROOT, "logs", "vk_state.json")
API = "https://api.vk.com/method/"
VERSION = "5.199"
MAX_LEN = 3900


def read_secret(name):
    path = os.path.join(SECRETS, name)
    if not os.path.exists(path):
        return None
    with open(path, encoding="utf-8-sig") as f:
        return f.read().strip() or None


def call(method, **params):
    token = read_secret("vk_token.txt")
    if not token:
        sys.exit("Нет ключа: создайте .secrets/vk_token.txt")
    params.update(access_token=token, v=VERSION)
    data = urllib.parse.urlencode(params).encode()
    with urllib.request.urlopen(urllib.request.Request(API + method, data=data), timeout=30) as r:
        body = json.load(r)
    if "error" in body:
        e = body["error"]
        sys.exit(f"Ошибка VK API {method}: {e.get('error_code')} {e.get('error_msg')}")
    return body["response"]


def load_state():
    if os.path.exists(STATE):
        with open(STATE, encoding="utf-8") as f:
            return json.load(f)
    return {"last_id": 0}


def save_state(st):
    os.makedirs(os.path.dirname(STATE), exist_ok=True)
    with open(STATE, "w", encoding="utf-8") as f:
        json.dump(st, f)


def safe_name(s):
    return re.sub(r"[^\w.\-]+", "_", s, flags=re.UNICODE)[:80] or "file"


def cmd_check(_):
    groups = call("groups.getById")
    g = (groups.get("groups") or groups)[0] if isinstance(groups, dict) else groups[0]
    print(f"Ключ работает: сообщество «{g.get('name')}» (id {g.get('id')})")
    owner = read_secret("vk_owner_id.txt")
    print(f"Владелец: {owner or 'не задан — напишите боту и запустите poll'}")


def cmd_poll(_):
    out = poll_once()
    print(json.dumps(out, ensure_ascii=False, indent=1) if out else "Новых сообщений нет")


def cmd_watch(a):
    """Опрос раз в interval секунд; завершается, как только пришло новое сообщение (чтобы разбудить Claude)."""
    while True:
        try:
            out = poll_once()
        except SystemExit as e:
            print(f"ошибка опроса: {e}", flush=True)
            out = []
        except Exception as e:  # сеть недоступна и т. п. — пробуем снова
            print(f"ошибка сети: {e}", flush=True)
            out = []
        if out:
            print(json.dumps(out, ensure_ascii=False, indent=1), flush=True)
            return
        time.sleep(a.interval)


def poll_once():
    owner = read_secret("vk_owner_id.txt")
    st = load_state()
    convs = call("messages.getConversations", filter="unread", count=50)
    out = []
    for item in convs.get("items", []):
        peer = item["conversation"]["peer"]
        if peer.get("type") != "user":
            continue
        pid = peer["id"]
        if owner is None:
            print(f"Пишет пользователь id {pid} — если это вы, запишите id в .secrets/vk_owner_id.txt")
            continue
        if str(pid) != owner:
            print(f"Пропущено сообщение от чужого id {pid}")
            continue
        hist = call("messages.getHistory", peer_id=pid, count=50)
        # Первый запуск: старую переписку не тянем — только последние сутки.
        since = time.time() - 86400 if st["last_id"] == 0 else 0
        msgs = sorted(
            (m for m in hist.get("items", []) if m.get("out") == 0 and m["id"] > st["last_id"] and m["date"] >= since),
            key=lambda m: m["id"],
        )
        os.makedirs(INBOX, exist_ok=True)
        for m in msgs:
            stamp = time.strftime("%Y%m%d-%H%M%S", time.localtime(m["date"]))
            saved = []
            text = m.get("text") or ""
            if text:
                p = os.path.join(INBOX, f"{stamp}_{m['id']}_text.txt")
                with open(p, "w", encoding="utf-8") as f:
                    f.write(text)
                saved.append(p)
            for a in m.get("attachments", []):
                if a.get("type") == "doc":
                    d = a["doc"]
                    p = os.path.join(INBOX, f"{stamp}_{m['id']}_{safe_name(d.get('title', 'doc'))}")
                    urllib.request.urlretrieve(d["url"], p)
                    saved.append(p)
                elif a.get("type") == "photo":
                    sizes = a["photo"].get("sizes", [])
                    if sizes:
                        best = max(sizes, key=lambda s: s.get("width", 0) * s.get("height", 0))
                        p = os.path.join(INBOX, f"{stamp}_{m['id']}_photo.jpg")
                        urllib.request.urlretrieve(best["url"], p)
                        saved.append(p)
            out.append({"id": m["id"], "date": stamp, "text": text, "files": saved})
            st["last_id"] = max(st["last_id"], m["id"])
        if msgs:
            call("messages.markAsRead", peer_id=pid)
    save_state(st)
    return out


def chunks(text):
    parts, cur = [], ""
    for line in text.splitlines(keepends=True):
        if len(cur) + len(line) > MAX_LEN and cur:
            parts.append(cur)
            cur = ""
        while len(line) > MAX_LEN:
            parts.append(line[:MAX_LEN])
            line = line[MAX_LEN:]
        cur += line
    if cur.strip():
        parts.append(cur)
    return parts


def upload_doc(owner, path, title):
    """Загрузка файла как документа в диалог с владельцем; возвращает строку вложения doc{owner}_{id}."""
    srv = call("docs.getMessagesUploadServer", type="doc", peer_id=owner)
    boundary = "----ccwatchdog%d" % random.randint(1, 10**9)
    with open(path, "rb") as f:
        content = f.read()
    crlf = chr(13) + chr(10)
    head = (
        f"--{boundary}{crlf}"
        f'Content-Disposition: form-data; name="file"; filename="{title}"{crlf}'
        f"Content-Type: application/octet-stream{crlf}{crlf}"
    )
    body = head.encode() + content + f"{crlf}--{boundary}--{crlf}".encode()
    req = urllib.request.Request(srv["upload_url"], data=body, headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
    with urllib.request.urlopen(req, timeout=120) as r:
        up = json.load(r)
    if "file" not in up:
        sys.exit(f"Загрузка отклонена: {up}")
    saved = call("docs.save", file=up["file"], title=title)
    d = saved.get("doc") or saved[0]
    return f"doc{d['owner_id']}_{d['id']}"


def cmd_send(a):
    owner = read_secret("vk_owner_id.txt")
    if not owner:
        sys.exit("Владелец не задан (.secrets/vk_owner_id.txt) — отправка запрещена")
    if a.attach:
        att = upload_doc(owner, a.attach, a.title or os.path.basename(a.attach))
        call("messages.send", peer_id=owner, message=a.text or "", attachment=att, random_id=random.randint(1, 2**31 - 1))
        print(f"отправлен файл: {att}")
        return
    if a.file:
        with open(a.file, encoding="utf-8") as f:
            text = f.read()
    else:
        text = a.text or ""
    for i, part in enumerate(chunks(text)):
        call("messages.send", peer_id=owner, message=part, random_id=random.randint(1, 2**31 - 1))
        print(f"отправлено: часть {i + 1}, {len(part)} символов")


def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("check")
    sub.add_parser("poll")
    w = sub.add_parser("watch")
    w.add_argument("--interval", type=int, default=60)
    s = sub.add_parser("send")
    s.add_argument("--file")
    s.add_argument("--text")
    s.add_argument("--attach")
    s.add_argument("--title")
    a = p.parse_args()
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    {"check": cmd_check, "poll": cmd_poll, "watch": cmd_watch, "send": cmd_send}[a.cmd](a)


if __name__ == "__main__":
    main()
