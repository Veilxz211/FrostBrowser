"""Ikony aplikacji na telefon z tego samego znaku co na 3DS."""
import os
from PIL import Image
from znak import mark, WHITE
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../android/app/src/main/res")

front = Image.new("RGBA", (432, 432), WHITE + (0,))
m = mark(200, WHITE); front.alpha_composite(m, (116, 116))
front.save(f"{RES}/mipmap-xxxhdpi/ic_znak_przod.png")
m = mark(640); m.crop(m.getbbox()).save(f"{RES}/drawable-nodpi/znak_duzy.png")
