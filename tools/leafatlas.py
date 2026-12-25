#!/usr/bin/env python3
"""
leafatlas.py — builds the leaf atlas mod/42/media/fallingleaves/leaves.png + leaves.json from source sheets
(docs/ATLAS_SPEC.md, DECISIONS D27). Dev tool, never shipped. Requires Pillow and numpy.

  python tools/leafatlas.py                       # defaults below
  python tools/leafatlas.py --preview out.png     # also writes a contact sheet on a grey background

Source: one folder per species under "src images/<Species>/", each with colour/opacity sheet pairs
  <Name>_stage<N>_color.jpg + <Name>_stage<N>_opacity.jpg   (N = colour stage: 0 green, 1 yellow, 2 brown/dry)
Every sheet holds many loose leaves, petiole down, on a blurred background. Each leaf is one connected blob of the
opacity mask; blobs that are not a leaf (twigs: thin, low fill; crumbs: tiny or ragged heaps) are dropped.

A second source: single leaves made with PixelLab, "art/leaves/<Species>/stage<N>_<k>.png" (64 px RGBA, petiole up;
DECISIONS D47). They add to the stages of the sheets. SPECIES below gives the order (= TreeSpecies.NAMES in the adapter),
the sheet folder, if any, and the leaf's size relative to the maple.

Output, per the spec: straight (not premultiplied) RGBA8, square power-of-two atlas of CELL × CELL cells, leaf centred,
petiole UP, >= PAD px from the cell edge, and under transparent pixels the colour of the nearest leaf pixel (no halo).
Manifest: {"cell", "cols", "rows", "size", "species": [{"name", "stages": [[cell, ...], ...]}]} — cell index = row·cols + col.
"""
import argparse, json, os, re, sys
from collections import deque
import numpy as np
from PIL import Image

CELL = 64
PAD = 3
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WORK = 1024          # sheets are analysed at this size (blobs), cut from the full size
MIN_AREA = 0.0008    # of the work image: smaller blobs are crumbs
MIN_FILL = 0.22      # blob area / bbox area: below is a twig or a stem without a blade
MAX_RAGGED = 100.0   # perimeter² / area: above is a heap of crumbs (whole leaves, even serrated maple: 20–70)
STAGE_NAMES = ["green", "yellow", "brown"]
# atlas order: (name, folder under "src images" or None, size of its art/leaves sprites relative to the cell)
SPECIES = [("Redmaple", "Maple", 1.0), ("Riverbirch", None, 0.8), ("CockspurHawthorn", None, 0.65), ("Dogwood", None, 0.85),
           ("CarolinaSilverbell", None, 0.9), ("Yellowwood", None, 0.95), ("EasternRedbud", None, 0.9),
           ("AmericanLinden", None, 1.0)]


def sprite_cell(path, scale):
    """One PixelLab leaf: near-white specks take their neighbours' colour, then it is scaled and centred in the cell."""
    im = np.asarray(Image.open(path).convert("RGBA")).astype(np.float32)
    rgb, a = im[..., :3].copy(), im[..., 3]
    lo, hi = rgb.min(2), rgb.max(2)
    speck = (a > 0) & (lo > 165) & (hi - lo < 60)
    good = (a > 0) & ~speck
    for y, x in zip(*np.nonzero(speck)):
        win = np.s_[max(0, y - 2):y + 3, max(0, x - 2):x + 3]
        g = good[win]
        rgb[y, x] = np.median(rgb[win][g], axis=0) if g.sum() >= 3 else (140, 112, 66)  # else a bare stem
    ys, xs = np.nonzero(a > 5)
    rgb, a = rgb[ys.min():ys.max() + 1, xs.min():xs.max() + 1], a[ys.min():ys.max() + 1, xs.min():xs.max() + 1] / 255.0
    k = (CELL - 2 * PAD) * scale / max(a.shape)
    w, h = max(1, round(a.shape[1] * k)), max(1, round(a.shape[0] * k))
    size = lambda c: np.asarray(Image.fromarray(c.astype(np.float32)).resize((w, h), Image.BILINEAR if k > 1 else Image.BOX))
    al = np.clip(size(a), 0, 1)
    pre = np.dstack([size(rgb[..., c] * a) for c in range(3)])
    out = np.zeros((CELL, CELL, 3), np.float32)
    oa = np.zeros((CELL, CELL), np.float32)
    oy, ox = (CELL - h) // 2, (CELL - w) // 2
    oa[oy:oy + h, ox:ox + w] = al
    out[oy:oy + h, ox:ox + w] = np.clip(pre / np.maximum(al, 1e-3)[..., None], 0, 255)
    a8 = (oa * 255 + 0.5).astype(np.uint8)
    return np.dstack([bleed(out, a8), a8])


def blobs(mask):
    """Connected components (4-neighbour) of a boolean array -> list of (area, y0, x0, y1, x1, label array index)."""
    h, w = mask.shape
    lab = np.zeros((h, w), np.int32)
    out = []
    n = 0
    ys, xs = np.nonzero(mask)
    for sy, sx in zip(ys, xs):
        if lab[sy, sx]:
            continue
        n += 1
        lab[sy, sx] = n
        q = deque([(sy, sx)])
        area = 0
        y0 = y1 = sy
        x0 = x1 = sx
        while q:
            y, x = q.popleft()
            area += 1
            y0 = min(y0, y); y1 = max(y1, y); x0 = min(x0, x); x1 = max(x1, x)
            for ny, nx in ((y - 1, x), (y + 1, x), (y, x - 1), (y, x + 1)):
                if 0 <= ny < h and 0 <= nx < w and mask[ny, nx] and not lab[ny, nx]:
                    lab[ny, nx] = n
                    q.append((ny, nx))
        out.append((area, y0, x0, y1 + 1, x1 + 1, n))
    return lab, out


def bleed(rgb, alpha):
    """Fills RGB under alpha == 0 with the colour of the nearest covered pixels (iterative 8-neighbour average)."""
    rgb = rgb.astype(np.float32)
    known = alpha > 0
    for _ in range(rgb.shape[0]):
        if known.all():
            break
        acc = np.zeros_like(rgb)
        cnt = np.zeros(known.shape, np.float32)
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                if dy == 0 and dx == 0:
                    continue
                k = np.roll(np.roll(known, dy, 0), dx, 1)
                c = np.roll(np.roll(rgb, dy, 0), dx, 1)
                acc += c * k[..., None]
                cnt += k
        grow = (~known) & (cnt > 0)
        rgb[grow] = acc[grow] / cnt[grow][:, None]
        known = known | grow
    return np.clip(rgb + 0.5, 0, 255).astype(np.uint8)


def cut_leaf(color, opacity, box, scale, lab_full):
    """One leaf from the full-size sheet: crop, mask to its own blob, rotate petiole up, fit into the cell."""
    y0, x0, y1, x1 = [int(round(v * scale)) for v in box]
    m = 4
    y0, x0 = max(0, y0 - m), max(0, x0 - m)
    y1, x1 = min(color.shape[0], y1 + m), min(color.shape[1], x1 + m)
    rgb = color[y0:y1, x0:x1].astype(np.float32)
    a = opacity[y0:y1, x0:x1].astype(np.float32) / 255.0
    a *= lab_full[y0:y1, x0:x1]                       # other leaves overlapping the box are cut out
    # petiole up (sources are petiole down)
    rgb = rgb[::-1, ::-1]
    a = a[::-1, ::-1]
    # tight bbox of the leaf, square it, resize premultiplied
    ys, xs = np.nonzero(a > 0.02)
    rgb = rgb[ys.min():ys.max() + 1, xs.min():xs.max() + 1]
    a = a[ys.min():ys.max() + 1, xs.min():xs.max() + 1]
    h, w = a.shape
    side = max(h, w)
    sq_rgb = np.zeros((side, side, 3), np.float32)
    sq_a = np.zeros((side, side), np.float32)
    oy, ox = (side - h) // 2, (side - w) // 2
    sq_rgb[oy:oy + h, ox:ox + w] = rgb * a[..., None]
    sq_a[oy:oy + h, ox:ox + w] = a
    inner = CELL - 2 * PAD
    pre = Image.fromarray(np.clip(sq_rgb, 0, 255).astype(np.uint8)).resize((inner, inner), Image.LANCZOS)
    al = Image.fromarray(np.clip(sq_a * 255, 0, 255).astype(np.uint8)).resize((inner, inner), Image.LANCZOS)
    pre = np.asarray(pre).astype(np.float32)
    al = np.asarray(al).astype(np.float32)
    out_a = np.zeros((CELL, CELL), np.float32)
    out_p = np.zeros((CELL, CELL, 3), np.float32)
    out_a[PAD:PAD + inner, PAD:PAD + inner] = al
    out_p[PAD:PAD + inner, PAD:PAD + inner] = pre
    a8 = np.clip(out_a + 0.5, 0, 255).astype(np.uint8)
    straight = np.where(out_a[..., None] > 0, out_p * 255.0 / np.maximum(out_a[..., None], 1), 0)
    straight = np.clip(straight, 0, 255)
    rgb8 = bleed(straight, a8)
    return np.dstack([rgb8, a8])


def leaves_of_sheet(color_path, opacity_path):
    color = np.asarray(Image.open(color_path).convert("RGB"))
    opacity = np.asarray(Image.open(opacity_path).convert("L"))
    full = opacity.shape[0]
    small = np.asarray(Image.fromarray(opacity).resize((WORK, WORK), Image.BILINEAR)) > 100
    lab, comps = blobs(small)
    scale = full / WORK
    keep = []
    dropped = []
    for area, y0, x0, y1, x1, n in comps:
        fill = area / float((y1 - y0) * (x1 - x0))
        m = lab[y0:y1, x0:x1] == n
        inner = m[1:-1, 1:-1] & m[:-2, 1:-1] & m[2:, 1:-1] & m[1:-1, :-2] & m[1:-1, 2:]
        ragged = (area - int(inner.sum())) ** 2 / float(area)
        if area < MIN_AREA * WORK * WORK or fill < MIN_FILL or ragged > MAX_RAGGED:
            if area >= MIN_AREA * WORK * WORK:
                dropped.append((int(area), round(fill, 2), round(ragged), (int(x0), int(y0))))
            continue
        keep.append((y0, x0, y1, x1, n))
    # reading order: columns of the sheet are loose, so sort by row band then x
    keep.sort(key=lambda b: (round((b[0] + b[2]) / 2 / (WORK / 6)), b[1]))
    lab_full = np.asarray(Image.fromarray(lab.astype(np.int32)).resize((full, full), Image.NEAREST))
    cells = []
    for y0, x0, y1, x1, n in keep:
        cells.append(cut_leaf(color, opacity, (y0, x0, y1, x1), scale, (lab_full == n).astype(np.float32)))
    return cells, dropped


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=os.path.join(ROOT, "src images"))
    ap.add_argument("--art", default=os.path.join(ROOT, "art", "leaves"))
    ap.add_argument("--out", default=os.path.join(ROOT, "mod", "42", "media", "fallingleaves"))
    ap.add_argument("--preview")
    args = ap.parse_args()

    all_cells = []
    manifest_species = []
    for name, folder, scale in SPECIES:
        st = [[], [], []]
        d = os.path.join(args.src, folder) if folder else None
        if d and not os.path.isdir(d):
            sys.exit(f"missing source sheets {d}")
        for f in sorted(os.listdir(d)) if d else []:
            m = re.match(r"(.+)_stage(\d+)_color\.(jpg|png)$", f, re.I)
            if not m:
                continue
            op = os.path.join(d, f"{m.group(1)}_stage{m.group(2)}_opacity.{m.group(3)}")
            if not os.path.exists(op):
                sys.exit(f"missing opacity sheet for {f}")
            cells, dropped = leaves_of_sheet(os.path.join(d, f), op)
            st[int(m.group(2))] += cells
            print(f"{name} {f}: {len(cells)} leaves, dropped {len(dropped)} large blobs {dropped} and the crumbs")
        d = os.path.join(args.art, name)
        for f in sorted(os.listdir(d)) if os.path.isdir(d) else []:
            m = re.match(r"stage(\d+)_\d+\.png$", f)
            if m:
                st[int(m.group(1))].append(sprite_cell(os.path.join(d, f), scale))
        idx = []
        for k, cells in enumerate(st):
            if not cells:
                sys.exit(f"{name}: no {STAGE_NAMES[k]} leaves")
            idx.append(list(range(len(all_cells), len(all_cells) + len(cells))))
            all_cells += cells
        manifest_species.append({"name": name, "stages": idx})
        print(f"{name}: " + ", ".join(f"{len(c)} {STAGE_NAMES[k]}" for k, c in enumerate(st)))

    n = len(all_cells)
    size = CELL
    while (size // CELL) ** 2 < n:
        size *= 2
    cols = size // CELL
    rows = (n + cols - 1) // cols
    atlas = np.zeros((size, size, 4), np.uint8)
    for i, c in enumerate(all_cells):
        r, q = divmod(i, cols)
        atlas[r * CELL:(r + 1) * CELL, q * CELL:(q + 1) * CELL] = c
    # empty cells: transparent, colour of the average leaf (no black halo if ever sampled)
    os.makedirs(args.out, exist_ok=True)
    Image.fromarray(atlas, "RGBA").save(os.path.join(args.out, "leaves.png"), optimize=True)
    manifest = {"cell": CELL, "cols": cols, "rows": rows, "size": size, "species": manifest_species}
    with open(os.path.join(args.out, "leaves.json"), "w", newline="\n") as f:
        json.dump(manifest, f, separators=(",", ":"))
        f.write("\n")
    print(f"atlas {size}x{size}, {n} cells of {CELL}px, {cols} cols -> {args.out}")

    if args.preview:
        bg = Image.new("RGBA", (size * 2, size * 2), (110, 110, 110, 255))
        bg.alpha_composite(Image.fromarray(atlas, "RGBA").resize((size * 2, size * 2), Image.NEAREST))
        bg.save(args.preview)


if __name__ == "__main__":
    main()
