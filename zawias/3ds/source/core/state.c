#include "state.h"
#include <inttypes.h>
#include <jansson.h>
#include <stdio.h>
#include <string.h>

static void copy(char *dst, size_t size, const json_t *v) {
    const char *s = json_string_value(v);
    snprintf(dst, size, "%s", s ? s : "");
}

void state_init(State *s, uint64_t random) {
    memset(s, 0, sizeof *s);
    snprintf(s->device, sizeof s->device, "3ds-%016" PRIx64, random);
}

static json_t *session_json(const Session *x) {
    json_t *games = json_array();
    for (int i = 0; i < x->count; i++)
        json_array_append_new(games, json_pack("{s:s, s:s, s:I}", "id", x->games[i].id,
            "name", x->games[i].name, "seconds", (json_int_t)x->games[i].seconds));
    return json_pack("{s:s, s:I, s:I, s:b, s:o}", "id", x->id, "started", (json_int_t)x->started,
        "ended", (json_int_t)x->ended, "exact", x->exact, "games", games);
}

static bool session_parse(Session *x, const json_t *j) {
    memset(x, 0, sizeof *x);
    if (!json_is_object(j)) return false;
    copy(x->id, sizeof x->id, json_object_get(j, "id"));
    x->started = json_integer_value(json_object_get(j, "started"));
    x->ended = json_integer_value(json_object_get(j, "ended"));
    x->exact = json_is_true(json_object_get(j, "exact"));
    size_t i; json_t *g;
    json_array_foreach(json_object_get(j, "games"), i, g) {
        if (x->count == MAX_GAMES) break;
        GamePlay *p = &x->games[x->count++];
        copy(p->id, sizeof p->id, json_object_get(g, "id"));
        copy(p->name, sizeof p->name, json_object_get(g, "name"));
        p->seconds = (uint32_t)json_integer_value(json_object_get(g, "seconds"));
    }
    return x->id[0] != 0;
}

static bool load_file(State *s, const char *path) {
    json_t *j = json_load_file(path, 0, NULL);
    if (!j) return false;
    State *n = s;
    memset(n, 0, sizeof *n);
    copy(n->device, sizeof n->device, json_object_get(j, "device"));
    copy(n->token, sizeof n->token, json_object_get(j, "token"));
    copy(n->phone_ip, sizeof n->phone_ip, json_object_get(j, "phone_ip"));
    copy(n->manual_ip, sizeof n->manual_ip, json_object_get(j, "manual_ip"));
    copy(n->phone_name, sizeof n->phone_name, json_object_get(j, "phone_name"));
    copy(n->cancelled, sizeof n->cancelled, json_object_get(j, "cancelled"));
    n->active = session_parse(&n->current, json_object_get(j, "current"));
    n->active_sent = json_is_true(json_object_get(j, "active_sent"));
    size_t i; json_t *q;
    json_array_foreach(json_object_get(j, "queue"), i, q)
        if (n->queued < MAX_QUEUE && session_parse(&n->queue[n->queued], q)) n->queued++;
    json_decref(j);
    return n->device[0] != 0;
}

bool state_load(State *s, const char *path) {
    char tmp[256];
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    // Główny plik znika tylko na chwilę przy podmianie; wtedy kompletny jest .tmp.
    return load_file(s, path) || load_file(s, tmp);
}

bool state_save(const State *s, const char *path) {
    json_t *queue = json_array();
    for (int i = 0; i < s->queued; i++) json_array_append_new(queue, session_json(&s->queue[i]));
    json_t *j = json_pack("{s:s, s:s, s:s, s:s, s:s, s:s, s:b, s:o}", "device", s->device, "token", s->token,
        "phone_ip", s->phone_ip, "manual_ip", s->manual_ip, "phone_name", s->phone_name,
        "cancelled", s->cancelled, "active_sent", s->active_sent, "queue", queue);
    if (!j) return false;
    if (s->active) json_object_set_new(j, "current", session_json(&s->current));
    char tmp[256];
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    bool ok = json_dump_file(j, tmp, JSON_INDENT(1)) == 0;
    json_decref(j);
    if (!ok) return false;
    remove(path);  // rename na karcie SD nie nadpisuje
    return rename(tmp, path) == 0;
}

bool state_begin(State *s, int64_t now, uint64_t random) {
    if (s->active) return false;
    memset(&s->current, 0, sizeof s->current);
    snprintf(s->current.id, sizeof s->current.id, "%016" PRIx64 "%08" PRIx32, random, (uint32_t)now);
    s->current.started = now;
    s->active = true;
    s->active_sent = false;
    return true;
}

void state_drop_first(State *s) {
    if (s->queued == 0) return;
    memmove(&s->queue[0], &s->queue[1], sizeof(Session) * (size_t)(s->queued - 1));
    s->queued--;
}

void state_finish(State *s) {
    if (!s->active) return;
    if (s->queued == MAX_QUEUE) state_drop_first(s);  // 32 niewysłane sesje: najstarsza przepada
    s->queue[s->queued++] = s->current;
    s->active = false;
    s->active_sent = false;
}

void state_cancel(State *s) {
    if (!s->active) return;
    if (s->active_sent) snprintf(s->cancelled, sizeof s->cancelled, "%s", s->current.id);
    s->active = false;
    s->active_sent = false;
}

static bool in_queue(const State *s, const char *id) {
    for (int i = 0; i < s->queued; i++)
        if (strcmp(s->queue[i].id, id) == 0) return true;
    return false;
}

void state_merge(State *live, const State *before, const State *after) {
    memcpy(live->token, after->token, sizeof live->token);
    memcpy(live->phone_ip, after->phone_ip, sizeof live->phone_ip);
    memcpy(live->phone_name, after->phone_name, sizeof live->phone_name);
    memcpy(live->waiting, after->waiting, sizeof live->waiting);
    if (before->cancelled[0] && !after->cancelled[0] && strcmp(live->cancelled, before->cancelled) == 0)
        live->cancelled[0] = 0;
    if (after->active_sent && strcmp(live->current.id, after->current.id) == 0) {
        if (live->active) live->active_sent = true;
        // Start doszedł, a gracz w tym czasie anulował sesję: telefon musi się dowiedzieć.
        else if (!live->cancelled[0] && !in_queue(live, live->current.id))
            snprintf(live->cancelled, sizeof live->cancelled, "%s", live->current.id);
    }
    int kept = 0;
    for (int i = 0; i < live->queued; i++) {
        const char *id = live->queue[i].id;
        if (in_queue(before, id) && !in_queue(after, id)) continue;
        if (kept != i) live->queue[kept] = live->queue[i];
        kept++;
    }
    live->queued = kept;
}
