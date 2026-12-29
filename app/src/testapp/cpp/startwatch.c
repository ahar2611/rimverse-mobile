// Rimverse Test only: where the game's threads are while it starts, on a phone nobody can touch
// (docs/device-lab-tests.md, RIMVERSE_SAMPLES). Players' builds don't have this library.
//
// Two kinds of notes: every thread on its own processor time (a timer each, so a waiting one costs nothing), and
// the threads the player waits for on the wall's clock, so it is seen what they wait for too. The signal handler
// only copies return addresses up the frame pointers. Names are looked up once, at the end.
//
// What it writes into the folder:
//   samples.bin    64-bit words: addresses | slot << 16 | wall << 32, ns of the clock, then the addresses, innermost
//                  first; the second one with the highest bit set is ARM's link register
//   threads.txt    "T slot tid ns name" when a thread is new or has a new name, "S slot ns run-ns wait-ns" once a
//                  second for the watched ones (/proc/.../schedstat)
//   perf-PID.map   the lines of .NET's own list that were met
//   syms.txt       "address library offset symbol" for addresses in native libraries
//   maps           the mapped libraries
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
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
#include <jni.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RimverseTest", __VA_ARGS__)
#else
#define LOGI(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif
#ifndef sigev_notify_thread_id
#define sigev_notify_thread_id _sigev_un._tid
#endif

enum { SLOTS = 1024, DEPTH = 120, ADDRESSES = 1 << 18 };
#define ROOM (6L << 20)         // words, 48 MB; only what is used costs memory
#define LINK (1ull << 63)

typedef struct {
    int tid, alive, wall, timed;
    timer_t timer;
    char name[20];
    _Atomic uintptr_t low, top;     // of its stack; 0 = not known yet
    _Atomic uintptr_t seen;         // a stack pointer of it, to find those two
} slot;

static slot g_slots[SLOTS];
static int g_count;
static uint64_t* g_words;
static atomic_long g_used;
static atomic_int g_on, g_inside;

static uint64_t now_ns(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000000000ull + (uint64_t)t.tv_nsec;
}

static void on_tick(int sig, siginfo_t* info, void* context) {
    (void)sig;
    int saved = errno;
    atomic_fetch_add(&g_inside, 1);
    if (atomic_load(&g_on)) {
        unsigned which = (unsigned)info->si_value.sival_int % SLOTS;
        slot* s = &g_slots[which];
        const ucontext_t* c = context;
        uint64_t a[DEPTH + 2];
        int n = 0;
        uintptr_t frame, stack;
#if defined(__aarch64__)
        frame = c->uc_mcontext.regs[29];
        stack = c->uc_mcontext.sp;
        a[n++] = c->uc_mcontext.pc;
        a[n++] = c->uc_mcontext.regs[30] | LINK;
#else
        frame = (uintptr_t)c->uc_mcontext.gregs[REG_RBP];
        stack = (uintptr_t)c->uc_mcontext.gregs[REG_RSP];
        a[n++] = (uint64_t)c->uc_mcontext.gregs[REG_RIP];
#endif
        uintptr_t low = atomic_load(&s->low), top = atomic_load(&s->top);
        if (stack >= low && stack < top) {
            uintptr_t from = stack;
            for (int depth = 0; depth < DEPTH; depth++) {
                if (frame < from || frame + 16 > top || (frame & 7)) break;
                uintptr_t next = ((const uintptr_t*)frame)[0], back = ((const uintptr_t*)frame)[1];
                if (back < 4096) break;
                a[n++] = back;
                if (next <= frame) break;
                frame = next;
            }
        } else if (!top) atomic_store(&s->seen, stack);
        long at = atomic_fetch_add(&g_used, n + 2);
        if (at + n + 2 <= ROOM) {
            g_words[at + 1] = now_ns();
            memcpy(g_words + at + 2, a, (size_t)n * sizeof *a);
            g_words[at] = (uint64_t)n | (uint64_t)which << 16 | (uint64_t)(info->si_code != SI_TIMER) << 32;
        }
    }
    atomic_fetch_sub(&g_inside, 1);
    errno = saved;
}

static int read_file(const char* path, char* to, size_t room) {
    int f = open(path, O_RDONLY | O_CLOEXEC);
    ssize_t n = f < 0 ? -1 : read(f, to, room - 1);
    if (f >= 0) close(f);
    to[n > 0 ? n : 0] = 0;
    return (int)n;
}

static int is_watched(const char* names, const char* name) {   // names: one per line
    size_t length = strlen(name);
    for (const char* p = names; *p;) {
        size_t n = strcspn(p, "\n");
        if (n == length && !memcmp(p, name, n)) return 1;
        p += n + (p[n] != 0);
    }
    return 0;
}

static void look_at_threads(const char* watched, int every_ms, int self, FILE* log) {
    static char seen[SLOTS];
    memset(seen, 0, sizeof seen);
    DIR* d = opendir("/proc/self/task");
    if (!d) return;
    for (struct dirent* e; (e = readdir(d));) {
        int tid = atoi(e->d_name), i;
        if (tid <= 0 || tid == self) continue;
        for (i = g_count - 1; i >= 0; i--) if (g_slots[i].alive && g_slots[i].tid == tid) break;
        if (i < 0) {
            if (g_count == SLOTS) continue;
            i = g_count++;
            slot* s = &g_slots[i];
            s->tid = tid;
            s->alive = 1;
            struct sigevent v;
            memset(&v, 0, sizeof v);
            v.sigev_notify = SIGEV_THREAD_ID;
            v.sigev_signo = SIGPROF;
            v.sigev_notify_thread_id = tid;
            v.sigev_value.sival_int = i;
            // The other thread's processor time (what pthread_getcpuclockid makes of it).
            s->timed = timer_create((clockid_t)(~(unsigned)tid << 3 | 6), &v, &s->timer) == 0;
            struct itimerspec t = {{0, every_ms * 1000000L}, {0, every_ms * 1000000L}};
            if (s->timed) timer_settime(s->timer, 0, &t, NULL);
        }
        seen[i] = 1;
        slot* s = &g_slots[i];
        char path[64], text[128];
        snprintf(path, sizeof path, "/proc/self/task/%d/comm", tid);
        if (read_file(path, text, sizeof text) <= 0) continue;
        text[strcspn(text, "\n")] = 0;
        text[sizeof s->name - 1] = 0;
        if (strcmp(text, s->name)) {
            strcpy(s->name, text);
            s->wall = is_watched(watched, s->name);
            fprintf(log, "T %d %d %llu %s\n", i, tid, (unsigned long long)now_ns(), s->name);
        }
        if (s->wall) {
            snprintf(path, sizeof path, "/proc/self/task/%d/schedstat", tid);
            unsigned long long run = 0, wait = 0;
            if (read_file(path, text, sizeof text) > 0 && sscanf(text, "%llu %llu", &run, &wait) == 2)
                fprintf(log, "S %d %llu %llu %llu\n", i, (unsigned long long)now_ns(), run, wait);
        }
    }
    closedir(d);
    int unknown = 0;
    for (int i = 0; i < g_count; i++) {
        slot* s = &g_slots[i];
        if (s->alive && !seen[i]) {
            s->alive = 0;
            if (s->timed) timer_delete(s->timer);
            s->timed = 0;
        }
        unknown += s->alive && !atomic_load(&s->top) && atomic_load(&s->seen);
    }
    if (!unknown) return;
    FILE* maps = fopen("/proc/self/maps", "re");
    if (!maps) return;
    char line[600];
    while (fgets(line, sizeof line, maps)) {
        unsigned long long low, top;
        if (sscanf(line, "%llx-%llx rw", &low, &top) != 2) continue;
        for (int i = 0; i < g_count; i++) {
            slot* s = &g_slots[i];
            uintptr_t at = atomic_load(&s->seen);
            if (!s->alive || atomic_load(&s->top) || at < low || at >= top) continue;
            atomic_store(&s->low, (uintptr_t)low);
            atomic_store(&s->top, (uintptr_t)top);
        }
    }
    fclose(maps);
}

static int by_value(const void* a, const void* b) {
    uint64_t x = *(const uint64_t*)a, y = *(const uint64_t*)b;
    return x < y ? -1 : x > y;
}

static FILE* file_in(const char* folder, const char* name, const char* how) {
    char path[600];
    snprintf(path, sizeof path, "%s/%s", folder, name);
    return fopen(path, how);
}

static void write_names(const char* folder, const char* perf_folder, long used) {
    uint64_t* met = calloc(ADDRESSES, sizeof *met);
    if (!met) return;
    long count = 0;
    for (long i = 0; i < used;) {
        long n = (long)(g_words[i] & 0xffff);
        if (!n || i + 2 + n > used) break;
        for (long k = 0; k < n && count < ADDRESSES * 3L / 4; k++) {
            uint64_t a = (g_words[i + 2 + k] & ~LINK) - (k ? 1 : 0);   // a return address: the call is just before it
            size_t at = (size_t)((a * 0x9E3779B97F4A7C15ull) >> 46);
            while (met[at] && met[at] != a) at = (at + 1) & (ADDRESSES - 1);
            if (!met[at]) { met[at] = a; count++; }
        }
        i += 2 + n;
    }
    long n = 0;
    for (long i = 0; i < ADDRESSES; i++) if (met[i]) met[n++] = met[i];
    qsort(met, (size_t)n, sizeof *met, by_value);
    char* named = calloc((size_t)n + 1, 1);
    char name[64], *line = NULL;
    size_t room = 0;
    snprintf(name, sizeof name, "perf-%d.map", (int)getpid());
    FILE *in = file_in(perf_folder, name, "re"), *out = file_in(folder, name, "we");
    long lines = 0, kept = 0;
    if (in && out && named) while (getline(&line, &room, in) > 0) {
        unsigned long long start, size;
        lines++;
        if (sscanf(line, "%llx %llx", &start, &size) != 2) continue;
        long low = 0, high = n;
        while (low < high) { long m = (low + high) / 2; if (met[m] < start) low = m + 1; else high = m; }
        if (low == n || met[low] >= start + size) continue;
        for (; low < n && met[low] < start + size; low++) named[low] = 1;
        fputs(line, out);
        kept++;
    }
    if (in) fclose(in);
    if (out) fclose(out);
    out = file_in(folder, "syms.txt", "we");
    if (out && named) for (long i = 0; i < n; i++) {
        Dl_info d;
        if (named[i] || !dladdr((void*)(uintptr_t)met[i], &d) || !d.dli_fname) continue;
        const char* base = strrchr(d.dli_fname, '/');
        fprintf(out, "%llx %s %llx %s\n", (unsigned long long)met[i], base ? base + 1 : d.dli_fname,
                (unsigned long long)(met[i] - (uintptr_t)d.dli_fbase), d.dli_sname ? d.dli_sname : "?");
    }
    if (out) fclose(out);
    in = fopen("/proc/self/maps", "re");
    out = file_in(folder, "maps", "we");
    if (in && out) while (getline(&line, &room, in) > 0) {
        const char* mode = strchr(line, ' ');
        if (mode && strchr(line, '/') && mode[3] == 'x') fputs(line, out);
    }
    if (in) fclose(in);
    if (out) fclose(out);
    LOGI("samples: %ld addresses, %ld of .NET's %ld lines", n, kept, lines);
    free(line);
    free(named);
    free(met);
}

// Watches for so long, on the thread that calls it. 0 = done.
static int watch(const char* folder, const char* perf_folder, int seconds, int every_ms, const char* watched) {
    struct sigaction old, mine;
    if (sigaction(SIGPROF, NULL, &old) || (old.sa_flags & SA_SIGINFO) || (old.sa_handler != SIG_DFL && old.sa_handler != SIG_IGN)) return -1;
    void* room = mmap(NULL, ROOM * sizeof(uint64_t), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
    FILE* log = file_in(folder, "threads.txt", "we");
    if (room == MAP_FAILED || !log) return -2;
    g_words = room;
    memset(&mine, 0, sizeof mine);
    mine.sa_sigaction = on_tick;
    mine.sa_flags = SA_SIGINFO | SA_RESTART | SA_ONSTACK;
    sigfillset(&mine.sa_mask);
    if (sigaction(SIGPROF, &mine, NULL)) return -3;
    int self = (int)syscall(SYS_gettid), pid = getpid();
    atomic_store(&g_on, 1);
    uint64_t start = now_ns(), looked = 0, next = start;
    LOGI("samples: %d s, every %d ms", seconds, every_ms);
    while (now_ns() - start < seconds * 1000000000ull) {
        uint64_t t = now_ns();
        if (t - looked > (t - start < 10000000000ull ? 200000000ull : 1000000000ull)) {
            looked = t;
            look_at_threads(watched, every_ms, self, log);
        }
        for (int i = 0; i < g_count; i++) if (g_slots[i].alive && g_slots[i].wall) {
            siginfo_t v;
            memset(&v, 0, sizeof v);
            v.si_signo = SIGPROF;
            v.si_code = SI_QUEUE;
            v.si_pid = pid;
            v.si_uid = getuid();
            v.si_value.sival_int = i;
            syscall(SYS_rt_tgsigqueueinfo, pid, g_slots[i].tid, SIGPROF, &v);
        }
        next += every_ms * 1000000ull;
        t = now_ns();
        if (next > t) usleep((useconds_t)((next - t) / 1000)); else next = t;
    }
    atomic_store(&g_on, 0);
    for (int i = 0; i < g_count; i++) if (g_slots[i].timed) { timer_delete(g_slots[i].timer); g_slots[i].timed = 0; }
    do usleep(50000); while (atomic_load(&g_inside));
    fclose(log);
    long used = atomic_load(&g_used);
    if (used > ROOM) used = ROOM;
    FILE* out = file_in(folder, "samples.bin", "we");
    if (out) { fwrite(g_words, sizeof *g_words, (size_t)used, out); fclose(out); }
    write_names(folder, perf_folder, used);
    munmap(g_words, ROOM * sizeof(uint64_t));
    LOGI("samples: %ld words, %d threads", used, g_count);
    return 0;
}

#ifdef __ANDROID__
JNIEXPORT jint JNICALL Java_com_rimdroid_premium_StartSamples_watch(JNIEnv* env, jclass type, jstring folder, jstring perf_folder,
        jint seconds, jint every_ms, jstring watched) {
    (void)type;
    const char *f = (*env)->GetStringUTFChars(env, folder, NULL), *p = (*env)->GetStringUTFChars(env, perf_folder, NULL),
               *w = (*env)->GetStringUTFChars(env, watched, NULL);
    jint result = f && p && w ? watch(f, p, seconds, every_ms, w) : -4;
    if (f) (*env)->ReleaseStringUTFChars(env, folder, f);
    if (p) (*env)->ReleaseStringUTFChars(env, perf_folder, p);
    if (w) (*env)->ReleaseStringUTFChars(env, watched, w);
    return result;
}
#else   // on a PC: LD_PRELOAD, for trying this file out
#include <pthread.h>
static void* on_pc(void* folder) {
    const char *s = getenv("STARTWATCH_S"), *p = getenv("DOTNET_PerfMapJitDumpPath");
    LOGI("samples: result %d", watch(folder, p ? p : "/tmp", s ? atoi(s) : 60, 10, "dotnet\ngame loading"));
    return NULL;
}
__attribute__((constructor)) static void on_load(void) {
    char name[64];
    pthread_t t;
    const char* folder = getenv("STARTWATCH");
    if (folder && read_file("/proc/self/comm", name, sizeof name) > 0 && !strncmp(name, "dotnet", 6)) pthread_create(&t, NULL, on_pc, (void*)folder);
}
#endif
