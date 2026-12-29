#include "playlog.h"
#include <string.h>

#define APPLICATION_HIGH 0x00040000u
#define DEMO_HIGH        0x00040002u
#define LONGEST_STRETCH  (24 * 60)  // dłużej bez żadnego zdarzenia: brakuje końca, nie liczymy

typedef struct {
    PlaySummary *out;
    uint64_t self;
    uint64_t front;   // gra na wierzchu, 0 = żadna
    uint32_t since;
    uint64_t asleep;  // gra na wierzchu, gdy zamknięto klapkę
    uint64_t paused;  // gra na wierzchu, gdy przestawiano zegar
    uint32_t latest;
} Counter;

static bool is_game(uint64_t t, uint64_t self) {
    if (t == PLAYLOG_DS_TITLE) return true;
    uint32_t high = (uint32_t)(t >> 32);
    return t != self && (high == APPLICATION_HIGH || high == DEMO_HIGH);
}

static void stop(Counter *c, uint32_t at) {
    uint64_t t = c->front;
    c->front = 0;
    if (t == 0 || !is_game(t, c->self) || at < c->since || at - c->since > LONGEST_STRETCH) return;
    PlaySummary *o = c->out;
    int i = 0;
    while (i < o->count && o->titles[i].title != t) i++;
    if (i == o->count) {
        if (o->count == PLAYLOG_MAX_TITLES) return;
        o->titles[o->count++] = (TitleTime){ t, 0 };
    }
    o->titles[i].minutes += at - c->since;
    o->last_end = at;
}

static void start(Counter *c, uint64_t t, uint32_t at) {
    c->front = t;
    c->since = at;
}

size_t playlog_find_start(const PlayEvent *events, size_t n, uint32_t start_minute) {
    size_t i = n;
    while (i > 0) {
        const PlayEvent *e = &events[i - 1];
        // Przestawiony zegar: wcześniejsze zdarzenia mają inny czas, a są częścią sesji.
        if (PE_MINUTE(e) < start_minute && PE_TYPE(e) != PE_CLOCK_NEW && PE_TYPE(e) != PE_CLOCK_OLD
            && PE_TYPE(e) != PE_SHUTDOWN)  // po zawieszeniu system zapisuje wyłączenie ze starszą godziną
            break;
        i--;
    }
    return i;
}

void playlog_count(const PlayEvent *events, size_t n, uint64_t self, PlaySummary *out) {
    memset(out, 0, sizeof *out);
    Counter c = { .out = out, .self = self };
    for (size_t i = 0; i < n; i++) {
        const PlayEvent *e = &events[i];
        uint64_t t = (uint64_t)e->tid_high << 32 | e->tid_low;
        uint32_t at = PE_MINUTE(e), latest = c.latest;
        if (at > c.latest) c.latest = at;
        switch (PE_TYPE(e)) {
        case PE_APP_LAUNCH:
            stop(&c, at);
            c.asleep = c.paused = 0;
            start(&c, t, at);
            break;
        case PE_APP_EXIT:
        case PE_APP_SUSPEND:
            if (c.front == t) stop(&c, at);
            if (c.asleep == t) c.asleep = 0;
            break;
        case PE_APP_RESUME:
            if (c.front != t) { stop(&c, at); start(&c, t, at); }
            break;
        case PE_SHELL_CLOSE:
            if (c.front) { c.asleep = c.front; stop(&c, at); }
            break;
        case PE_SHELL_OPEN:
            if (c.asleep && !c.front) start(&c, c.asleep, at);
            c.asleep = 0;
            break;
        case PE_SHUTDOWN:
            stop(&c, at > latest ? at : latest);
            c.asleep = c.paused = 0;
            break;
        case PE_CLOCK_OLD:
            if (c.front) { c.paused = c.front; stop(&c, at); }
            break;
        case PE_CLOCK_NEW:
            c.latest = at;
            if (c.paused && !c.front) start(&c, c.paused, at);
            c.paused = 0;
            break;
        default:
            break;
        }
    }
    // Na końcu na wierzchu jest ta aplikacja, więc żadna gra nie zostaje otwarta.
    for (int i = 0; i < out->count; i++)  // wejścia krótsze niż minuta to pomyłki, nie gry
        if (out->titles[i].minutes == 0) { out->titles[i] = out->titles[--out->count]; i--; }
    for (int i = 1; i < out->count; i++) {
        TitleTime x = out->titles[i];
        int j = i;
        for (; j > 0 && out->titles[j - 1].minutes < x.minutes; j--) out->titles[j] = out->titles[j - 1];
        out->titles[j] = x;
    }
}
