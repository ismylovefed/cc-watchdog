"""
Мост «Telegram-бот» <-> рабочая папка CC Watchdog (замена моста ВК).

  python -I tools/tg_bridge.py check             — проверить ключ бота
  python -I tools/tg_bridge.py poll              — забрать новые сообщения/файлы владельца в logs/inbox/
  python -I tools/tg_bridge.py watch             — опрос раз в минуту, выход при новом сообщении (будит Claude)
  python -I tools/tg_bridge.py send --text "…"   — текст владельцу (длинный режется)
  python -I tools/tg_bridge.py send --file F     — текст из файла владельцу
  python -I tools/tg_bridge.py doc PATH [подпись] — отправить файл (APK, CSV …) владельцу

Ключ бота — .secrets/tg_token.txt, владелец — .secrets/tg_owner_id.txt (оба вне git).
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
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SECRETS = os.path.join(ROOT, ".secrets")
INBOX = os.path.join(ROOT, "logs", "inbox")
STATE = os.path.join(ROOT, "logs", "tg_state.json")
MAX_LEN = 4000
CRLF = chr(13) + chr(10)


def secret(name):
    p = os.path.join(SECRETS, name)
    if not os.path.exists(p):
        return None
    with open(p, encoding="utf-8-sig") as f:
        return f.read().strip() or None


def token():
    t = secret("tg_token.txt")
    if not t:
        sys.exit("Нет ключа: создайте .secrets/tg_token.txt")
    return t


def api(method, data=None, headers=None, timeout=60):
    url = f"https://api.telegram.org/bot{token()}/{method}"
    if isinstance(data, dict):
        data = json.dumps(data).encode()
        headers = {"Content-Type": "application/json"}
    with urllib.request.urlopen(urllib.request.Request(url, data=data, headers=headers or {}), timeout=timeout) as r:
        body = json.load(r)
    if not body.get("ok"):
        sys.exit(f"Ошибка Telegram {method}: {body.get('description')}")
    return body["result"]


def load_state():
    if os.path.exists(STATE):
        with open(STATE, encoding="utf-8") as f:
            return json.load(f)
    return {"offset": 0}


def save_state(st):
    os.makedirs(os.path.dirname(STATE), exist_ok=True)
    with open(STATE, "w", encoding="utf-8") as f:
        json.dump(st, f)


def safe_name(s):
    return re.sub(r"[^\w.\-]+", "_", s, flags=re.UNICODE)[:80] or "file"


def download(file_id, dest):
    info = api("getFile", {"file_id": file_id})
    url = f"https://api.telegram.org/file/bot{token()}/{info['file_path']}"
    urllib.request.urlretrieve(url, dest)


def poll_once():
    owner = secret("tg_owner_id.txt")
    st = load_state()
    updates = api("getUpdates", {"offset": st["offset"], "timeout": 0})
    out = []
    for u in updates:
        st["offset"] = u["update_id"] + 1
        m = u.get("message")
        if not m:
            continue
        uid = str(m["from"]["id"])
        if owner is None:
            # Владелец не задан: сообщаем кандидата, ничего не сохраняем.
            out.append({"candidate": uid, "name": m["from"].get("username") or m["from"].get("first_name")})
            continue
        if uid != owner:
            print(f"Пропущено сообщение от чужого id {uid}")
            continue
        stamp = time.strftime("%Y%m%d-%H%M%S", time.localtime(m["date"]))
        os.makedirs(INBOX, exist_ok=True)
        saved = []
        text = m.get("text") or m.get("caption") or ""
        if text:
            p = os.path.join(INBOX, f"{stamp}_tg{m['message_id']}_text.txt")
            with open(p, "w", encoding="utf-8") as f:
                f.write(text)
            saved.append(p)
        if "document" in m:
            d = m["document"]
            p = os.path.join(INBOX, f"{stamp}_tg{m['message_id']}_{safe_name(d.get('file_name', 'doc'))}")
            download(d["file_id"], p)
            saved.append(p)
        if "photo" in m:
            best = max(m["photo"], key=lambda ph: ph.get("width", 0) * ph.get("height", 0))
            p = os.path.join(INBOX, f"{stamp}_tg{m['message_id']}_photo.jpg")
            download(best["file_id"], p)
            saved.append(p)
        out.append({"id": m["message_id"], "date": stamp, "text": text, "files": saved})
    save_state(st)
    return out


def cmd_check(_):
    me = api("getMe")
    print(f"Ключ работает: бот @{me.get('username')}")
    print(f"Владелец: {secret('tg_owner_id.txt') or 'не задан — нажмите /start у бота и запустите poll'}")


def cmd_poll(_):
    out = poll_once()
    print(json.dumps(out, ensure_ascii=False, indent=1) if out else "Новых сообщений нет")


def cmd_watch(a):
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


def owner_or_exit():
    o = secret("tg_owner_id.txt")
    if not o:
        sys.exit("Владелец не задан (.secrets/tg_owner_id.txt) — отправка запрещена")
    return o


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


def cmd_send(a):
    owner = owner_or_exit()
    if a.file:
        with open(a.file, encoding="utf-8") as f:
            text = f.read()
    else:
        text = a.text or ""
    for i, part in enumerate(chunks(text)):
        api("sendMessage", {"chat_id": owner, "text": part})
        print(f"отправлено: часть {i + 1}, {len(part)} символов")


def cmd_doc(a):
    owner = owner_or_exit()
    boundary = "----ccwatchdog%d" % random.randint(1, 10**9)
    parts = []
    for k, v in (("chat_id", owner), ("caption", a.caption or "")):
        parts.append(f'--{boundary}{CRLF}Content-Disposition: form-data; name="{k}"{CRLF}{CRLF}{v}{CRLF}'.encode())
    with open(a.path, "rb") as f:
        content = f.read()
    name = a.name or os.path.basename(a.path)
    parts.append(
        f'--{boundary}{CRLF}Content-Disposition: form-data; name="document"; filename="{name}"{CRLF}'
        f"Content-Type: application/octet-stream{CRLF}{CRLF}".encode() + content + CRLF.encode()
    )
    parts.append(f"--{boundary}--{CRLF}".encode())
    api("sendDocument", b"".join(parts), {"Content-Type": f"multipart/form-data; boundary={boundary}"}, timeout=300)
    print(f"отправлен файл: {name}")


def main():
    for s in (sys.stdout, sys.stderr):
        if hasattr(s, "reconfigure"):
            s.reconfigure(encoding="utf-8")
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("check")
    sub.add_parser("poll")
    w = sub.add_parser("watch")
    w.add_argument("--interval", type=int, default=60)
    s = sub.add_parser("send")
    s.add_argument("--text")
    s.add_argument("--file")
    d = sub.add_parser("doc")
    d.add_argument("path")
    d.add_argument("caption", nargs="?")
    d.add_argument("--name")
    a = p.parse_args()
    {"check": cmd_check, "poll": cmd_poll, "watch": cmd_watch, "send": cmd_send, "doc": cmd_doc}[a.cmd](a)


if __name__ == "__main__":
    main()
