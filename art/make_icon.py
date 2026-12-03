"""Mod icon: a square crop of an in-game screenshot with blocky title text drawn cell by cell (no font files).

usage: python make_icon.py <screenshot.png> <out.png> [crop_left crop_top crop_size]
"""
import random
import sys

from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

GLYPHS = {
    "M": ["##...##", "###.###", "#######", "##.#.##", "##...##", "##...##", "##...##"],
    "C": [".#####", "######", "##....", "##....", "##....", "######", ".#####"],
    "A": [".####.", "######", "##..##", "######", "######", "##..##", "##..##"],
    "I": ["######", "######", "..##..", "..##..", "..##..", "######", "######"],
    "E": ["######", "######", "##....", "#####.", "##....", "######", "######"],
    "X": ["##..##", "##..##", ".####.", "..##..", ".####.", "##..##", "##..##"],
    "P": ["#####.", "######", "##..##", "######", "#####.", "##....", "##...."],
    "N": ["##..##", "###.##", "######", "######", "##.###", "##..##", "##..##"],
    "S": [".#####", "######", "##....", ".####.", "....##", "######", "#####."],
    "O": [".####.", "######", "##..##", "##..##", "##..##", "######", ".####."],
    " ": ["...", "...", "...", "...", "...", "...", "..."],
}
ROWS = 7


def mask(text):
    """The text as a grid of cells (list of rows of booleans), one empty column between letters."""
    rows = [[] for _ in range(ROWS)]
    for i, ch in enumerate(text):
        g = GLYPHS[ch]
        for r in range(ROWS):
            if i:
                rows[r].append(False)
            rows[r].extend(c == "#" for c in g[r])
    return rows


def lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def grad(stops, t):
    for (t0, c0), (t1, c1) in zip(stops, stops[1:]):
        if t <= t1:
            return lerp(c0, c1, (t - t0) / (t1 - t0) if t1 > t0 else 0)
    return stops[-1][1]


def draw_text(img, text, cx, top, cell, stops, outline, icing=None, seed=1):
    m = mask(text)
    w = len(m[0])
    x0 = cx - w * cell // 2
    filled = {(x, y) for y in range(ROWS) for x in range(w) if m[y][x]}
    d = ImageDraw.Draw(img)
    o = max(2, cell * 2 // 5)  # outline thickness in pixels
    sh = max(2, cell // 2)  # drop shadow
    depth = max(3, round(cell * 0.75))  # 3D: how far the letters' sides reach down below the face
    face = Image.new("L", img.size, 0)
    fd = ImageDraw.Draw(face)
    for (x, y) in filled:
        px, py = x0 + x * cell, top + y * cell
        fd.rectangle([px, py, px + cell - 1, py + cell - 1], fill=255)
    solid = face.copy()  # face plus its sides
    for k in range(1, depth + 1):
        solid.paste(255, (0, k), face.transform(face.size, Image.AFFINE, (1, 0, 0, 0, 1, -k)))
    ring = solid.filter(ImageFilter.MaxFilter(2 * o + 1))
    shadow = ring.transform(ring.size, Image.AFFINE, (1, 0, -sh, 0, 1, -sh)).point(lambda v: 110 if v else 0)
    img.paste((0, 0, 0, 255), (0, 0), shadow)
    img.paste(outline, (0, 0), ring)
    # the sides: the face's colour at the bottom, darker and darker further down
    side = grad(stops, 1)
    for k in range(depth, 0, -1):
        c = lerp(lerp(side, (0, 0, 0), 0.45), (0, 0, 0), 0.3 * k / depth)
        img.paste(c + (255,), (0, 0), face.transform(face.size, Image.AFFINE, (1, 0, 0, 0, 1, -k)))
    rnd = random.Random(seed)
    drip = {x: rnd.random() < 0.35 for x in range(w)}
    speck = {(x, y): rnd.random() < 0.22 for x in range(w) for y in range(3)}
    for (x, y) in filled:
        px, py = x0 + x * cell, top + y * cell
        for yy in range(cell):
            t = (y * cell + yy) / (ROWS * cell - 1)
            c = grad(stops, t)
            if icing and (y < 2 or (y == 2 and drip[x] and (x, 1) in filled)):
                c = icing[1] if speck.get((x, y)) else icing[0]
            d.line([px, py + yy, px + cell - 1, py + yy], fill=c + (255,))
        # bevel: lighter top edge where nothing is above, darker bottom edge where nothing is below
        b = max(1, cell // 6)
        if (x, y - 1) not in filled:
            top_c = (lerp(icing[0], (255, 255, 255), 0.5) if icing and y < 2 else lerp(grad(stops, y / ROWS), (255, 255, 255), 0.45))
            d.rectangle([px, py, px + cell - 1, py + b - 1], fill=top_c + (255,))
    return w * cell


def main():
    src, out = sys.argv[1], sys.argv[2]
    shot = Image.open(src).convert("RGB")
    if len(sys.argv) >= 6:
        l, t, s = map(int, sys.argv[3:6])
    else:
        s = min(shot.size)
        l, t = (shot.width - s) // 2, (shot.height - s) // 2
    size = 512
    bg = shot.crop((l, t, l + s, t + s)).resize((size, size), Image.LANCZOS)
    bg = bg.filter(ImageFilter.GaussianBlur(1.6))
    bg = ImageEnhance.Brightness(bg).enhance(0.92)
    img = bg.convert("RGBA")
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    brown = [(0, (240, 150, 70)), (0.6, (214, 112, 42)), (1, (176, 82, 30))]
    gold = [(0, (255, 248, 180)), (0.5, (254, 212, 72)), (1, (232, 150, 30))]
    icing = [(252, 240, 242), (240, 176, 196)]
    outline = (44, 20, 10, 255)
    # both lines, sides included, in the middle of the picture
    c1, c2, gap = 12, 7, 26
    h1 = 7 * c1 + max(3, round(c1 * 0.75))
    h2 = 7 * c2 + max(3, round(c2 * 0.75))
    top = (size - (h1 + gap + h2)) // 2
    draw_text(layer, "MCA AI", size // 2, top, c1, brown, outline, icing)
    draw_text(layer, "EXPANSION", size // 2, top + h1 + gap, c2, gold, outline)
    img = Image.alpha_composite(img, layer)
    img.convert("RGB").save(out)
    img.convert("RGB").resize((96, 96), Image.LANCZOS).save(out.replace(".png", "-96.png"))


if __name__ == "__main__":
    main()
