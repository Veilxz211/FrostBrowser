// Wiadomości do telefonu, opis w PROTOKOL.md. Zwrócone linie zwalnia free().
#pragma once
#include "state.h"
#include <stddef.h>

// Ikona gry 48x48 RGB565 do `out` (4608 bajtów); false = brak.
typedef bool (*IconLoader)(const char *title_id, uint8_t *out);
#define ICON_BYTES (48 * 48 * 2)

char *proto_hello(const State *s, const char *kind, const char *name, int64_t now);
char *proto_start(const Session *x);
char *proto_end(const Session *x, IconLoader icons);
char *proto_cancel(const char *session);

typedef struct { bool ok; char token[48], phone[64], error[32], waiting[8]; } Reply;
bool proto_reply(const char *line, Reply *out);
