// Testy rdzenia na komputerze: make test
#include "../source/core/net.h"
#include "../source/core/playlog.h"
#include <arpa/inet.h>
#include <jansson.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static int failed, checks;
#define CHECK(x) do { checks++; if (!(x)) { failed++; printf("BŁĄD %s:%d  %s\n", __func__, __LINE__, #x); } } while (0)

#define OOT  0x0004000000033500ull
#define ACNL 0x0004000000086400ull
#define SELF 0x000400000ABCDE00ull
#define HOME 0x0004003000009802ull
#define NONE 0xFFFFFFFFFFFFFFFFull
#define EV(type, t, min) { (uint32_t)((uint64_t)(t) >> 32), (uint32_t)(t), (uint32_t)(min) << 4 | (type) }
#define N(a) (sizeof(a) / sizeof *(a))

static void simple_session(void) {
    PlayEvent e[] = {
        EV(PE_APP_LAUNCH, ACNL, 50), EV(PE_APP_EXIT, ACNL, 90),         // przed sesją
        EV(PE_APP_LAUNCH, SELF, 99), EV(PE_APP_EXIT, SELF, 100),
        EV(PE_APPLET_RESUME, HOME, 100), EV(PE_APP_LAUNCH, OOT, 101), EV(PE_APP_EXIT, OOT, 148),
        EV(PE_APP_LAUNCH, ACNL, 149), EV(PE_APP_EXIT, ACNL, 161), EV(PE_APP_LAUNCH, SELF, 162),
    };
    size_t at = playlog_find_start(e, N(e), 100);
    CHECK(at == 3);
    PlaySummary s;
    playlog_count(e + at, N(e) - at, SELF, &s);
    CHECK(s.count == 2 && s.titles[0].title == OOT && s.titles[0].minutes == 47);
    CHECK(s.titles[1].title == ACNL && s.titles[1].minutes == 12 && s.last_end == 161);
}

static void sleep_and_home(void) {
    PlayEvent e[] = {
        EV(PE_APP_LAUNCH, OOT, 0), EV(PE_SHELL_CLOSE, NONE, 10), EV(PE_SHELL_OPEN, NONE, 70),   // spał godzinę
        EV(PE_APP_SUSPEND, OOT, 80), EV(PE_APPLET_RESUME, HOME, 80),
        EV(PE_SHELL_CLOSE, NONE, 85), EV(PE_SHELL_OPEN, NONE, 95),                               // uśpiony w HOME
        EV(PE_APP_RESUME, OOT, 100), EV(PE_APP_EXIT, OOT, 105),
    };
    PlaySummary s;
    playlog_count(e, N(e), SELF, &s);
    CHECK(s.count == 1 && s.titles[0].minutes == 10 + 10 + 5);
}

static void crash_and_clock(void) {
    PlayEvent crash[] = {
        EV(PE_APP_LAUNCH, OOT, 100), EV(PE_SHELL_CLOSE, NONE, 130), EV(PE_SHELL_OPEN, NONE, 131),
        EV(PE_SHUTDOWN, NONE, 128),                       // zawieszenie: wyłączenie ze starszą godziną
        EV(PE_APPLET_LAUNCH, HOME, 140), EV(PE_APP_LAUNCH, ACNL, 141), EV(PE_APP_EXIT, ACNL, 151),
    };
    PlaySummary s;
    playlog_count(crash, N(crash), SELF, &s);
    CHECK(s.count == 2 && s.titles[0].title == OOT && s.titles[0].minutes == 30 && s.titles[1].minutes == 10);
    CHECK(playlog_find_start(crash, N(crash), 100) == 0);

    PlayEvent clock[] = {
        EV(PE_APP_EXIT, ACNL, 90), EV(PE_APP_LAUNCH, OOT, 100), EV(PE_CLOCK_OLD, NONE, 110),
        EV(PE_CLOCK_NEW, NONE, 170), EV(PE_APP_EXIT, OOT, 180),
    };
    playlog_count(clock, N(clock), SELF, &s);
    CHECK(s.count == 1 && s.titles[0].minutes == 20);
    CHECK(playlog_find_start(clock, N(clock), 100) == 1);
}

static void odd_logs(void) {
    PlaySummary s;
    playlog_count(NULL, 0, SELF, &s);
    CHECK(s.count == 0 && s.last_end == 0);
    PlayEvent ds[] = {
        EV(PE_APP_LAUNCH, NONE, 10), EV(PE_APP_EXIT, NONE, 40),
        EV(PE_APP_LAUNCH, 0x0004001000022000ull, 41), EV(PE_APP_EXIT, 0x0004001000022000ull, 50),  // ustawienia konsoli
        EV(PE_APP_LAUNCH, OOT, 51), EV(PE_APP_EXIT, OOT, 51),                                      // pomyłka
    };
    playlog_count(ds, N(ds), SELF, &s);
    CHECK(s.count == 1 && s.titles[0].title == PLAYLOG_DS_TITLE && s.titles[0].minutes == 30);
    PlayEvent hole[] = { EV(PE_APP_LAUNCH, OOT, 10), EV(PE_APP_LAUNCH, ACNL, 5000), EV(PE_APP_EXIT, ACNL, 5005) };
    playlog_count(hole, N(hole), SELF, &s);               // brak końca: nie wymyślamy 83 godzin
    CHECK(s.count == 1 && s.titles[0].title == ACNL && s.titles[0].minutes == 5);
    PlayEvent many[80];
    for (int i = 0; i < 40; i++) {
        PlayEvent a = EV(PE_APP_LAUNCH, OOT + (uint64_t)i * 256, i * 10), b = EV(PE_APP_EXIT, OOT + (uint64_t)i * 256, i * 10 + 5);
        many[2 * i] = a; many[2 * i + 1] = b;
    }
    playlog_count(many, 80, SELF, &s);
    CHECK(s.count == PLAYLOG_MAX_TITLES);
}

static State a, b;
static char path[] = "/tmp/zawias-test-XXXXXX";

static void state_roundtrip(void) {
    state_init(&a, 0x1234);
    CHECK(strcmp(a.device, "3ds-0000000000001234") == 0);
    CHECK(state_begin(&a, 1000, 7) && !state_begin(&a, 1001, 8));
    a.current.ended = 2000; a.current.exact = true; a.current.count = 1;
    strcpy(a.current.games[0].id, "0004000000033500");
    strcpy(a.current.games[0].name, "Zażółć \"gęślą\" \\ jaźń ゼルダ");
    a.current.games[0].seconds = 2820;
    state_finish(&a);
    state_begin(&a, 3000, 9);
    CHECK(state_save(&a, path) && state_save(&a, path) && state_load(&b, path));
    CHECK(b.queued == 1 && b.active && strcmp(b.queue[0].games[0].name, a.queue[0].games[0].name) == 0);
    CHECK(b.queue[0].ended == 2000 && b.queue[0].exact && strcmp(b.current.id, a.current.id) == 0);
    // Prąd zniknął między usunięciem starego pliku a zmianą nazwy nowego.
    char tmp[64]; snprintf(tmp, sizeof tmp, "%s.tmp", path);
    rename(path, tmp);
    CHECK(state_load(&b, path) && b.queued == 1);
    remove(tmp);
    CHECK(!state_load(&b, path));
    FILE *f = fopen(path, "w"); fputs("{\"device\": ", f); fclose(f);
    CHECK(!state_load(&b, path));
    remove(path);
    for (int i = 0; i < MAX_QUEUE + 5; i++) { a.active = false; state_begin(&a, i, (uint64_t)i); state_finish(&a); }
    CHECK(a.queued == MAX_QUEUE && a.queue[MAX_QUEUE - 1].started == MAX_QUEUE + 4);
}

static State live, before, after;
static void merging(void) {
    state_init(&live, 1);
    state_begin(&live, 10, 1); state_finish(&live);
    state_begin(&live, 20, 2);
    before = live; after = live;
    state_finish(&live);                                    // gracz skończył, gdy sieć wysyłała
    state_drop_first(&after); after.active_sent = true; strcpy(after.token, "t");
    state_merge(&live, &before, &after);
    CHECK(live.queued == 1 && live.queue[0].started == 20 && !live.active && !live.cancelled[0] && live.token[0] == 't');

    state_init(&live, 1);
    state_begin(&live, 30, 3);
    before = live; after = live; after.active_sent = true;
    state_cancel(&live);                                    // gracz anulował, a start właśnie doszedł
    CHECK(!live.cancelled[0]);
    state_merge(&live, &before, &after);
    CHECK(strcmp(live.cancelled, before.current.id) == 0);
    before = live; after = live; after.cancelled[0] = 0;
    state_merge(&live, &before, &after);
    CHECK(!live.cancelled[0]);
}

// Atrapa telefonu: odpowiada i zapisuje linie.
static char got[16][16384];
static int lines, listener, drop_after = -1;
static void *phone(void *_) {
    (void)_;
    for (;;) {
        int fd = accept(listener, NULL, NULL);
        if (fd < 0) return NULL;
        FILE *f = fdopen(fd, "r+");
        static char line[16384];
        while (fgets(line, sizeof line, f)) {
            if (lines == drop_after) break;
            strcpy(got[lines++], line);
            const char *r = strstr(line, "hello") ? "{\"ok\":true,\"token\":\"tajny\",\"phone\":\"Telefon\",\"waiting\":\"3ds\"}\n" : "{\"ok\":true}\n";
            send(fd, r, strlen(r), MSG_NOSIGNAL);
        }
        fclose(f);
    }
}
static int64_t clock_now(void) { return 5000; }
static int saves;
static void saved(const State *s) { (void)s; saves++; }
static bool icon(const char *id, uint8_t *out) { memset(out, 0xAB, ICON_BYTES); return id[0] == '0'; }

static void network(void) {
    listener = socket(AF_INET, SOCK_STREAM, 0);
    int one = 1; setsockopt(listener, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
    struct sockaddr_in at = { .sin_family = AF_INET, .sin_port = htons(ZAWIAS_PORT), .sin_addr.s_addr = htonl(INADDR_LOOPBACK) };
    CHECK(bind(listener, (struct sockaddr *)&at, sizeof at) == 0 && listen(listener, 4) == 0);
    pthread_t t; pthread_create(&t, NULL, phone, NULL);

    NetEnv env = { .kind = "3ds", .name = "New 3DS", .now = clock_now, .icons = icon };
    state_init(&a, 1);
    CHECK(net_sync(&env, &a, saved) == SYNC_NO_PHONE);
    strcpy(a.manual_ip, "127.0.0.1");
    state_begin(&a, 4000, 5);
    CHECK(net_sync(&env, &a, saved) == SYNC_DONE);
    CHECK(lines == 2 && a.active_sent && strcmp(a.token, "tajny") == 0 && strcmp(a.phone_ip, "127.0.0.1") == 0);
    CHECK(strstr(got[1], "\"start\"") && strstr(got[1], "\"started\":4000"));
    a.current.ended = 4900; a.current.exact = true; a.current.count = 1;
    strcpy(a.current.games[0].id, "0004000000033500"); strcpy(a.current.games[0].name, "Ocarina of Time 3D"); a.current.games[0].seconds = 780;
    state_finish(&a);
    drop_after = lines + 1;                                 // telefon znika po powitaniu
    CHECK(net_sync(&env, &a, saved) == SYNC_BROKEN && a.queued == 1);
    drop_after = -1;
    CHECK(net_sync(&env, &a, saved) == SYNC_DONE && a.queued == 0);
    json_t *j = json_loads(got[lines - 1], 0, NULL);
    json_t *g = json_array_get(json_object_get(j, "games"), 0);
    CHECK(json_integer_value(json_object_get(g, "seconds")) == 780);
    CHECK(json_string_length(json_object_get(g, "icon")) == ICON_BYTES / 3 * 4);
    json_decref(j);
    shutdown(listener, SHUT_RDWR); close(listener);
    pthread_join(t, NULL);
}

int main(void) {
    close(mkstemp(path)); remove(path);
    simple_session(); sleep_and_home(); crash_and_clock(); odd_logs(); state_roundtrip(); merging(); network();
    printf("%d sprawdzeń, %d błędów\n", checks, failed);
    return failed != 0;
}
