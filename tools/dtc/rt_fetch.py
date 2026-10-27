"""Собирает с вики Ross-Tech (MediaWiki API) список страниц Category:Fault_Codes и их вики-текст. Вежливо: пауза между запросами."""
import json, os, sys, time, urllib.parse, urllib.request

OUT = sys.argv[1]
API = "https://wiki.ross-tech.com/wiki/api.php"
UA = {"User-Agent": "CCWatchdog-personal-dtc-index/1.0"}


def get(params):
    url = API + "?" + urllib.parse.urlencode({**params, "format": "json"})
    for i in range(3):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
                return json.load(r)
        except Exception as e:
            print("retry", e, file=sys.stderr); time.sleep(5)
    raise SystemExit("fail " + url)


titles, cont = [], {}
while True:
    d = get({"action": "query", "list": "categorymembers", "cmtitle": "Category:Fault_Codes", "cmlimit": 500, **cont})
    titles += [m["title"] for m in d["query"]["categorymembers"] if m["ns"] == 0]
    if "continue" not in d: break
    cont = d["continue"]; time.sleep(1)
print("titles", len(titles), file=sys.stderr)

pages = {}
for i in range(0, len(titles), 50):
    d = get({"action": "query", "prop": "revisions", "rvprop": "content", "rvslots": "main", "titles": "|".join(titles[i:i + 50])})
    for p in d["query"]["pages"].values():
        rev = p.get("revisions", [{}])[0]
        pages[p["title"]] = rev.get("slots", {}).get("main", {}).get("*") or rev.get("*", "")
    print(i, file=sys.stderr); time.sleep(1)
json.dump(pages, open(OUT, "w", encoding="utf-8"), ensure_ascii=False)
print("pages", len(pages), file=sys.stderr)
