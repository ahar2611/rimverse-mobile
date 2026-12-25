// Where every thread stands when the game has drawn nothing for a while, in the log.
//
// A frozen game writes nothing by itself: "0 frames, game thread 0 ms on a core" says that it waits, not
// for what. After 30 s without a frame (again after 2 minutes) each thread gets a signal, writes down its
// own call chain (arm64 keeps frame pointers: x29 points at the caller's x29 and x30), and the watcher
// prints the chains with library and function names. Code the runtime compiled has no name: its address
// is printed with the file it is mapped from, if any.
#define _GNU_SOURCE
#include <android/log.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <pthread.h>
#include <semaphore.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <time.h>
#include <ucontext.h>
#include <unistd.h>

#define TAG "RimDroid/stall"
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define MAX_FRAMES 48
#define SIG (SIGRTMAX - 2)

static uintptr_t s_frames[MAX_FRAMES];
static volatile int s_count;
static sem_t s_done;
static volatile pid_t s_wanted;

// A chain can end in memory that isn't there; the kernel reads it for us and says so instead of a crash.
static int peek(uintptr_t at, uintptr_t out[2]) {
    struct iovec to = { out, 2 * sizeof(uintptr_t) }, from = { (void*)at, 2 * sizeof(uintptr_t) };
    return syscall(__NR_process_vm_readv, getpid(), &to, 1, &from, 1, 0) == (long)(2 * sizeof(uintptr_t));
}

static void on_signal(int sig, siginfo_t* info, void* context) {
    (void)sig; (void)info;
    int keep = errno;
    if (syscall(__NR_gettid) == s_wanted) {
        int n = 0;
#if defined(__aarch64__)
        const ucontext_t* u = context;
        s_frames[n++] = u->uc_mcontext.pc;
        s_frames[n++] = u->uc_mcontext.regs[30];
        uintptr_t fp = u->uc_mcontext.regs[29], pair[2];
        while (n < MAX_FRAMES && fp && !(fp & 7) && peek(fp, pair)) {
            if (pair[1]) s_frames[n++] = pair[1];
            if (pair[0] <= fp) break;   // the stack grows down: a caller's frame lies above
            fp = pair[0];
        }
#else
        (void)context;
#endif
        s_count = n;
        sem_post(&s_done);
    }
    errno = keep;
}

static void read_line(const char* path, char* out, size_t size) {
    out[0] = 0;
    FILE* f = fopen(path, "re");
    if (!f) return;
    if (!fgets(out, (int)size, f)) out[0] = 0;
    fclose(f);
    out[strcspn(out, "\n")] = 0;
}

// The file an address is mapped from, for code that no loaded library owns.
static void mapped(uintptr_t at, char* out, size_t size) {
    snprintf(out, size, "?");
    FILE* f = fopen("/proc/self/maps", "re");
    if (!f) return;
    char line[512];
    while (fgets(line, sizeof line, f)) {
        unsigned long lo, hi, off;
        int name = 0;
        if (sscanf(line, "%lx-%lx %*s %lx %*s %*s %n", &lo, &hi, &off, &name) < 3 || at < lo || at >= hi) continue;
        line[strcspn(line, "\n")] = 0;
        const char* file = name && line[name] ? line + name : "compiled code";
        const char* slash = strrchr(file, '/');
        snprintf(out, size, "%s+0x%lx", slash ? slash + 1 : file, (unsigned long)(at - lo + off));
        break;
    }
    fclose(f);
}

static void name_of(uintptr_t at, char* out, size_t size) {
    Dl_info d;
    if (dladdr((void*)at, &d) && d.dli_fname) {
        const char* slash = strrchr(d.dli_fname, '/');
        const char* lib = slash ? slash + 1 : d.dli_fname;
        if (d.dli_sname) snprintf(out, size, "%s %s+%lu", lib, d.dli_sname, (unsigned long)(at - (uintptr_t)d.dli_saddr));
        else snprintf(out, size, "%s+0x%lx", lib, (unsigned long)(at - (uintptr_t)d.dli_fbase));
    } else mapped(at, out, size);
}

static void print_thread(pid_t tid, pid_t gameTid) {
    char path[64], name[64], stat[256], call[160], wchan[64];
    snprintf(path, sizeof path, "/proc/self/task/%d/comm", tid);
    read_line(path, name, sizeof name);
    snprintf(path, sizeof path, "/proc/self/task/%d/stat", tid);
    read_line(path, stat, sizeof stat);
    snprintf(path, sizeof path, "/proc/self/task/%d/syscall", tid);
    read_line(path, call, sizeof call);
    snprintf(path, sizeof path, "/proc/self/task/%d/wchan", tid);
    read_line(path, wchan, sizeof wchan);
    const char* state = strrchr(stat, ')');
    LOG("thread %d '%s'%s state %c, system call %s, %s", tid, name, tid == gameTid ? " (the game)" : "",
        state && state[1] ? state[2] : '?', call[0] ? call : "?", wchan[0] ? wchan : "?");
    while (sem_trywait(&s_done) == 0) { }
    s_wanted = tid;
    s_count = 0;
    if (syscall(__NR_tgkill, getpid(), tid, SIG)) return;
    struct timespec until;
    clock_gettime(CLOCK_REALTIME, &until);
    until.tv_nsec += 300000000;
    if (until.tv_nsec >= 1000000000) { until.tv_nsec -= 1000000000; until.tv_sec++; }
    int got;
    while ((got = sem_timedwait(&s_done, &until)) != 0 && errno == EINTR) { }
    s_wanted = 0;
    if (got) { LOG("    no answer: it stands in the kernel"); return; }
    for (int i = 0; i < s_count; i++) {
        if (i == 1 && s_count > 2 && s_frames[1] == s_frames[2]) continue;
        char where[320];
        name_of(s_frames[i], where, sizeof where);
        LOG("    #%d %s", i, where);
    }
}

void rd_stall_print(pid_t gameTid, int seconds) {
    static int ready;
    if (!ready) {
        sem_init(&s_done, 0, 0);
        struct sigaction a;
        memset(&a, 0, sizeof a);
        a.sa_sigaction = on_signal;
        a.sa_flags = SA_SIGINFO | SA_RESTART | SA_ONSTACK;
        sigfillset(&a.sa_mask);
        if (sigaction(SIG, &a, NULL)) return;
        ready = 1;
    }
    LOG("no frame for %d s: where every thread stands", seconds);
    if (gameTid) print_thread(gameTid, gameTid);
    DIR* d = opendir("/proc/self/task");
    if (!d) return;
    pid_t me = (pid_t)syscall(__NR_gettid);
    for (struct dirent* e; (e = readdir(d));) {
        pid_t tid = (pid_t)atoi(e->d_name);
        if (tid > 0 && tid != me && tid != gameTid) print_thread(tid, gameTid);
    }
    closedir(d);
    LOG("that was every thread");
}
