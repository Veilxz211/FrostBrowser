"""Ikony aplikacji na telefon z tego samego znaku co na 3DS."""
import os
from PIL import Image
from znak import mark
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../android/app/src/main/res")

def on_canvas(px, share):
    im = Image.new("RGBA", (px, px), (0, 0, 0, 0)); m = mark(round(px * share))
    im.alpha_composite(m, ((px - m.width) // 2, (px - m.height) // 2)); return im

front = on_canvas(432, 0.58)
front.save(f"{RES}/mipmap-xxxhdpi/ic_znak_przod.png")
# jednobarwna: jaśniejsze miejsca znaku stają się dziurami
g = front.convert("L"); a = front.getchannel("A")
mono = Image.new("RGBA", front.size, (0, 0, 0, 0))
mono.putalpha(Image.composite(Image.eval(g, lambda v: 40 if v > 150 or v < 30 else 255), Image.new("L", front.size, 0), a))
mono.save(f"{RES}/mipmap-xxxhdpi/ic_znak_mono.png")
on_canvas(720, 0.98).save(f"{RES}/drawable-nodpi/znak_duzy.png")
