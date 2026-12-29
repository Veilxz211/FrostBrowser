#include "history.h"
#include "core/playlog.h"
#include "titles.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define TAIL 4096
_Static_assert(sizeof(PlayEvent) == sizeof(PtmPlayEvent), "układ zdarzeń PTM");

static bool all_zero(const PlayEvent *e, s32 n) {
    for (s32 i = 0; i < n; i++) if (e[i].tid_high | e[i].tid_low | e[i].info) return false;
    return true;
}

#ifdef ZAWIAS_TEST
// Emulator nie prowadzi historii gier, więc wersja testowa czyta ją z pliku.
static PlayEvent *read_log(u32 since, s32 *count) {
    (void)since;
    FILE *f = fopen("sdmc:/3ds/zawias/historia-test.bin", "rb");
    if (!f) return NULL;
    PlayEvent *e = malloc(TAIL * sizeof *e);
    *count = e ? (s32)fread(e, sizeof *e, TAIL, f) : 0;
    fclose(f);
    return e;
}
#else
// Końcówka historii; gdy sesja zaczęła się wcześniej, cała. NULL = historia niedostępna.
static PlayEvent *read_log(u32 since, s32 *count) {
    s32 start = 0, size = 0, end = 0;
    PlayEvent *e = NULL;
    srvSetBlockingPolicy(true);  // bez tego brak usługi zawiesza aplikację
    Result r = ptmPlaysInit();
    srvSetBlockingPolicy(false);
    if (R_FAILED(r)) return NULL;
    if (R_SUCCEEDED(PTMPLAYS_GetPlayHistoryStart(&start)) && R_SUCCEEDED(PTMPLAYS_GetPlayHistorySize(&size))
        && start >= 0 && size > 0 && size <= (s32)PTM_MAX_PLAY_EVENTS) {
        for (s32 n = size < TAIL ? size : TAIL; ; n = size) {
            free(e);
            e = calloc((size_t)n, sizeof *e);
            s32 from = (s32)(((u32)start + (u32)(size - n)) % PTM_MAX_PLAY_EVENTS);
            if (!e || R_FAILED(PTMPLAYS_GetPlayHistory(&end, (PtmPlayEvent *)e, from, n)) || all_zero(e, n)) {
                free(e);
                e = NULL;
                break;
            }
            *count = n;
            if (n == size || PE_MINUTE(&e[0]) < since) break;
        }
    }
    ptmPlaysExit();
    return e;
}
#endif

void history_fill(Session *x, int64_t now) {
    x->ended = now;
    x->exact = false;
    x->count = 0;
    u32 since = (u32)((x->started - EPOCH_2000) / 60);
    s32 n = 0;
    PlayEvent *log = read_log(since, &n);
    if (!log) return;
    u64 self = 0;
    APT_GetProgramID(&self);
    PlaySummary sum;
    size_t from = playlog_find_start(log, (size_t)n, since);
    playlog_count(log + from, (size_t)n - from, self, &sum);
    free(log);
    x->exact = true;
    for (int i = 0; i < sum.count && i < MAX_GAMES; i++) {
        GamePlay *g = &x->games[x->count++];
        u64 t = sum.titles[i].title;
        if (t == PLAYLOG_DS_TITLE) snprintf(g->id, sizeof g->id, "ds");
        else snprintf(g->id, sizeof g->id, "%016llX", (unsigned long long)t);
        title_name(t, g->name, sizeof g->name);
        g->seconds = sum.titles[i].minutes * 60;
    }
    // Ktoś zapomniał zakończyć: sesja kończy się z ostatnią grą, a nie następnego dnia.
    int64_t last = EPOCH_2000 + (int64_t)sum.last_end * 60;
    if (sum.last_end && last > x->started && now - last > 10 * 60) x->ended = last;
}
