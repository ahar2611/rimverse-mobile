// libglfw.so for Android — RimWorld 1.7 (Waylith on .NET) asks GLFW 3.4 for its window, input and
// Vulkan surface. This is that API over ClrActivity's SurfaceView: one window = the Android surface,
// one monitor = the screen, Vulkan surfaces through VK_KHR_android_surface, and touch/keys queued from
// Java and handed out in glfwPollEvents on the game's thread. Every one of the 149 functions the
// engine imports exists, so nothing fails with "entry point not found"; what a phone has no use for
// (gamma, joystick, other platforms' native handles, OpenGL contexts) answers with an empty value.
// The engine is Vulkan-only, so no GL/EGL.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE   // cpu_set_t and sched_setaffinity (big cores)
#endif
#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <android/performance_hint.h>
#include <dlfcn.h>
#include <errno.h>
#include <dirent.h>
#include <pthread.h>
#include <sched.h>
#include <stdio.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <time.h>
#include <unistd.h>

#define TAG "RimDroid/glfw"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define API __attribute__((visibility("default")))

// ---- GLFW constants used here (glfw3.h 3.4)
#define GLFW_TRUE 1
#define GLFW_FALSE 0
#define GLFW_RELEASE 0
#define GLFW_PRESS 1
#define GLFW_PLATFORM_NULL 0x00060005
#define GLFW_FOCUSED 0x00020001
#define GLFW_VISIBLE 0x00020004
#define GLFW_HOVERED 0x0002000B
#define GLFW_CLIENT_API 0x00022001
#define GLFW_NO_API 0
#define GLFW_CURSOR 0x00033001
#define GLFW_CURSOR_NORMAL 0x00034001
#define GLFW_KEY_LAST 348
#define GLFW_MOUSE_BUTTON_LAST 7

typedef struct { int width, height, redBits, greenBits, blueBits, refreshRate; } GLFWvidmode;
typedef void (*GLFWerrorfun)(int, const char*);
typedef void (*GLFWwindowsizefun)(void*, int, int);
typedef void (*GLFWcursorposfun)(void*, double, double);
typedef void (*GLFWmousebuttonfun)(void*, int, int, int);
typedef void (*GLFWscrollfun)(void*, double, double);
typedef void (*GLFWkeyfun)(void*, int, int, int, int);
typedef void (*GLFWcharfun)(void*, unsigned int);
typedef void (*GLFWfocusfun)(void*, int);
typedef void (*GLFWclosefun)(void*);
typedef void* (*PFN_getproc)(void* instance, const char* name);

typedef struct {
    int width, height;
    int shouldClose;
    void* user;
    char title[256];
    int inputModes[8];
    unsigned char keys[GLFW_KEY_LAST + 1];
    unsigned char buttons[GLFW_MOUSE_BUTTON_LAST + 1];
    double cursorX, cursorY;
    GLFWwindowsizefun sizeCb, fbSizeCb;
    GLFWcursorposfun cursorCb;
    GLFWmousebuttonfun buttonCb;
    GLFWscrollfun scrollCb;
    GLFWkeyfun keyCb;
    GLFWcharfun charCb;
    GLFWfocusfun focusCb;
    GLFWclosefun closeCb;
    void* otherCb[12];
} Window;

typedef struct { int dummy; void* user; } Monitor;

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
// glfwSetCursorPos -> Java (see there). Its own lock, so a call from inside an input callback can't
// meet the event queue's.
static pthread_mutex_t g_warp_lock = PTHREAD_MUTEX_INITIALIZER;
static double g_warpX, g_warpY;
static int g_warpPending;
static pthread_cond_t g_surface_cond = PTHREAD_COND_INITIALIZER;
static ANativeWindow* g_native;          // the SurfaceView's surface, set from Java
// The Android surface goes away in the background and the engine's VkSurfaceKHR dies with it. The
// engine recovers by itself: on VK_ERROR_SURFACE_LOST it asks for a new surface once the window has a
// size again. libvulkan.so tells it so through these two (vulkan_wrapper.c).
static int g_surfaceGen;                 // counts lost surfaces
static int g_vkSurfaceGen;               // g_surfaceGen when the engine's VkSurfaceKHR was made
static Window* g_window;                 // the one window
static Monitor g_monitor;
static Monitor* g_monitors[1] = { &g_monitor };
// The display as the game sees it: set from Java (glfwDisplayMode) before the game starts. RimWorld
// caps its frame rate at this refresh rate (Root.CheckGlobalInit: targetFrameRate =
// Screen.currentResolution.refreshRate), so it must be the real one, not a guess.
static GLFWvidmode g_mode = { 1920, 1080, 8, 8, 8, 60 };
static GLFWerrorfun g_errorCb;
static PFN_getproc g_vkGetInstanceProcAddr;
static double g_timeBase;
static char g_clipboard[4096];

// ---- event queue (Java → game thread)
enum { EV_TOUCH = 1, EV_KEY = 2, EV_CHAR = 3, EV_SCROLL = 4, EV_RESIZE = 5, EV_CLOSE = 6, EV_FOCUS = 7, EV_BUTTON = 8 };
typedef struct { int type, a, b, c; double x, y; } Event;
#define QSIZE 1024
static Event g_queue[QSIZE];
static int g_qhead, g_qtail;

static void push(Event e) {
    pthread_mutex_lock(&g_lock);
    int next = (g_qtail + 1) % QSIZE;
    if (next != g_qhead) { g_queue[g_qtail] = e; g_qtail = next; }
    pthread_mutex_unlock(&g_lock);
}

static double now_seconds(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec + ts.tv_nsec / 1e9;
}

// ===================================================================== JNI (ClrActivity)

// The last glfwSetCursorPos since the previous call, in the game's pixels, into out[0..1]; false if none.
JNIEXPORT jboolean JNICALL Java_com_rimdroid_ClrActivity_glfwTakeCursorWarp(JNIEnv* env, jclass c, jfloatArray out) {
    (void)c;
    float xy[2];
    int got = 0;
    pthread_mutex_lock(&g_warp_lock);
    if (g_warpPending) { xy[0] = (float)g_warpX; xy[1] = (float)g_warpY; g_warpPending = 0; got = 1; }
    pthread_mutex_unlock(&g_warp_lock);
    if (got) (*env)->SetFloatArrayRegion(env, out, 0, 2, xy);
    return got ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwSurface(JNIEnv* env, jclass c, jobject surface, jint w, jint h) {
    (void)c;
    pthread_mutex_lock(&g_lock);
    int had = g_native != NULL;
    if (g_native) { ANativeWindow_release(g_native); g_native = NULL; }
    if (surface) g_native = ANativeWindow_fromSurface(env, surface);
    if (had && !g_native) g_surfaceGen++;
    if (w > 0 && h > 0) { g_mode.width = w; g_mode.height = h; }
    pthread_cond_broadcast(&g_surface_cond);
    pthread_mutex_unlock(&g_lock);
    LOGI("surface %s %dx%d", surface ? "set" : "cleared", w, h);
    if (surface && g_window) push((Event){ .type = EV_RESIZE, .a = w, .b = h });
    // Out of focus the engine idles and pauses its audio; at 0x0 it stops rendering (see below).
    if (g_window && had != (surface != NULL)) push((Event){ .type = EV_FOCUS, .a = surface != NULL });
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwTouch(JNIEnv* env, jclass c, jint action, jfloat x, jfloat y) {
    (void)env; (void)c;
    push((Event){ .type = EV_TOUCH, .a = action, .x = x, .y = y });
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwKey(JNIEnv* env, jclass c, jint key, jint pressed, jint codepoint) {
    (void)env; (void)c;
    push((Event){ .type = EV_KEY, .a = key, .b = pressed });
    if (pressed && codepoint > 0) push((Event){ .type = EV_CHAR, .a = codepoint });
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwDisplayMode(JNIEnv* env, jclass c, jint w, jint h, jint refresh) {
    (void)env; (void)c;
    if (w > 0 && h > 0) { g_mode.width = w; g_mode.height = h; }
    if (refresh > 0) g_mode.refreshRate = refresh;
    LOGI("display mode %dx%d @ %d Hz", g_mode.width, g_mode.height, g_mode.refreshRate);
}

// Designator placement mode in RimWorld 1.7 (from the Wishing-Qi fork, 2026-11-19): RimDroidClrHooks
// registers a query that glfwPollEvents calls on the game thread each frame; Java reads the last
// answer lock-free (ClrActivity.placingMode: the mode, the cell size and the cell under the pointer).
typedef int (*PFN_rd_is_placing)(void);
static _Atomic PFN_rd_is_placing g_is_placing_cb;
static _Atomic int g_placing;
// When the game last answered (CLOCK_MONOTONIC ms). An answer that stops coming (the timer's request
// lost in the engine's queue, say) must not leave ClrActivity thinking a building is still being
// placed: every tap on the map then only moved a ghost, and no click reached the game (2026-12-12).
static _Atomic long long g_placing_ms;
static long long placing_now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}
// How many answers the game has given: ClrActivity counts them to know that one is newer than its touch.
static _Atomic int g_placing_n;
static void placing_store(int v) { g_placing = v; g_placing_ms = placing_now_ms(); g_placing_n++; }
API void rd_set_placing_query(PFN_rd_is_placing cb) { g_is_placing_cb = cb; }
// RimWorld 1.7.5013+ never calls glfwPollEvents (no GLFW): RimDroidClrHooks calls this on the game's
// thread instead, through the engine's own event queue.
static _Atomic int g_gameTid;   // the game's own thread (it calls rd_poll_placing each frame), for the perf hints
API void rd_poll_placing(void) {
    if (!g_gameTid) g_gameTid = gettid();
    PFN_rd_is_placing cb = g_is_placing_cb;
    if (cb) placing_store(cb());
}
JNIEXPORT jint JNICALL Java_com_rimdroid_ClrActivity_placingMode(JNIEnv* env, jclass c) {
    (void)env; (void)c;
    static _Atomic int told;
    int v = g_placing;
    if (v != 0 && placing_now_ms() - g_placing_ms > 600) {   /* stale: not placing */
        if (!told) { told = 1; LOGI("placing answer stale (%d): taps click as usual", v & 3); }
        return 0;
    }
    told = 0;
    return (jint)v;
}

/* The answers so far, -1 when nobody answers (no hook). */
JNIEXPORT jint JNICALL Java_com_rimdroid_ClrActivity_placingAnswers(JNIEnv* env, jclass c) {
    (void)env; (void)c;
    return g_is_placing_cb ? (jint)(g_placing_n & 0x7fffffff) : -1;
}

// Presented frames, for the FPS overlay: counted by the libvulkan.so wrapper at each vkQueuePresentKHR.
static _Atomic unsigned long long g_frames;
// Frame gaps for the stutter probe (clrhooks PerfProbe.cs): the longest gap between two presents and
// how many gaps passed 50 ms and 100 ms since the probe last read them. Only the render thread ticks.
static unsigned long long g_lastPresentNs;
static _Atomic unsigned int g_gapMaxUs, g_gaps50, g_gaps100;
static _Atomic unsigned long long g_stutters;   // gaps over 100 ms since start, never reset (session record)
// X9 stutters by screen: when each of the last STUTTER_RING stutters began (the present before the gap,
// CLOCK_MONOTONIC ns), slot = its number % STUTTER_RING. The session record matches each to the screen
// the mod had named at that moment (clrhost's screen tags), so a hitch counts against the screen that
// made it, not the one that came after.
#define STUTTER_RING 64
static unsigned long long g_stutterStartNs[STUTTER_RING];
// Which thread the stutter probe measures: the game's own, or until that is known the one that presents.
// The thread that starts .NET is neither: the engine runs the game on another one (S25, 2026-12-22).
static _Atomic int g_presentTid;
API int rd_game_tid(void) {
    int t = g_gameTid;
    return t ? t : g_presentTid;
}
API void rd_frame_tick(void) {
    if (!g_presentTid) g_presentTid = gettid();
    g_frames++;
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    unsigned long long now = (unsigned long long)ts.tv_sec * 1000000000ull + (unsigned long long)ts.tv_nsec;
    if (g_lastPresentNs) {
        unsigned long long gap = now - g_lastPresentNs;
        // A gap of over 2 s is a pause (background, loading screen), not a stutter.
        if (gap < 2000000000ull) {
            unsigned int us = (unsigned int)(gap / 1000);
            if (us > g_gapMaxUs) g_gapMaxUs = us;
            if (us > 50000) g_gaps50++;
            if (us > 100000) {
                g_gaps100++;
                g_stutterStartNs[g_stutters % STUTTER_RING] = g_lastPresentNs;   // slot first, then the count
                g_stutters++;
            }
        }
    }
    g_lastPresentNs = now;
}
// ---- CPU performance hints (Android ADPF) and thread priority -------------------------------------
// The phone's scheduler only learns that a game needs fast cores after its frames are already late;
// a hint session tells it every frame how long the work took against the frame budget, so it raises
// the clocks (or lets them drop) before a frame misses (Android 13+, APerformanceHint). The session
// covers the thread that presents frames and the game's own thread when that is another one. Both
// also run at display priority (nice -8, as Android's own RenderThread) so background work waits
// for them. RIMVERSE_ADPF=0 in the instance's environment turns both off (for A/B runs).
static APerformanceHintSession* g_hint;
static int g_hintState;                     // 0 not tried yet, 1 on, -1 off or failed
static int32_t g_hintTids[2];
static int g_hintN;
static _Atomic long long g_hintTargetNs = 16666667;   // the frame budget: 1 s / the fps the launcher wants
static long long g_hintTold;
// Paused (2026-12-21): while the game sits paused at the screen's slowest rate, the session asks for power
// efficiency (Android 15+, APerformanceHint_setPreferPowerEfficiency), so the scheduler keeps it on
// efficient cores and low clocks instead of boosting for frames nobody needs fast. Looked up at run time:
// the app's minSdk is 33. Off with the rest of ADPF (RIMVERSE_ADPF=0).
static _Atomic int g_hintEfficient;         // what the launcher wants: 1 while paused
static int g_hintEfficientTold;             // what the session was told (a new session starts at 0)
typedef int (*PFN_hint_power_eff)(APerformanceHintSession*, bool);

static void hint_threads_priority(void) {
    for (int i = 0; i < g_hintN; i++) {
        errno = 0;
        int before = getpriority(PRIO_PROCESS, g_hintTids[i]);
        int r = setpriority(PRIO_PROCESS, g_hintTids[i], -8);
        LOGI("perf: thread %d priority %d -> -8 %s", g_hintTids[i], before, r == 0 ? "ok" : strerror(errno));
    }
}

static void hint_start(void) {
    const char* e = getenv("RIMVERSE_ADPF");
    if (e && e[0] == '0') { g_hintState = -1; LOGI("perf: hints and thread priority off (RIMVERSE_ADPF=0)"); return; }
    int32_t me = gettid();
    int gt = g_gameTid;
    g_hintN = 0;
    g_hintTids[g_hintN++] = me;
    if (gt && gt != me) g_hintTids[g_hintN++] = gt;
    hint_threads_priority();
    APerformanceHintManager* m = APerformanceHint_getManager();
    g_hint = m ? APerformanceHint_createSession(m, g_hintTids, (size_t)g_hintN, g_hintTargetNs) : NULL;
    g_hintTold = g_hintTargetNs;
    g_hintEfficientTold = 0;
    g_hintState = g_hint ? 1 : -1;
    LOGI("perf: ADPF hint session %s (threads %d%s%d, budget %lld us)", g_hint ? "on" : "not available",
         (int)me, g_hintN > 1 ? " + game " : "", g_hintN > 1 ? gt : 0, g_hintTargetNs / 1000);
}

// ---- big cores for the game's busy threads (2026-12-21) ---------------------------------------------
// Since 1.6 the game runs pathfinding and lighting as batches on worker threads, and a batch is done
// when its slowest worker is. Android's scheduler places a thread by how busy it has been, so a worker
// that only wakes for short batches often lands on a slow little core and the whole batch waits for
// it. A low-priority thread here looks at the process's threads every 5 s and keeps every busy one
// (10% of a core or more: the game's thread, the presenting thread, the workers, whatever they are
// named) on the phone's big cores: those with at least half the fastest core's capacity. Phones whose
// cores are all big (S25) or that have fewer than 3 big ones are left alone. Once a minute the busiest
// threads are logged ("threads:"), which is also the thread map for tuning this.
// RIMVERSE_BIGCORES=0 in the instance's environment turns it off (for A/B runs). Tag RimDroid/glfw.
#define BC_SCAN_S 5
#define BC_MAX 256
static cpu_set_t g_bigSet;
static int g_bigCount, g_cpuCount;

static long bc_read_long(const char* path) {
    FILE* f = fopen(path, "r");
    if (!f) return -1;
    long v = -1;
    if (fscanf(f, "%ld", &v) != 1) v = -1;
    fclose(f);
    return v;
}

// The big cores: capacity (or, without it, top clock) at least half the fastest core's.
static int bc_find_big(char* desc, size_t n) {
    long cap[64];
    long best = 0;
    int cpus = 0;
    for (int c = 0; c < 64; c++) {
        char p[96];
        snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpu_capacity", c);
        long v = bc_read_long(p);
        if (v <= 0) {
            snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", c);
            v = bc_read_long(p);
        }
        if (v <= 0) {
            snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d", c);
            if (access(p, F_OK) != 0) break;
            v = 0;
        }
        cap[c] = v;
        if (v > best) best = v;
        cpus = c + 1;
    }
    g_cpuCount = cpus;
    CPU_ZERO(&g_bigSet);
    g_bigCount = 0;
    int m = 0;
    desc[0] = 0;
    for (int c = 0; c < cpus; c++) {
        if (best > 0 && cap[c] * 2 >= best) { CPU_SET(c, &g_bigSet); g_bigCount++; }
        m += snprintf(desc + m, m < (int)n ? n - m : 0, "%s%d:%ld", c ? " " : "", c, cap[c]);
        if (m >= (int)n) m = (int)n - 1;
    }
    return g_bigCount;
}

// One /proc/self/task/<tid>/stat: the name and the CPU ticks (user + system) so far.
static int bc_stat(int tid, char* name, size_t n, unsigned long long* ticks) {
    char p[64], buf[512];
    snprintf(p, sizeof p, "/proc/self/task/%d/stat", tid);
    FILE* f = fopen(p, "r");
    if (!f) return 0;
    size_t got = fread(buf, 1, sizeof buf - 1, f);
    fclose(f);
    buf[got] = 0;
    char* open = strchr(buf, '(');
    char* close = strrchr(buf, ')');
    if (!open || !close || close < open) return 0;
    size_t len = (size_t)(close - open - 1);
    if (len >= n) len = n - 1;
    memcpy(name, open + 1, len);
    name[len] = 0;
    // After ") ": state(3) ppid pgrp session tty tpgid flags minflt cminflt majflt cmajflt utime(14) stime(15)
    unsigned long long ut = 0, st = 0;
    if (sscanf(close + 2, "%*c %*d %*d %*d %*d %*d %*u %*u %*u %*u %*u %llu %llu", &ut, &st) != 2) return 0;
    *ticks = ut + st;
    return 1;
}

// ---- what a frame takes (2026-12-24) -----------------------------------------------------------------
// For the launcher's own pick of the preset (premium/AutoPreset): whether a phone that holds 30 fps could
// hold 60. Plain CPU time doesn't say: with a cap the clocks drop until the work fills most of the frame,
// on any phone. So a thread's time counts by how fast its core was: the core's capacity against the
// strongest one's, times its clock against its highest. Read once a second, so it is a sample; over the
// minutes of a game that is enough. Whatever can't be read counts as full speed, which errs on the side of
// "takes long".
static _Atomic int g_presentTid;

static double cpu_speed(int cpu) {
    static long cap[64], top[64], best;
    char p[96];
    if (!best) {
        for (int c = 0; c < 64; c++) {
            snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", c);
            top[c] = bc_read_long(p);
            snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpu_capacity", c);
            cap[c] = bc_read_long(p);
        }
        int known = cap[0] > 0;   // capacities for all cores or, without them, the top clocks
        for (int c = 0; c < 64; c++) {
            if (!known) cap[c] = top[c];
            if (cap[c] > best) best = cap[c];
        }
        if (best <= 0) best = 1;
    }
    if (cpu < 0 || cpu >= 64 || cap[cpu] <= 0) return 1;
    snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpufreq/scaling_cur_freq", cpu);
    long now = bc_read_long(p);
    double clock = now > 0 && top[cpu] > 0 && now < top[cpu] ? (double)now / top[cpu] : 1;
    return clock * cap[cpu] / best;
}

// The core a thread ran on last: field 39 of its stat, the 37th after the name.
static int last_cpu(int tid) {
    char p[64], buf[512];
    snprintf(p, sizeof p, "/proc/self/task/%d/stat", tid);
    FILE* f = fopen(p, "r");
    if (!f) return -1;
    size_t got = fread(buf, 1, sizeof buf - 1, f);
    fclose(f);
    buf[got] = 0;
    char* s = strrchr(buf, ')');
    for (int i = 0; s && i < 37; i++) s = strchr(s + 1, ' ');
    return s ? atoi(s + 1) : -1;
}

struct work_thread { int tid; long long cpu; };

// What a thread did since the last call; -1 when it is new, or gone.
static long long work_since(struct work_thread* w, int tid) {
    struct timespec ts;
    // The clock pthread_getcpuclockid gives for a thread, which has no variant for a plain thread id.
    clockid_t clock = (clockid_t)((~(unsigned)tid << 3) | 6);
    if (!tid || clock_gettime(clock, &ts)) { w->tid = 0; return -1; }
    long long cpu = (long long)ts.tv_sec * 1000000000LL + ts.tv_nsec, did = cpu - w->cpu;
    int same = w->tid == tid;
    w->tid = tid;
    w->cpu = cpu;
    return same ? (long long)(did * cpu_speed(last_cpu(tid))) : -1;
}

// Called once a second, always on the same thread.
JNIEXPORT jlong JNICALL Java_com_rimdroid_ClrActivity_frameWork(JNIEnv* env, jclass c) {
    static struct work_thread game, draw;
    (void)env; (void)c;
    long long g = work_since(&game, g_gameTid), d = work_since(&draw, g_presentTid);
    return g < 0 || d < 0 ? -1 : g > d ? g : d;
}

static int bc_excluded(const char* name) {
    static const char* const skip[] = { "binder", "Binder", "hwui", "HeapTaskDaemon", "Rimverse", "Signal Catcher",
                                        "perfetto", "Profile Saver", "ReferenceQueue", "Finalizer" };
    for (size_t i = 0; i < sizeof skip / sizeof *skip; i++)
        if (!strncmp(name, skip[i], strlen(skip[i]))) return 1;
    return 0;
}

struct bc_thread { int tid; unsigned long long ticks; int pinned; char name[20]; int pct; };

static void* bc_run(void* arg) {
    (void)arg;
    setpriority(PRIO_PROCESS, gettid(), 10);
    static struct bc_thread prev[BC_MAX], cur[BC_MAX];
    int np = 0, scans = 0, repins = 0;
    long hz = sysconf(_SC_CLK_TCK);
    if (hz <= 0) hz = 100;
    for (;;) {
        sleep(BC_SCAN_S);
        DIR* d = opendir("/proc/self/task");
        if (!d) continue;
        int nc = 0;
        struct dirent* e;
        while ((e = readdir(d)) && nc < BC_MAX) {
            int tid = atoi(e->d_name);
            if (tid <= 0) continue;
            struct bc_thread t = { tid, 0, 0, "", 0 };
            if (!bc_stat(tid, t.name, sizeof t.name, &t.ticks)) continue;
            for (int k = 0; k < np; k++)
                if (prev[k].tid == tid) {
                    t.pinned = prev[k].pinned;
                    if (t.ticks >= prev[k].ticks) t.pct = (int)((t.ticks - prev[k].ticks) * 100 / (unsigned long long)(hz * BC_SCAN_S));
                    break;
                }
            if (t.pct >= 10 && !bc_excluded(t.name)) {
                cpu_set_t now;
                CPU_ZERO(&now);
                int same = sched_getaffinity(tid, sizeof now, &now) == 0 && CPU_EQUAL(&now, &g_bigSet);
                if (!same) {
                    int r = sched_setaffinity(tid, sizeof g_bigSet, &g_bigSet);
                    if (!t.pinned) LOGI("perf: big cores for thread %d '%s' (%d%% of a core) %s", tid, t.name, t.pct, r == 0 ? "ok" : strerror(errno));
                    else if (r == 0 && ++repins % 20 == 1) LOGI("perf: big cores again for '%s' (moved back %d times so far)", t.name, repins);
                    if (r == 0) t.pinned = 1;
                } else t.pinned = 1;
            }
            cur[nc++] = t;
        }
        closedir(d);
        memcpy(prev, cur, (size_t)nc * sizeof *cur);
        np = nc;
        if (++scans % (60 / BC_SCAN_S) == 0) {   // the thread map: the busiest threads of the last 5 s
            char line[700];
            int m = snprintf(line, sizeof line, "perf: threads:");
            for (int shown = 0; shown < 10; shown++) {
                int bi = -1;
                for (int k = 0; k < np; k++)
                    if (prev[k].pct > 0 && (bi < 0 || prev[k].pct > prev[bi].pct)) bi = k;
                if (bi < 0) break;
                m += snprintf(line + m, m < (int)sizeof line ? sizeof line - m : 0, " %s/%d %d%%%s,", prev[bi].name, prev[bi].tid,
                              prev[bi].pct, prev[bi].pinned ? " big" : "");
                if (m >= (int)sizeof line) break;
                prev[bi].pct = -prev[bi].pct - 1;   // taken; put back below
            }
            for (int k = 0; k < np; k++) if (prev[k].pct < 0) prev[k].pct = -prev[k].pct - 1;
            LOGI("%s", line);
        }
    }
    return NULL;
}

static void bigcores_start(void) {
    const char* e = getenv("RIMVERSE_BIGCORES");
    if (e && e[0] == '0') { LOGI("perf: big cores off (RIMVERSE_BIGCORES=0)"); return; }
    char desc[400];
    int big = bc_find_big(desc, sizeof desc);
    if (big < 3 || big >= g_cpuCount) {
        LOGI("perf: big cores left to the scheduler (%d of %d cores are big; capacities %s)", big, g_cpuCount, desc);
        return;
    }
    LOGI("perf: big cores on: %d of %d (capacities %s)", big, g_cpuCount, desc);
    pthread_t t;
    if (pthread_create(&t, NULL, bc_run, NULL) == 0) pthread_detach(t);
}

// ---- .NET's compiler steps back (trial, off unless asked for) ------------------------------------------
// .NET compiles whatever the game uses often a second time, better, on a thread of its own: on a moto g04
// 24 s of work in the first half minute of a colony. That thread has the same priority as everyone else's,
// and a phone with two fast cores has the game's thread and the drawing thread for them already.
// RIMVERSE_JIT_NICE=10 in the instance's environment gives it that nice value, so it only gets what the
// others leave. .NET ends the thread after 4 idle seconds and starts a new one, hence the look once a second.
static void* jit_nice_run(void* arg) {
    int nice = (int)(intptr_t)arg, seen[BC_MAX], n = 0, told = 0;
    setpriority(PRIO_PROCESS, gettid(), 10);
    for (;; sleep(1)) {
        DIR* d = opendir("/proc/self/task");
        if (!d) continue;
        int now[BC_MAX], nn = 0;
        struct dirent* e;
        while ((e = readdir(d)) && nn < BC_MAX) {
            int tid = atoi(e->d_name), known = 0;
            if (tid <= 0) continue;
            for (int k = 0; k < n && !known; k++) known = seen[k] == tid;
            now[nn++] = tid;
            if (known) continue;
            char p[64], name[20] = "";
            snprintf(p, sizeof p, "/proc/self/task/%d/comm", tid);
            FILE* f = fopen(p, "r");
            if (!f) continue;
            if (!fgets(name, sizeof name, f)) name[0] = 0;
            fclose(f);
            if (!strncmp(name, "dotnet", 6) || !strncmp(name, "Thread-", 7)) nn--;   // may not have its name yet: look again
            if (strncmp(name, ".NET Tiered", 11)) continue;
            int r = setpriority(PRIO_PROCESS, tid, nice);
            if (told++ < 5) LOGI("perf: .NET's compiler thread %d to nice %d %s", tid, nice, r == 0 ? "ok" : strerror(errno));
        }
        closedir(d);
        memcpy(seen, now, (size_t)nn * sizeof *now);
        n = nn;
    }
    return NULL;
}

static void jit_nice_start(void) {
    const char* e = getenv("RIMVERSE_JIT_NICE");
    int nice = e ? atoi(e) : 0;
    if (nice < 1 || nice > 19) return;
    pthread_t t;
    if (pthread_create(&t, NULL, jit_nice_run, (void*)(intptr_t)nice) == 0) pthread_detach(t);
}

// Once per presented frame, on the presenting thread, from libvulkan.so: the CPU time this frame's
// work took (from the last present to this one, less any wait for a free swapchain image).
API void rd_frame_work(long long ns) {
    static int bigcoresTried;
    g_presentTid = gettid();
    if (!bigcoresTried) { bigcoresTried = 1; bigcores_start(); jit_nice_start(); }
    if (g_hintState == 0) hint_start();
    if (g_hintState != 1) return;
    int gt = g_gameTid;
    if (gt && g_hintN == 1 && gt != g_hintTids[0]) {   // the game's thread showed up after the start: add it
        APerformanceHint_closeSession(g_hint);
        g_hint = NULL;
        g_hintState = 0;
        return;
    }
    long long t = g_hintTargetNs;
    if (t != g_hintTold) {
        APerformanceHint_updateTargetWorkDuration(g_hint, t);
        g_hintTold = t;
    }
    int eff = g_hintEfficient;
    if (eff != g_hintEfficientTold) {
        static PFN_hint_power_eff setEff;
        static int looked;
        if (!looked) {
            looked = 1;
            setEff = (PFN_hint_power_eff)dlsym(RTLD_DEFAULT, "APerformanceHint_setPreferPowerEfficiency");
            if (!setEff) LOGI("perf: power-efficiency hint not available (Android 15+)");
        }
        if (setEff) {
            int r = setEff(g_hint, eff != 0);
            LOGI("perf: prefer power efficiency %s%s", eff ? "on (paused)" : "off", r == 0 ? "" : " (refused)");
        }
        g_hintEfficientTold = eff;
    }
    if (ns > 0 && ns < 2000000000LL) APerformanceHint_reportActualWorkDuration(g_hint, ns);
}

// 1 while the game sits paused at the screen's slowest rate (ClrActivity.perfTick), 0 otherwise.
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_perfHintEfficient(JNIEnv* env, jclass c, jboolean on) {
    (void)env; (void)c;
    g_hintEfficient = on ? 1 : 0;
}

// The frame budget the launcher wants now (1 s / its fps), for the frame pacing in libvulkan.so.
API long long rd_frame_target_ns(void) { return g_hintTargetNs; }

// Even frame pacing (libvulkan.so): whether this phone can time frames (1 yes, -1 no, 0 not known yet),
// and of how many frames so far how many were shown on the beat. For the session's record (X10).
static _Atomic int g_paceCan;
static _Atomic long long g_paceTimed, g_paceBeat;
API void rd_pace_report(int can, int timed, int beat) {
    if (can) g_paceCan = can;
    g_paceTimed += timed;
    g_paceBeat += beat;
}
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_pacing(JNIEnv* env, jclass c, jlongArray out) {
    (void)c;
    if (!out || (*env)->GetArrayLength(env, out) < 3) return;
    jlong v[3] = { g_paceCan, g_paceTimed, g_paceBeat };
    (*env)->SetLongArrayRegion(env, out, 0, 3, v);
}

// The fps the launcher wants now (0 or less: 60). ClrActivity calls it with every frame-rate change.
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_perfHintFps(JNIEnv* env, jclass c, jint fps) {
    (void)env; (void)c;
    g_hintTargetNs = 1000000000LL / (fps > 0 ? fps : 60);
}

// Read and reset the gap stats: frames so far, longest gap (microseconds), gaps over 50 and 100 ms.
API void rd_frame_stats(unsigned long long* frames, unsigned int* maxUs, unsigned int* over50, unsigned int* over100) {
    *frames = g_frames;
    *maxUs = atomic_exchange(&g_gapMaxUs, 0);
    *over50 = atomic_exchange(&g_gaps50, 0);
    *over100 = atomic_exchange(&g_gaps100, 0);
}

// Frames so far, without touching the gap stats above (FastCores.cs).
API unsigned long long rd_frame_count(void) { return g_frames; }

// 1 and the window's size while there is an Android surface.
API int rd_surface_size(int* w, int* h) {
    pthread_mutex_lock(&g_lock);
    int have = g_native != NULL;
    if (have) { *w = ANativeWindow_getWidth(g_native); *h = ANativeWindow_getHeight(g_native); }
    pthread_mutex_unlock(&g_lock);
    return have;
}

// Only while the game draws into a GLFW window (RimWorld 1.7 up to 5005): 1.7.5013+ opens its window
// through the engine's own Android backend, which pauses and makes its own surface on return, and never
// calls glfwCreateWindowSurface, so g_vkSurfaceGen never caught up after the first trip to the
// background. libvulkan.so then reported every frame's surface lost, the engine made a second surface
// on a window its swapchain still held (VK_ERROR_NATIVE_WINDOW_IN_USE_KHR) and closed (2026-12-06).
API int rd_surface_stale(void) {
    pthread_mutex_lock(&g_lock);
    int stale = g_window != NULL && g_vkSurfaceGen != g_surfaceGen;
    pthread_mutex_unlock(&g_lock);
    return stale;
}
JNIEXPORT jlong JNICALL Java_com_rimdroid_ClrActivity_frameCount(JNIEnv* env, jclass c) {
    (void)env; (void)c;
    return (jlong)g_frames;
}
// Gaps of over 100 ms between presents so far (visible stutters), for the session's frame-rate record.
JNIEXPORT jlong JNICALL Java_com_rimdroid_ClrActivity_stutterCount(JNIEnv* env, jclass c) {
    (void)env; (void)c;
    return (jlong)g_stutters;
}

// X9: the start times of the last stutters (out[i % 64] for stutter i) and how many there were so far.
JNIEXPORT jlong JNICALL Java_com_rimdroid_ClrActivity_stutterStarts(JNIEnv* env, jclass c, jlongArray out) {
    (void)c;
    unsigned long long total = g_stutters;
    if (out && (*env)->GetArrayLength(env, out) >= STUTTER_RING) {
        jlong v[STUTTER_RING];
        for (int i = 0; i < STUTTER_RING; i++) v[i] = (jlong)g_stutterStartNs[i];
        (*env)->SetLongArrayRegion(env, out, 0, STUTTER_RING, v);
    }
    return (jlong)total;
}

// A mouse button (0 left, 1 right, 2 middle) at a position: the on-screen controls and the touches.
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwMouse(JNIEnv* env, jclass c, jint button, jint down, jfloat x, jfloat y) {
    (void)env; (void)c;
    push((Event){ .type = EV_BUTTON, .a = button, .b = down, .x = x, .y = y });
}

// Typed text, one Unicode code point (any script: the game's ImGui takes UTF-32).
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwChar(JNIEnv* env, jclass c, jint codepoint) {
    (void)env; (void)c;
    if (codepoint > 0) push((Event){ .type = EV_CHAR, .a = codepoint });
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwScroll(JNIEnv* env, jclass c, jfloat dx, jfloat dy) {
    (void)env; (void)c;
    push((Event){ .type = EV_SCROLL, .x = dx, .y = dy });
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_glfwClose(JNIEnv* env, jclass c) {
    (void)env; (void)c;
    push((Event){ .type = EV_CLOSE });
}

// ===================================================================== init, time, errors

API int glfwInit(void) { g_timeBase = now_seconds(); LOGI("glfwInit"); return GLFW_TRUE; }
API void glfwTerminate(void) {}
API void glfwInitHint(int hint, int value) { (void)hint; (void)value; }
API void glfwInitAllocator(const void* a) { (void)a; }
API void glfwInitVulkanLoader(void* loader) { g_vkGetInstanceProcAddr = (PFN_getproc)loader; }
API void glfwGetVersion(int* maj, int* min, int* rev) { if (maj) *maj = 3; if (min) *min = 4; if (rev) *rev = 0; }
API const char* glfwGetVersionString(void) { return "3.4.0 RimDroid Android"; }
API int glfwGetError(const char** desc) { if (desc) *desc = NULL; return 0; }
API void* glfwSetErrorCallback(void* cb) { void* old = (void*)g_errorCb; g_errorCb = (GLFWerrorfun)cb; return old; }
API int glfwGetPlatform(void) { return GLFW_PLATFORM_NULL; }
API int glfwPlatformSupported(int p) { return p == GLFW_PLATFORM_NULL; }
API double glfwGetTime(void) { return now_seconds() - g_timeBase; }
API void glfwSetTime(double t) { g_timeBase = now_seconds() - t; }
API uint64_t glfwGetTimerValue(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ull + (uint64_t)ts.tv_nsec;
}
API uint64_t glfwGetTimerFrequency(void) { return 1000000000ull; }

// ===================================================================== monitors

API void** glfwGetMonitors(int* count) { if (count) *count = 1; return (void**)g_monitors; }
API void* glfwGetPrimaryMonitor(void) { return &g_monitor; }
API void glfwGetMonitorPos(void* m, int* x, int* y) { (void)m; if (x) *x = 0; if (y) *y = 0; }
API void glfwGetMonitorWorkarea(void* m, int* x, int* y, int* w, int* h) {
    (void)m; if (x) *x = 0; if (y) *y = 0; if (w) *w = g_mode.width; if (h) *h = g_mode.height;
}
API void glfwGetMonitorPhysicalSize(void* m, int* w, int* h) { (void)m; if (w) *w = 150; if (h) *h = 70; }
API void glfwGetMonitorContentScale(void* m, float* x, float* y) { (void)m; if (x) *x = 1; if (y) *y = 1; }
API const char* glfwGetMonitorName(void* m) { (void)m; return "Phone screen"; }
API void glfwSetMonitorUserPointer(void* m, void* p) { ((Monitor*)m)->user = p; }
API void* glfwGetMonitorUserPointer(void* m) { return ((Monitor*)m)->user; }
API void* glfwSetMonitorCallback(void* cb) { (void)cb; return NULL; }
API const GLFWvidmode* glfwGetVideoModes(void* m, int* count) { (void)m; if (count) *count = 1; return &g_mode; }
API const GLFWvidmode* glfwGetVideoMode(void* m) { (void)m; return &g_mode; }
API void glfwSetGamma(void* m, float g) { (void)m; (void)g; }
API const void* glfwGetGammaRamp(void* m) { (void)m; return NULL; }
API void glfwSetGammaRamp(void* m, const void* r) { (void)m; (void)r; }

// ===================================================================== windows

API void glfwDefaultWindowHints(void) {}
API void glfwWindowHint(int hint, int value) { (void)hint; (void)value; }
API void glfwWindowHintString(int hint, const char* value) { (void)hint; (void)value; }

API void* glfwCreateWindow(int width, int height, const char* title, void* monitor, void* share) {
    (void)monitor; (void)share;
    pthread_mutex_lock(&g_lock);
    // The surface arrives from the UI thread; wait for it (the activity creates it at start).
    struct timespec until;
    clock_gettime(CLOCK_REALTIME, &until);
    until.tv_sec += 10;
    while (!g_native && pthread_cond_timedwait(&g_surface_cond, &g_lock, &until) == 0) {}
    int haveSurface = g_native != NULL;
    pthread_mutex_unlock(&g_lock);
    if (!haveSurface) LOGW("glfwCreateWindow: no surface after 10 s");
    Window* w = calloc(1, sizeof(Window));
    w->width = haveSurface ? ANativeWindow_getWidth(g_native) : width;
    w->height = haveSurface ? ANativeWindow_getHeight(g_native) : height;
    if (title) strncpy(w->title, title, sizeof(w->title) - 1);
    w->inputModes[0] = GLFW_CURSOR_NORMAL;
    g_window = w;
    LOGI("glfwCreateWindow %dx%d requested, %dx%d surface, \"%s\"", width, height, w->width, w->height, w->title);
    return w;
}

API void glfwDestroyWindow(void* w) { if (w == g_window) g_window = NULL; free(w); }
API int glfwWindowShouldClose(void* w) { return w ? ((Window*)w)->shouldClose : 1; }
API void glfwSetWindowShouldClose(void* w, int v) { if (w) ((Window*)w)->shouldClose = v; }
API const char* glfwGetWindowTitle(void* w) { return w ? ((Window*)w)->title : ""; }
API void glfwSetWindowTitle(void* w, const char* t) { if (w && t) strncpy(((Window*)w)->title, t, 255); }
API void glfwSetWindowIcon(void* w, int n, const void* img) { (void)w; (void)n; (void)img; }
API void glfwGetWindowPos(void* w, int* x, int* y) { (void)w; if (x) *x = 0; if (y) *y = 0; }
API void glfwSetWindowPos(void* w, int x, int y) { (void)w; (void)x; (void)y; }
API void glfwGetWindowSize(void* w, int* x, int* y) { Window* win = w; if (x) *x = win ? win->width : 0; if (y) *y = win ? win->height : 0; }
API void glfwGetFramebufferSize(void* w, int* x, int* y) {
    int sw, sh;
    if (rd_surface_size(&sw, &sh)) glfwGetWindowSize(w, x, y);   // 0x0 = "minimized" to the engine
    else { if (x) *x = 0; if (y) *y = 0; }
}
API void glfwSetWindowSize(void* w, int x, int y) { (void)w; (void)x; (void)y; }
API void glfwSetWindowSizeLimits(void* w, int a, int b, int c, int d) { (void)w; (void)a; (void)b; (void)c; (void)d; }
API void glfwSetWindowAspectRatio(void* w, int n, int d) { (void)w; (void)n; (void)d; }
API void glfwGetWindowFrameSize(void* w, int* l, int* t, int* r, int* b) { (void)w; if (l) *l = 0; if (t) *t = 0; if (r) *r = 0; if (b) *b = 0; }
API void glfwGetWindowContentScale(void* w, float* x, float* y) { (void)w; if (x) *x = 1; if (y) *y = 1; }
API float glfwGetWindowOpacity(void* w) { (void)w; return 1; }
API void glfwSetWindowOpacity(void* w, float o) { (void)w; (void)o; }
API void glfwIconifyWindow(void* w) { (void)w; }
API void glfwRestoreWindow(void* w) { (void)w; }
API void glfwMaximizeWindow(void* w) { (void)w; }
API void glfwShowWindow(void* w) { (void)w; }
API void glfwHideWindow(void* w) { (void)w; }
API void glfwFocusWindow(void* w) { (void)w; }
API void glfwRequestWindowAttention(void* w) { (void)w; }
API void* glfwGetWindowMonitor(void* w) { (void)w; return &g_monitor; }
API void glfwSetWindowMonitor(void* w, void* m, int x, int y, int ww, int hh, int r) { (void)w; (void)m; (void)x; (void)y; (void)ww; (void)hh; (void)r; }
API int glfwGetWindowAttrib(void* w, int attrib) {
    (void)w;
    switch (attrib) {
        case GLFW_FOCUSED: case GLFW_VISIBLE: case GLFW_HOVERED: return GLFW_TRUE;
        case GLFW_CLIENT_API: return GLFW_NO_API;
        default: return 0;
    }
}
API void glfwSetWindowAttrib(void* w, int a, int v) { (void)w; (void)a; (void)v; }
API void glfwSetWindowUserPointer(void* w, void* p) { if (w) ((Window*)w)->user = p; }
API void* glfwGetWindowUserPointer(void* w) { return w ? ((Window*)w)->user : NULL; }

#define SETCB(name, field, type) \
    API void* name(void* w, void* cb) { Window* win = w; if (!win) return NULL; void* old = (void*)win->field; win->field = (type)cb; return old; }
SETCB(glfwSetWindowSizeCallback, sizeCb, GLFWwindowsizefun)
SETCB(glfwSetFramebufferSizeCallback, fbSizeCb, GLFWwindowsizefun)
SETCB(glfwSetCursorPosCallback, cursorCb, GLFWcursorposfun)
SETCB(glfwSetMouseButtonCallback, buttonCb, GLFWmousebuttonfun)
SETCB(glfwSetScrollCallback, scrollCb, GLFWscrollfun)
SETCB(glfwSetKeyCallback, keyCb, GLFWkeyfun)
SETCB(glfwSetCharCallback, charCb, GLFWcharfun)
SETCB(glfwSetWindowFocusCallback, focusCb, GLFWfocusfun)
SETCB(glfwSetWindowCloseCallback, closeCb, GLFWclosefun)
#define SETCB_UNUSED(name, slot) \
    API void* name(void* w, void* cb) { Window* win = w; if (!win) return NULL; void* old = win->otherCb[slot]; win->otherCb[slot] = cb; return old; }
SETCB_UNUSED(glfwSetWindowPosCallback, 0)
SETCB_UNUSED(glfwSetWindowRefreshCallback, 1)
SETCB_UNUSED(glfwSetWindowIconifyCallback, 2)
SETCB_UNUSED(glfwSetWindowMaximizeCallback, 3)
SETCB_UNUSED(glfwSetWindowContentScaleCallback, 4)
SETCB_UNUSED(glfwSetCharModsCallback, 5)
SETCB_UNUSED(glfwSetCursorEnterCallback, 6)
SETCB_UNUSED(glfwSetDropCallback, 7)
API void* glfwSetJoystickCallback(void* cb) { (void)cb; return NULL; }

// ===================================================================== events and input

// GLFW_MOD_* from the modifier keys held (Shift-click, Ctrl-click in the game).
static int mods(const Window* w) {
    int m = 0;
    if (w->keys[340] || w->keys[344]) m |= 0x0001;   // shift
    if (w->keys[341] || w->keys[345]) m |= 0x0002;   // control
    if (w->keys[342] || w->keys[346]) m |= 0x0004;   // alt
    if (w->keys[343] || w->keys[347]) m |= 0x0008;   // super
    return m;
}

static void dispatch(Event* e) {
    Window* w = g_window;
    if (!w) return;
    switch (e->type) {
        case EV_TOUCH:   // 0 down, 1 up, 2 move (left button); 3 down, 4 up (right button)
            w->cursorX = e->x; w->cursorY = e->y;
            if (w->cursorCb) w->cursorCb(w, e->x, e->y);
            if (e->a == 0 || e->a == 1 || e->a == 3 || e->a == 4) {
                int button = e->a >= 3 ? 1 : 0;   // GLFW_MOUSE_BUTTON_LEFT / _RIGHT
                w->buttons[button] = (e->a == 0 || e->a == 3) ? GLFW_PRESS : GLFW_RELEASE;
                if (w->buttonCb) w->buttonCb(w, button, w->buttons[button], mods(w));
            }
            break;
        case EV_BUTTON:
            w->cursorX = e->x; w->cursorY = e->y;
            if (w->cursorCb) w->cursorCb(w, e->x, e->y);
            if (e->a >= 0 && e->a <= GLFW_MOUSE_BUTTON_LAST) {
                w->buttons[e->a] = e->b ? GLFW_PRESS : GLFW_RELEASE;
                if (w->buttonCb) w->buttonCb(w, e->a, w->buttons[e->a], mods(w));
            }
            break;
        case EV_KEY:
            if (e->a >= 0 && e->a <= GLFW_KEY_LAST) w->keys[e->a] = e->b ? GLFW_PRESS : GLFW_RELEASE;
            if (w->keyCb) w->keyCb(w, e->a, e->a, e->b ? GLFW_PRESS : GLFW_RELEASE, mods(w));
            break;
        case EV_CHAR:
            if (w->charCb) w->charCb(w, (unsigned int)e->a);
            break;
        case EV_SCROLL:
            if (w->scrollCb) w->scrollCb(w, e->x, e->y);
            break;
        case EV_FOCUS:
            if (w->focusCb) w->focusCb(w, e->a);
            break;
        case EV_RESIZE:
            w->width = e->a; w->height = e->b;
            if (w->sizeCb) w->sizeCb(w, e->a, e->b);
            if (w->fbSizeCb) w->fbSizeCb(w, e->a, e->b);
            break;
        case EV_CLOSE:
            w->shouldClose = 1;
            if (w->closeCb) w->closeCb(w);
            break;
    }
}

API void glfwPollEvents(void) {
    PFN_rd_is_placing cb = g_is_placing_cb;
    if (cb) placing_store(cb());
    for (;;) {
        Event e;
        pthread_mutex_lock(&g_lock);
        if (g_qhead == g_qtail) { pthread_mutex_unlock(&g_lock); return; }
        e = g_queue[g_qhead];
        g_qhead = (g_qhead + 1) % QSIZE;
        pthread_mutex_unlock(&g_lock);
        dispatch(&e);
    }
}
API void glfwWaitEvents(void) { glfwPollEvents(); }
API void glfwWaitEventsTimeout(double t) { (void)t; glfwPollEvents(); }
API void glfwPostEmptyEvent(void) {}

API int glfwGetInputMode(void* w, int mode) { Window* win = w; int i = mode - GLFW_CURSOR; return win && i >= 0 && i < 8 ? win->inputModes[i] : 0; }
API void glfwSetInputMode(void* w, int mode, int value) { Window* win = w; int i = mode - GLFW_CURSOR; if (win && i >= 0 && i < 8) win->inputModes[i] = value; }
API int glfwRawMouseMotionSupported(void) { return GLFW_FALSE; }
API const char* glfwGetKeyName(int key, int scancode) { (void)key; (void)scancode; return NULL; }
API int glfwGetKeyScancode(int key) { return key; }
API int glfwGetKey(void* w, int key) { Window* win = w; return win && key >= 0 && key <= GLFW_KEY_LAST ? win->keys[key] : 0; }
API int glfwGetMouseButton(void* w, int b) { Window* win = w; return win && b >= 0 && b <= GLFW_MOUSE_BUTTON_LAST ? win->buttons[b] : 0; }
API void glfwGetCursorPos(void* w, double* x, double* y) { Window* win = w; if (x) *x = win ? win->cursorX : 0; if (y) *y = win ? win->cursorY : 0; }
// A game or mod moving the pointer, as desktop GLFW does: kept until Java takes it on its next frame
// (ClrActivity.glfwTakeCursorWarp) and moves the drawn cursor there.
API void glfwSetCursorPos(void* w, double x, double y) {
    Window* win = w;
    if (!win) return;
    win->cursorX = x; win->cursorY = y;
    pthread_mutex_lock(&g_warp_lock);
    g_warpX = x; g_warpY = y; g_warpPending = 1;
    pthread_mutex_unlock(&g_warp_lock);
}

static int g_cursor_dummy;
API void* glfwCreateCursor(const void* img, int x, int y) { (void)img; (void)x; (void)y; return &g_cursor_dummy; }
API void* glfwCreateStandardCursor(int shape) { (void)shape; return &g_cursor_dummy; }
API void glfwDestroyCursor(void* c) { (void)c; }
API void glfwSetCursor(void* w, void* c) { (void)w; (void)c; }

API void glfwSetClipboardString(void* w, const char* s) { (void)w; if (s) strncpy(g_clipboard, s, sizeof(g_clipboard) - 1); }
API const char* glfwGetClipboardString(void* w) { (void)w; return g_clipboard; }

// Joysticks: none yet (the gamepad comes through Android later).
API int glfwJoystickPresent(int j) { (void)j; return GLFW_FALSE; }
API const float* glfwGetJoystickAxes(int j, int* n) { (void)j; if (n) *n = 0; return NULL; }
API const unsigned char* glfwGetJoystickButtons(int j, int* n) { (void)j; if (n) *n = 0; return NULL; }
API const unsigned char* glfwGetJoystickHats(int j, int* n) { (void)j; if (n) *n = 0; return NULL; }
API const char* glfwGetJoystickName(int j) { (void)j; return NULL; }
API const char* glfwGetJoystickGUID(int j) { (void)j; return NULL; }
API void glfwSetJoystickUserPointer(int j, void* p) { (void)j; (void)p; }
API void* glfwGetJoystickUserPointer(int j) { (void)j; return NULL; }
API int glfwJoystickIsGamepad(int j) { (void)j; return GLFW_FALSE; }
API int glfwUpdateGamepadMappings(const char* s) { (void)s; return GLFW_TRUE; }
API const char* glfwGetGamepadName(int j) { (void)j; return NULL; }
API int glfwGetGamepadState(int j, void* s) { (void)j; (void)s; return GLFW_FALSE; }

// ===================================================================== Vulkan

static PFN_getproc get_proc(void) {
    if (g_vkGetInstanceProcAddr) return g_vkGetInstanceProcAddr;
    void* vk = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);   // the APK's wrapper (vulkan_wrapper.c) when present
    if (vk) g_vkGetInstanceProcAddr = (PFN_getproc)dlsym(vk, "vkGetInstanceProcAddr");
    return g_vkGetInstanceProcAddr;
}

API int glfwVulkanSupported(void) { return get_proc() != NULL; }

static const char* g_extensions[] = { "VK_KHR_surface", "VK_KHR_android_surface" };
API const char** glfwGetRequiredInstanceExtensions(uint32_t* count) { if (count) *count = 2; return g_extensions; }

API void* glfwGetInstanceProcAddress(void* instance, const char* name) {
    PFN_getproc gp = get_proc();
    return gp ? gp(instance, name) : NULL;
}

API int glfwGetPhysicalDevicePresentationSupport(void* instance, void* device, uint32_t family) {
    (void)instance; (void)device; (void)family;
    return GLFW_TRUE;   // Android presents from any graphics queue family
}

typedef struct { int sType; const void* pNext; uint32_t flags; ANativeWindow* window; } VkAndroidSurfaceCreateInfoKHR;
typedef int (*PFN_vkCreateAndroidSurfaceKHR)(void* instance, const VkAndroidSurfaceCreateInfoKHR* info,
                                             const void* allocator, uint64_t* surface);

API int glfwCreateWindowSurface(void* instance, void* window, const void* allocator, uint64_t* surface) {
    (void)window;
    PFN_getproc gp = get_proc();
    PFN_vkCreateAndroidSurfaceKHR create = gp ? (PFN_vkCreateAndroidSurfaceKHR)gp(instance, "vkCreateAndroidSurfaceKHR") : NULL;
    struct timespec until;
    clock_gettime(CLOCK_REALTIME, &until);
    until.tv_sec += 5;
    pthread_mutex_lock(&g_lock);
    // The engine comes here when the window has a size again, and it may be gone a moment later.
    while (!g_native && pthread_cond_timedwait(&g_surface_cond, &g_lock, &until) == 0) {}
    ANativeWindow* native = g_native;
    if (native) ANativeWindow_acquire(native);
    int gen = g_surfaceGen;
    pthread_mutex_unlock(&g_lock);
    if (!create || !native) {
        LOGW("glfwCreateWindowSurface: %s", create ? "no surface" : "no vkCreateAndroidSurfaceKHR");
        if (native) ANativeWindow_release(native);
        *surface = 0;
        return -7;   // VK_ERROR_EXTENSION_NOT_PRESENT
    }
    VkAndroidSurfaceCreateInfoKHR info = { 1000008000, NULL, 0, native };   // VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR
    int r = create(instance, &info, allocator, surface);
    ANativeWindow_release(native);
    if (r == 0) {
        pthread_mutex_lock(&g_lock);
        g_vkSurfaceGen = gen;
        pthread_mutex_unlock(&g_lock);
    }
    LOGI("glfwCreateWindowSurface -> %d", r);
    return r;
}

// ===================================================================== no GL, no other platforms

API void glfwMakeContextCurrent(void* w) { (void)w; }
API void* glfwGetCurrentContext(void) { return NULL; }
API void glfwSwapBuffers(void* w) { (void)w; }
API void glfwSwapInterval(int i) { (void)i; }
API int glfwExtensionSupported(const char* e) { (void)e; return GLFW_FALSE; }
API void* glfwGetProcAddress(const char* n) { (void)n; return NULL; }
API void* glfwGetEGLDisplay(void) { return NULL; }
API void* glfwGetEGLContext(void* w) { (void)w; return NULL; }
API void* glfwGetEGLSurface(void* w) { (void)w; return NULL; }
API void* glfwGetGLXContext(void* w) { (void)w; return NULL; }
API uint64_t glfwGetGLXWindow(void* w) { (void)w; return 0; }
API void* glfwGetWGLContext(void* w) { (void)w; return NULL; }
API void* glfwGetNSGLContext(void* w) { (void)w; return NULL; }
API void* glfwGetOSMesaContext(void* w) { (void)w; return NULL; }
API int glfwGetOSMesaColorBuffer(void* w, int* a, int* b, int* c, void** d) { (void)w; (void)a; (void)b; (void)c; (void)d; return GLFW_FALSE; }
API int glfwGetOSMesaDepthBuffer(void* w, int* a, int* b, int* c, void** d) { (void)w; (void)a; (void)b; (void)c; (void)d; return GLFW_FALSE; }
API void* glfwGetX11Display(void) { return NULL; }
API uint64_t glfwGetX11Window(void* w) { (void)w; return 0; }
API uint64_t glfwGetX11Adapter(void* m) { (void)m; return 0; }
API uint64_t glfwGetX11Monitor(void* m) { (void)m; return 0; }
API void glfwSetX11SelectionString(const char* s) { (void)s; }
API const char* glfwGetX11SelectionString(void) { return NULL; }
API void* glfwGetWaylandDisplay(void) { return NULL; }
API void* glfwGetWaylandWindow(void* w) { (void)w; return NULL; }
API void* glfwGetWaylandMonitor(void* m) { (void)m; return NULL; }
API const char* glfwGetWin32Adapter(void* m) { (void)m; return NULL; }
API const char* glfwGetWin32Monitor(void* m) { (void)m; return NULL; }
API void* glfwGetWin32Window(void* w) { (void)w; return NULL; }
API uint32_t glfwGetCocoaMonitor(void* m) { (void)m; return 0; }
API void* glfwGetCocoaWindow(void* w) { (void)w; return NULL; }
API void* glfwGetCocoaView(void* w) { (void)w; return NULL; }
