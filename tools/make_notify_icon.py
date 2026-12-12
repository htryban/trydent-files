# Builds a notification small icon (alpha-only silhouette) from the app's emblem:
# the folder filled solid, the trident cut out of it.
# Usage: python3 -I tools/make_notify_icon.py app/src/main/res/drawable-nodpi/splash_foreground.png <out dir> [cut growth px]
# Writes ic_notify_app-<density>.png; copy them to res/drawable-<density>/ic_notify_app.png.
import sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

src = Image.open(sys.argv[1]).convert('RGBA')
out_dir = sys.argv[2]
a = np.array(src.split()[3])
stroke = a > 110
h, w = stroke.shape

def flood(mask, seeds):
    """Pixels of mask connected (4-way) to any seed."""
    seen = np.zeros_like(mask)
    stack = [s for s in seeds if mask[s]]
    for s in stack: seen[s] = True
    while stack:
        y, x = stack.pop()
        for dy, dx in ((1,0),(-1,0),(0,1),(0,-1)):
            ny, nx = y+dy, x+dx
            if 0 <= ny < h and 0 <= nx < w and mask[ny, nx] and not seen[ny, nx]:
                seen[ny, nx] = True; stack.append((ny, nx))
    return seen

outside = flood(~stroke, [(0,0),(0,w-1),(h-1,0),(h-1,w-1)])
solid = ~outside
# Stroke components: the biggest ones are the folder's outlines; the rest is the trident.
labels = np.zeros((h, w), int); comps = []
ys, xs = np.nonzero(stroke)
for y, x in zip(ys, xs):
    if labels[y, x]: continue
    c = flood(stroke & (labels == 0), [(y, x)])
    comps.append(c.sum()); labels[c] = len(comps)
order = sorted(range(len(comps)), key=lambda i: -comps[i])
print('components', sorted(comps, reverse=True)[:12])
bbox_w = lambda m: (np.nonzero(m)[1].max() - np.nonzero(m)[1].min()) if m.any() else 0
folder = np.zeros_like(stroke)
for i in order:
    m = labels == i + 1
    if bbox_w(m) > w * 0.25 * (solid.any() and 1): folder |= m   # wide pieces: folder outlines
trident = stroke & ~folder
grow = int(sys.argv[3]) if len(sys.argv) > 3 else 6
cut = Image.fromarray((trident * 255).astype(np.uint8)).filter(ImageFilter.MaxFilter(grow * 2 + 1))
cut = np.array(cut) > 0
sil = solid & ~cut
ys, xs = np.nonzero(sil)
box = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
mask = Image.fromarray((sil * 255).astype(np.uint8)).crop(box)
# Square canvas, 2/24 padding each side (Material notification icon keyline 20 of 24).
side = max(mask.size); pad = side * 2 // 20
canvas = Image.new('L', (side + 2 * pad, side + 2 * pad), 0)
canvas.paste(mask, (pad + (side - mask.width) // 2, pad + (side - mask.height) // 2))
canvas.save(f'{out_dir}/mask-full.png')
for name, px in (('mdpi', 24), ('hdpi', 36), ('xhdpi', 48), ('xxhdpi', 72), ('xxxhdpi', 96)):
    small = canvas.resize((px, px), Image.LANCZOS)
    rgba = Image.new('RGBA', (px, px), (255, 255, 255, 0)); rgba.putalpha(small)
    rgba.save(f'{out_dir}/ic_notify_app-{name}.png')
# Preview: white on grey at status-bar-ish sizes.
prev = Image.new('RGB', (420, 140), (60, 60, 70)); x = 10
for px in (24, 36, 48, 72, 96):
    im = Image.open(f'{out_dir}/ic_notify_app-' + {24:'mdpi',36:'hdpi',48:'xhdpi',72:'xxhdpi',96:'xxxhdpi'}[px] + '.png')
    prev.paste(im, (x, 20), im); x += px + 12
prev.save(f'{out_dir}/preview.png')
