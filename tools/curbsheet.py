#!/usr/bin/env python3
"""
curbsheet.py — contact sheet of extracted curb sprites (2x tile frames) with the floor diamond drawn in red, to read
which tile edge each sprite covers (DECISIONS D24, pz-adapter Curbs.java). Dev tool, never shipped.

  python D:/Floppy-Fabrics/tools/flagtool.py extract "<PZ>/media/texturepacks/Tiles2x.floor.pack" curbs street_curbs_01_0 ... street_curbs_01_79
  python curbsheet.py curbs curbs_sheet.png

Diamond: top vertex = north floor corner; upper-right side = N edge, upper-left = W, lower-left = S, lower-right = E.
Requires Pillow.
"""
import sys, os
from PIL import Image, ImageDraw
d = sys.argv[1]; out = sys.argv[2]
names = sorted([f for f in os.listdir(d) if f.endswith('.png')], key=lambda s: int(s.split('_')[-1][:-4]))
cols = 8; cw, ch = 140, 90
sheet = Image.new('RGBA', (cols*cw, ((len(names)+cols-1)//cols)*ch), (60,90,60,255))
dr = ImageDraw.Draw(sheet)
for k, n in enumerate(names):
    im = Image.open(os.path.join(d, n)).crop((0, 176, 128, 260))
    x, y = (k % cols)*cw, (k//cols)*ch
    # draw diamond outline of the floor tile: (64,192)->(128,224)->(64,256)->(0,224), shifted by -176
    sheet.alpha_composite(im, (x+6, y))
    pts = [(64,16),(128,48),(64,80),(0,48),(64,16)]
    dr.line([(x+6+px, y+py) for px,py in pts], fill=(255,0,0,255), width=1)
    dr.text((x+2, y+2), n.split('_')[-1][:-4], fill=(255,255,0,255))
sheet.save(out)
