"""
Отправка файлов владельцу через Telegram-бота (ВК не пропускает APK).

  python -I tools/tg_send.py whoami            — показать, кто писал боту (для .secrets/tg_owner_id.txt)
  python -I tools/tg_send.py file PATH [TEXT]  — отправить файл владельцу

Ключ бота от @BotFather — .secrets/tg_token.txt, id владельца — .secrets/tg_owner_id.txt (оба вне git).
Только стандартная библиотека Python.
"""
import json
import os
import random
import sys
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SECRETS = os.path.join(ROOT, ".secrets")


def secret(name):
    p = os.path.join(SECRETS, name)
    if not os.path.exists(p):
        return None
    with open(p, encoding="utf-8-sig") as f:
        return f.read().strip() or None


def api(method, data=None, headers=None):
    token = secret("tg_token.txt")
    if not token:
        sys.exit("Нет ключа: создайте .secrets/tg_token.txt")
    req = urllib.request.Request(f"https://api.telegram.org/bot{token}/{method}", data=data, headers=headers or {})
    with urllib.request.urlopen(req, timeout=300) as r:
        body = json.load(r)
    if not body.get("ok"):
        sys.exit(f"Ошибка Telegram {method}: {body}")
    return body["result"]


def whoami():
    seen = {}
    for u in api("getUpdates"):
        m = u.get("message") or {}
        frm = m.get("from") or {}
        if frm:
            seen[frm["id"]] = frm.get("username") or frm.get("first_name")
    if not seen:
        print("Боту ещё никто не писал — отправьте ему /start")
    for uid, name in seen.items():
        print(f"id {uid} — {name}")


def send_file(path, text):
    owner = secret("tg_owner_id.txt")
    if not owner:
        sys.exit("Владелец не задан (.secrets/tg_owner_id.txt) — отправка запрещена")
    boundary = "----ccwatchdog%d" % random.randint(1, 10**9)
    crlf = chr(13) + chr(10)
    parts = []
    for k, v in (("chat_id", owner), ("caption", text or "")):
        parts.append(f"--{boundary}{crlf}Content-Disposition: form-data; name=\"{k}\"{crlf}{crlf}{v}{crlf}".encode())
    with open(path, "rb") as f:
        content = f.read()
    name = os.path.basename(path)
    parts.append(
        f"--{boundary}{crlf}Content-Disposition: form-data; name=\"document\"; filename=\"{name}\"{crlf}"
        f"Content-Type: application/octet-stream{crlf}{crlf}".encode() + content + crlf.encode()
    )
    parts.append(f"--{boundary}--{crlf}".encode())
    api("sendDocument", b"".join(parts), {"Content-Type": f"multipart/form-data; boundary={boundary}"})
    print(f"отправлено в Telegram: {name}")


def main():
    for s in (sys.stdout, sys.stderr):
        if hasattr(s, "reconfigure"):
            s.reconfigure(encoding="utf-8")
    if len(sys.argv) >= 2 and sys.argv[1] == "whoami":
        whoami()
    elif len(sys.argv) >= 3 and sys.argv[1] == "file":
        send_file(sys.argv[2], " ".join(sys.argv[3:]))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
