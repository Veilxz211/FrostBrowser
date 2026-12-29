#include "draw.h"
#include <stdio.h>
#include <string.h>
#include "obrazy_t3x.h"
#include "obrazy.h"
#include "gabarito_bcfnt.h"

#define COVERS 6

static C2D_SpriteSheet sheet;
static C2D_Font        font;
static C2D_TextBuf     buf;
static C2D_Image       corner, disc;
static C3D_Tex         cover_tex[COVERS];
static bool            cover_ok[COVERS];
static const Tex3DS_SubTexture cover_sub = { 48, 48, 0.0f, 1.0f, 0.75f, 0.25f };

bool draw_init(void) {
    sheet = C2D_SpriteSheetLoadFromMem(obrazy_t3x, obrazy_t3x_size);
    font = C2D_FontLoadFromMem(gabarito_bcfnt, gabarito_bcfnt_size);
    buf = C2D_TextBufNew(4096);
    if (!sheet || !font || !buf) return false;
    corner = C2D_SpriteSheetGetImage(sheet, obrazy_rog_idx);
    disc = C2D_SpriteSheetGetImage(sheet, obrazy_kolo_idx);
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

void dot(float x, float y, float r, u32 color) { r *= 32.0f / 30.0f; tinted(disc, x - r, y - r, r / 32.0f, r / 32.0f, color); }  // 2 px marginesu w obrazku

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

void key_button(char key, const char *label, float x, float y, float w, float h, float px, float press) {
    u32 face = key == 'A' ? RED : PLUM_UP, edge = key == 'A' ? RED_LOW : PLUM_LOW;
    u32 key_face = key == 'A' ? SHELL : key == 'B' ? YELLOW : key == 'X' ? BLUE : GREEN;
    u32 letter = key == 'A' ? RED : key == 'B' ? PLUM : SHELL;
    float down = press * 4, r = h > 60 ? 22 : 14, d = h > 60 ? 21 : 12;
    slab(x, y + 5, w, h - 5, r, edge);
    slab(x, y + down, w, h - 5, r, face);
    char s[2] = { key, 0 };
    float mid = y + down + (h - 5) / 2, kx = x + (h > 60 ? 38 : 20);
    dot(kx, mid, d, key_face);
    text(s, kx, mid - d * 0.82f, d * 1.55f, letter, CENTER);
    text_fit(label, kx + d + (h > 60 ? 16 : 8), mid - px * 0.52f, px, w - (kx - x) - d - (h > 60 ? 30 : 16), SHELL, LEFT);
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
            to[(y / 8 * 8 + x / 8) * 64 + m] = from[y * 48 + x];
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
