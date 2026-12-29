// "Which mod is slow" (the game's pause menu): while the player looks at the colony for some seconds, a timer
// notes every few milliseconds where the game's main thread is, and afterwards the notes are counted per mod.
//
// The timer runs on that thread's own processor time, so a waiting thread is not looked at. Its signal handler
// only copies return addresses up the frame pointers; nothing is stopped and nothing is looked up until the
// end. Measured on a moto g04 with 63 mods: no difference in fps, shares right to about one percent.
//
// A sample belongs to the first library, from the innermost call up, that is not part of RimWorld itself.
#define _GNU_SOURCE
#include "clrwatch.h"

#include <errno.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <time.h>
#include <ucontext.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RimDroid/clr", __VA_ARGS__)
#else
#define LOGI(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif
#ifndef sigev_notify_thread_id
#define sigev_notify_thread_id _sigev_un._tid
#endif

#define EXPORT __attribute__((visibility("default")))

enum {
    EVERY_US = 4000,            // of the thread's processor time
    DEPTH = 120,                // calls per sample
    ROOM = 1 << 20,             // words for all samples together: more than a minute of deep calls
    HELD_MAX_S = 300,           // held longer than this = given up
    LIBRARIES = 1024,
    NAME = 256,
    KNOWN = 1 << 15,            // addresses remembered while counting
};

static rd_watch_library_fn g_names;

// IDLE -> RUNNING (start) -> COUNTING (stop) -> IDLE, or DONE while the text waits for a bigger buffer.
enum { IDLE, RUNNING, COUNTING, DONE };
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;   // guards everything the handler doesn't use
static int g_state = IDLE;
static int g_held;
static time_t g_held_since;
static timer_t g_timer;
static char* g_rest;            // the names given to start, one per line
static char* g_text;            // the last result
static int g_text_length;

// What the handler uses. It only runs on the watched thread, and stop waits until it has left.
static uint64_t* g_samples;     // per sample: number of addresses, then the addresses, innermost first
static atomic_long g_used;
static atomic_int g_on, g_inside;
static uintptr_t g_stack_low, g_stack_top;

static void on_tick(int sig, siginfo_t* info, void* context) {
    (void)sig; (void)info;
    int saved = errno;
    atomic_fetch_add(&g_inside, 1);
    long at = atomic_load_explicit(&g_used, memory_order_relaxed);
    if (atomic_load(&g_on) && at + DEPTH + 4 <= ROOM) {
        const ucontext_t* c = context;
        uint64_t* out = g_samples + at;
        long n = 1;
        uintptr_t frame, stack;
#if defined(__aarch64__)
        frame = c->uc_mcontext.regs[29];
        stack = c->uc_mcontext.sp;
        out[n++] = c->uc_mcontext.pc;
        out[n++] = c->uc_mcontext.regs[30];   // a small function that keeps no frame of its own
#else
        frame = (uintptr_t)c->uc_mcontext.gregs[REG_RBP];
        stack = (uintptr_t)c->uc_mcontext.gregs[REG_RSP];
        out[n++] = (uint64_t)c->uc_mcontext.gregs[REG_RIP];
#endif
        // Between the stack pointer and the top of the stack everything can be read. Somewhere else (another
        // signal's own stack) only the innermost address counts.
        if (stack >= g_stack_low && stack < g_stack_top) {
            uintptr_t low = stack;
            for (int depth = 0; depth < DEPTH; depth++) {
                if (frame < low || frame + 16 > g_stack_top || (frame & 7)) break;
                uintptr_t next = ((const uintptr_t*)frame)[0], back = ((const uintptr_t*)frame)[1];
                if (back < 4096) break;
                out[n++] = back;
                if (next <= frame) break;
                frame = next;
            }
        }
        out[0] = (uint64_t)(n - 1);
        atomic_store_explicit(&g_used, at + n, memory_order_relaxed);
    }
    atomic_fetch_sub(&g_inside, 1);
    errno = saved;
}

static time_t now_s(void) {
    struct timespec t;
    clock_gettime(CLOCK_BOOTTIME, &t);
    return t.tv_sec;
}

static int set_timer(long us) {
    struct itimerspec t = {{us / 1000000, us % 1000000 * 1000}, {us / 1000000, us % 1000000 * 1000}};
    return timer_settime(g_timer, 0, &t, NULL);
}

// The handler stays in place for good: a last signal can still be on its way after the timer is gone, and
// without a handler it would end the game.
static int take_signal(void) {
    struct sigaction old, mine;
    if (sigaction(SIGPROF, NULL, &old)) return 0;
    if ((old.sa_flags & SA_SIGINFO) ? old.sa_sigaction == on_tick : 0) return 1;
    if ((old.sa_flags & SA_SIGINFO) || (old.sa_handler != SIG_DFL && old.sa_handler != SIG_IGN)) return 0;   // somebody else's
    memset(&mine, 0, sizeof mine);
    mine.sa_sigaction = on_tick;
    mine.sa_flags = SA_SIGINFO | SA_RESTART | SA_ONSTACK;
    sigfillset(&mine.sa_mask);
    return sigaction(SIGPROF, &mine, NULL) == 0;
}

// With the lock held.
static void end_timer(void) {
    atomic_store(&g_on, 0);
    timer_delete(g_timer);
    while (atomic_load(&g_inside)) usleep(200);
}

static void let_go(void) {
    if (g_samples) { munmap(g_samples, ROOM * sizeof(uint64_t)); g_samples = NULL; }
    free(g_rest); g_rest = NULL;
}

static int given_up(void) { return g_held && now_s() - g_held_since > HELD_MAX_S; }

void rd_watch_set_names(rd_watch_library_fn names) { g_names = names; }

// 1 = this phone can watch in this start.
EXPORT int rd_clr_watch_ready(void) { return g_names && take_signal(); }

// Begins to watch the thread that calls it. "rest": the libraries that are RimWorld itself, UTF-8, one name per
// line without ".dll" (.NET's own always are). 0 = running, -1 = already running, -2 = can't.
EXPORT int rd_clr_watch_start(const char* rest) {
    if (!rd_clr_watch_ready()) return -2;
    pthread_mutex_lock(&g_lock);
    int result = -2;
    if (g_state == RUNNING && given_up()) { end_timer(); let_go(); g_state = IDLE; }   // forgotten by its page
    if (g_state == RUNNING || g_state == COUNTING) { result = -1; goto out; }
    free(g_text); g_text = NULL;
    g_state = IDLE;

    pthread_attr_t a;
    void* low;
    size_t size;
    if (pthread_getattr_np(pthread_self(), &a)) goto out;
    int known = pthread_attr_getstack(&a, &low, &size);
    pthread_attr_destroy(&a);
    if (known) goto out;
    g_stack_low = (uintptr_t)low;
    g_stack_top = (uintptr_t)low + size;

    void* room = mmap(NULL, ROOM * sizeof(uint64_t), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (room == MAP_FAILED) goto out;
    g_samples = room;
    g_rest = strdup(rest ? rest : "");
    atomic_store(&g_used, 0);
    g_held = 0;

    struct sigevent e;
    memset(&e, 0, sizeof e);
    e.sigev_notify = SIGEV_THREAD_ID;
    e.sigev_signo = SIGPROF;
    e.sigev_notify_thread_id = (int)syscall(SYS_gettid);
    if (!g_rest || timer_create(CLOCK_THREAD_CPUTIME_ID, &e, &g_timer)) { let_go(); goto out; }
    atomic_store(&g_on, 1);
    if (set_timer(EVERY_US)) { end_timer(); let_go(); goto out; }
    g_state = RUNNING;
    result = 0;
out:
    pthread_mutex_unlock(&g_lock);
    return result;
}

// 1 = don't count for now (another page is open), 0 = go on. After five minutes held it doesn't go on any more.
EXPORT void rd_clr_watch_hold(int on) {
    pthread_mutex_lock(&g_lock);
    if (g_state == RUNNING && on && !g_held) {
        g_held = 1;
        g_held_since = now_s();
        atomic_store(&g_on, 0);
        set_timer(0);
    } else if (g_state == RUNNING && !on && g_held && !given_up()) {
        g_held = 0;
        atomic_store(&g_on, 1);
        set_timer(EVERY_US);
    }
    pthread_mutex_unlock(&g_lock);
}

// ---- counting -------------------------------------------------------------------------------------------------

typedef struct { char name[NAME]; int rest; long samples; } library;
typedef struct { uint64_t address; int library; } known_address;   // library + 2: 0 = empty, 1 = no C# there

static int is_line_of(const char* lines, const char* name) {
    size_t length = strlen(name);
    for (const char* p = lines; *p;) {
        const char* end = strchr(p, '\n');
        size_t n = end ? (size_t)(end - p) : strlen(p);
        size_t shown = n && p[n - 1] == '\r' ? n - 1 : n;
        if (shown == length && !memcmp(p, name, length)) return 1;
        p += n + (end != NULL);
    }
    return 0;
}

static int starts(const char* name, const char* with) { return !strncmp(name, with, strlen(with)); }

static int is_dotnet(const char* name) {
    return !strcmp(name, "System") || starts(name, "System.") || starts(name, "Microsoft.") || !strcmp(name, "mscorlib") ||
           !strcmp(name, "netstandard") || starts(name, "Anonymously Hosted");
}

// Index of the library at this address, -1 = no compiled C# there.
static int library_at(uint64_t address, library* all, int* count) {
    char name[NAME];
    int n = g_names((const void*)(uintptr_t)address, name, sizeof name);
    if (n <= 0) return -1;
    name[sizeof name - 1] = 0;
    for (char* p = name; *p; p++) if (*p == '\t' || *p == '\n' || *p == '\r') *p = ' ';
    for (int i = 0; i < *count; i++) if (!strcmp(all[i].name, name)) return i;
    if (*count == LIBRARIES) return -1;
    library* l = &all[*count];
    memcpy(l->name, name, sizeof name);
    l->rest = is_dotnet(name) || is_line_of(g_rest, name);
    l->samples = 0;
    return (*count)++;
}

static int by_samples(const void* a, const void* b) {
    long x = ((const library*)a)->samples, y = ((const library*)b)->samples;
    return x < y ? 1 : x > y ? -1 : 0;
}

static char* count_samples(long used, int* length) {
    library* all = calloc(LIBRARIES, sizeof *all);
    known_address* known = calloc(KNOWN, sizeof *known);
    char* text = NULL;
    int count = 0, kept = 0;
    long total = 0, rest = 0, unnamed = 0;
    if (!all || !known) goto out;
    for (long i = 0; i < used;) {
        long n = (long)g_samples[i];
        if (n <= 0 || i + 1 + n > used) break;
        int found = -1, named = 0;
        for (long k = 0; k < n && found < 0; k++) {
            uint64_t address = g_samples[i + 1 + k] - (k ? 1 : 0);   // a return address: the call is just before it
            uint32_t slot = (uint32_t)((address * 0x9E3779B97F4A7C15ull) >> 49);
            int l;
            while (known[slot].library && known[slot].address != address) slot = (slot + 1) & (KNOWN - 1);
            if (known[slot].library) l = known[slot].library - 2;
            else {
                l = library_at(address, all, &count);
                if (kept < KNOWN * 3 / 4) { known[slot].address = address; known[slot].library = l + 2; kept++; }
            }
            if (l < 0) continue;
            named = 1;
            if (!all[l].rest) found = l;
        }
        if (found >= 0) all[found].samples++;
        else { rest++; unnamed += !named; }
        total++;
        i += 1 + n;
    }
    qsort(all, (size_t)count, sizeof *all, by_samples);
    int mods = 0;
    while (mods < count && all[mods].samples) mods++;
    size_t room = (size_t)(mods + 1) * (NAME + 24);
    text = malloc(room);
    if (!text) goto out;
    int at = snprintf(text, room, "*\t%ld\n", rest);
    for (int i = 0; i < mods; i++) at += snprintf(text + at, room - (size_t)at, "%s\t%ld\n", all[i].name, all[i].samples);
    *length = at;
    LOGI("watch: %ld samples, %d libraries met, %d of mods, %ld without any C#", total, count, mods, unnamed);
out:
    free(all);
    free(known);
    return text;
}

// Ends the watching and gives the result: UTF-8, one line per library, "name<TAB>samples"; "*" = RimWorld itself and
// what has no name. Returns the text's length (a closing 0 follows if there is room); if that is more than "size",
// nothing was copied and the next call gives the same text. -1 = nothing was running, or it failed. NULL and 0 = throw it away.
// Looks up thousands of addresses, so not on the main thread. It must be a thread that .NET knows.
EXPORT int rd_clr_watch_stop(char* buf, int size) {
    int away = !buf || size <= 0, result = -1;
    pthread_mutex_lock(&g_lock);
    if (g_state == RUNNING) {
        end_timer();
        if (away) { let_go(); g_state = IDLE; goto out; }
        g_state = COUNTING;
        long used = atomic_load(&g_used);
        pthread_mutex_unlock(&g_lock);
        struct timespec a, b;
        clock_gettime(CLOCK_MONOTONIC, &a);
        int length = 0;
        char* text = count_samples(used, &length);
        clock_gettime(CLOCK_MONOTONIC, &b);
        LOGI("watch: %ld words counted in %ld ms", used, (long)((b.tv_sec - a.tv_sec) * 1000 + (b.tv_nsec - a.tv_nsec) / 1000000));
        pthread_mutex_lock(&g_lock);
        let_go();
        g_text = text;
        g_text_length = length;
        g_state = text ? DONE : IDLE;
    }
    if (g_state == DONE) {
        result = g_text_length;
        if (away || result <= size) {
            if (!away) memcpy(buf, g_text, (size_t)result + (result < size));
            free(g_text); g_text = NULL;
            g_state = IDLE;
        }
    }
out:
    pthread_mutex_unlock(&g_lock);
    return away ? 0 : result;
}
