// Szukanie telefonu i wysyłanie sesji. Zwykłe gniazda, więc działa też w testach na komputerze.
#pragma once
#include "proto.h"
#include <netinet/in.h>

#define ZAWIAS_PORT 48653

typedef struct {
    struct in_addr own, broadcast;  // broadcast.s_addr == 0: pomiń szukanie w sieci
    const char *kind, *name;
    int64_t (*now)(void);
    IconLoader icons;
    volatile bool *stop;            // true: przerwij szukanie
} NetEnv;

typedef enum { SYNC_DONE, SYNC_NO_PHONE, SYNC_UNPAIRED, SYNC_BROKEN } SyncResult;

// Znajduje telefon, wpisuje jego adres do `ip` (16 bajtów). `known` i `manual` mogą być puste.
bool net_find_phone(const NetEnv *env, const char *known, const char *manual, char *ip);

// Wysyła wszystko, co czeka w `s`. Po każdej potwierdzonej wiadomości woła `saved`, żeby zapisać stan.
SyncResult net_sync(const NetEnv *env, State *s, void (*saved)(const State *));
