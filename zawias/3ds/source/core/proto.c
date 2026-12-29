#include "proto.h"
#include <jansson.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static char *line_of(json_t *j) {
    if (!j) return NULL;
    char *text = json_dumps(j, JSON_COMPACT);
    json_decref(j);
    if (!text) return NULL;
    size_t n = strlen(text);
    char *line = realloc(text, n + 2);
    if (!line) { free(text); return NULL; }
    line[n] = '\n';
    line[n + 1] = 0;
    return line;
}

static char *base64(const uint8_t *in, size_t n) {
    static const char T[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    char *out = malloc((n + 2) / 3 * 4 + 1), *o = out;
    if (!out) return NULL;
    for (size_t i = 0; i < n; i += 3) {
        uint32_t v = (uint32_t)in[i] << 16 | (i + 1 < n ? in[i + 1] : 0) << 8 | (i + 2 < n ? in[i + 2] : 0);
        *o++ = T[v >> 18];
        *o++ = T[v >> 12 & 63];
        *o++ = i + 1 < n ? T[v >> 6 & 63] : '=';
        *o++ = i + 2 < n ? T[v & 63] : '=';
    }
    *o = 0;
    return out;
}

char *proto_hello(const State *s, const char *kind, const char *name, int64_t now) {
    return line_of(json_pack("{s:i, s:s, s:s, s:s, s:s, s:s, s:I}", "v", 1, "type", "hello", "device", s->device,
        "kind", kind, "name", name, "token", s->token, "now", (json_int_t)now));
}

char *proto_start(const Session *x) {
    return line_of(json_pack("{s:s, s:s, s:I}", "type", "start", "session", x->id, "started", (json_int_t)x->started));
}

char *proto_cancel(const char *session) {
    return line_of(json_pack("{s:s, s:s}", "type", "cancel", "session", session));
}

char *proto_end(const Session *x, IconLoader icons) {
    json_t *games = json_array();
    static uint8_t icon[ICON_BYTES];
    for (int i = 0; i < x->count; i++) {
        const GamePlay *p = &x->games[i];
        json_t *g = json_pack("{s:s, s:s, s:I}", "id", p->id, "name", p->name, "seconds", (json_int_t)p->seconds);
        if (g && icons && icons(p->id, icon)) {
            char *b = base64(icon, sizeof icon);
            if (b) {
                json_object_set_new(g, "iconType", json_string("rgb565-48"));
                json_object_set_new(g, "icon", json_string(b));
                free(b);
            }
        }
        if (g) json_array_append_new(games, g);
    }
    return line_of(json_pack("{s:s, s:s, s:I, s:I, s:b, s:o}", "type", "end", "session", x->id,
        "started", (json_int_t)x->started, "ended", (json_int_t)x->ended, "exact", x->exact, "games", games));
}

static void take(char *dst, size_t size, const json_t *j, const char *key) {
    const char *s = json_string_value(json_object_get(j, key));
    snprintf(dst, size, "%s", s ? s : "");
}

bool proto_reply(const char *line, Reply *out) {
    memset(out, 0, sizeof *out);
    json_t *j = json_loads(line, 0, NULL);
    if (!json_is_object(j)) { json_decref(j); return false; }
    out->ok = json_is_true(json_object_get(j, "ok"));
    take(out->token, sizeof out->token, j, "token");
    take(out->phone, sizeof out->phone, j, "phone");
    take(out->error, sizeof out->error, j, "error");
    take(out->waiting, sizeof out->waiting, j, "waiting");
    json_decref(j);
    return true;
}
