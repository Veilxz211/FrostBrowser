#include "draw.h"
#include <math.h>
#include <stdio.h>
#include <string.h>
#include "obrazy_t3x.h"
#include "obrazy.h"
#include "onest_bcfnt.h"

#define COVERS 6

static C2D_SpriteSheet sheet;
static C2D_Font        font;
static C2D_TextBuf     buf;
static C2D_Image       corner;
static C3D_Tex         cover_tex[COVERS];
static bool            cover_ok[COVERS];
static const Tex3DS_SubTexture cover_sub = { 48, 48, 0.0f, 1.0f, 0.75f, 0.25f };

bool draw_init(void) {
    sheet = C2D_SpriteSheetLoadFromMem(obrazy_t3x, obrazy_t3x_size);
    font = C2D_FontLoadFromMem(onest_bcfnt, onest_bcfnt_size);
    buf = C2D_TextBufNew(4096);
    if (!sheet || !font || !buf) return false;
    corner = C2D_SpriteSheetGetImage(sheet, obrazy_rog_idx);
    C3D_TexSetFilter(corner.tex, GPU_LINEAR, GPU_LINEAR);
    C2D_FontSetFilter(font, GPU_LINEAR, GPU_LINEAR);
    return true;
}

void draw_exit(void) {
    for (int i = 0; i < COVERS; i++) if (cover_ok[i]) C3D_TexDelete(&cover_tex[i]);
    C2D_TextBufDelete(buf);
    C2D_FontFree(font);
    C2D_SpriteSheetFree(sheet);
}

void draw_begin(void) { C2D_TextBufClear(buf); }

u32 fade(u32 color, float alpha) {
    if (alpha < 0) alpha = 0;
    if (alpha > 1) alpha = 1;
    return (color & 0x00FFFFFF) | (u32)((float)(color >> 24) * alpha) << 24;
}

static void tinted(C2D_Image im, float x, float y, float sx, float sy, u32 color) {
    C2D_ImageTint t;
    C2D_PlainImageTint(&t, color, 1.0f);
    C2D_DrawImageAt(im, x, y, 0.5f, &t, sx, sy);
}

void slab(float x, float y, float w, float h, float r, u32 color) {
    if (r * 2 > h) r = h / 2;
    if (r * 2 > w) r = w / 2;
    float s = r / 32.0f;
    tinted(corner, x, y, s, s, color);
    tinted(corner, x + w - r, y, -s, s, color);
    tinted(corner, x, y + h - r, s, -s, color);
    tinted(corner, x + w - r, y + h - r, -s, -s, color);
    C2D_DrawRectSolid(x + r, y, 0.5f, w - 2 * r, h, color);
    C2D_DrawRectSolid(x, y + r, 0.5f, r, h - 2 * r, color);
    C2D_DrawRectSolid(x + w - r, y + r, 0.5f, r, h - 2 * r, color);
}


// Tytuły bywają po japońsku; czego nie ma w naszym foncie, rysuje font systemowy.
static C2D_Font font_for(const char *s) {
    FINF_s *info = C2D_FontGetInfo(font);
    const u8 *p = (const u8 *)s;
    while (*p) {
        u32 code;
        ssize_t n = decode_utf8(&code, p);
        if (n <= 0) break;
        if (code > 0x7E && C2D_FontGlyphIndexFromCodePoint(font, code) == info->alterCharIndex) return NULL;
        p += n;
    }
    return font;
}

static float parse(C2D_Text *t, const char *s, float scale) {
    float w = 0;
    C2D_TextFontParse(t, font_for(s), buf, s);
    C2D_TextOptimize(t);
    C2D_TextGetDimensions(t, scale, scale, &w, NULL);
    return w;
}

float text(const char *s, float x, float y, float px, u32 color, Align a) {
    C2D_Text t;
    float scale = px / 30.0f, w = parse(&t, s, scale);
    if (a == CENTER) x -= w / 2;
    if (a == RIGHT) x -= w;
    C2D_DrawText(&t, C2D_WithColor, (float)(int)(x + 0.5f), (float)(int)(y + 0.5f), 0.5f, scale, scale, color);
    return w;
}

float text_fit(const char *s, float x, float y, float px, float max, u32 color, Align a) {
    C2D_Text t;
    float w = parse(&t, s, px / 30.0f);
    if (w <= max) return text(s, x, y, px, color, a);
    if (w * 0.8f <= max) return text(s, x, y + px * 0.1f, px * max / w, color, a);
    char cut[160];
    size_t n = strlen(s);
    if (n > sizeof cut - 4) n = sizeof cut - 4;
    float small = px * 0.8f;
    do {
        while (n > 1 && ((u8)s[--n] & 0xC0) == 0x80) {}  // nie tnij litery w środku
        memcpy(cut, s, n);
        strcpy(cut + n, "…");
        w = parse(&t, cut, small / 30.0f);
    } while (n > 1 && w > max);
    return text(cut, x, y + px * 0.1f, small, color, a);
}

void icon(IconId id, float x, float y, float scale, u32 tint, bool with_tint) {
    static const int index[] = { obrazy_znak_idx, obrazy_ptaszek_idx, obrazy_wifi_idx };
    C2D_Image im = C2D_SpriteSheetGetImage(sheet, index[id]);
    if (with_tint) tinted(im, x, y, scale, scale, tint);
    else C2D_DrawImageAt(im, x, y, 0.5f, NULL, scale, scale);
}

// Litera przycisku stoi przed napisem, spokojniejszym kolorem; całość wyśrodkowana.
void key_button(char key, const char *label, float x, float y, float w, float h, float px, bool down) {
    bool main = key == 'A';
    slab(x, y, w, h, h > 60 ? 18 : 12, main ? (down ? BLUE_DOWN : BLUE) : (down ? TINT_DOWN : TINT));
    char s[2] = { key, 0 };
    C2D_Text t;
    float gap = px * 0.45f, kw = parse(&t, s, px / 30.0f), lw = parse(&t, label, px / 30.0f), max = w - 24 - kw - gap;
    if (lw > max) lw = max;
    float at = x + (w - kw - gap - lw) / 2, top = y + h / 2 - px * 0.62f;
    text(s, at, top, px, main ? C2D_Color32(168, 199, 255, 255) : C2D_Color32(130, 165, 230, 255), LEFT);
    text_fit(label, at + kw + gap, top, px, max + 1, main ? WHITE : BLUE, LEFT);
}

// Rogi okładki przechodzą w biel tła.
static u16 rounded(u16 c, int x, int y) {
    const float r = 11;
    float dx = x < 24 ? r - 0.5f - (float)x : (float)x - 47.5f + r, dy = y < 24 ? r - 0.5f - (float)y : (float)y - 47.5f + r;
    if (dx <= 0 || dy <= 0) return c;
    float a = sqrtf(dx * dx + dy * dy) - r + 0.5f;
    if (a <= 0) return c;
    if (a > 1) a = 1;
    int R = c >> 11, G = c >> 5 & 63, B = c & 31;
    return (u16)((R + (int)((float)(31 - R) * a)) << 11 | (G + (int)((float)(63 - G) * a)) << 5 | (B + (int)((float)(31 - B) * a)));
}

bool cover_load(int slot, const u8 *rgb565) {
    if (slot < 0 || slot >= COVERS) return false;
    if (!cover_ok[slot] && !C3D_TexInit(&cover_tex[slot], 64, 64, GPU_RGB565)) return false;
    cover_ok[slot] = true;
    const u16 *from = (const u16 *)rgb565;
    u16 *to = cover_tex[slot].data;
    for (int y = 0; y < 48; y++)
        for (int x = 0; x < 48; x++) {
            int m = 0;
            for (int b = 0; b < 3; b++) m |= (x >> b & 1) << (2 * b) | (y >> b & 1) << (2 * b + 1);
            to[(y / 8 * 8 + x / 8) * 64 + m] = rounded(from[y * 48 + x], x, y);
        }
    C3D_TexSetFilter(&cover_tex[slot], GPU_LINEAR, GPU_LINEAR);
    C3D_TexFlush(&cover_tex[slot]);
    return true;
}

void cover(int slot, float x, float y, float size) {
    if (slot < 0 || slot >= COVERS || !cover_ok[slot]) return;
    C2D_Image im = { &cover_tex[slot], &cover_sub };
    C2D_DrawImageAt(im, x, y, 0.5f, NULL, size / 48, size / 48);
}
