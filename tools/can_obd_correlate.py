"""Сверка дампа CAN с OBD из журнала связи по времени (ищет байты, коррелирующие с оборотами/скоростью/…). Запуск: python -I tools/can_obd_correlate.py <дамп.csv> <журнал.txt>. Дамп — формат с epoch_ms."""
import sys; sys.stdout.reconfigure(encoding="utf-8")
import sys, re, datetime, bisect, math
dump, log = sys.argv[1], sys.argv[2]
TZ = datetime.timezone(datetime.timedelta(hours=4))
# OBD из журнала: TX 01XX1 → RX 7E8 .. 41 XX A B
obd = {}
pending = None
for line in open(log, encoding="utf-8"):
    m = re.match(r"(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+(TX|RX)\s+(.*)", line)
    if not m: continue
    ts = datetime.datetime.strptime(m.group(1), "%Y-%m-%d %H:%M:%S.%f").replace(tzinfo=TZ).timestamp()*1000
    if m.group(2) == "TX":
        pending = m.group(3).strip()[:4] if m.group(3).startswith("01") else None
        continue
    if not pending: continue
    toks = m.group(3).replace("\r", " ").replace(">", " ").split()
    for i in range(len(toks)-2):
        if toks[0] == "7E8" and toks[i] == "41" and toks[i+1] == pending[2:]:
            d = [int(x,16) for x in toks[i+2:] if re.fullmatch(r"[0-9A-F]{2}", x)]
            pid = int(pending[2:],16)
            v = {0x0C: lambda d:(d[0]*256+d[1])/4, 0x0D: lambda d:d[0], 0x05: lambda d:d[0]-40, 0x0F: lambda d:d[0]-40,
                 0x04: lambda d:d[0]*100/255, 0x11: lambda d:d[0]*100/255}.get(pid)
            if v and d: obd.setdefault(pid, []).append((ts, v(d)))
            break
    pending = None
names = {0x0C:"обороты",0x0D:"скорость",0x05:"ОЖ",0x0F:"впуск",0x04:"нагрузка",0x11:"дроссель"}
can = {}
for line in open(dump, encoding="utf-8"):
    if line.startswith("#") or line.startswith("t_ms"): continue
    p = line.strip().split(",")
    if len(p) < 6 or p[5] == "скрыто": continue
    can.setdefault(p[2], []).append((int(p[1]), [int(x,16) for x in p[5].split()]))
t0 = min(t for v in can.values() for t,_ in v); t1 = max(t for v in can.values() for t,_ in v)
print("CAN окно:", datetime.datetime.fromtimestamp(t0/1000,TZ), "–", datetime.datetime.fromtimestamp(t1/1000,TZ))
for pid, s in obd.items():
    w = [x for x in s if t0-1000 <= x[0] <= t1+1000]
    if w: print(f"OBD {names[pid]}: {len(w)} точек, {min(v for _,v in w):.1f}–{max(v for _,v in w):.1f}")
def corr(a, b):
    n=len(a); ma=sum(a)/n; mb=sum(b)/n
    va=sum((x-ma)**2 for x in a); vb=sum((y-mb)**2 for y in b)
    if va==0 or vb==0: return 0
    return sum((x-ma)*(y-mb) for x,y in zip(a,b))/math.sqrt(va*vb)
res = []
for pid, s in obd.items():
    s = [x for x in s if t0-1000 <= x[0] <= t1+1000]
    if len(s) < 5 or max(v for _,v in s)-min(v for _,v in s) < 1e-9: continue
    st = [x[0] for x in s]
    for cid, frames in can.items():
        nb = max(len(d) for _,d in frames)
        cands = {}
        for i in range(nb):
            cands[f"b{i}"] = lambda d,i=i: d[i] if i < len(d) else None
            if i+1 < nb:
                cands[f"b{i}{i+1}le"] = lambda d,i=i: d[i]|(d[i+1]<<8) if i+1 < len(d) else None
                cands[f"b{i}{i+1}be"] = lambda d,i=i: (d[i]<<8)|d[i+1] if i+1 < len(d) else None
        for name, f in cands.items():
            xs, ys = [], []
            for t, d in frames:
                v = f(d)
                if v is None: continue
                j = bisect.bisect_left(st, t)
                k = min([j-1, j], key=lambda q: abs(st[q]-t) if 0 <= q < len(st) else 1e18)
                if 0 <= k < len(st) and abs(st[k]-t) < 600:
                    xs.append(v); ys.append(s[k][1])
            if len(xs) >= 8:
                c = corr(xs, ys)
                if abs(c) > 0.85:
                    # линейная подгонка y = a*x + b
                    n=len(xs); mx=sum(xs)/n; my=sum(ys)/n
                    vx=sum((x-mx)**2 for x in xs)
                    a = sum((x-mx)*(y-my) for x,y in zip(xs,ys))/vx if vx else 0
                    b = my - a*mx
                    res.append((names[pid], abs(c), cid, name, a, b, len(xs)))
res.sort(key=lambda r:(r[0], -r[1]))
last=None; cnt=0
for r in res:
    if r[0]!=last: last=r[0]; cnt=0
    cnt+=1
    if cnt<=4: print(f"{r[0]:9s} r={r[1]:.3f}  ID {r[2]} {r[3]:7s}  y≈{r[4]:.4f}·x{r[5]:+.2f}  n={r[6]}")
