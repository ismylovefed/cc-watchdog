"""Сводка дампа CAN: какие байты каждого ID менялись и когда. Запуск: python -I tools/can_summary.py logs/inbox/<дамп>.csv"""
import sys; sys.stdout.reconfigure(encoding="utf-8")
f=sys.argv[1]; ids={}; ts=[]
for line in open(f,encoding="utf-8"):
    if line.startswith(("#","t_ms")): continue
    p=line.strip().split(","); ts.append(int(p[0]))
    if p[5]=="скрыто": continue
    ids.setdefault(p[2],[]).append((int(p[0]),[int(x,16) for x in p[5].split()]))
print("кадров",len(ts),"длительность с",(max(ts)-min(ts))/1000)
for k in sorted(ids):
    fr=ids[k]; nb=max(len(d) for _,d in fr); ch=[]
    for i in range(nb):
        seq=[d[i] for _,d in fr if i<len(d)]
        vals=sorted(set(seq))
        if len(vals)>1:
            # моменты смены значения (только для байт с малым числом значений)
            ev=[] 
            if len(vals)<=4:
                prev=None
                for t,d in fr:
                    if i<len(d) and d[i]!=prev: ev.append(f"{t/1000:.1f}с={d[i]:02X}"); prev=d[i]
            ch.append(f"b{i}:{len(vals)}зн {vals[0]:02X}-{vals[-1]:02X}" + (" ["+" ".join(ev[:8])+"]" if ev else ""))
    if ch: print(f"{k} {len(fr):4d}  {', '.join(ch)}")
