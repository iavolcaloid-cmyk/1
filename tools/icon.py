"""Draw the royal launcher icon (SVG) and render the Android PNG layers.

python3 tools/icon.py RES_DIR PREVIEW.png
"""
import math
import sys
from pathlib import Path

import cairosvg
import numpy as np
from scipy.spatial import Voronoi

S = 432  # 108 dp at xxxhdpi
C = S / 2

GOLD = '''<linearGradient id="gold" x1="0" y1="0" x2="1" y2="1">
  <stop offset="0" stop-color="#7a5326"/><stop offset=".28" stop-color="#c5984f"/>
  <stop offset=".5" stop-color="#fbe9b7"/><stop offset=".7" stop-color="#d2a75c"/>
  <stop offset="1" stop-color="#7f5628"/></linearGradient>
<linearGradient id="goldv" x1="0" y1="0" x2="0" y2="1">
  <stop offset="0" stop-color="#fbe9b7"/><stop offset=".45" stop-color="#d2a75c"/>
  <stop offset="1" stop-color="#7f5628"/></linearGradient>
<radialGradient id="jewel" cx=".35" cy=".35" r=".7"><stop offset="0" stop-color="#ff8fb0"/>
  <stop offset=".5" stop-color="#b0174a"/><stop offset="1" stop-color="#4e0820"/></radialGradient>
<radialGradient id="sapph" cx=".35" cy=".35" r=".7"><stop offset="0" stop-color="#9fd0ff"/>
  <stop offset=".5" stop-color="#1f5fa8"/><stop offset="1" stop-color="#0b2348"/></radialGradient>
<filter id="shadow" x="-20%" y="-20%" width="140%" height="140%">
  <feDropShadow dx="0" dy="4" stdDeviation="5" flood-color="#000" flood-opacity=".55"/></filter>'''


def background():
    pattern = []
    step = 36
    for y in range(-step, S + step, step):
        for x in range(-step, S + step, step):
            ox = x + (step / 2 if (y // step) % 2 else 0)
            pattern.append(f'<path d="M{ox},{y-7} L{ox+7},{y} L{ox},{y+7} L{ox-7},{y} Z" fill="#c5984f" opacity=".07"/>')
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="{S}" height="{S}" viewBox="0 0 {S} {S}">
<defs>{GOLD}<radialGradient id="bg" cx=".5" cy=".42" r=".75"><stop offset="0" stop-color="#5a2346"/>
<stop offset=".55" stop-color="#2c1021"/><stop offset="1" stop-color="#14060f"/></radialGradient></defs>
<rect width="{S}" height="{S}" fill="url(#bg)"/>{''.join(pattern)}
<circle cx="{C}" cy="{C}" r="{S*0.46}" fill="none" stroke="url(#gold)" stroke-width="2" opacity=".55"/>
</svg>'''


def mosaic(cx, cy, rx, ry):
    rng = np.random.default_rng(7)
    pts = []
    while len(pts) < 70:
        x, y = rng.uniform(-1, 1, 2)
        if x * x + y * y < 1.15:
            pts.append((cx + x * rx * 1.1, cy + y * ry * 1.1))
    pts = np.array(pts)
    for _ in range(4):  # relax for even cells
        vor = Voronoi(np.vstack([pts, [[-999, -999], [999, -999], [-999, 999], [999, 999]]]))
        new = []
        for k in range(len(pts)):
            reg = vor.regions[vor.point_region[k]]
            poly = vor.vertices[[v for v in reg if v >= 0]]
            new.append(poly.mean(0) if len(poly) else pts[k])
        pts = np.array(new)
    vor = Voronoi(np.vstack([pts, [[-999, -999], [999, -999], [-999, 999], [999, 999]]]))
    jewels = ['#7b1e3c', '#a8325a', '#c5984f', '#e8c37a', '#1f4f7a', '#2f7d6b', '#4a1d3a', '#d66a8a']
    out = []
    for k, p in enumerate(pts):
        reg = vor.regions[vor.point_region[k]]
        if -1 in reg or not reg:
            continue
        poly = vor.vertices[reg]
        d = 'M' + ' L'.join(f'{x:.1f},{y:.1f}' for x, y in poly) + ' Z'
        # coloured on the lower-left diagonal: the mystery being revealed
        t = ((p[0] - cx) / rx - (p[1] - cy) / ry)
        if t < -0.15:
            col = jewels[k % len(jewels)]
            out.append(f'<path d="{d}" fill="{col}" stroke="{col}" stroke-width=".6"/>')
        else:
            out.append(f'<path d="{d}" fill="#fbf3e4" stroke="#b9a7a0" stroke-width="1.1"/>')
            if rng.random() < .35:
                out.append(f'<text x="{p[0]:.1f}" y="{p[1]+3:.1f}" font-size="8" font-family="serif" fill="#9c8c88" text-anchor="middle">{k % 9 + 1}</text>')
    return ''.join(out)


def laurel(side):
    """A gold laurel branch hugging the lower half of the medallion."""
    cx, cy, r = C, C + 14, 104
    a0, a1 = (268, 150) if side < 0 else (272, 390)
    pts = [(cx + r * math.cos(math.radians(a)), cy - r * math.sin(math.radians(a)) * 1.08)
           for a in np.linspace(a0, a1, 40)]
    stem = 'M' + ' L'.join(f'{x:.1f},{y:.1f}' for x, y in pts)
    leaf = 'M0,0 C6,-5 9,-16 0,-30 C-9,-16 -6,-5 0,0 Z'
    out = [f'<path d="{stem}" fill="none" stroke="url(#gold)" stroke-width="3.2" stroke-linecap="round"/>']
    for k in range(1, 9):
        i = int(k * (len(pts) - 1) / 9)
        (x0, y0), (x1, y1) = pts[i], pts[min(i + 1, len(pts) - 1)]
        tang = math.degrees(math.atan2(y1 - y0, x1 - x0))
        for s_ in (-1, 1):
            rot = tang + 90 + s_ * 50
            out.append(f'<path d="{leaf}" fill="url(#gold)" stroke="#6e4829" stroke-width=".9" '
                       f'transform="translate({x0:.1f} {y0:.1f}) rotate({rot:.1f}) scale(.85)"/>')
    x, y = pts[-1]
    out.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="4" fill="url(#goldv)"/>')
    return ''.join(out)


def crown(cx, top, w):
    h = w * .62
    l, r, b = cx - w / 2, cx + w / 2, top + h
    path = (f'M{l},{b} L{l - w*.05},{top + h*.22} L{l + w*.24},{top + h*.55} L{cx},{top} '
            f'L{r - w*.24},{top + h*.55} L{r + w*.05},{top + h*.22} L{r},{b} Z')
    return f'''<g filter="url(#shadow)"><path d="{path}" fill="url(#goldv)" stroke="#6e4829" stroke-width="1.2"/>
<rect x="{l}" y="{b}" width="{w}" height="{h*.2}" rx="3" fill="url(#gold)" stroke="#6e4829" stroke-width="1.2"/>
<circle cx="{cx}" cy="{top - 3}" r="{w*.07}" fill="url(#goldv)" stroke="#6e4829"/>
<circle cx="{l - w*.05}" cy="{top + h*.18}" r="{w*.055}" fill="url(#goldv)" stroke="#6e4829"/>
<circle cx="{r + w*.05}" cy="{top + h*.18}" r="{w*.055}" fill="url(#goldv)" stroke="#6e4829"/>
<circle cx="{cx}" cy="{b - h*.25}" r="{w*.075}" fill="url(#jewel)"/>
<circle cx="{cx - w*.27}" cy="{b - h*.18}" r="{w*.05}" fill="url(#sapph)"/>
<circle cx="{cx + w*.27}" cy="{b - h*.18}" r="{w*.05}" fill="url(#sapph)"/></g>'''


def foreground():
    cx, cy, rx, ry = C, C + 14, 74, 84
    beads = ''.join(
        f'<circle cx="{cx + (rx + 12) * math.cos(t):.1f}" cy="{cy + (ry + 12) * math.sin(t):.1f}" r="2.6" fill="url(#goldv)"/>'
        for t in np.linspace(0, 2 * math.pi, 40, endpoint=False))
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="{S}" height="{S}" viewBox="0 0 {S} {S}">
<defs>{GOLD}<clipPath id="oval"><ellipse cx="{cx}" cy="{cy}" rx="{rx}" ry="{ry}"/></clipPath></defs>
<g transform="translate(0 6) translate({C} {C}) scale(.84) translate({-C} {-C})">
<g filter="url(#shadow)">{laurel(-1)}{laurel(1)}</g>
<g filter="url(#shadow)"><ellipse cx="{cx}" cy="{cy}" rx="{rx + 18}" ry="{ry + 18}" fill="url(#gold)" stroke="#6e4829" stroke-width="1.5"/>
<ellipse cx="{cx}" cy="{cy}" rx="{rx + 6}" ry="{ry + 6}" fill="#2c1021"/></g>
{beads}
<g clip-path="url(#oval)"><rect x="{cx-rx}" y="{cy-ry}" width="{2*rx}" height="{2*ry}" fill="#fbf3e4"/>{mosaic(cx, cy, rx, ry)}</g>
<ellipse cx="{cx}" cy="{cy}" rx="{rx}" ry="{ry}" fill="none" stroke="url(#goldv)" stroke-width="3"/>
{crown(C, 74, 80)}
</g>
</svg>'''


def main():
    res, preview = Path(sys.argv[1]), sys.argv[2]
    bg, fg = background(), foreground()
    sizes = {'mdpi': 108, 'hdpi': 162, 'xhdpi': 216, 'xxhdpi': 324, 'xxxhdpi': 432}
    legacy = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
    for name, px in sizes.items():
        d = res / f'mipmap-{name}'
        d.mkdir(parents=True, exist_ok=True)
        cairosvg.svg2png(bytestring=bg.encode(), write_to=str(d / 'ic_launcher_background.png'), output_width=px, output_height=px)
        cairosvg.svg2png(bytestring=fg.encode(), write_to=str(d / 'ic_launcher_foreground.png'), output_width=px, output_height=px)
        # pre-Oreo style full icon (also used by some launchers): both layers, cropped to the safe area
        both = bg.replace('</svg>', fg.split('>', 1)[1].rsplit('</svg>', 1)[0] + '</svg>')
        full = both.replace(f'viewBox="0 0 {S} {S}"', f'viewBox="{S*0.17} {S*0.17} {S*0.66} {S*0.66}"', 1)
        cairosvg.svg2png(bytestring=full.encode(), write_to=str(d / 'ic_launcher.png'), output_width=legacy[name], output_height=legacy[name])
    both = bg.replace('</svg>', fg.split('>', 1)[1].rsplit('</svg>', 1)[0] + '</svg>')
    cairosvg.svg2png(bytestring=both.encode(), write_to=preview, output_width=432, output_height=432)


if __name__ == '__main__':
    main()
