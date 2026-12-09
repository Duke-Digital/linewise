import sys
from PIL import Image
src, dst = sys.argv[1], sys.argv[2]
im = Image.open(src).convert("RGB")
w, h = im.size
px = im.load()
# Status bar: fill rows 0..104 with the colour just below it, column by column.
for x in range(w):
    c = px[x, 108]
    for y in range(0, 106):
        px[x, y] = c
# Samsung edge-panel handle on the right edge (about y 820..1240): copy the colour from x=1050 on each row.
for y in range(800, 1260):
    c = px[1050, y]
    for x in range(1060, w):
        px[x, y] = c
im.save(dst, optimize=True)
