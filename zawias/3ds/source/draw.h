// Rysowanie na biało i niebiesko: zaokrąglone płyty, tekst, przyciski.
#pragma once
#include <citro2d.h>
#include <stdbool.h>

#define WHITE     C2D_Color32(255, 255, 255, 255)
#define BLUE      C2D_Color32(26, 102, 245, 255)
#define BLUE_DOWN C2D_Color32(18, 80, 200, 255)
#define TINT      C2D_Color32(238, 244, 255, 255)
#define TINT_DOWN C2D_Color32(218, 231, 255, 255)
#define INK       C2D_Color32(11, 27, 58, 255)
#define SOFT      C2D_Color32(90, 106, 136, 255)
#define HAIR      C2D_Color32(230, 236, 245, 255)

typedef enum { LEFT, CENTER, RIGHT } Align;

bool draw_init(void);
void draw_exit(void);
void draw_begin(void);                          // początek klatki: czyści bufor tekstu
u32  fade(u32 color, float alpha);
void slab(float x, float y, float w, float h, float r, u32 color);
float text(const char *s, float x, float y, float px, u32 color, Align a);   // zwraca szerokość
float text_fit(const char *s, float x, float y, float px, float max, u32 color, Align a);  // zmniejsza, potem ucina
typedef enum { ICON_MARK, ICON_CHECK, ICON_WIFI } IconId;
void icon(IconId id, float x, float y, float scale, u32 tint, bool tinted);
void key_button(char key, const char *label, float x, float y, float w, float h, float px, bool down);
bool cover_load(int slot, const u8 *rgb565);    // okładki gier 48x48, sloty 0..5
void cover(int slot, float x, float y, float size);
