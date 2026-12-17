#!/usr/bin/env python3
"""Mystère Color — conversion « fidèle » (v2).

Différences avec convert.py :
  * palette très fine : aucune fusion de teintes proches ; on ajoute des teintes
    tant qu'un dégradé montre une marche (limite technique : 250 couleurs) ;
  * cases de taille régulière (superpixels SLIC) dont les bords suivent les
    vraies courbes de l'image, puis lissés ;
  * micro-cases pour les petits détails (étoiles, points de lumière, spirales,
    traits fins) qui ont chacun leur numéro ;
  * mystère : toutes les cases ont à peu près la même taille et des bords
    partout, et les micro-cases de détails sont noyées dans des micro-cases
    leurres réparties sur toute la page.
"""
from __future__ import annotations

import argparse
import json
import struct
import zlib
from pathlib import Path

import cv2
import numpy as np
from PIL import Image
from scipy import ndimage
from skimage.color import deltaE_ciede2000, lab2rgb
from skimage.measure import label as cc_label
from skimage.segmentation import slic
from sklearn.cluster import MiniBatchKMeans

from convert import lab_of, label_positions, load, nearest, order_palette

MAX_COLORS = 250
MAX_REGIONS = 64000


def fine_palette(lab, step_target=1.6, k_start=120):
    """Palette dense : erreur moyenne < step_target ΔE et 99e centile faible."""
    flat = lab.reshape(-1, 3)
    rng = np.random.default_rng(3)
    sample = flat[rng.choice(len(flat), min(260000, len(flat)), replace=False)]
    k = k_start
    while True:
        km = MiniBatchKMeans(n_clusters=k, n_init=3, random_state=1, batch_size=8192,
                             max_iter=200).fit(sample)
        c = km.cluster_centers_.astype(np.float32)
        err = np.sqrt(((sample - c[nearest(sample, c)]) ** 2).sum(1))
        if (err.mean() < step_target and np.percentile(err, 99) < 7) or k >= 200:
            break
        k = min(200, int(k * 1.35))
    # Couleurs rares mais vives (détails) : on leur réserve des teintes propres.
    for _ in range(8):
        idx = nearest(sample, c)
        err = np.sqrt(((sample - c[idx]) ** 2).sum(1))
        bad = sample[err > 6]
        if len(bad) < 40 or len(c) >= MAX_COLORS:
            break
        n = min(6, MAX_COLORS - len(c), len(bad))
        extra = MiniBatchKMeans(n_clusters=n, n_init=2, random_state=2).fit(bad).cluster_centers_
        c = np.vstack([c, extra.astype(np.float32)])
    return c


def mode3(labels):
    """Lissage des bords : chaque pixel prend l'étiquette majoritaire 3×3 si elle domine."""
    h, w = labels.shape
    pad = np.pad(labels, 1, mode='edge')
    stack = np.stack([pad[dy:dy + h, dx:dx + w] for dy in range(3) for dx in range(3)])
    best = labels.copy()
    bestc = np.zeros(labels.shape, np.int8)
    for k in range(9):
        cnt = (stack == stack[k]).sum(0)
        better = cnt > bestc
        best[better] = stack[k][better]
        bestc[better] = cnt[better]
    return np.where(bestc >= 5, best, labels)


def absorb_tiny(regions, min_area):
    for _ in range(4):
        sizes = np.bincount(regions.ravel())
        small = sizes[regions] < min_area
        if not small.any():
            break
        _, (iy, ix) = ndimage.distance_transform_edt(small, return_indices=True)
        regions = regions[iy, ix]
    return regions


def convert(src, out, art_id, cells=30000, compact=10.0, camo=28.0, detail_de=14.0, seed=7):
    out.mkdir(parents=True, exist_ok=True)
    orig, big = load(src, 2048)
    lab = lab_of(big)
    h, w = lab.shape[:2]

    pal = fine_palette(lab)
    pal = pal[order_palette(pal)]
    px = nearest(lab.reshape(-1, 3), pal).reshape(h, w)          # couleur de chaque pixel
    px = mode3(px)

    # 1. cases régulières qui épousent les bords de l'image
    # bruit lisse : les cases des zones unies deviennent irrégulières comme les autres,
    # et des « faux bords » partout noient les vrais contours (mystère)
    rng0 = np.random.default_rng(seed + 1)
    gh, gw = max(2, h // 7), max(2, w // 7)
    noise = cv2.resize(rng0.normal(0, 1, (gh, gw, 3)).astype(np.float32), (w, h),
                       interpolation=cv2.INTER_CUBIC)
    noisy = np.clip(big.astype(np.float32) + noise * camo, 0, 255).astype(np.uint8)
    seg = slic(noisy, n_segments=cells, compactness=compact, start_label=0,
               enforce_connectivity=True, max_num_iter=10, sigma=0.6)
    seg = mode3(seg.astype(np.int32))
    nseg = int(seg.max()) + 1

    # couleur de case = teinte la plus fréquente parmi ses pixels
    k = len(pal)
    votes = np.bincount((seg.astype(np.int64) * k + px).ravel(), minlength=nseg * k).reshape(nseg, k)
    seg_col = votes.argmax(1)
    col = seg_col[seg]

    # 2. micro-cases pour les détails : pixels très différents de leur case
    de = np.sqrt(((pal[px] - pal[col]) ** 2).sum(-1))
    det = de > detail_de
    det_comp = cc_label(np.where(det, px + 1, 0), connectivity=2, background=0)
    sizes = np.bincount(det_comp.ravel())
    keep = sizes >= 5
    keep[0] = False
    det = keep[det_comp]
    col = np.where(det, px, col)

    # 3. leurres : autant de micro-cases ailleurs, pour que les détails ne se voient pas
    n_det = int(keep.sum())
    rng = np.random.default_rng(seed)
    decoy = np.zeros((h, w), bool)
    if n_det:
        dsz = sizes[keep]
        ys, xs = rng.integers(4, h - 4, n_det), rng.integers(4, w - 4, n_det)
        for y, x, s in zip(ys, xs, dsz):
            r = max(1, int(round(np.sqrt(min(s, 160) / np.pi))))
            cv2.ellipse(decoy.view(np.uint8), (int(x), int(y)),
                        (r + int(rng.integers(0, 3)), max(1, r - int(rng.integers(0, 2)))),
                        float(rng.integers(0, 180)), 0, 360, 1, -1)
        decoy &= ~det

    # régions : (case, couleur, détail/leurre) connexes
    key = (seg.astype(np.int64) * (k + 1) + col) * 3 + det.astype(np.int64) + 2 * decoy
    regions = cc_label(np.unique(key, return_inverse=True)[1].reshape(h, w) + 1,
                       connectivity=1, background=0)
    regions = absorb_tiny(regions, 4)
    regions = cc_label(regions, connectivity=1, background=0)
    n = int(regions.max())
    if n > MAX_REGIONS:
        raise SystemExit(f'trop de régions: {n}')
    # couleur de chaque région = couleur majoritaire
    votes = ndimage.labeled_comprehension(col, regions, np.arange(1, n + 1),
                                          lambda v: np.bincount(v).argmax(), np.int32, 0)
    region_color = np.asarray(votes, np.int32)
    col = region_color[regions - 1]

    used = np.unique(region_color)
    remap = np.full(k, -1)
    remap[used] = np.arange(len(used))
    pal = pal[used]
    region_color = remap[region_color]
    col = remap[col]

    pos, rad, boundary = label_positions(regions, n)
    rgb_pal = (np.clip(lab2rgb(pal[None]), 0, 1)[0] * 255).round().astype(np.uint8)

    result = rgb_pal[col]
    ref = cv2.resize(orig, (w, h), interpolation=cv2.INTER_CUBIC)
    sub = (slice(None, None, 3), slice(None, None, 3))
    dee = deltaE_ciede2000(lab_of(ref[sub]), lab_of(result[sub]))
    stats = {'id': art_id, 'width': w, 'height': h, 'colors': int(len(pal)), 'regions': n,
             'details': n_det, 'meanDeltaE2000': round(float(dee.mean()), 2),
             'p90DeltaE2000': round(float(np.percentile(dee, 90)), 2)}

    body = bytearray()
    body += b'MCL1' + struct.pack('>iii', w, h, len(pal))
    for r, g, b in rgb_pal:
        body += struct.pack('>i', (0xFF << 24 | int(r) << 16 | int(g) << 8 | int(b)) - (1 << 32))
    body += struct.pack('>i', n)
    for i in range(n):
        y, x = pos[i]
        body += struct.pack('>Bhhh', int(region_color[i]), int(x), int(y), int(min(rad[i] * 10, 32000)))
    body += regions.astype('>u2').tobytes()
    (out / 'art.bin').write_bytes(zlib.compress(bytes(body), 9))
    Image.open(src).convert('RGB').save(out / 'source.jpg', quality=92)

    page = np.full((h, w, 3), 255, np.uint8)
    page[boundary] = (150, 140, 150)
    tw = 360
    Image.fromarray(cv2.resize(page, (tw, round(h * tw / w)), interpolation=cv2.INTER_AREA)).save(
        out / 'thumb.png', optimize=True)
    Image.fromarray(result).save(out / 'result.png')
    Image.fromarray(page).save(out / 'page.png')
    (out / 'stats.json').write_text(json.dumps(stats))
    return stats


if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('src', type=Path)
    p.add_argument('out', type=Path)
    p.add_argument('id')
    p.add_argument('--cells', type=int, default=30000)
    p.add_argument('--compact', type=float, default=10.0)
    p.add_argument('--camo', type=float, default=28.0)
    a = p.parse_args()
    cells, de = a.cells, 14.0
    for _ in range(6):
        try:
            print(json.dumps(convert(a.src, a.out, a.id, cells, a.compact, a.camo, de)))
            break
        except SystemExit as e:  # image très détaillée : un peu moins de cases
            print(e, flush=True)
            cells, de = int(cells * 0.82), de + 3
