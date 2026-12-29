#include "titles.h"
#include "core/playlog.h"
#include "core/proto.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    u32 magic;
    u16 version, reserved;
    struct { u16 name[0x40], longer[0x80], publisher[0x40]; } titles[16];
    u8  settings[0x30], pad[8];
    u16 small[24 * 24], large[48 * 48];
} Smdh;
_Static_assert(sizeof(Smdh) == 0x36C0, "SMDH");

static bool read_smdh(u64 title, Smdh *out) {
    static const u32 file[5] = { 0, 0, 2, 0x6E6F6369, 0 };  // ExeFS "icon"
    static const FS_MediaType media[] = { MEDIATYPE_SD, MEDIATYPE_GAME_CARD, MEDIATYPE_NAND };
    for (int i = 0; i < 3; i++) {
        u32 archive[4] = { (u32)title, (u32)(title >> 32), media[i], 0 };
        FS_Path a = { PATH_BINARY, sizeof archive, archive }, f = { PATH_BINARY, sizeof file, file };
        Handle h;
        if (R_FAILED(FSUSER_OpenFileDirectly(&h, ARCHIVE_SAVEDATA_AND_CONTENT, a, f, FS_OPEN_READ, 0))) continue;
        u32 got = 0;
        Result r = FSFILE_Read(h, &got, 0, out, sizeof *out);
        FSFILE_Close(h);
        if (R_SUCCEEDED(r) && got == sizeof *out && out->magic == 0x48444D53) return true;
    }
    return false;
}

static bool pick(const Smdh *s, int lang, char *out, size_t size) {
    if (!s->titles[lang].name[0]) return false;
    u16 name[0x41];
    memcpy(name, s->titles[lang].name, sizeof s->titles[lang].name);
    name[0x40] = 0;
    ssize_t n = utf16_to_utf8((u8 *)out, name, size - 1);
    if (n <= 0) return false;
    out[(size_t)n < size ? (size_t)n : size - 1] = 0;
    for (char *c = out; *c; c++) if (*c == '\n' || *c == '\r') *c = ' ';
    return true;
}

bool title_name(u64 title, char *out, size_t size) {
    if (title == PLAYLOG_DS_TITLE) { snprintf(out, size, "Gra z Nintendo DS"); return true; }
    Smdh *s = malloc(sizeof *s);
    bool ok = false;
    if (s && read_smdh(title, s)) {
        ok = pick(s, CFG_LANGUAGE_EN, out, size);
        for (int i = 0; i < 16 && !ok; i++) ok = pick(s, i, out, size);
    }
    free(s);
    if (!ok) snprintf(out, size, "Gra %08lX", (unsigned long)(u32)title);
    return ok;
}

bool title_icon(const char *title_id, u8 *out) {
    u64 title = strtoull(title_id, NULL, 16);
    if (!title || title == PLAYLOG_DS_TITLE) return false;
    Smdh *s = malloc(sizeof *s);
    bool ok = s && read_smdh(title, s);
    if (ok) {
        // Ikona leży w kafelkach 8x8, a w kafelku piksele idą krzywą Mortona.
        u16 *to = (u16 *)out;
        for (int i = 0; i < 48 * 48; i++) {
            int tile = i / 64, p = i % 64;
            int x = (p & 1) | (p >> 1 & 2) | (p >> 2 & 4), y = (p >> 1 & 1) | (p >> 2 & 2) | (p >> 3 & 4);
            to[(tile / 6 * 8 + y) * 48 + tile % 6 * 8 + x] = s->large[i];
        }
    }
    free(s);
    return ok;
}
