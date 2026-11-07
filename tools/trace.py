# Трассировка вида сбоку с чертежа (линейная графика) в SVG-пути для CarArt.kt.
# Использование: python trace.py <png/gif> <crop: x0,y0,x1,y1 | auto> <out prefix> [CarArt.kt] [--mirror] [--model NAME]
# Нужны pillow, numpy, potracer (venv).
import sys, os
import numpy as np
from PIL import Image, ImageOps
import potrace

mirror = "--mirror" in sys.argv
model = sys.argv[sys.argv.index("--model") + 1] if "--model" in sys.argv else "PASSAT_CC"
args = [a for i, a in enumerate(sys.argv[1:], 1) if not a.startswith("--") and sys.argv[i - 1] != "--model"]
src, crop, out = args[0], args[1], args[2]
kt = args[3] if len(args) > 3 else None

im = Image.open(src).convert("L")
if crop != "auto":
    x0, y0, x1, y1 = map(int, crop.split(","))
    im = im.crop((x0, y0, x1, y1))
if mirror:
    im = ImageOps.mirror(im)
a = np.array(im)
ink = a < 150
# Линия земли и размерные линии чертежа — не кузов: строки, где чернила тянутся почти на всю ширину, очищаем.
rows = ink.sum(axis=1)
ink[rows > ink.shape[1] * 0.6, :] = False
# Обрезать по чернилам
ys, xs = np.where(ink)
pad = 4
y0, y1, x0, x1 = max(ys.min() - pad, 0), min(ys.max() + pad, a.shape[0]), max(xs.min() - pad, 0), min(xs.max() + pad, a.shape[1])
ink = ink[y0:y1, x0:x1]
Image.fromarray((~ink * 255).astype(np.uint8)).save(out + "_crop.png")
h, w = ink.shape
bmp = potrace.Bitmap(~ink)  # potracer: передний план = False
path = bmp.trace(turdsize=40, alphamax=1.0, opttolerance=0.2)

# Масштаб: ширина машины → 912 единиц (4,80 м × 190); перед слева, земля на 330.
SX = 912.0 / w
def P(x, y): return "%.1f %.1f" % (44 + x * SX, 330 - (h - y) * SX)
d = []
areas = []
for curve in path:
    s = curve.start_point
    seg = ["M" + P(s.x, s.y)]
    pts = [(s.x, s.y)]
    for sg in curve:
        if sg.is_corner:
            seg.append("L" + P(sg.c.x, sg.c.y)); seg.append("L" + P(sg.end_point.x, sg.end_point.y))
            pts += [(sg.c.x, sg.c.y), (sg.end_point.x, sg.end_point.y)]
        else:
            seg.append("C" + P(sg.c1.x, sg.c1.y) + " " + P(sg.c2.x, sg.c2.y) + " " + P(sg.end_point.x, sg.end_point.y))
            pts.append((sg.end_point.x, sg.end_point.y))
    seg.append("Z")
    d.append(" ".join(seg))
    ar = 0.0
    for i in range(len(pts)):
        ax, ay = pts[i]; bx, by = pts[(i + 1) % len(pts)]
        ar += ax * by - bx * ay
    areas.append(abs(ar) / 2)
# Крошечные обрывки (остатки размерных линий) — долой; точки фар/эмблем крупнее.
keep = [i for i, ar in enumerate(areas) if ar * SX * SX >= 25]
d = [d[i] for i in keep]; areas = [areas[i] for i in keep]
outer = d[int(np.argmax(areas))]
open(out + "_all.txt", "w").write("\n".join(d))
open(out + "_outer.txt", "w").write(outer)
html = ('<!doctype html><meta charset="utf-8"><body style="background:#141412"><svg viewBox="0 0 1000 340" width="1000">'
        '<path d="%s" fill="#D9DBD6" fill-rule="evenodd"/><path d="%s" fill="none" stroke="#3FA9F5" stroke-width="2"/>'
        '<line x1="0" y1="330" x2="1000" y2="330" stroke="#444"/></svg>') % (" ".join(d), outer)
open(out + ".html", "w", encoding="utf8").write(html)
print("curves", len(d), "size", w, h, "scale", round(SX, 4))

# Kotlin: линейная графика одним путём (even-odd), внешний контур для «зажигания», фара и фонарь.
head = (44 + w * SX * 0.075, 330 - h * SX * 0.42)
tail = (44 + w * SX * 0.955, 330 - h * SX * 0.52)
if kt:
    text = (
        "package com.ccwatchdog.presentation.components\n\n"
        "/** Трассировка чертежа (tools/trace.py): линейная графика 1:1 одним путём (even-odd), внешний контур — для «зажигания». Не править руками. */\n"
        "internal object CarArt {\n"
        "    class Art(val art: String, val outer: String, val head: Pair<Float, Float>, val tail: Pair<Float, Float>)\n"
        "    val ALL: Map<String, Art> = mapOf(\n"
        '        "%s" to Art(\n            art = "%s",\n            outer = "%s",\n            head = %.1ff to %.1ff, tail = %.1ff to %.1ff,\n        ),\n'
        "    )\n}\n"
    ) % (model, " ".join(d), outer, head[0], head[1], tail[0], tail[1])
    open(kt, "w", encoding="utf8").write(text)
    print("kotlin", kt, len(text))
