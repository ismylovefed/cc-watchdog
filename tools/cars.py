# Генератор силуэтов: один скрипт даёт и превью (cars.html), и Kotlin-данные (CarOutlines.kt).
# Координаты: единицы сетки, 1 м = 190 ед.; перед слева; земля y = 330. Холст 1000×340.
import json, math, os, sys

U = 190.0
GROUND = 330.0
W = 1000.0

def f(v): return "%.1f" % v

class P:
    def __init__(self): self.d = []
    def M(self, x, y): self.d.append("M%s %s" % (f(x), f(y))); return self
    def L(self, x, y): self.d.append("L%s %s" % (f(x), f(y))); return self
    def C(self, x1, y1, x2, y2, x, y): self.d.append("C%s %s %s %s %s %s" % (f(x1), f(y1), f(x2), f(y2), f(x), f(y))); return self
    def Q(self, x1, y1, x, y): self.d.append("Q%s %s %s %s" % (f(x1), f(y1), f(x), f(y))); return self
    def A(self, r, large, sweep, x, y): self.d.append("A%s %s 0 %d %d %s %s" % (f(r), f(r), large, sweep, f(x), f(y))); return self
    def Z(self): self.d.append("Z"); return self
    def s(self): return " ".join(self.d)

# Модель: размеры (м) и профиль (доли длины по x от переднего бампера, доли высоты по y от земли).
MODELS = {
 "PASSAT_CC": dict(L=4.80, H=1.42, WB=2.71, FO=0.93, R=0.33, rear="fastback",
    nose=0.52, hoodEnd=0.31, cowlH=0.64, aTop=0.50, roofPk=0.57, roofEnd=0.63, deckX=0.91, deckH=0.63, tailH=0.58, belt=0.59,
    bPillar=0.56, chrome=True, fin=True, frameless=True, charLine=0.49),
 "PASSAT_B6": dict(L=4.77, H=1.47, WB=2.71, FO=0.93, R=0.32, rear="sedan",
    nose=0.54, hoodEnd=0.30, cowlH=0.66, aTop=0.46, roofPk=0.56, roofEnd=0.69, deckX=0.81, deckH=0.71, tailH=0.64, belt=0.61, bPillar=0.56, fin=True),
 "PASSAT_VARIANT": dict(L=4.77, H=1.52, WB=2.71, FO=0.93, R=0.32, rear="wagon",
    nose=0.53, hoodEnd=0.30, cowlH=0.64, aTop=0.46, roofPk=0.60, roofEnd=0.95, deckX=0.98, deckH=0.74, tailH=0.60, belt=0.59, bPillar=0.55, rails=True),
 "GOLF": dict(L=4.20, H=1.48, WB=2.58, FO=0.85, R=0.32, rear="hatch",
    nose=0.55, hoodEnd=0.28, cowlH=0.65, aTop=0.44, roofPk=0.58, roofEnd=0.86, deckX=0.965, deckH=0.62, tailH=0.52, belt=0.59, bPillar=0.57, charLine=0.46),
 "JETTA": dict(L=4.56, H=1.45, WB=2.65, FO=0.88, R=0.32, rear="sedan",
    nose=0.54, hoodEnd=0.30, cowlH=0.66, aTop=0.46, roofPk=0.57, roofEnd=0.68, deckX=0.82, deckH=0.71, tailH=0.64, belt=0.60, bPillar=0.56),
 "TIGUAN": dict(L=4.43, H=1.69, WB=2.60, FO=0.90, R=0.35, rear="suv",
    nose=0.60, hoodEnd=0.27, cowlH=0.66, aTop=0.41, roofPk=0.60, roofEnd=0.93, deckX=0.98, deckH=0.75, tailH=0.58, belt=0.57, bPillar=0.56, rails=True, cladding=True),
 "OCTAVIA": dict(L=4.57, H=1.46, WB=2.58, FO=0.88, R=0.32, rear="liftback",
    nose=0.54, hoodEnd=0.30, cowlH=0.66, aTop=0.46, roofPk=0.56, roofEnd=0.69, deckX=0.86, deckH=0.71, tailH=0.64, belt=0.60, bPillar=0.55),
 "SUPERB": dict(L=4.84, H=1.46, WB=2.76, FO=0.90, R=0.33, rear="sedan",
    nose=0.53, hoodEnd=0.29, cowlH=0.66, aTop=0.45, roofPk=0.56, roofEnd=0.70, deckX=0.83, deckH=0.72, tailH=0.65, belt=0.60, bPillar=0.55),
 "YETI": dict(L=4.22, H=1.69, WB=2.58, FO=0.85, R=0.35, rear="suv",
    nose=0.62, hoodEnd=0.25, cowlH=0.67, aTop=0.37, roofPk=0.55, roofEnd=0.96, deckX=0.99, deckH=0.80, tailH=0.60, belt=0.57, bPillar=0.55, rails=True, cladding=True, boxy=True),
 "AUDI_A3": dict(L=4.29, H=1.42, WB=2.58, FO=0.85, R=0.32, rear="hatch",
    nose=0.52, hoodEnd=0.30, cowlH=0.65, aTop=0.46, roofPk=0.58, roofEnd=0.86, deckX=0.965, deckH=0.62, tailH=0.52, belt=0.59, bPillar=0.57, charLine=0.5),
 "POLO_SEDAN": dict(L=4.39, H=1.47, WB=2.55, FO=0.80, R=0.31, rear="sedan",
    nose=0.55, hoodEnd=0.29, cowlH=0.67, aTop=0.45, roofPk=0.56, roofEnd=0.67, deckX=0.81, deckH=0.73, tailH=0.66, belt=0.61, bPillar=0.56),
 "RAPID": dict(L=4.48, H=1.46, WB=2.60, FO=0.80, R=0.31, rear="liftback",
    nose=0.54, hoodEnd=0.30, cowlH=0.66, aTop=0.46, roofPk=0.56, roofEnd=0.64, deckX=0.90, deckH=0.68, tailH=0.62, belt=0.60, bPillar=0.56),
}

def build(name, m):
    L = m["L"] * U; H = m["H"] * U; WB = m["WB"] * U; FO = m["FO"] * U; R = m["R"] * U
    x0 = (W - L) / 2
    def X(fr): return x0 + fr * L
    def Y(fr): return GROUND - fr * H
    rear = m["rear"]
    cy = GROUND - R
    fx, rx = x0 + FO, x0 + FO + WB
    AR = R * 1.14  # радиус арки
    # Порог — по клиренсу (0,15 м седаны, 0,20 м кроссоверы), а не по оси колёс.
    clearance = (0.15 if rear != "suv" else 0.20) * U
    sillY = GROUND - clearance
    bumperBot = sillY + (0.02 * U if rear != "suv" else 0.0)

    nose = (X(0.015), Y(m["nose"]))
    hoodEnd = (X(m["hoodEnd"]), Y(m["cowlH"]))
    aTop = (X(m["aTop"]), Y(0.985))
    roofPk = (X(m["roofPk"]), Y(1.0))
    roofEnd = (X(m["roofEnd"]), Y(0.975 if rear not in ("wagon", "suv") else 0.985))
    deck = (X(m["deckX"]), Y(m["deckH"]))
    tail = (X(0.995), Y(m["tailH"]))

    b = P()
    # Передний бампер снизу вверх
    b.M(X(0.03), sillY)
    b.C(X(0.01), sillY - H * 0.01, X(0.0), Y(0.22), X(0.0), Y(0.30))
    b.C(X(0.0), Y(0.38), X(0.004), nose[1] + H * 0.03, nose[0], nose[1])
    # Капот
    b.C(X(0.10), nose[1] - H * 0.03, X(m["hoodEnd"] - 0.06), hoodEnd[1] + H * 0.015, hoodEnd[0], hoodEnd[1])
    # Лобовое стекло
    b.C(X(m["hoodEnd"] + (m["aTop"] - m["hoodEnd"]) * 0.45), Y(m["cowlH"] + (0.985 - m["cowlH"]) * 0.55),
        X(m["aTop"] - 0.03), aTop[1] + H * 0.012, aTop[0], aTop[1])
    # Крыша
    b.C(X(m["aTop"] + 0.04), roofPk[1] - H * 0.003, X(m["roofPk"] - 0.03), roofPk[1], roofPk[0], roofPk[1])
    b.C(X(m["roofPk"] + 0.04), roofPk[1], X(m["roofEnd"] - 0.03), roofEnd[1] - H * 0.004, roofEnd[0], roofEnd[1])
    if rear == "sedan":
        b.C(X(m["roofEnd"] + 0.05), roofEnd[1] + H * 0.02, X(m["deckX"] - 0.05), deck[1] - H * 0.04, deck[0], deck[1])
        b.C(X(m["deckX"] + 0.05), deck[1] - H * 0.005, X(0.97), deck[1] - H * 0.01, X(0.985), deck[1] + H * 0.005)
        b.C(X(0.998), deck[1] + H * 0.02, X(1.0), tail[1], tail[0], tail[1])
    elif rear == "liftback":
        b.C(X(m["roofEnd"] + 0.07), roofEnd[1] + H * 0.03, X(m["deckX"] - 0.06), deck[1] - H * 0.045, deck[0], deck[1])
        b.C(X(m["deckX"] + 0.04), deck[1], X(0.975), deck[1], X(0.99), deck[1] + H * 0.01)
        b.C(X(1.0), deck[1] + H * 0.03, X(1.0), tail[1], tail[0], tail[1])
    elif rear == "fastback":
        b.C(X(m["roofEnd"] + 0.08), roofEnd[1] + H * 0.02, X(m["deckX"] - 0.08), deck[1] - H * 0.06, deck[0], deck[1])
        b.C(X(m["deckX"] + 0.03), deck[1] + H * 0.005, X(0.985), deck[1] + H * 0.01, X(0.99), deck[1] + H * 0.02)
        b.C(X(1.0), deck[1] + H * 0.04, X(1.0), tail[1], tail[0], tail[1])
    elif rear == "hatch":
        b.C(X(m["roofEnd"] + 0.05), roofEnd[1] + H * 0.005, X(m["deckX"] - 0.015), deck[1] - H * 0.08, deck[0], deck[1])
        b.C(X(m["deckX"] + 0.01), deck[1] + H * 0.03, X(1.0), Y(m["tailH"] + 0.03), tail[0], tail[1])
    else:  # wagon / suv
        b.C(X(m["roofEnd"] + 0.02), roofEnd[1] + H * 0.005, X(m["deckX"] - 0.005), deck[1] - H * 0.03, deck[0], deck[1])
        b.C(X(0.995), deck[1] + H * 0.03, X(1.0), Y(m["tailH"] + 0.03), tail[0], tail[1])
    # Задний бампер вниз
    b.C(X(1.0), Y(m["tailH"] - 0.08), X(0.998), Y(0.30), X(0.99), Y(0.25))
    b.C(X(0.985), Y(0.21), X(0.98), sillY, X(0.965), sillY)
    # Порог с арками
    b.L(rx + AR, sillY)
    b.A(AR, 0, 0, rx - AR, sillY)
    b.L(fx + AR, sillY)
    b.A(AR, 0, 0, fx - AR, sillY)
    b.L(X(0.03), sillY)
    b.Z()

    # Стёкла
    g = P()
    belt = Y(m["belt"])
    off = H * 0.05
    def bez(p0, p1, p2, p3, t):
        u = 1 - t
        return (u*u*u*p0[0] + 3*u*u*t*p1[0] + 3*u*t*t*p2[0] + t*t*t*p3[0], u*u*u*p0[1] + 3*u*u*t*p1[1] + 3*u*t*t*p2[1] + t*t*t*p3[1])
    roofSegs = [
        (aTop, (X(m["aTop"] + 0.04), roofPk[1] - H * 0.003), (X(m["roofPk"] - 0.03), roofPk[1]), roofPk),
        (roofPk, (X(m["roofPk"] + 0.04), roofPk[1]), (X(m["roofEnd"] - 0.03), roofEnd[1] - H * 0.004), roofEnd),
    ]
    def roofY(x):
        """y крыши в точке x (по сегментам), за пределами — по краям."""
        if x <= aTop[0]: return aTop[1]
        if x >= roofEnd[0]: return roofEnd[1]
        for seg in roofSegs:
            if seg[0][0] <= x <= seg[3][0]:
                lo, hi = 0.0, 1.0
                for _ in range(20):
                    mid = (lo + hi) / 2
                    if bez(*seg, mid)[0] < x: lo = mid
                    else: hi = mid
                return bez(*seg, (lo + hi) / 2)[1]
        return roofPk[1]
    def topEdge(path, xa, xb):
        """Ломаная по верху стекла от xa к xb (в любую сторону), под крышей."""
        n = 6
        for i in range(n + 1):
            x = xa + (xb - xa) * i / n
            path.L(x, roofY(x) + off)
    top = roofY(X(m["aTop"] + 0.025)) + off
    bX = x0 + FO + WB * 0.5 + L * 0.005 if m.get("bPillar") is None else X(m["bPillar"])
    aBase = (X(m["hoodEnd"] + 0.04), belt)
    aTopG = (X(m["aTop"] + 0.025), top)
    # Переднее стекло двери
    g.M(aBase[0], aBase[1]).C(X(m["hoodEnd"] + 0.10), Y(m["belt"] + (0.985 - m["belt"]) * 0.55), aTopG[0] - L * 0.03, top + H * 0.01, aTopG[0], aTopG[1])
    topEdge(g, aTopG[0], bX - L * 0.008)
    g.L(bX - L * 0.004, belt).Z()
    # Заднее стекло двери и форточка
    if rear in ("sedan", "liftback", "fastback"):
        cTopX = X(m["roofEnd"] - 0.02)
        cBase = (X(m["deckX"] - 0.04 if rear != "fastback" else m["deckX"] - 0.10), belt)
        g.M(bX + L * 0.006, belt).L(bX + L * 0.004, roofY(bX + L * 0.004) + off)
        topEdge(g, bX + L * 0.004, cTopX)
        cTopY = roofY(cTopX) + off
        g.C(X(m["roofEnd"] + 0.04), cTopY + H * 0.03, cBase[0] - L * 0.02, belt - H * 0.03, cBase[0], cBase[1]).Z()
        # Заднее стекло кузова
        rw0 = (X(m["roofEnd"] + 0.015), roofEnd[1] + H * 0.045)
        rw1 = (X(m["deckX"] - 0.01), deck[1] + H * 0.03)
        g.M(rw0[0], rw0[1]).C(X(m["roofEnd"] + 0.07), rw0[1] + H * 0.02, X(m["deckX"] - 0.06), rw1[1] - H * 0.04, rw1[0], rw1[1])
    else:
        dEnd = X(m["deckX"] - (0.17 if rear == "hatch" else 0.20))
        g.M(bX + L * 0.006, belt).L(bX + L * 0.004, roofY(bX + L * 0.004) + off)
        topEdge(g, bX + L * 0.004, dEnd - L * 0.02)
        g.L(dEnd, belt).Z()
        # Третье стекло (универсал/кроссовер) или задняя стойка хэтчбека
        if rear in ("wagon", "suv"):
            qEnd = X(m["roofEnd"] + 0.005)
            g.M(dEnd + L * 0.012, belt).L(dEnd + L * 0.01, roofY(dEnd + L * 0.01) + off + H * 0.004)
            topEdge(g, dEnd + L * 0.01, qEnd - L * 0.01)
            g.L(qEnd + L * 0.005, belt - H * 0.02).Z()
            # Заднее стекло двери багажника
            g.M(X(0.985), deck[1] + H * 0.025).L(X(0.975), Y(m["tailH"] + 0.08))
        else:
            g.M(X(m["roofEnd"] + 0.01), roofEnd[1] + H * 0.045).C(X(m["roofEnd"] + 0.06), roofEnd[1] + H * 0.05, X(m["deckX"] - 0.03), deck[1] - H * 0.05, X(m["deckX"] - 0.02), deck[1] + H * 0.02)
            g.M(dEnd + L * 0.012, belt).L(dEnd + L * 0.012, roofY(dEnd + L * 0.012) + off + H * 0.004)
            topEdge(g, dEnd + L * 0.012, X(m["roofEnd"] - 0.03))
            g.L(X(m["roofEnd"]), belt).Z()

    # Детали: швы дверей, ручки, зеркало, фары, фонарь, лючок, решётка, линия
    d = P()
    doorTop = belt + H * 0.01
    # Передняя дверь: передняя кромка
    fd = X(m["hoodEnd"] + 0.045)
    d.M(fd, doorTop).C(fd - L * 0.002, Y(0.40), fd - L * 0.004, Y(0.30), fd - L * 0.005, sillY - H * 0.02)
    # Шов между дверями
    d.M(bX, doorTop).L(bX - L * 0.003, sillY - H * 0.02)
    # Задняя кромка задней двери
    rd = rx - AR - L * 0.01
    d.M(rd, doorTop).C(rd + L * 0.003, Y(0.42), rd + L * 0.004, Y(0.30), rd + L * 0.002, sillY - H * 0.02)
    # Ручки
    for hx in (bX - L * 0.045, rd - L * 0.05):
        d.M(hx, Y(m["belt"] - 0.10)).L(hx + L * 0.028, Y(m["belt"] - 0.10))
    # Зеркало
    mx, my = X(m["hoodEnd"] + 0.06), belt - H * 0.015
    d.M(mx, my).L(mx + L * 0.018, my - H * 0.055).L(mx + L * 0.045, my - H * 0.05).L(mx + L * 0.042, my - H * 0.005).Z()
    # Фара: вытянутая, уходит на крыло
    n = m["nose"]
    d.M(X(0.006), Y(n - 0.07)).C(X(0.03), Y(n - 0.075), X(0.09), Y(n - 0.04), X(0.135), Y(n + 0.005))
    d.C(X(0.10), Y(n + 0.0), X(0.05), Y(n - 0.015), X(0.016), Y(n - 0.012)).Z()
    # Решётка и нижний воздухозаборник
    d.M(X(0.0), Y(0.40)).L(X(0.03), Y(0.40))
    d.M(X(0.002), Y(0.28)).L(X(0.035), Y(0.28))
    # Фонарь
    tl0 = (X(0.995), Y(m["tailH"] - 0.01))
    d.M(tl0[0], tl0[1]).C(X(0.97), Y(m["tailH"] - 0.02), X(0.93), Y(m["tailH"] + 0.03), X(0.915), Y(m["tailH"] + 0.07))
    d.L(X(0.96), Y(m["tailH"] + 0.08)).C(X(0.98), Y(m["tailH"] + 0.07), X(0.995), Y(m["tailH"] + 0.05), tl0[0], tl0[1]).Z()
    # Лючок бака
    lx, ly = rx - AR - L * 0.03, Y(m["belt"] - 0.12)
    d.M(lx + L * 0.012, ly).A(L * 0.012, 1, 1, lx - L * 0.012, ly).A(L * 0.012, 1, 1, lx + L * 0.012, ly)
    # Характерная линия борта
    if m.get("charLine"):
        cl = Y(m["charLine"])
        d.M(fx + AR * 0.9, cl + H * 0.02).C(X(0.40), cl, X(0.75), cl - H * 0.02, X(0.93), cl - H * 0.04)
    # Плавник антенны
    if m.get("fin"):
        ax = X(m["roofEnd"] - 0.02)
        d.M(ax, roofEnd[1] - H * 0.005).L(ax + L * 0.02, roofEnd[1] - H * 0.035).L(ax + L * 0.035, roofEnd[1] - H * 0.002)
    # Рейлинги
    if m.get("rails"):
        d.M(X(m["aTop"] + 0.05), Y(1.0) - H * 0.02).L(X(m["roofEnd"] - 0.03), Y(1.0) - H * 0.02)
    # Пластиковая защита арок (кроссоверы)
    if m.get("cladding"):
        for cx in (fx, rx):
            d.M(cx - AR * 1.12, sillY - H * 0.01).A(AR * 1.12, 0, 1, cx + AR * 1.12, sillY - H * 0.01)
    # Молдинг порога
    d.M(fx + AR + L * 0.01, sillY - H * 0.035).L(rx - AR - L * 0.01, sillY - H * 0.035)

    head = (X(0.035), Y(m["nose"] - 0.035))
    tailL = (X(0.975), Y(m["tailH"] + 0.03))
    return dict(body=b.s(), glass=g.s(), details=d.s(), wheels=[(fx, cy), (rx, cy)], r=R, head=head, tail=tailL)

def html(out):
    parts = ['<!doctype html><meta charset="utf-8"><style>body{background:#141412;margin:0;padding:12px;display:grid;grid-template-columns:repeat(3,1fr);gap:8px}svg{width:100%;background:#1C1C19;border-radius:8px}text{font:14px sans-serif;fill:#8A8D88}</style>']
    for name, o in out.items():
        wheels = "".join('<circle cx="%.1f" cy="%.1f" r="%.1f" fill="none" stroke="#D9DBD6" stroke-width="2.4"/><circle cx="%.1f" cy="%.1f" r="%.1f" fill="none" stroke="#9A9D98" stroke-width="1.5"/><circle cx="%.1f" cy="%.1f" r="%.1f" fill="#6B6E69"/>%s' % (
            x, y, o["r"], x, y, o["r"] * 0.64, x, y, o["r"] * 0.12,
            "".join('<line x1="%.1f" y1="%.1f" x2="%.1f" y2="%.1f" stroke="#9A9D98" stroke-width="1.5"/>' % (x + o["r"] * 0.14 * math.cos(a), y + o["r"] * 0.14 * math.sin(a), x + o["r"] * 0.58 * math.cos(a), y + o["r"] * 0.58 * math.sin(a)) for a in [math.radians(-90 + 72 * i) for i in range(5)])
        ) for x, y in o["wheels"])
        parts.append('<svg viewBox="0 0 1000 340"><text x="12" y="24">%s</text>'
                     '<path d="%s" fill="rgba(217,219,214,0.05)" stroke="#D9DBD6" stroke-width="2.4" stroke-linejoin="round" stroke-linecap="round"/>'
                     '<path d="%s" fill="rgba(217,219,214,0.10)" stroke="#D9DBD6" stroke-width="1.5" stroke-linejoin="round"/>'
                     '<path d="%s" fill="none" stroke="#B5B8B2" stroke-width="1.4" stroke-linejoin="round" stroke-linecap="round"/>%s'
                     '<circle cx="%.1f" cy="%.1f" r="6" fill="#E6E8E3"/><circle cx="%.1f" cy="%.1f" r="5" fill="#F0433A"/>'
                     '<line x1="0" y1="330" x2="1000" y2="330" stroke="#444" /></svg>' % (name, o["body"], o["glass"], o["details"], wheels, o["head"][0], o["head"][1], o["tail"][0], o["tail"][1]))
    return "\n".join(parts)

def kotlin(out):
    lines = ["package com.ccwatchdog.presentation.components", "",
             "/** Контуры силуэтов — сгенерировано tools/cars.py (сетка 1000×340, 1 м = 190, земля y = 330, перед слева). Не править руками. */",
             "internal object CarOutlines {",
             "    class Outline(val body: String, val glass: String, val details: String, val wheels: List<Pair<Float, Float>>, val wheelR: Float, val head: Pair<Float, Float>, val tail: Pair<Float, Float>)",
             "    val ALL: Map<String, Outline> = mapOf("]
    for name, o in out.items():
        lines.append('        "%s" to Outline(' % name)
        lines.append('            body = "%s",' % o["body"])
        lines.append('            glass = "%s",' % o["glass"])
        lines.append('            details = "%s",' % o["details"])
        lines.append('            wheels = listOf(%s), wheelR = %.1ff, head = %.1ff to %.1ff, tail = %.1ff to %.1ff,' % (
            ", ".join("%.1ff to %.1ff" % w for w in o["wheels"]), o["r"], o["head"][0], o["head"][1], o["tail"][0], o["tail"][1]))
        lines.append('        ),')
    lines += ["    )", "}", ""]
    return "\n".join(lines)

if __name__ == "__main__":
    out = {n: build(n, m) for n, m in MODELS.items()}
    here = os.path.dirname(os.path.abspath(__file__))
    open(os.path.join(here, "cars.html"), "w", encoding="utf8").write(html(out))
    big = html(out).replace("grid-template-columns:repeat(3,1fr)", "grid-template-columns:1fr").replace("svg{width:100%", "svg{width:690px")
    open(os.path.join(here, "cars-big.html"), "w", encoding="utf8").write(big)
    if len(sys.argv) > 1:
        open(sys.argv[1], "w", encoding="utf8").write(kotlin(out))
    print("ok", len(out))
