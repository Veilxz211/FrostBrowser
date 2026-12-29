"""Draws frost.ico: the same mark as on the phone. Run it again after changing the mark."""
from PIL import Image, ImageDraw, ImageFilter
import os

S = 1024
TOP, MID, END = (0x4F, 0xC3, 0xFF), (0x2F, 0x6B, 0xFF), (0x3B, 0x2B, 0xE0)

def mix(a, b, t): return tuple(round(x + (y - x) * t) for x, y in zip(a, b))

def back():
    g = Image.new("RGB", (S, S)); px = g.load()
    for y in range(S):
        for x in range(S):
            t = (x * 0.35 + y * 0.65) / S
            px[x, y] = mix(TOP, MID, t * 2) if t < 0.5 else mix(MID, END, t * 2 - 1)
    light = Image.new("L", (S, S), 0)
    ImageDraw.Draw(light).ellipse((-S * .35, -S * .55, S * .85, S * .45), fill=70)
    g.paste((255, 255, 255), mask=light.filter(ImageFilter.GaussianBlur(110)))
    m = Image.new("L", (S * 2, S * 2), 0)
    ImageDraw.Draw(m).rounded_rectangle((S * .06, S * .06, S * 1.94, S * 1.94), S * .46, fill=255)
    g = g.convert("RGBA"); g.putalpha(m.resize((S, S), Image.LANCZOS))
    return g

def mark(img, zoom, bold):
    # the phone's drawing is 108 wide; its middle is at 54
    k = S / 108 * zoom
    p = lambda x, y: (S / 2 + (x - 54) * k, S / 2 + (y - 54) * k)
    def layer(alpha, draw):
        m = Image.new("L", (S, S), 0); draw(ImageDraw.Draw(m)); m = m.point(lambda v: int(v * alpha))
        a = img.getchannel("A"); img.paste((255, 255, 255, 255), mask=m); img.putalpha(a)
    r = 7 * k * bold
    def twig(a, b):
        def d(c):
            (x0, y0), (x1, y1) = p(*a), p(*b)
            for i in range(401):
                t = i / 400; x, y = x0 + (x1 - x0) * t, y0 + (y1 - y0) * t
                c.ellipse((x - r, y - r, x + r, y + r), fill=255)
        return d
    layer(.45, twig((43.5, 45), (43.5, 75)))
    layer(.95, twig((43.5, 45), (65.5, 32.3)))
    layer(.70, twig((43.5, 64), (58.5, 55.3)))
    x, y = p(66, 71.5); q = 6.6 * k * bold
    layer(1, lambda c: c.ellipse((x - q, y - q, x + q, y + q), fill=255))
    return img

big, small = mark(back(), 1.28, 1), mark(back(), 1.42, 1.08)
sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
pics = [(small if s <= 32 else big).resize((s, s), Image.LANCZOS) for s in sizes]
here = os.path.dirname(os.path.abspath(__file__))
pics[-1].save(os.path.join(here, "frost.ico"), sizes=[(s, s) for s in sizes], append_images=pics[:-1])
big.resize((512, 512), Image.LANCZOS).save(os.path.join(here, "frost.png"))
