#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Lumen contributors
# SPDX-License-Identifier: OFL-1.1
"""Adds the Tatar letters Ә Ө Ү Җ Ң Һ (and the Kazakh, Bashkir and Tajik ones) to El Messiri (OFL 1.1, no Reserved Font Name), made of its own shapes, and
subsets it to Latin and Cyrillic. Needs fontTools and skia-pathops.

    python3 tools/fonts/elmessiri_tatar.py ElMessiri-Bold.ttf app/src/main/assets/lumen_fonts/elmessiri.ttf
"""
import sys

import pathops
from fontTools import subset
from fontTools.pens.cu2quPen import Cu2QuPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont

src, out = sys.argv[1:3]
RARE = "ӘәӨөҮүҖҗҢңҺһҚқҒғҰұҠҡҘҙҪҫҲҳҶҷӢӣӮӯ"
f = TTFont(src)
cmap, gs, glyf, hmtx = f.getBestCmap(), f.getGlyphSet(), f["glyf"], f["hmtx"]


def path(ch, t=(1, 0, 0, 1, 0, 0)):
    p = pathops.Path()
    gs[cmap[ord(ch)]].draw(TransformPen(p.getPen(glyphSet=gs), t))
    return pathops.op(p, pathops.Path(), pathops.PathOp.UNION)


def rect(x0, y0, x1, y1):
    p = pathops.Path()
    pen = p.getPen()
    pen.moveTo((x0, y0)); pen.lineTo((x0, y1)); pen.lineTo((x1, y1)); pen.lineTo((x1, y0)); pen.closePath()
    return p


def add(*ps):
    r = ps[0]
    for p in ps[1:]:
        r = pathops.op(r, p, pathops.PathOp.UNION)
    return r


def cut(a, b): return pathops.op(a, b, pathops.PathOp.DIFFERENCE)
def both(a, b): return pathops.op(a, b, pathops.PathOp.INTERSECTION)


def put(ch, p, width):
    name = "uni%04X" % ord(ch)
    pen = TTGlyphPen(None)
    p.draw(Cu2QuPen(pen, 0.6, reverse_direction=False))
    f.setGlyphOrder(f.getGlyphOrder() + [name])
    glyf[name] = pen.glyph()
    glyf[name].recalcBounds(glyf)
    hmtx[name] = (round(width), glyf[name].xMin)
    for t in f["cmap"].tables:
        if t.isUnicode():
            t.cmap[ord(ch)] = name


def tail(ch, of):
    """The tail of [of] (Ц / ц) under the right foot of [ch]."""
    x0, _, x1, _ = path(ch).bounds
    a0, _, a1, _ = path(of).bounds
    piece = both(path(of, (1, 0, 0, 1, x1 - a1 + 45, 0)), rect(x1 - 75, -400, x1 + 200, 70))
    return add(path(ch), piece), hmtx[cmap[ord(ch)]][0] + 30


E_, O_ = path("е").bounds, path("О").bounds
put("ә", path("е", (-1, 0, 0, -1, E_[0] + E_[2], E_[1] + E_[3])), hmtx[cmap[ord("е")]][0])
for ch, of, th in (("ө", "о", 62), ("Ө", "О", 74)):
    x0, y0, x1, y1 = path(of).bounds
    mid = (y0 + y1) / 2
    put(ch, add(path(of), rect(x0 + 50, mid - th / 2, x1 - 50, mid + th / 2)), hmtx[cmap[ord(of)]][0])
x0, y0, x1, y1 = O_
bar = 330
put("Ә", add(cut(path("О"), rect(x0 - 5, bar + 30, x0 + 190, bar + 165)), rect(x0 + 40, bar - 40, x1 - 60, bar + 34)), hmtx[cmap[ord("О")]][0])
yw = hmtx[cmap[ord("Y")]][0]
put("Ү", path("Y"), yw)
put("ү", path("Y", (0.84, 0, 0, 1, 0, -190)), yw * 0.84)
for ch, base, of in (("ң", "н", "ц"), ("Ң", "Н", "Ц"), ("җ", "ж", "ц"), ("Җ", "Ж", "Ц"), ("қ", "к", "ц"), ("Қ", "К", "Ц"), ("ҳ", "х", "ц"), ("Ҳ", "Х", "Ц"),
                    ("ҷ", "ч", "ц"), ("Ҷ", "Ч", "Ц")):
    put(ch, *tail(base, of))
put("һ", path("h"), hmtx["h"][0])
put("Һ", path("h", (1.14, 0, 0, 1.06, 0, 0)), hmtx["h"][0] * 1.14)


def deco(ch, base, *rects):
    """[base] with bars (x0, y0, x1, y1)."""
    put(ch, add(path(base), *(rect(*r) for r in rects)), hmtx[cmap[ord(base)]][0])


# Kazakh, Bashkir and Tajik
for ch, base in (("ғ", "г"), ("Ғ", "Г"), ("ҡ", "к"), ("Ҡ", "К")):
    x0, y0, x1, y1 = path(base).bounds
    deco(ch, base, (x0 - 5, y1 * 0.44, x0 + (x1 - x0) * 0.78, y1 * 0.44 + 66) if base in "гГ" else (x0 - 50, y1 - 70, x0 + 90, y1))
put("Ұ", add(path("Y"), rect(yw / 2 - 170, 120, yw / 2 + 170, 186)), yw)
put("ұ", add(path("Y", (0.84, 0, 0, 1, 0, -190)), rect(yw * 0.42 - 150, -70, yw * 0.42 + 150, -10)), yw * 0.84)
for ch, base in (("ҙ", "з"), ("Ҙ", "З"), ("ҫ", "с"), ("Ҫ", "С")):
    x0, y0, x1, y1 = path(base).bounds
    mid = (x0 + x1) / 2 + 10
    deco(ch, base, (mid - 38, y0 - 130, mid + 38, y0 + 40))
for ch, base in (("ӣ", "и"), ("Ӣ", "И"), ("ӯ", "у"), ("Ӯ", "У")):
    x0, y0, x1, y1 = path(base).bounds
    mid = (x0 + x1) / 2
    deco(ch, base, (mid - 130, y1 + 70, mid + 130, y1 + 136))
f["maxp"].numGlyphs = len(f.getGlyphOrder())
for r in f["name"].names:
    if r.nameID in (1, 4, 16):
        r.string = str(r).replace("El Messiri", "El Messiri Tatar")
    elif r.nameID == 6:
        r.string = str(r).replace("ElMessiri", "ElMessiriTatar")
if "GDEF" in f and f["GDEF"].table.GlyphClassDef:
    for ch in RARE:
        f["GDEF"].table.GlyphClassDef.classDefs["uni%04X" % ord(ch)] = 1
o = subset.Options()
o.layout_features = ["*"]
s = subset.Subsetter(o)
s.populate(unicodes=[*range(0x20, 0x7F), *range(0xA0, 0x100), *range(0x400, 0x460), 0x490, 0x491, *map(ord, RARE), *range(0x2010, 0x2027), 0x2116, 0x20AC, 0x20BD])
s.subset(f)
f.save(out)
