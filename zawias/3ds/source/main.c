// Zawias na 3DS: zaczyna i kończy sesję grania, resztę robi telefon.
#include "core/net.h"
#include "draw.h"
#include "history.h"
#include "titles.h"
#include <3ds.h>
#include <arpa/inet.h>
#include <malloc.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define DIR_PATH   "sdmc:/3ds/zawias"
#define STATE_PATH DIR_PATH "/stan.json"
#define SOC_BUFFER 0x100000

typedef enum { LINK_NO_WIFI, LINK_SEARCHING, LINK_OK, LINK_LOST, LINK_UNPAIRED } LinkState;
typedef enum { SCREEN_HOME, SCREEN_STARTED, SCREEN_PLAYING, SCREEN_SUMMARY, SCREEN_PHONE } Screen;

static State      live;                 // pod blokadą `lock`
static LightLock  lock;
static LightEvent wake;
static volatile bool quit, link_dirty = true;
static volatile LinkState link_state = LINK_SEARCHING;
static bool       card_error;

static int64_t clock_now(void) { return (int64_t)time(NULL); }

static u64 random64(void) {
    u64 r = 0;
    if (R_SUCCEEDED(psInit())) {
        if (R_FAILED(PS_GenerateRandomBytes(&r, sizeof r))) r = 0;
        psExit();
    }
    return r ^ svcGetSystemTick() * 0x9E3779B97F4A7C15ull ^ osGetTime();
}

static void save_live(void) { card_error = !state_save(&live, STATE_PATH); }

// ---- Wątek sieci -----------------------------------------------------------------------------

static State work, before;

static void work_saved(const State *w) {
    LightLock_Lock(&lock);
    state_merge(&live, &before, w);
    save_live();
    LightLock_Unlock(&lock);
    before = *w;
}

static bool work_left(void) {
    LightLock_Lock(&lock);
    bool left = link_dirty || live.queued > 0 || live.cancelled[0] || (live.active && !live.active_sent);
    LightLock_Unlock(&lock);
    return left;
}

static void network_thread(void *arg) {
    (void)arg;
    while (!quit) {
        if (!work_left()) { LightEvent_WaitTimeout(&wake, 1000000000ll); continue; }
        u32 wifi = 0;
        struct in_addr own = { 0 }, mask, cast = { 0 };
        bool wifi_on = R_SUCCEEDED(ACU_GetWifiStatus(&wifi)) && wifi;
        if (wifi_on && (SOCU_GetIPInfo(&own, &mask, &cast) != 0 || !own.s_addr)) {
            own.s_addr = (in_addr_t)gethostid();
            cast.s_addr = own.s_addr | htonl(0xFF);
        }
        if (!own.s_addr) {
            link_state = LINK_NO_WIFI;
            LightEvent_WaitTimeout(&wake, 1000000000ll);
            continue;
        }
        if (link_state != LINK_OK) link_state = LINK_SEARCHING;
        LightLock_Lock(&lock);
        work = live;
        LightLock_Unlock(&lock);
        before = work;
        link_dirty = false;
        NetEnv env = { .own = own, .broadcast = cast, .kind = "3ds", .name = "New 3DS",
                       .now = clock_now, .icons = title_icon, .stop = &quit };
        bool new3ds = false;
        APT_CheckNew3DS(&new3ds);
        if (!new3ds) env.name = "3DS";
        SyncResult r = net_sync(&env, &work, work_saved);
        link_state = r == SYNC_DONE ? LINK_OK : r == SYNC_UNPAIRED ? LINK_UNPAIRED : LINK_LOST;
        if (r != SYNC_DONE) {
            link_dirty = true;
            LightEvent_WaitTimeout(&wake, 3000000000ll);
        }
    }
}

// ---- Ekrany ----------------------------------------------------------------------------------

static Screen screen;
static Session shown;          // sesja na ekranie (trwająca albo właśnie zakończona)
static float  entered;         // sekundy od wejścia na ekran
static char   pressed;         // wciśnięty przycisk na ekranie
static bool   from_playing;
static float  leaving = -1;    // sekundy od „Gotowe”, gdy wynik jeszcze leci na telefon

static float smooth(float t) { t = t < 0 ? 0 : t > 1 ? 1 : t; return 1 - (1 - t) * (1 - t) * (1 - t); }

static void go(Screen s) { screen = s; entered = 0; }

static void duration(int64_t seconds, char *out, size_t size) {
    long m = (long)(seconds / 60);
    if (m < 1) snprintf(out, size, "mniej niż minuta");
    else if (m < 60) snprintf(out, size, "%ld min", m);
    else if (m % 60) snprintf(out, size, "%ld h %ld min", m / 60, m % 60);
    else snprintf(out, size, "%ld h", m / 60);
}

static int64_t played(const Session *x) {
    if (!x->exact) return x->ended - x->started;
    int64_t s = 0;
    for (int i = 0; i < x->count; i++) s += x->games[i].seconds;
    return s;
}

static void load_covers(void) {
    static u8 icon_data[ICON_BYTES] __attribute__((aligned(4)));
    for (int i = 0; i < 3 && i < shown.count; i++) {
        if (!title_icon(shown.games[i].id, icon_data))
            for (int p = 0; p < 48 * 48; p++) ((u16 *)icon_data)[p] = 0x528F;  // szarofioletowa płytka
        cover_load(i, icon_data);
    }
}

static void link_chip(float x, float y, bool phone_waiting) {
    char s[96];
    u32 c = SOFT;
    switch (link_state) {
    case LINK_OK:
        snprintf(s, sizeof s, phone_waiting ? "%.40s czeka na Ciebie" : "Połączono: %.40s", live.phone_name[0] ? live.phone_name : "telefon");
        c = GREEN;
        break;
    case LINK_NO_WIFI:   snprintf(s, sizeof s, "Brak Wi-Fi"); c = YELLOW; break;
    case LINK_SEARCHING: snprintf(s, sizeof s, "Szukam telefonu"); break;
    case LINK_UNPAIRED:  snprintf(s, sizeof s, "Telefon nie zna tej konsoli"); c = YELLOW; break;
    default:             snprintf(s, sizeof s, "Nie widzę telefonu"); c = YELLOW; break;
    }
    icon(ICON_WIFI, x, y - 1, 0.8f, c, true);
    text_fit(s, x + 25, y, 17, 330, c, LEFT);
}

static void games_list(float y, float d) {
    for (int i = 0; i < shown.count && i < 3; i++) {
        float in = smooth(entered * 2.2f - 0.25f * (float)i), x = 24 + (1 - in) * 30 + d * 3;
        char t[32];
        duration(shown.games[i].seconds, t, sizeof t);
        slab(x, y, 352, 34, 11, fade(PLUM_UP, in));
        if (in > 0.5f) cover(i, x + 4, y + 4, 26);
        float w = text(t, x + 340, y + 8, 18, fade(YELLOW, in), RIGHT);
        text_fit(shown.games[i].name, x + 40, y + 8, 18, 290 - w, fade(SHELL, in), LEFT);
        y += 39;
    }
    if (shown.count > 3) {
        char t[40];
        snprintf(t, sizeof t, "i jeszcze %d", shown.count - 3);
        text(t, 200, y - 1, 15, SOFT, CENTER);
    }
}

static void top(float d) {  // d: przesunięcie 3D dla tego oka
    char s[96], t[32];
    // Klapka: jaśniejsza płyta i zawias na dole, który łączy się z dolnym ekranem.
    slab(10 - d, 10, 380, 250, 26, PLUM);
    slab(120 - d, 232, 160, 20, 8, RED_LOW);
    slab(165 - d, 232, 70, 20, 8, RED);

    LightLock_Lock(&lock);
    bool waiting = strcmp(live.waiting, "3ds") == 0;
    int queued = live.queued;
    LightLock_Unlock(&lock);

    switch (screen) {
    case SCREEN_HOME: {
        float in = smooth(entered * 1.6f);
        icon(ICON_MARK, 34 + d * 4, 44 + (1 - in) * 14, 1.0f, 0, false);
        text("Zawias", 170 + d * 6, 58, 58, fade(SHELL, in), LEFT);
        text(waiting ? "Dobry wybór." : "Zamiast scrollowania.", 173 + d * 5, 118, 20, fade(SOFT, in), LEFT);
        link_chip(34 + d * 2, 184, waiting);
        break;
    }
    case SCREEN_STARTED: {
        float in = smooth(entered * 2);
        text("Miłej gry!", 200 + d * 6, 58 + (1 - in) * 16, 56, fade(SHELL, in), CENTER);
        bool sent = link_state == LINK_OK;
        text(sent ? "Telefon wie, że grasz." : "Czas już się liczy.", 200 + d * 4, 124, 22, fade(sent ? GREEN : SOFT, in), CENTER);
        text(sent || entered < 6 ? "Wracam do menu HOME" : "Telefon dowie się później.", 200 + d * 3, 156, 18, fade(SOFT, in), CENTER);
        break;
    }
    case SCREEN_PLAYING:
        text("Trwa sesja", 24 + d * 3, 24, 18, SOFT, LEFT);
        duration(shown.exact && shown.count ? played(&shown) : clock_now() - shown.started, t, sizeof t);
        text(t, 24 + d * 6, 42, 42, SHELL, LEFT);
        if (shown.count) games_list(100, d);
        else {
            time_t at = (time_t)shown.started;
            struct tm *tm = gmtime(&at);
            snprintf(s, sizeof s, "Zaczęta o %d:%02d", tm->tm_hour, tm->tm_min);
            text(s, 24 + d * 3, 104, 20, SOFT, LEFT);
            if (shown.exact) text("Nie widzę jeszcze żadnej gry.", 24 + d * 3, 130, 20, SOFT, LEFT);
        }
        break;
    case SCREEN_SUMMARY:
        text(shown.exact && !shown.count ? "Bez gry" : "Zagrane", 24 + d * 3, 24, 18, SOFT, LEFT);
        if (shown.exact && !shown.count) snprintf(t, sizeof t, "0 min");
        else duration(played(&shown), t, sizeof t);
        text(t, 24 + d * 6, 42, 42, SHELL, LEFT);
        if (queued == 0 && link_state == LINK_OK) {
            dot(362 + d * 4, 44, 14, GREEN);
            icon(ICON_CHECK, 351 + d * 4, 33, 0.9f, SHELL, true);
            text("zapisane na telefonie", 340 + d * 3, 35, 16, GREEN, RIGHT);
        } else {
            text(link_state == LINK_SEARCHING || link_state == LINK_OK ? "wysyłam" : "wyślę później", 372 + d * 3, 35, 16, YELLOW, RIGHT);
        }
        games_list(100, d);
        break;
    case SCREEN_PHONE:
        text("Telefon", 24 + d * 3, 24, 34, SHELL, LEFT);
        link_chip(24 + d * 2, 72, false);
        LightLock_Lock(&lock);
        snprintf(s, sizeof s, "Adres: %s", live.manual_ip[0] ? live.manual_ip : live.phone_ip[0] ? live.phone_ip : "jeszcze nieznany");
        LightLock_Unlock(&lock);
        text(s, 24, 104, 18, SOFT, LEFT);
        if (queued) {
            snprintf(s, sizeof s, queued == 1 ? "%d sesja czeka na wysłanie" : queued < 5 ? "%d sesje czekają na wysłanie" : "%d sesji czeka na wysłanie", queued);
            text(s, 24, 130, 18, YELLOW, LEFT);
        }
        text("Oba urządzenia muszą być w tej samej sieci.", 24, 168, 16, SOFT, LEFT);
        text("Adres telefonu pokazuje Zawias w Ustawieniach.", 24, 188, 16, SOFT, LEFT);
        break;
    }
    if (card_error) text("Nie mogę zapisać na karcie SD!", 200, 212, 16, YELLOW, CENTER);
}

typedef struct { char key; const char *label; float x, y, w, h, px; } Button;

static int buttons(Button *b) {
    int n = 0;
#define ADD(...) b[n++] = (Button){ __VA_ARGS__ }
    switch (screen) {
    case SCREEN_HOME:
        ADD('A', "Gram", 14, 26, 292, 128, 52);
        ADD('Y', "Telefon", 14, 166, 142, 52, 21);
        ADD('B', "Wyjdź", 164, 166, 142, 52, 21);
        break;
    case SCREEN_STARTED:
        ADD('A', "Do menu HOME", 14, 26, 292, 128, 34);
        break;
    case SCREEN_PLAYING:
        ADD('A', "Skończyłem", 14, 26, 292, 128, 40);
        ADD('B', "Gram dalej", 14, 166, 142, 52, 21);
        ADD('Y', "Telefon", 164, 166, 142, 52, 21);
        break;
    case SCREEN_SUMMARY:
        ADD('A', leaving >= 0 ? "Wysyłam" : "Gotowe", 14, 26, 292, 128, 46);
        break;
    case SCREEN_PHONE:
        ADD('A', "Szukaj ponownie", 14, 26, 292, 84, 32);
        ADD('X', live.manual_ip[0] ? "Zmień adres" : "Wpisz adres", 14, 118, 292, 48, 21);
        ADD('B', "Wstecz", 14, 172, live.active ? 142 : 292, 48, 21);
        if (live.active) ADD('Y', "Anuluj sesję", 164, 172, 142, 48, 21);
        break;
    }
#undef ADD
    return n;
}

static void bottom(void) {
    slab(120, -12, 80, 20, 8, RED_LOW);
    slab(143, -12, 34, 20, 8, RED);
    Button b[4];
    int n = buttons(b);
    for (int i = 0; i < n; i++) {
        float in = smooth(entered * 3 - 0.3f * (float)i);
        key_button(b[i].key, b[i].label, b[i].x, b[i].y + (1 - in) * 24, b[i].w, b[i].h, b[i].px, pressed == b[i].key ? 1 : 0);
    }
}

// ---- Działania -------------------------------------------------------------------------------

static void poke_network(void) { link_dirty = true; LightEvent_Signal(&wake); }

static void ask_address(void) {
    SwkbdState kb;
    char ip[16];
    struct in_addr check;
    swkbdInit(&kb, SWKBD_TYPE_NUMPAD, 2, 15);
    swkbdSetNumpadKeys(&kb, L'.', 0);
    swkbdSetHintText(&kb, "np. 192.168.1.20");
    swkbdSetButton(&kb, SWKBD_BUTTON_LEFT, "Anuluj", false);
    swkbdSetButton(&kb, SWKBD_BUTTON_RIGHT, "Zapisz", true);
    swkbdSetInitialText(&kb, live.manual_ip);
    if (swkbdInputText(&kb, ip, sizeof ip) != SWKBD_BUTTON_RIGHT) return;
    if (ip[0] && !inet_aton(ip, &check)) return;
    LightLock_Lock(&lock);
    snprintf(live.manual_ip, sizeof live.manual_ip, "%s", ip);
    if (ip[0]) live.phone_ip[0] = 0;  // wpisany adres ma pierwszeństwo przed zapamiętanym
    save_live();
    LightLock_Unlock(&lock);
    poke_network();
}

static void finish_session(void) {
    LightLock_Lock(&lock);
    if (live.active) {
        history_fill(&live.current, clock_now());
        shown = live.current;
        state_finish(&live);
        save_live();
    }
    LightLock_Unlock(&lock);
    load_covers();
    poke_network();
    go(SCREEN_SUMMARY);
}

// Zwraca false, gdy aplikacja ma się zamknąć.
static bool act(char key) {
    switch (screen) {
    case SCREEN_HOME:
        if (key == 'A') {
            LightLock_Lock(&lock);
            state_begin(&live, clock_now(), random64());
            save_live();
            LightLock_Unlock(&lock);
            poke_network();
            go(SCREEN_STARTED);
        } else if (key == 'Y') { from_playing = false; go(SCREEN_PHONE); }
        else if (key == 'B') return false;
        break;
    case SCREEN_STARTED:
        if (key == 'A') return false;
        break;
    case SCREEN_PLAYING:
        if (key == 'A') finish_session();
        else if (key == 'Y') { from_playing = true; go(SCREEN_PHONE); }
        else if (key == 'B') return false;
        break;
    case SCREEN_SUMMARY:
        if (key != 'A' || leaving >= 0) break;
        if (link_state == LINK_NO_WIFI || !live.queued) return false;
        leaving = 0;
        break;
    case SCREEN_PHONE:
        if (key == 'A') { link_state = LINK_SEARCHING; poke_network(); }
        else if (key == 'X') ask_address();
        else if (key == 'B') go(from_playing && live.active ? SCREEN_PLAYING : SCREEN_HOME);
        else if (key == 'Y' && live.active) {
            LightLock_Lock(&lock);
            state_cancel(&live);
            save_live();
            LightLock_Unlock(&lock);
            poke_network();
            go(SCREEN_HOME);
        }
        break;
    }
    return true;
}

static bool input(void) {
    static char touched;
    hidScanInput();
    u32 down = hidKeysDown(), held = hidKeysHeld();
    touchPosition p;
    hidTouchRead(&p);
    Button b[4];
    int n = buttons(b);
    pressed = 0;
    for (int i = 0; i < n; i++) {
        u32 mask = b[i].key == 'A' ? KEY_A : b[i].key == 'B' ? KEY_B : b[i].key == 'X' ? KEY_X : KEY_Y;
        bool over = (held & KEY_TOUCH) && p.px >= b[i].x && p.px < b[i].x + b[i].w && p.py >= b[i].y && p.py < b[i].y + b[i].h;
        if (over && (down & KEY_TOUCH)) touched = b[i].key;
        if ((held & mask) || (over && touched == b[i].key)) pressed = b[i].key;
        if (down & mask) return act(b[i].key);
    }
    static char under;  // przycisk pod rysikiem w poprzedniej klatce; działa przy puszczeniu
    if (hidKeysUp() & KEY_TOUCH) {
        char k = under == touched ? touched : 0;
        touched = under = 0;
        if (k) return act(k);
    } else under = pressed;
    return true;
}

int main(void) {
    gfxInitDefault();
    gfxSet3D(true);
    C3D_Init(C3D_DEFAULT_CMDBUF_SIZE);
    C2D_Init(C2D_DEFAULT_MAX_OBJECTS);
    C2D_Prepare();
    C3D_RenderTarget *eye[2] = { C2D_CreateScreenTarget(GFX_TOP, GFX_LEFT), C2D_CreateScreenTarget(GFX_TOP, GFX_RIGHT) };
    C3D_RenderTarget *low = C2D_CreateScreenTarget(GFX_BOTTOM, GFX_LEFT);
    if (!draw_init()) svcBreak(USERBREAK_PANIC);

    LightLock_Init(&lock);
    LightEvent_Init(&wake, RESET_ONESHOT);
    mkdir("sdmc:/3ds", 0777);
    mkdir(DIR_PATH, 0777);
    if (!state_load(&live, STATE_PATH)) { state_init(&live, random64()); save_live(); }

    u32 *soc = memalign(0x1000, SOC_BUFFER);
    bool net = soc && R_SUCCEEDED(acInit()) && R_SUCCEEDED(socInit(soc, SOC_BUFFER));
    Thread worker = NULL;
    if (net) {
        s32 prio = 0x30;
        svcGetThreadPriority(&prio, CUR_THREAD_HANDLE);
        worker = threadCreate(network_thread, NULL, 64 * 1024, prio + 1, -2, false);
    } else link_state = LINK_NO_WIFI;

    if (live.active) {
        shown = live.current;
        history_fill(&shown, clock_now());
        load_covers();
        go(SCREEN_PLAYING);
    }

    u64 last = osGetTime();
    while (aptMainLoop()) {
        u64 now = osGetTime();
        float dt = (float)(now - last) / 1000.0f;
        entered += dt;
        last = now;
        if (!input()) break;
        if (screen == SCREEN_STARTED && entered > 2.2f && live.active_sent) break;  // telefon wie: wracamy do HOME

        if (leaving >= 0) {
            leaving += dt;
            if (!live.queued || leaving > 7) break;  // reszta poleci przy następnym włączeniu
        }

        float slider = osGet3DSliderState();
        draw_begin();
        C3D_FrameBegin(C3D_FRAME_SYNCDRAW);
        for (int i = 0; i < 2; i++) {
            if (i == 1 && slider <= 0) break;
            C2D_TargetClear(eye[i], PLUM_LOW);
            C2D_SceneBegin(eye[i]);
            top((i ? -1 : 1) * slider);
        }
        C2D_TargetClear(low, PLUM);
        C2D_SceneBegin(low);
        bottom();
        C3D_FrameEnd(0);
    }

    quit = true;
    LightEvent_Signal(&wake);
    if (worker) { threadJoin(worker, U64_MAX); threadFree(worker); }
    if (net) { socExit(); acExit(); }
    free(soc);
    draw_exit();
    C2D_Fini();
    C3D_Fini();
    gfxExit();
    return 0;
}
