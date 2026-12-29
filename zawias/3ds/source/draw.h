// Rysowanie: zaokrąglone płyty, tekst, przyciski w kolorach A/B/X/Y.
#pragma once
#include <citro2d.h>
#include <stdbool.h>

#define PLUM     C2D_Color32(29, 27, 42, 255)
#define PLUM_LOW C2D_Color32(20, 18, 31, 255)
#define PLUM_UP  C2D_Color32(43, 39, 64, 255)
#define SHELL    C2D_Color32(241, 239, 248, 255)
#define SOFT     C2D_Color32(168, 162, 192, 255)
#define RED      C2D_Color32(229, 54, 75, 255)
#define RED_LOW  C2D_Color32(168, 26, 50, 255)
#define YELLOW   C2D_Color32(246, 184, 32, 255)
#define BLUE     C2D_Color32(62, 124, 255, 255)
#define GREEN    C2D_Color32(38, 178, 122, 255)

typedef enum { LEFT, CENTER, RIGHT } Align;

bool draw_init(void);
void draw_exit(void);
void draw_begin(void);                          // początek klatki: czyści bufor tekstu
u32  fade(u32 color, float alpha);
void slab(float x, float y, float w, float h, float r, u32 color);
void dot(float x, float y, float r, u32 color);
float text(const char *s, float x, float y, float px, u32 color, Align a);   // zwraca szerokość
float text_fit(const char *s, float x, float y, float px, float max, u32 color, Align a);  // zmniejsza, potem ucina
typedef enum { ICON_MARK, ICON_CHECK, ICON_WIFI } IconId;
void icon(IconId id, float x, float y, float scale, u32 tint, bool tinted);
void key_button(char key, const char *label, float x, float y, float w, float h, float px, float press);
bool cover_load(int slot, const u8 *rgb565);    // okładki gier 48x48, sloty 0..5
void cover(int slot, float x, float y, float size);
