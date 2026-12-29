"""Generuje grafikę aplikacji 3DS: python3 gfx/zasoby.py (wymaga Pillow i fontTools)."""
import math, os, struct, sys, wave
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "../../grafika"))
from PIL import Image, ImageDraw
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
import znak

OUT = os.path.join(HERE, "gen"); os.makedirs(OUT, exist_ok=True)
CIA = os.path.join(HERE, "../cia"); os.makedirs(CIA, exist_ok=True)

# Ćwiartka koła i koło: z nich powstają wszystkie zaokrąglenia (z wygładzonym brzegiem).
def disc(px, box):
    k = 8
    im = Image.new("L", (px * k, px * k), 0)
    ImageDraw.Draw(im).ellipse([v * k for v in box], fill=255)
    a = im.resize((px, px), Image.LANCZOS)
    w = Image.new("RGBA", (px, px), (255, 255, 255, 0)); w.putalpha(a)
    return w
disc(32, (0, 0, 64, 64)).save(f"{OUT}/rog.png")
disc(64, (2, 2, 62, 62)).save(f"{OUT}/kolo.png")
znak.mark(120).save(f"{OUT}/znak.png")
def glyph(name, draw):
    k = 8; im = Image.new("L", (24 * k, 24 * k), 0); draw(ImageDraw.Draw(im), k)
    a = im.resize((24, 24), Image.LANCZOS); w = Image.new("RGBA", (24, 24), (255, 255, 255, 0)); w.putalpha(a); w.save(f"{OUT}/{name}.png")
def line(d, k, pts, w=3):
    p = [(x * k, y * k) for x, y in pts]; d.line(p, fill=255, width=w * k, joint="curve")
    for x, y in p: d.ellipse((x - w * k / 2, y - w * k / 2, x + w * k / 2, y + w * k / 2), fill=255)
glyph("ptaszek", lambda d, k: line(d, k, [(5, 13), (10, 18), (19, 7)]))
def wifi(d, k):
    for r in (15, 9.5): d.arc(((12 - r) * k, (19 - r) * k, (12 + r) * k, (19 + r) * k), 222, 318, fill=255, width=3 * k)
    d.ellipse((9.6 * k, 16.6 * k, 14.4 * k, 21.4 * k), fill=255)
glyph("wifi", wifi)

with open(f"{OUT}/obrazy.t3s", "w") as t: t.write("--atlas -f rgba8888 -z auto\nrog.png\nkolo.png\nznak.png\nptaszek.png\nwifi.png\n")

# Font z polskimi literami; mkbcfnt potrzebuje zwykłego TTF bez osi.
f = instantiateVariableFont(TTFont(os.path.join(HERE, "../../grafika/Gabarito.ttf")), {"wght": 600}); f.save(f"{OUT}/gabarito.ttf")

znak.tile(48).convert("RGB").save(f"{CIA}/icon.png")
b = Image.new("RGBA", (256, 128), (0, 0, 0, 0)); d = ImageDraw.Draw(b)
m = znak.mark(116); b.alpha_composite(m, (6, 6))
d.text((124, 38), "Zawias", font=znak.font(38), fill=(255, 255, 255, 255), stroke_width=3, stroke_fill=znak.PLUM + (255,))
b.save(f"{CIA}/banner.png")

# Dźwięk na HOME: krótki „klik” zawiasu i dwie nuty.
R = 32000; n = int(R * 1.6); pcm = bytearray()
for i in range(n):
    t = i / R; v = 0.0
    for at, hz in ((0.10, 523.25), (0.24, 783.99)):
        if t > at: u = t - at; v += math.sin(6.2832 * hz * u) * math.exp(-5 * u) * 0.22 + math.sin(6.2832 * hz * 2 * u) * math.exp(-9 * u) * 0.06
    if t < 0.03: v += math.sin(6.2832 * 1800 * t) * math.exp(-180 * t) * 0.4
    s = struct.pack("<h", int(max(-1, min(1, v)) * 32000)); pcm += s + s
w = wave.open(f"{CIA}/audio.wav", "wb"); w.setnchannels(2); w.setsampwidth(2); w.setframerate(R); w.writeframes(bytes(pcm)); w.close()
