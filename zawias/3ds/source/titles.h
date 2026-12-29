// Nazwa i ikona gry z jej własnych plików (SMDH).
#pragma once
#include <3ds.h>
#include <stdbool.h>

bool title_name(u64 title, char *out, size_t size);   // UTF-8
bool title_icon(const char *title_id, u8 *out);       // 48x48 RGB565, wiersz po wierszu
