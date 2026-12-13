"""Mystère Color — turn a finished illustration into a numbered colouring page.

Output for each image (folder out/<id>/):
  art.bin     deflated binary: palette, regions (colour, label position), region map
  source.jpg  the original, only shown once the drawing is finished
  thumb.png   small blank outline used by the library (gives nothing away)
  check.png   source | coloured result | blank page, for visual review

Usage: python3 convert.py SOURCE.jpg OUT_DIR ID [--max-side 2048] [--min-area 40]
"""
from __future__ import annotations

import argparse
import json
import struct
import zlib
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps
from scipy import ndimage
from skimage.color import deltaE_ciede2000, lab2rgb, rgb2lab
from skimage.measure import label as cc_label
from sklearn.cluster import KMeans

MAX_REGIONS = 14000


def load(path, max_side):
    with Image.open(path) as f:
        img = ImageOps.exif_transpose(f).convert('RGB')
    rgb = np.asarray(img)
    # Remove paper grain / JPEG noise before measuring colours.
    den = cv2.fastNlMeansDenoisingColored(cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR), None, 3, 3, 7, 21)
    den = cv2.cvtColor(den, cv2.COLOR_BGR2RGB)
    scale = max_side / max(rgb.shape[:2])
    w, h = round(rgb.shape[1] * scale), round(rgb.shape[0] * scale)
    big = cv2.resize(den, (w, h), interpolation=cv2.INTER_CUBIC)
    big = cv2.bilateralFilter(big, 5, 12, 3)
    return rgb, big


def lab_of(rgb):
    return rgb2lab(rgb.astype(np.float32) / 255.0).astype(np.float32)


def nearest(lab_pixels, centers, chunk=400000):
    out = np.empty(len(lab_pixels), np.int32)
    for s in range(0, len(lab_pixels), chunk):
        d = ((lab_pixels[s:s + chunk, None, :] - centers[None, :, :]) ** 2).sum(-1)
        out[s:s + chunk] = d.argmin(1)
    return out


def build_palette(lab, k_min, k_max, target):
    flat = lab.reshape(-1, 3)
    rng = np.random.default_rng(7)
    sample = flat[rng.choice(len(flat), min(len(flat), 160000), replace=False)]
    chosen = None
    for k in range(k_min, k_max + 1, 4):
        km = KMeans(n_clusters=k, n_init=3, random_state=1).fit(sample)
        centers = km.cluster_centers_.astype(np.float32)
        idx = nearest(sample, centers)
        err = np.sqrt(((sample - centers[idx]) ** 2).sum(1))
        chosen = centers
        if err.mean() < target:
            break
    # Small but vivid details (eyes, stars...) are easily swallowed by k-means:
    # give badly represented pixels their own colours.
    for _ in range(6):
        idx = nearest(sample, chosen)
        err = np.sqrt(((sample - chosen[idx]) ** 2).sum(1))
        bad = sample[err > 14]
        if len(bad) < len(sample) * 0.0015 or len(chosen) >= k_max + 8:
            break
        extra = KMeans(n_clusters=min(3, len(bad)), n_init=2, random_state=2).fit(bad).cluster_centers_
        chosen = np.vstack([chosen, extra.astype(np.float32)])
    return merge_close(chosen, sample)


def merge_close(centers, sample, limit=5.5):
    """Colours closer than ~5.5 ΔE2000 can't be told apart on a tablet: merge them."""
    centers = list(centers)
    while True:
        c = np.array(centers)
        n = len(c)
        best = None
        for i in range(n):
            d = deltaE_ciede2000(np.repeat(c[i:i + 1], n, 0), c)
            d[i] = 1e9
            j = int(d.argmin())
            if d[j] < limit and (best is None or d[j] < best[0]):
                best = (d[j], i, j)
        if best is None:
            return c
        _, i, j = best
        idx = nearest(sample, c)
        wi, wj = (idx == i).sum() + 1, (idx == j).sum() + 1
        centers[i] = (c[i] * wi + c[j] * wj) / (wi + wj)
        del centers[j]


def majority_smooth(labels, k, radius, passes):
    for _ in range(passes):
        best = np.zeros(labels.shape, np.float32)
        out = labels.copy()
        size = 2 * radius + 1
        for c in range(k):
            m = (labels == c).astype(np.float32)
            if not m.any():
                continue
            s = cv2.GaussianBlur(m, (0, 0), radius)
            better = s > best
            out[better] = c
            best[better] = s[better]
        labels = out
    return labels


def absorb_faint(labels, centers, max_area, max_de, rounds=3):
    """Texture noise: small islands whose colour is close to their surroundings."""
    for _ in range(rounds):
        comp = cc_label(labels + 1, connectivity=1, background=0)
        sizes = np.bincount(comp.ravel())
        small = sizes[comp] < max_area
        if not small.any():
            break
        _, (iy, ix) = ndimage.distance_transform_edt(small, return_indices=True)
        repl = labels[iy, ix]
        de = np.sqrt(((centers[labels] - centers[repl]) ** 2).sum(-1))
        # decide per component (use the median of its pixels' replacement distance)
        faint_px = small & (de < max_de)
        frac = np.bincount(comp.ravel(), faint_px.ravel(), minlength=len(sizes)) / np.maximum(sizes, 1)
        take = small & (frac[comp] > 0.5)
        if not take.any():
            break
        labels = np.where(take, repl, labels)
    return labels


def absorb_small(labels, min_area, rounds=4):
    for _ in range(rounds):
        comp = cc_label(labels + 1, connectivity=1, background=0)
        sizes = np.bincount(comp.ravel())
        small = sizes[comp] < min_area
        if not small.any():
            return labels, comp
        _, (iy, ix) = ndimage.distance_transform_edt(small, return_indices=True)
        labels = labels[iy, ix]
    comp = cc_label(labels + 1, connectivity=1, background=0)
    return labels, comp


def voronoi_cells(h, w, cell, density=None, seed=11):
    """Mosaic of relaxed (blue-noise) Voronoi cells of ~cell px.

    density (optional, h×w): relative number of cells wanted per pixel. Used to put
    smaller cells where the drawing is plain and bigger ones where it is detailed,
    so the blank page has the same amount of lines everywhere and hides the picture."""
    from scipy.spatial import cKDTree
    rng = np.random.default_rng(seed)
    step = 4
    gy, gx = np.mgrid[0:h:step, 0:w:step]
    grid = np.stack([gy.ravel(), gx.ravel()], 1).astype(np.float32)
    if density is None:
        weight = np.ones(len(grid))
    else:
        weight = density[gy.ravel(), gx.ravel()].astype(np.float64)
    n = max(4, int(weight.mean() * h * w / (cell * cell)))
    pick = rng.choice(len(grid), n, replace=False, p=weight / weight.sum())
    pts = grid[pick] + rng.random((n, 2)) * step
    for _ in range(5):  # weighted Lloyd relaxation keeps the density, evens the shapes
        _, idx = cKDTree(pts).query(grid)
        wsum = np.bincount(idx, weight, minlength=n)[:, None]
        sums = np.zeros((n, 2))
        np.add.at(sums, idx, grid * weight[:, None])
        pts = np.where(wsum > 0, sums / np.maximum(wsum, 1e-9), pts)
    yy, xx = np.mgrid[0:h, 0:w]
    _, idx = cKDTree(pts).query(np.stack([yy.ravel(), xx.ravel()], 1), workers=-1)
    return idx.reshape(h, w).astype(np.int32)


def camouflage_density(color_comp, cell):
    """Cells wanted per pixel so that colour edges + mosaic lines are about even."""
    edge = np.zeros(color_comp.shape, np.float32)
    edge[:, 1:] += color_comp[:, 1:] != color_comp[:, :-1]
    edge[1:] += color_comp[1:] != color_comp[:-1]
    e = cv2.GaussianBlur(np.minimum(edge, 1), (0, 0), cell * 0.9)
    target = 2.2 / cell                      # line density of a plain mosaic
    need = np.clip(target - e, target * 0.18, None) / target
    return need ** 2                         # cells per area grow with the square


def snapped_mosaic(lab_map, cell, fine):
    """Every line on the page is made of the same small Voronoi facets.

    1. the page is cut into fine facets (~fine px); each takes its majority colour,
       so colour contours become facet chains, like the rest of the mosaic;
    2. facets are grouped into mosaic cells (~cell px) that never mix colours.
    Returns (colour per pixel, region id per pixel 1..n)."""
    from scipy.spatial import cKDTree
    h, w = lab_map.shape
    rng = np.random.default_rng(5)
    nf = int(h * w / (fine * fine))
    seeds = rng.random((nf, 2)) * (h, w)
    step = 3
    gy, gx = np.mgrid[0:h:step, 0:w:step]
    grid = np.stack([gy.ravel(), gx.ravel()], 1).astype(np.float32)
    for _ in range(3):
        _, idx = cKDTree(seeds).query(grid, workers=-1)
        cnt = np.bincount(idx, minlength=nf)[:, None]
        sums = np.zeros((nf, 2))
        np.add.at(sums, idx, grid)
        seeds = np.where(cnt > 0, sums / np.maximum(cnt, 1), seeds)
    yy, xx = np.mgrid[0:h, 0:w]
    _, facet = cKDTree(seeds).query(np.stack([yy.ravel(), xx.ravel()], 1), workers=-1)
    facet = facet.reshape(h, w)
    k = int(lab_map.max()) + 1
    votes = np.bincount((facet * k + lab_map).ravel(), minlength=nf * k).reshape(nf, k)
    facet_color = votes.argmax(1)
    colour = facet_color[facet]
    # mosaic cells: group facets around coarse seeds (even, blue-noise)
    nc = max(4, int(h * w / (cell * cell)))
    coarse = seeds[rng.choice(nf, nc, replace=False)]
    for _ in range(4):
        _, idx = cKDTree(coarse).query(seeds, workers=-1)
        cnt = np.bincount(idx, minlength=nc)[:, None]
        sums = np.zeros((nc, 2))
        np.add.at(sums, idx, seeds)
        coarse = np.where(cnt > 0, sums / np.maximum(cnt, 1), coarse)
    _, facet_cell = cKDTree(coarse).query(seeds, workers=-1)
    key = (facet_color.astype(np.int64) * (nc + 1) + facet_cell)[facet]
    regions = cc_label(np.unique(key, return_inverse=True)[1].reshape(h, w) + 1, connectivity=1, background=0)
    return colour, regions


def pure_mosaic(lab_map, max_tiles, min_tile, centers=None, raw=None):
    """Disney-style mystery page: the WHOLE page is an even mosaic of small facets,
    every facet has exactly one colour and every facet border is drawn. No contour
    of the drawing exists on the blank page; the picture only appears with colour.
    Returns (colour per pixel, tile id per pixel 1..n)."""
    from scipy.spatial import cKDTree
    h, w = lab_map.shape
    size = max(min_tile, (h * w / max_tiles) ** 0.5)
    n = int(h * w / (size * size))
    rng = np.random.default_rng(5)
    seeds = rng.random((n, 2)) * (h, w)
    step = 3
    gy, gx = np.mgrid[0:h:step, 0:w:step]
    grid = np.stack([gy.ravel(), gx.ravel()], 1).astype(np.float32)
    for _ in range(6):
        _, idx = cKDTree(seeds).query(grid, workers=-1)
        cnt = np.bincount(idx, minlength=n)[:, None]
        sums = np.zeros((n, 2))
        np.add.at(sums, idx, grid)
        seeds = np.where(cnt > 0, sums / np.maximum(cnt, 1), seeds)
    yy, xx = np.mgrid[0:h, 0:w]
    _, tile = cKDTree(seeds).query(np.stack([yy.ravel(), xx.ravel()], 1), workers=-1)
    tile = tile.reshape(h, w)
    src = lab_map if raw is None else raw
    k = max(int(lab_map.max()), int(src.max())) + 1
    weight = None
    if centers is not None:
        # thin contrasting strokes (eye lines, mouths, outlines) are a minority in their
        # facet: give them more weight so they survive the vote instead of vanishing
        L = centers[src, 0].astype(np.float32)
        local = cv2.blur(L, (17, 17))
        sal = np.clip((np.abs(L - local) - 8.0) / 18.0, 0, 1)
        weight = (1.0 + 3.0 * sal).ravel()
    votes = np.bincount((tile * k + src).ravel(), weights=weight, minlength=n * k).reshape(n, k)
    tile_color = votes.argmax(1)
    regions = cc_label(np.unique(tile, return_inverse=True)[1].reshape(h, w) + 1, connectivity=1, background=0)
    return tile_color[tile], regions, size


def mosaic(color_comp, cell, min_area):
    """Split colour areas by an even mosaic so the blank page hides the drawing.

    Slivers smaller than min_area are given to a neighbouring cell of the SAME
    colour area, so the colour result stays exactly the same."""
    h, w = color_comp.shape
    cells = voronoi_cells(h, w, cell, camouflage_density(color_comp, cell))
    for _ in range(3):
        key = color_comp.astype(np.int64) * 1_000_003 + cells
        _, inv = np.unique(key, return_inverse=True)
        inv = inv.reshape(h, w)
        sizes = np.bincount(inv.ravel())
        small = sizes[inv] < min_area
        if not small.any():
            break
        for _ in range(40):
            changed = False
            for dy, dx in ((0, 1), (0, -1), (1, 0), (-1, 0)):
                src_c = np.roll(cells, (dy, dx), (0, 1))
                src_cc = np.roll(color_comp, (dy, dx), (0, 1))
                src_small = np.roll(small, (dy, dx), (0, 1))
                ok = small & ~src_small & (src_cc == color_comp)
                if ok.any():
                    cells[ok] = src_c[ok]
                    small[ok] = False
                    changed = True
            if not changed or not small.any():
                break
    key = color_comp.astype(np.int64) * 1_000_003 + cells
    return cc_label(np.unique(key, return_inverse=True)[1].reshape(h, w) + 1, connectivity=1, background=0)


def label_positions(comp, n):
    boundary = np.zeros(comp.shape, bool)
    boundary[:, :-1] |= comp[:, :-1] != comp[:, 1:]
    boundary[:, 1:] |= comp[:, :-1] != comp[:, 1:]
    boundary[:-1] |= comp[:-1] != comp[1:]
    boundary[1:] |= comp[:-1] != comp[1:]
    dist = cv2.distanceTransform((~boundary).astype(np.uint8), cv2.DIST_L2, 5)
    dist[boundary] = 0.5
    ids = np.arange(1, n + 1)
    pos = ndimage.maximum_position(dist, comp, ids)
    rad = ndimage.maximum(dist, comp, ids)
    return pos, np.asarray(rad), boundary


def order_palette(centers_lab):
    """Group colours by hue family then lightness, so neighbours in the palette look related."""
    L, a, b = centers_lab[:, 0], centers_lab[:, 1], centers_lab[:, 2]
    chroma = np.hypot(a, b)
    hue = (np.degrees(np.arctan2(b, a)) + 360) % 360
    family = np.where(chroma < 12, -1, (hue // 30))
    return np.lexsort((-L, family))


def convert(src, out, art_id, max_side=2048, min_area=40, k_min=16, k_max=40, target=4.2, cell=42, faint_area=220, fine=0, tiles=0):
    out.mkdir(parents=True, exist_ok=True)
    orig, big = load(src, max_side)
    lab = lab_of(big)
    centers = build_palette(lab, k_min, k_max, target)
    centers = centers[order_palette(centers)]
    h, w = lab.shape[:2]
    labels = nearest(lab.reshape(-1, 3), centers).reshape(h, w)
    labels_raw = majority_smooth(labels, len(centers), 0.8, 1) if tiles > 0 else None
    labels = majority_smooth(labels, len(centers), 1.6, 2)
    labels = absorb_faint(labels, centers, faint_area, 13.0)
    area = min_area
    while True:
        lab_map, comp = absorb_small(labels, area)
        n = int(comp.max())
        if n <= MAX_REGIONS:
            break
        area = int(area * 1.35)
    if tiles > 0:
        lab_map, comp, tile_size = pure_mosaic(lab_map, tiles, 8, centers, labels_raw)
    elif fine > 0:
        lab_map, comp = snapped_mosaic(lab_map, cell, fine)
    elif cell > 0:
        comp = mosaic(comp, cell, area)
    n = int(comp.max())
    used = np.unique(lab_map)
    remap = np.full(len(centers), -1)
    remap[used] = np.arange(len(used))
    centers = centers[used]
    lab_map = remap[lab_map]

    pos, rad, boundary = label_positions(comp, n)
    region_color = np.zeros(n, np.int32)
    flat_c, flat_l = comp.ravel(), lab_map.ravel()
    region_color[flat_c - 1] = flat_l  # every pixel of a component shares its colour

    rgb_pal = (np.clip(lab2rgb(centers[None]), 0, 1)[0] * 255).round().astype(np.uint8)

    # --- quality numbers -------------------------------------------------
    result = rgb_pal[lab_map]
    ref = cv2.resize(orig, (w, h), interpolation=cv2.INTER_CUBIC)
    sub = (slice(None, None, 3), slice(None, None, 3))
    de = deltaE_ciede2000(lab_of(ref[sub]), lab_of(result[sub]))
    stats = {
        'id': art_id, 'width': w, 'height': h, 'colors': int(len(centers)), 'regions': n,
        'minArea': area, 'meanDeltaE2000': round(float(de.mean()), 2),
        'p90DeltaE2000': round(float(np.percentile(de, 90)), 2),
    }

    # --- binary pack -----------------------------------------------------
    body = bytearray()
    body += b'MCL1' + struct.pack('>iii', w, h, len(centers))
    for r, g, b in rgb_pal:
        body += struct.pack('>i', (0xFF << 24 | int(r) << 16 | int(g) << 8 | int(b)) - (1 << 32))
    body += struct.pack('>i', n)
    for i in range(n):
        y, x = pos[i]
        body += struct.pack('>Bhhh', int(region_color[i]), int(x), int(y), int(min(rad[i] * 10, 32000)))
    body += comp.astype('>u2').tobytes()
    (out / 'art.bin').write_bytes(zlib.compress(bytes(body), 9))

    Image.open(src).convert('RGB').save(out / 'source.jpg', quality=92)

    # --- previews --------------------------------------------------------
    page = np.full((h, w, 3), 255, np.uint8)
    page[boundary] = (150, 140, 150)
    tw = 360
    th = round(h * tw / w)
    thumb = cv2.resize(page, (tw, th), interpolation=cv2.INTER_AREA)
    Image.fromarray(thumb).save(out / 'thumb.png', optimize=True)

    pw = 520
    ph = round(h * pw / w)
    panels = [cv2.resize(x, (pw, ph), interpolation=cv2.INTER_AREA) for x in (ref, result, page)]
    Image.fromarray(np.hstack(panels)).save(out / 'check.png')
    (out / 'stats.json').write_text(json.dumps(stats))
    return stats


if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('src', type=Path)
    p.add_argument('out', type=Path)
    p.add_argument('id')
    p.add_argument('--max-side', type=int, default=2048)
    p.add_argument('--min-area', type=int, default=40)
    p.add_argument('--k-max', type=int, default=40)
    p.add_argument('--target', type=float, default=4.2)
    p.add_argument('--cell', type=int, default=42)
    p.add_argument('--fine', type=float, default=0)
    p.add_argument('--tiles', type=int, default=0)
    a = p.parse_args()
    print(json.dumps(convert(a.src, a.out, a.id, a.max_side, a.min_area, k_max=a.k_max, target=a.target, cell=a.cell, fine=a.fine, tiles=a.tiles)))
