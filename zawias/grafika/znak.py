"""Znak Zawiasa: litera Z z trzech ramion połączonych dwoma sworzniami. Wspólny dla telefonu, 3DS i PC."""
from PIL import Image, ImageDraw, ImageFont
import os

HERE = os.path.dirname(os.path.abspath(__file__))
BLUE, INK, WHITE, TINT = (26, 102, 245), (11, 27, 58), (255, 255, 255), (238, 244, 255)


def mark(px, color=BLUE, pins=True):
    """Znak w kwadracie px x px na przezroczystym tle. Sworznie to dziury, widać przez nie tło."""
    k = 4 if px >= 200 else 8
    s = px * k / 256
    a = Image.new("L", (px * k, px * k), 0)
    d = ImageDraw.Draw(a)
    w = 50
    def ball(x, y, r, v): d.ellipse(((x - r) * s, (y - r) * s, (x + r) * s, (y + r) * s), fill=v)
    pts = [(62, 58), (194, 58), (62, 198), (194, 198)]
    d.line([(x * s, y * s) for x, y in pts], fill=255, width=round(w * s))
    for x, y in pts: ball(x, y, w / 2, 255)
    if pins:
        for x, y in pts[1:3]: ball(x, y, 11, 0)
    im = Image.new("RGBA", (px, px), color + (0,))
    im.putalpha(a.resize((px, px), Image.LANCZOS))
    return im


def tile(px, radius=0.0, bg=BLUE, color=WHITE, share=0.78):
    k = 8
    a = Image.new("L", (px * k, px * k), 0)
    ImageDraw.Draw(a).rounded_rectangle((0, 0, px * k - 1, px * k - 1), radius * px * k, fill=255)
    im = Image.new("RGBA", (px, px), bg + (0,)); im.putalpha(a.resize((px, px), Image.LANCZOS))
    m = mark(round(px * share), color, pins=px >= 32)
    im.alpha_composite(m, ((px - m.width) // 2, (px - m.height) // 2))
    return im


def font(size, weight=600):
    return ImageFont.truetype(os.path.join(HERE, f"Onest-{weight}.ttf"), size)


def ico(path):
    ims = [tile(s, 0.22, share=0.84 if s < 32 else 0.78) for s in (256, 128, 64, 48, 32, 24, 20, 16)]
    ims[0].save(path, append_images=ims[1:], sizes=[(i.width, i.width) for i in ims])


if __name__ == "__main__":
    ico(os.path.join(HERE, "../pc/zawias.ico"))
