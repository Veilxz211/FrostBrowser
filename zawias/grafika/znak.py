"""Znak Zawiasa: otwarta konsola z klapką, widziana z boku na skos. Wspólny dla telefonu, 3DS i PC."""
from PIL import Image, ImageDraw, ImageFont
import math, os

HERE = os.path.dirname(os.path.abspath(__file__))
PLUM, PLUM2, INK = (29, 27, 42), (43, 39, 64), (20, 18, 31)
RED, YELLOW, BLUE, GREEN = (229, 54, 75), (246, 184, 32), (62, 124, 255), (38, 178, 122)
SHELL = (241, 239, 248)


def rounded(size, box, r, fill):
    im = Image.new("RGBA", size, (0, 0, 0, 0))
    ImageDraw.Draw(im).rounded_rectangle(box, r, fill=fill)
    return im


def warp(im, quad, size):
    """Rzut prostokąta `im` na czworokąt (lg, pg, pd, ld)."""
    w, h = im.size
    src = [(0, 0), (w, 0), (w, h), (0, h)]
    a, b = [], []
    for (x, y), (u, v) in zip(quad, src):
        a += [[x, y, 1, 0, 0, 0, -u * x, -u * y], [0, 0, 0, x, y, 1, -v * x, -v * y]]
        b += [u, v]
    # eliminacja Gaussa, żeby nie ciągnąć numpy
    n = 8
    m = [r + [c] for r, c in zip(a, b)]
    for i in range(n):
        p = max(range(i, n), key=lambda k: abs(m[k][i]))
        m[i], m[p] = m[p], m[i]
        d = m[i][i]
        m[i] = [x / d for x in m[i]]
        for k in range(n):
            if k != i:
                f = m[k][i]
                m[k] = [x - f * y for x, y in zip(m[k], m[i])]
    return im.transform(size, Image.PERSPECTIVE, [r[8] for r in m], Image.BICUBIC)


def mark(px, screen=SHELL):
    """Znak w kwadracie px x px na przezroczystym tle."""
    k = 4
    S = 256 * k
    out = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    def q(*p): return [(x * k, y * k) for x, y in p]
    # klapka (ekran)
    top = Image.new("RGBA", (200 * k, 124 * k), (0, 0, 0, 0)); d = ImageDraw.Draw(top)
    d.rounded_rectangle((0, 0, 200 * k - 1, 124 * k - 1), 26 * k, fill=RED + (255,))
    d.rounded_rectangle((18 * k, 16 * k, 182 * k, 106 * k), 14 * k, fill=screen + (255,))
    # podstawa (przyciski)
    bot = Image.new("RGBA", (200 * k, 124 * k), (0, 0, 0, 0)); d = ImageDraw.Draw(bot)
    d.rounded_rectangle((0, 0, 200 * k - 1, 124 * k - 1), 26 * k, fill=(196, 34, 58, 255))
    d.rounded_rectangle((48 * k, 18 * k, 116 * k, 90 * k), 12 * k, fill=INK + (255,))
    r = 11 * k
    for (x, y), c in zip([(178, 52), (158, 74), (158, 30), (138, 52)], [RED, YELLOW, BLUE, GREEN]):
        d.ellipse((x * k - r, y * k - r, x * k + r, y * k + r), fill=(SHELL if c == RED else c) + (255,))
    d.ellipse((9 * k, 39 * k, 38 * k, 68 * k), fill=SHELL + (255,))
    b = warp(bot, q((38, 134), (218, 134), (244, 226), (12, 226)), (S, S))
    t = warp(top, q((30, 26), (226, 26), (218, 132), (38, 132)), (S, S))
    out.alpha_composite(b); out.alpha_composite(t)
    d = ImageDraw.Draw(out)  # zawias
    d.rounded_rectangle((60 * k, 124 * k, 196 * k, 142 * k), 9 * k, fill=(150, 22, 44, 255))
    d.rounded_rectangle((96 * k, 124 * k, 160 * k, 142 * k), 9 * k, fill=(229, 54, 75, 255))
    return out.resize((px, px), Image.LANCZOS)


def tile(px, radius=0.0, bg=PLUM):
    k = 4
    im = Image.new("RGBA", (px * k, px * k), (0, 0, 0, 0))
    ImageDraw.Draw(im).rounded_rectangle((0, 0, px * k - 1, px * k - 1), radius * px * k, fill=bg + (255,))
    im = im.resize((px, px), Image.LANCZOS)
    m = mark(round(px * 0.84))
    im.alpha_composite(m, ((px - m.width) // 2, (px - m.height) // 2))
    return im


def font(size, weight=700):
    f = ImageFont.truetype(os.path.join(HERE, "Gabarito.ttf"), size)
    f.set_variation_by_axes([weight])
    return f


if __name__ == "__main__":
    s = Image.new("RGBA", (900, 420), SHELL + (255,))
    s.alpha_composite(tile(360, 0.24), (20, 30)); s.alpha_composite(tile(96, 0.24), (400, 30))
    s.alpha_composite(tile(48), (520, 30)); s.alpha_composite(mark(300), (590, 90)); s.alpha_composite(tile(24), (600, 30))
    s.convert("RGB").save("/tmp/znak.png")
