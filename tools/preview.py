"""Read an art.bin back (same parser logic as the app) and draw a before/after sheet
with numbers, so a page can be checked without colouring it.

Usage: python3 preview.py OUT_DIR/art.bin SHEET.png [--crop x,y,size]
"""
import argparse
import struct
import zlib

import numpy as np
from PIL import Image, ImageDraw, ImageFont


def read_art(path):
    data = zlib.decompress(open(path, 'rb').read())
    assert data[:4] == b'MCL1'
    w, h, nc = struct.unpack_from('>iii', data, 4)
    o = 16
    colors = [struct.unpack_from('>I', data, o + 4 * i)[0] & 0xFFFFFF for i in range(nc)]
    o += 4 * nc
    (n,) = struct.unpack_from('>i', data, o)
    o += 4
    regions = [struct.unpack_from('>Bhhh', data, o + 7 * i) for i in range(n)]
    o += 7 * n
    cmap = np.frombuffer(data, '>u2', w * h, o).reshape(h, w).astype(np.int32)
    return w, h, colors, regions, cmap


def render(w, h, colors, regions, cmap, filled, crop=None):
    pal = np.array([[(c >> 16) & 255, (c >> 8) & 255, c & 255] for c in colors], np.uint8)
    region_rgb = pal[[r[0] for r in regions]]
    img = np.full((h, w, 3), 255, np.uint8)
    if filled:
        img = region_rgb[cmap - 1]
    edge = np.zeros((h, w), bool)
    edge[:, 1:] |= cmap[:, 1:] != cmap[:, :-1]
    edge[1:] |= cmap[1:] != cmap[:-1]
    if not filled:
        img[edge] = (160, 150, 160)
    x0, y0, size = crop if crop else (0, 0, max(w, h))
    sub = Image.fromarray(img[y0:y0 + size, x0:x0 + size])
    scale = 900 / max(sub.size)
    sub = sub.resize((round(sub.width * scale), round(sub.height * scale)), Image.NEAREST)
    if not filled and crop:
        d = ImageDraw.Draw(sub)
        for i, (c, x, y, r) in enumerate(regions):
            if x0 <= x < x0 + size and y0 <= y < y0 + size:
                fs = max(7, min(22, int(r / 10 * scale * 0.9)))
                font = ImageFont.load_default(fs)
                d.text(((x - x0) * scale, (y - y0) * scale), str(c + 1), fill=(110, 100, 115), font=font, anchor='mm')
    return sub


if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('art')
    p.add_argument('out')
    p.add_argument('--crop')
    a = p.parse_args()
    w, h, colors, regions, cmap = read_art(a.art)
    crop = tuple(int(v) for v in a.crop.split(',')) if a.crop else None
    before = render(w, h, colors, regions, cmap, False, crop)
    after = render(w, h, colors, regions, cmap, True, crop)
    sheet = Image.new('RGB', (before.width * 2 + 20, before.height), 'white')
    sheet.paste(before, (0, 0))
    sheet.paste(after, (before.width + 20, 0))
    sheet.save(a.out)
    print(len(colors), 'couleurs,', len(regions), 'cases')
