// Czas gry z historii, którą system 3DS prowadzi sam (usługa ptm:play).
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define PLAYLOG_MAX_TITLES 24
#define PLAYLOG_DS_TITLE   0xFFFFFFFFFFFFFFFFull  // gra w trybie DS/DSi: system nie zapisuje jaka

enum {
    PE_APP_LAUNCH = 0, PE_APP_EXIT, PE_APPLET_LAUNCH, PE_APPLET_EXIT,
    PE_APP_RESUME, PE_APP_SUSPEND, PE_APPLET_RESUME, PE_APPLET_SUSPEND,
    PE_SHELL_CLOSE, PE_SHELL_OPEN, PE_SHUTDOWN, PE_CLOCK_OLD, PE_CLOCK_NEW,
};

// Ten sam układ co PtmPlayEvent w libctru: 12 bajtów.
typedef struct {
    uint32_t tid_high, tid_low;
    uint32_t info;  // bity 0-3: typ, 4-31: minuty od 2000-01-01 (czas lokalny konsoli)
} PlayEvent;

#define PE_TYPE(e)   ((e)->info & 0xF)
#define PE_MINUTE(e) ((e)->info >> 4)

typedef struct { uint64_t title; uint32_t minutes; } TitleTime;

typedef struct {
    TitleTime titles[PLAYLOG_MAX_TITLES];  // od najdłużej granej
    int       count;
    uint32_t  last_end;                    // minuta, w której skończyła się ostatnia gra; 0 = brak
} PlaySummary;

// Pierwsze zdarzenie sesji zaczętej w minucie `start`. `events` od najstarszego.
size_t playlog_find_start(const PlayEvent *events, size_t n, uint32_t start);

// Zlicza gry w zdarzeniach events[0..n). Pomija `self` (tę aplikację) i programy systemowe.
void playlog_count(const PlayEvent *events, size_t n, uint64_t self, PlaySummary *out);
