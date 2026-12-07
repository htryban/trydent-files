#!/usr/bin/env python3
"""Makes the launch screen's icon layers (res/drawable-nodpi/splash_*.png) from icon-source.png.

The launcher mipmaps are sized for a launcher icon; the launch screen draws the icon at 240dp and
blew them up. These are the same layers at 1080 px: the gold emblem keyed out of the source by its
red channel (the dark background has R < 20, the gold R > 190), placed where it sits in the mipmap
foreground, over the same soft drop shadow (fitted to the mipmap: blur 6, offset 3,6, 50%, at 432 px).
Run from the project root: python3 tools/make_splash_icon.py
"""
import numpy as np
from PIL import Image, ImageFilter

N = 1080
RES = 'app/src/main/res'
src = np.asarray(Image.open('icon-source.png').convert('RGB')).astype(np.float32)
r = src[..., 0]
ys, xs = np.where(r > 190)
m = 16  # only around the emblem: the source's rounded-square edge glows too
x0, y0, x1, y1 = xs.min() - m, ys.min() - m, xs.max() + m + 1, ys.max() + m + 1
alpha = np.clip((r - 20) / 170, 0, 1)
keep = np.zeros_like(alpha)
keep[y0:y1, x0:x1] = 1
emblem = Image.fromarray(np.dstack([src, alpha * keep * 255]).astype(np.uint8), 'RGBA')

# Where the emblem sits in the 432 px mipmap foreground: its gold spans x 108..323 for the source's 113..1156.
s = 0.2057
ox, oy = 108 - xs.min() * s, 130 - ys.min() * s
k = N / 432
e = Image.new('RGBA', (N, N), (0, 0, 0, 0))
e.paste(emblem.resize((round(emblem.width * s * k), round(emblem.height * s * k)), Image.LANCZOS), (round(ox * k), round(oy * k)))
shadow_a = np.asarray(e.split()[-1].filter(ImageFilter.GaussianBlur(6 * k))).astype(float) * 0.5
shadow_a = np.roll(np.roll(shadow_a, round(6 * k), 0), round(3 * k), 1)
shadow = Image.fromarray(np.dstack([np.full((N, N), 6), np.full((N, N), 14), np.full((N, N), 21), shadow_a]).astype(np.uint8), 'RGBA')
Image.alpha_composite(shadow, e).save(f'{RES}/drawable-nodpi/splash_foreground.png', optimize=True)
# The background is a smooth gradient: the largest mipmap scales up cleanly.
Image.open(f'{RES}/mipmap-xxxhdpi/ic_launcher_background.png').convert('RGB').resize((N, N), Image.BICUBIC) \
    .save(f'{RES}/drawable-nodpi/splash_background.png', optimize=True)
