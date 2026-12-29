// Stan na karcie SD: kim jest konsola, trwająca sesja i sesje czekające na wysłanie.
#pragma once
#include <stdbool.h>
#include <stdint.h>

#define MAX_GAMES 24
#define MAX_QUEUE 32

typedef struct {
    char     id[20];     // ID tytułu szesnastkowo albo "ds"
    char     name[128];  // UTF-8
    uint32_t seconds;
} GamePlay;

typedef struct {
    char     id[36];
    int64_t  started, ended;  // sekundy od 1970, zegar konsoli
    bool     exact;           // gry z historii systemu
    int      count;
    GamePlay games[MAX_GAMES];
} Session;

typedef struct {
    char    device[24];
    char    token[48];
    char    phone_ip[16], manual_ip[16], phone_name[64];
    bool    active, active_sent;
    Session current;
    int     queued;
    Session queue[MAX_QUEUE];
    char    cancelled[36];    // anulowana sesja, o której telefon jeszcze nie wie
    char    waiting[8];       // na co czeka telefon (tylko w pamięci)
} State;

void state_init(State *s, uint64_t random);           // świeży stan z nowym ID
bool state_load(State *s, const char *path);          // próbuje też kopii .tmp
bool state_save(const State *s, const char *path);    // przez plik tymczasowy
bool state_begin(State *s, int64_t now, uint64_t random);
void state_finish(State *s);                          // current -> kolejka
void state_drop_first(State *s);
void state_cancel(State *s);                          // porzuca trwającą sesję

// Wątek sieci pracuje na kopii. Przenosi do `live` to, co zmienił między `before` a `after`,
// nie ruszając tego, co w tym czasie zmienił gracz.
void state_merge(State *live, const State *before, const State *after);
