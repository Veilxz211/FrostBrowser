#include "net.h"
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#define QUERY "ZAWIAS1 ?phone"
#define ANSWER "ZAWIAS1 phone"

static bool stopped(const NetEnv *env) { return env->stop && *env->stop; }

static struct sockaddr_in address(struct in_addr ip, int port) {
    struct sockaddr_in a;
    memset(&a, 0, sizeof a);
    a.sin_family = AF_INET;
    a.sin_port = htons((uint16_t)port);
    a.sin_addr = ip;
    return a;
}

static int dial(const char *ip, int timeout_ms) {
    struct in_addr to;
    if (!ip[0] || !inet_aton(ip, &to)) return -1;
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return -1;
    fcntl(fd, F_SETFL, fcntl(fd, F_GETFL, 0) | O_NONBLOCK);
    struct sockaddr_in a = address(to, ZAWIAS_PORT);
    if (connect(fd, (struct sockaddr *)&a, sizeof a) == 0) return fd;
    if (errno == EINPROGRESS || errno == EWOULDBLOCK || errno == EALREADY) {
        struct pollfd p = { .fd = fd, .events = POLLOUT };
        if (poll(&p, 1, timeout_ms) > 0 && (p.revents & POLLOUT) && !(p.revents & (POLLERR | POLLHUP))) return fd;
    }
    close(fd);
    return -1;
}

static bool send_all(int fd, const char *data) {
    size_t left = strlen(data);
    while (left > 0) {
        struct pollfd p = { .fd = fd, .events = POLLOUT };
        if (poll(&p, 1, 5000) <= 0 || (p.revents & (POLLERR | POLLHUP))) return false;
        ssize_t n = send(fd, data, left > 8192 ? 8192 : left, 0);
        if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) continue;
        if (n <= 0) return false;
        data += n;
        left -= (size_t)n;
    }
    return true;
}

// Na jedno pytanie przychodzi jedna linia, więc nic po niej nie przepada.
static bool read_line(int fd, char *out, size_t size) {
    size_t n = 0;
    while (n + 1 < size) {
        struct pollfd p = { .fd = fd, .events = POLLIN };
        if (poll(&p, 1, 5000) <= 0) return false;
        ssize_t got = recv(fd, out + n, size - 1 - n, 0);
        if (got < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) continue;
        if (got <= 0) return false;
        n += (size_t)got;
        out[n] = 0;
        char *end = strchr(out, '\n');
        if (end) { *end = 0; return true; }
    }
    return false;
}

// Wysyła linię (i ją zwalnia), czyta odpowiedź.
static bool ask(int fd, char *line, Reply *reply) {
    char answer[512];
    bool ok = line && send_all(fd, line) && read_line(fd, answer, sizeof answer) && proto_reply(answer, reply);
    free(line);
    return ok;
}

static bool wait_answer(const NetEnv *env, int fd, int ms, char *ip) {
    for (int spent = 0; spent < ms && !stopped(env); spent += 100) {
        struct pollfd p = { .fd = fd, .events = POLLIN };
        if (poll(&p, 1, 100) <= 0) continue;
        char text[128];
        struct sockaddr_in from;
        socklen_t len = sizeof from;
        ssize_t n = recvfrom(fd, text, sizeof text - 1, 0, (struct sockaddr *)&from, &len);
        if (n < (ssize_t)sizeof ANSWER - 1 || memcmp(text, ANSWER, sizeof ANSWER - 1) != 0) continue;
        snprintf(ip, 16, "%s", inet_ntoa(from.sin_addr));
        return true;
    }
    return false;
}

static void query(int fd, struct in_addr to) {
    struct sockaddr_in a = address(to, ZAWIAS_PORT);
    sendto(fd, QUERY, sizeof QUERY - 1, 0, (struct sockaddr *)&a, sizeof a);
}

static bool search(const NetEnv *env, char *ip) {
    int fd = socket(AF_INET, SOCK_DGRAM, 0);
    if (fd < 0) return false;
#ifndef __3DS__
    int one = 1;
    setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &one, sizeof one);
#endif
    struct in_addr any = { .s_addr = INADDR_ANY };
    struct sockaddr_in here = address(any, ZAWIAS_PORT);  // na tym porcie słychać też wołanie telefonu
    if (bind(fd, (struct sockaddr *)&here, sizeof here) != 0) {
        here.sin_port = 0;
        bind(fd, (struct sockaddr *)&here, sizeof here);
    }
    bool found = false;
    for (int i = 0; i < 2 && !found && !stopped(env); i++) {
        query(fd, env->broadcast);
        found = wait_answer(env, fd, 500, ip);
    }
    // Niektóre routery nie przepuszczają rozgłoszeń: pytamy po kolei każdy adres w podsieci.
    uint32_t net = ntohl(env->own.s_addr) & 0xFFFFFF00u;
    for (uint32_t host = 1; host < 255 && !found && !stopped(env); host++) {
        struct in_addr to = { .s_addr = htonl(net | host) };
        if (to.s_addr != env->own.s_addr) query(fd, to);
        if (host % 16 == 0) found = wait_answer(env, fd, 100, ip);
    }
    if (!found) found = wait_answer(env, fd, 1000, ip);
    close(fd);
    return found;
}

bool net_find_phone(const NetEnv *env, const char *known, const char *manual, char *ip) {
    const char *direct[] = { known, manual };
    for (int i = 0; i < 2; i++) {
        int fd = stopped(env) ? -1 : dial(direct[i], 1000);
        if (fd < 0) continue;
        close(fd);
        snprintf(ip, 16, "%s", direct[i]);
        return true;
    }
    return env->broadcast.s_addr != 0 && search(env, ip);
}

static SyncResult talk(const NetEnv *env, State *s, void (*saved)(const State *), int fd) {
    Reply r;
    if (!ask(fd, proto_hello(s, env->kind, env->name, env->now()), &r)) return SYNC_BROKEN;
    if (!r.ok) return SYNC_UNPAIRED;
    if (r.token[0]) snprintf(s->token, sizeof s->token, "%s", r.token);
    snprintf(s->phone_name, sizeof s->phone_name, "%s", r.phone);
    snprintf(s->waiting, sizeof s->waiting, "%s", r.waiting);
    saved(s);
    if (s->cancelled[0]) {
        if (!ask(fd, proto_cancel(s->cancelled), &r) || !r.ok) return SYNC_BROKEN;
        s->cancelled[0] = 0;
        saved(s);
    }
    while (s->queued > 0) {
        if (!ask(fd, proto_end(&s->queue[0], env->icons), &r) || !r.ok) return SYNC_BROKEN;
        state_drop_first(s);
        saved(s);
    }
    if (s->active && !s->active_sent) {
        if (!ask(fd, proto_start(&s->current), &r) || !r.ok) return SYNC_BROKEN;
        s->active_sent = true;
        saved(s);
    }
    return SYNC_DONE;
}

SyncResult net_sync(const NetEnv *env, State *s, void (*saved)(const State *)) {
    char ip[16];
    if (!net_find_phone(env, s->phone_ip, s->manual_ip, ip)) return SYNC_NO_PHONE;
    int fd = dial(ip, 2000);
    if (fd < 0) return SYNC_NO_PHONE;
    snprintf(s->phone_ip, sizeof s->phone_ip, "%s", ip);
    SyncResult result = talk(env, s, saved, fd);
    close(fd);
    return result;
}
