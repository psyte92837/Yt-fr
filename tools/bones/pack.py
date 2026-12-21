#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Lumen contributors
# SPDX-License-Identifier: GPL-3.0-or-later
"""PNG art (tools/bones/art.mjs) -> WebP in app/src/main/assets/lumen_bones; big layers are stored smaller to save memory."""
import json, pathlib, sys
from PIL import Image

src = pathlib.Path(sys.argv[1])
out = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/assets/lumen_bones"
SCALE = {"sky": .5, "far": .5, "fore": .5, "mid": .75, "ground": .75, "sun": .5, "glow": .5, "pool": .5, "vignette": .25}
meta = json.loads((src / "meta.json").read_text())
pixels = {}
for name in meta:
    im = Image.open(src / f"{name}.png").convert("RGBA")
    k = next((v for p, v in SCALE.items() if name == p or name.startswith(p + "-")), 1)
    if k != 1:
        im = im.resize((round(im.width * k), round(im.height * k)), Image.LANCZOS)
    pixels[name] = im.size
    im.save(out / f"{name}.webp", quality=88, alpha_quality=95, method=6)
(src / "pixels.json").write_text(json.dumps(pixels))
print(sum(f.stat().st_size for f in out.glob("*.webp")) // 1024, "KB")
