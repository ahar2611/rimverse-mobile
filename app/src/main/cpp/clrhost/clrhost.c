// libclrhost.so — hosts .NET (CoreCLR for Android) for RimWorld 1.7, which no longer runs on Unity
// but on Ludeon's Waylith engine over .NET 10. Stage 1 of the port: start the runtime from the
// official android-arm64 runtime pack, run the game's RimWorld.dll, and log everything (stdout,
// stderr and the runtime's own error writer) to logcat and a file, so the first native library the
// game cannot find is visible. Runs in its own process (ClrActivity, ":clr"): a CoreCLR is
// initialised once per process and box64's linker hooks must never be around it.
#include <jni.h>
#include <android/dlext.h>
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

#include "../memfile/rd_memfile.h"
#include "clrwatch.h"

#define TAG "RimDroid/clr"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

typedef int (*coreclr_initialize_fn)(const char* exePath, const char* appDomainFriendlyName, int propertyCount,
                                     const char** propertyKeys, const char** propertyValues,
                                     void** hostHandle, unsigned int* domainId);
typedef int (*coreclr_execute_assembly_fn)(void* hostHandle, unsigned int domainId, int argc, const char** argv,
                                           const char* managedAssemblyPath, unsigned int* exitCode);
typedef void (*coreclr_error_writer_fn)(const char* message);
typedef int (*coreclr_set_error_writer_fn)(coreclr_error_writer_fn writer);

static FILE* g_log;
static pthread_mutex_t g_log_lock = PTHREAD_MUTEX_INITIALIZER;

static void log_line(int prio, const char* line) {
    __android_log_write(prio, TAG, line);
    pthread_mutex_lock(&g_log_lock);
    if (g_log) { fputs(line, g_log); fputc('\n', g_log); fflush(g_log); }
    pthread_mutex_unlock(&g_log_lock);
}

static void error_writer(const char* message) { log_line(ANDROID_LOG_ERROR, message); }

// stdout/stderr of the managed side (Console.WriteLine, unhandled exceptions) go to a pipe that this
// thread splits into lines.
static void* pipe_reader(void* arg) {
    int fd = (int)(intptr_t)arg;
    char buf[4096], line[4096];
    size_t len = 0;
    ssize_t n;
    while ((n = read(fd, buf, sizeof(buf))) > 0) {
        for (ssize_t i = 0; i < n; i++) {
            if (buf[i] == '\n' || len == sizeof(line) - 1) {
                line[len] = 0;
                log_line(ANDROID_LOG_INFO, line);
                len = 0;
            } else if (buf[i] != '\r') {
                line[len++] = buf[i];
            }
        }
    }
    return NULL;
}

static void redirect_std(void) {
    int fds[2];
    if (pipe(fds) != 0) return;
    dup2(fds[1], 1);
    dup2(fds[1], 2);
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);
    pthread_t t;
    pthread_create(&t, NULL, pipe_reader, (void*)(intptr_t)fds[0]);
    pthread_detach(t);
}

static char** to_cstrings(JNIEnv* env, jobjectArray arr, int* count) {
    int n = arr ? (*env)->GetArrayLength(env, arr) : 0;
    char** out = calloc((size_t)n + 1, sizeof(char*));
    for (int i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, arr, i);
        const char* c = (*env)->GetStringUTFChars(env, s, NULL);
        out[i] = strdup(c);
        (*env)->ReleaseStringUTFChars(env, s, c);
        (*env)->DeleteLocalRef(env, s);
    }
    *count = n;
    return out;
}

// The code the game ends with, 0 unless .NET says otherwise: an exit handler isn't told which code exit() got.
static atomic_int g_exit_code;

static void exit_now(void) { _exit(atomic_load(&g_exit_code)); }

// StartupHook, as the runtime shuts down. A game that caught its own crash ends with 1: without this it
// looked like Quit, so there was no crash card and nobody heard of it.
__attribute__((visibility("default"))) void rd_clr_set_exit_code(int code) { atomic_store(&g_exit_code, code); }

// The game could not start at all. Going back to the app left the player with a black screen and nobody with
// a report, so the process ends as a crash: the launcher then shows its crash card, and the message stands in
// the crash record as well as in dotnet.log.
__attribute__((noreturn)) static void could_not_start(const char* msg) {
    log_line(ANDROID_LOG_ERROR, msg);
    usleep(200 * 1000);   // what .NET printed last may still be on its way through the pipe
    __android_log_assert(NULL, TAG, "%s", msg);
}

// RimWorld 1.7.5013+ opens its window through Waylith's own Android backend, which must be set up
// with a JNIEnv that sees the app's classes (AndroidHost.Initialize looks up
// com.ludeon.waylith.WaylithActivity). RimDroidClrHooks does that from the game's startup hook, which
// runs on this same thread inside runClr, so the env of this call is the right one.
static JNIEnv* g_env;
static JavaVM* g_jvm;
static jclass g_activity_class;
static jmethodID g_waylith_ready_method;
static jmethodID g_haptic_method;
static jmethodID g_share_method;
static jmethodID g_load_failed_method;
static jmethodID g_ui_fault_method;

// ---- C# mod <-> ClrActivity bridge (haptics, back, background autosave, radial hold) ----
static pthread_mutex_t g_bridge_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_save_cond = PTHREAD_COND_INITIALIZER;
static int g_mod_flags = 0;
#define ACTION_Q_CAP 32
static int g_action_q[ACTION_Q_CAP];
static int g_action_head = 0, g_action_tail = 0;
static int g_touch_holding = 0;
static float g_touch_x = 0.0f, g_touch_y = 0.0f;
// The same touch once it has left the spot it landed on (1), and where the finger is by then.
static int g_finger_moved = 0;
static float g_finger_x = 0.0f, g_finger_y = 0.0f;
static int g_safe_left = 0, g_safe_top = 0, g_safe_right = 0, g_safe_bottom = 0;
// The display cutout's own rect per side (0 left, 1 top, 2 right, 3 bottom): x, y, w, h in buffer
// pixels from the top left; w or h 0 = no cutout on that side.
static int g_cutout[4][4];
static uint64_t g_save_gen = 0, g_save_ack_gen = 0;
static uint64_t g_saves_begun = 0;   // saves the mod said it begins (rd_clr_set_game_state)

// Bridge version handshake (B1). The app's side: 2 = haptic kinds 3-6, battery/thermal, share;
// 3 = haptic kinds 7-14 (Select, Success, Error, Warning, Light, Medium, Heavy, Soft);
// 4 = the start cover holds until the mod's START_DONE (1<<10); 5 = start progress in the flags
// (percent bits 16-22, step bits 24-25); 6 = the saves gate (RIMVERSE_SAVES_GATE);
// 7 = rd_clr_get_low_power_glass (X6: the Battery preset eases the glass);
// 8 = rd_clr_get_animator_scale_x100 (F3: Android's animation speed, 0 = animations removed);
// 9 = rd_clr_get_ease_off (X1 + X5: easing off for a low battery or heat, its switch, the own preset);
// 10 = rd_clr_get_cover (S7: the shade, a system dialog or a call covers the game);
// 11 = rd_clr_get_extras (the Mods page's Built in extras: which groups are switched on);
// 12 = rd_clr_get_cutout_rect (the camera hole's own rect per side, for the 12 dp gap from the notch);
// 13 = rd_clr_get_ringer_mode (A8 Hush on silent: the phone's ringer mode).
// (No number: rd_clr_set_screen_tag, X9 stutters by screen, rd_clr_set_game_state, what was going on
// before a crash, rd_clr_get_finger_way, which way a drag goes, rd_clr_set_colony_load, how much there is
// to work out in a colony, rd_clr_get_input_devices, what is attached, and rd_clr_set_ui_fault, a screen that could
// not be drawn; the mod finds them by their symbols.)
// The mod reports its own with rd_clr_set_mod_bridge_version; each side uses only what both know.
#define APP_BRIDGE_VERSION 13
static int g_mod_bridge_version = 1;
// Battery and thermal state, kept current by ClrActivity (on change, at most every 30 s).
static int g_battery_pct = -1, g_battery_charging = 0, g_thermal = -1;
// Colony size for real-device results (D2), set by the mod when a colony loads or grows.
static int g_colonists = -1, g_map_size = -1;
// What makes a colony heavy (D20), set by the mod: its day, animals, loose things, the save's size in KB and
// what one step of the game takes in microseconds. -1 = not known.
static int g_colony_load[5] = { -1, -1, -1, -1, -1 };
// What the game is doing, for "just before a crash" in reports: the speed (0 paused, 1-4 as TimeSpeed,
// -1 no map) and 1 while a save is being written. -2 / -1 = an older mod that doesn't say.
static int g_game_speed = -2, g_saving = -1;
// Performance presets: the frame rate the launcher wants now (-1 = no opinion, 0 = no cap).
static int g_frame_target = -1;
// X6: 1 while the Battery preset is on (chosen, or because the battery is low): the mod turns the blur
// behind its panels and the grain off and keeps the tint. 0 = the player's own look. -1 = not told yet.
static int g_low_power_glass = -1;
// F3: Android's animator duration scale x 100 (100 = normal, 0 = "Remove animations"), -1 = not told yet.
static int g_animator_scale_x100 = -1;
// X1 + X5: bits 0-1 = why the game eases off now (0 = it doesn't, 1 = battery low, 2 = phone hot),
// bit 2 = the launcher's "Ease off when low or hot" switch is on, bits 8-9 = the player's own preset
// (0 Battery, 1 Balanced, 2 Smooth). -1 = not told yet.
static int g_ease_off = -1;
// S7 (bridge 10): what covers the game now. Bit 0 = the window lost focus (the shade, a system
// dialog, the share sheet, another app in split screen, or leaving the app); bit 1 = a call is
// active (Android's audio mode is IN_CALL or IN_COMMUNICATION, which voice chat apps use too).
static int g_cover = 0;
// Bridge 11: the Built in extras the player keeps on (launcher Mods page). Bit N = group N on:
// 0 bill and research tools, 1 colonist warnings, 2 group orders, 3 build sorting, 4 gear and health
// details, 5 plant planner, 6 colonist table. Bits 16 + N: group N has a switch in this launcher (the
// mod counts a group the launcher does not name as on). -1 = not told (an older launcher): all on.
static int g_extras = -1;
// A8 (bridge 13): the phone's ringer mode as Android names it: 0 silent, 1 vibrate, 2 normal.
// -1 = not told yet (treat as normal). Kept current by ClrActivity (RINGER_MODE_CHANGED_ACTION).
static int g_ringer = -1;
// The real mouse or touchpad (1), keyboard with letters (2) and controller (4) attached right now, for
// the game's settings that need one. -1 = not told yet. Kept current by ClrActivity (AttachedDevices).
static int g_input_devices = -1;
// X9 stutters by screen: the screens the mod has named (rd_clr_set_screen_tag), with when each began
// (CLOCK_MONOTONIC ns), the last SCREEN_RING of them; entry n sits at n % SCREEN_RING. ClrActivity reads
// the new ones once a second and matches them to the stutter start times (libglfw's stutterStarts).
#define SCREEN_RING 32
#define SCREEN_TAG_MAX 64
static char g_screen_tag[SCREEN_RING][SCREEN_TAG_MAX + 1];
static unsigned long long g_screen_ns[SCREEN_RING];
static unsigned long long g_screen_count = 0;
// Bit 0 stays set until the mod has read it once after focus came back, so a mod whose frames stop
// while the shade is down still sees cover=1 on its first frame back.
static int g_cover_latch = 0;

static void push_action_locked(int action) {
    int next = (g_action_tail + 1) % ACTION_Q_CAP;
    if (next != g_action_head) {
        g_action_q[g_action_tail] = action;
        g_action_tail = next;
    }
}

static void cache_activity_refs(JNIEnv* env, jclass clazz) {
    if (!g_jvm) (*env)->GetJavaVM(env, &g_jvm);
    if (!g_activity_class && clazz) {
        g_activity_class = (jclass)(*env)->NewGlobalRef(env, clazz);
    }
    if (g_activity_class) {
        if (!g_waylith_ready_method)
            g_waylith_ready_method = (*env)->GetStaticMethodID(env, g_activity_class, "onWaylithReady", "()V");
        if (!g_haptic_method)
            g_haptic_method = (*env)->GetStaticMethodID(env, g_activity_class, "onNativeHaptic", "(I)V");
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        if (!g_share_method)
            g_share_method = (*env)->GetStaticMethodID(env, g_activity_class, "onNativeShare",
                                                       "(Ljava/lang/String;Ljava/lang/String;)V");
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        if (!g_load_failed_method)
            g_load_failed_method = (*env)->GetStaticMethodID(env, g_activity_class, "onLoadFailed", "(Ljava/lang/String;)V");
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        if (!g_ui_fault_method)
            g_ui_fault_method = (*env)->GetStaticMethodID(env, g_activity_class, "onUiFault", "(Ljava/lang/String;)V");
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    }
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* reserved) {
    (void)reserved;
    g_jvm = vm;
    JNIEnv* env = NULL;
    if ((*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6) == JNI_OK && env) {
        jclass cls = (*env)->FindClass(env, "com/rimdroid/ClrActivity");
        if (cls) {
            cache_activity_refs(env, cls);
            (*env)->DeleteLocalRef(env, cls);
        } else if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    }
    return JNI_VERSION_1_6;
}

__attribute__((visibility("default"))) void* rd_clr_jni_env(void) { return g_env; }

// The startup hook has called AndroidHost.Initialize: ClrActivity may now talk to the engine.
__attribute__((visibility("default"))) void rd_clr_waylith_ready(void) {
    if (!g_env || !g_activity_class) return;
    jmethodID m = g_waylith_ready_method
        ? g_waylith_ready_method
        : (*g_env)->GetStaticMethodID(g_env, g_activity_class, "onWaylithReady", "()V");
    if (m) (*g_env)->CallStaticVoidMethod(g_env, g_activity_class, m);
    if ((*g_env)->ExceptionCheck(g_env)) (*g_env)->ExceptionClear(g_env);
}

// Called from any C# thread to trigger an Android haptic feedback effect on ClrActivity.
__attribute__((visibility("default"))) void rd_clr_haptic(int kind) {
    JavaVM* vm = g_jvm;
    jclass cls = g_activity_class;
    jmethodID m = g_haptic_method;
    if (!vm || !cls || !m) return;
    JNIEnv* env = NULL;
    jint res = (*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6);
    if (res == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThreadAsDaemon(vm, &env, NULL) != JNI_OK) return;
    } else if (res != JNI_OK) {
        return;
    }
    (*env)->CallStaticVoidMethod(env, cls, m, (jint)kind);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

static JNIEnv* attach_env(void) {
    JavaVM* vm = g_jvm;
    if (!vm) return NULL;
    JNIEnv* env = NULL;
    jint res = (*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6);
    if (res == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThreadAsDaemon(vm, &env, NULL) != JNI_OK) return NULL;
    } else if (res != JNI_OK) {
        return NULL;
    }
    return env;
}

// ---- Bridge v2 (B1) ----
__attribute__((visibility("default"))) int rd_clr_bridge_version(void) { return APP_BRIDGE_VERSION; }

__attribute__((visibility("default"))) void rd_clr_set_mod_bridge_version(int version) {
    pthread_mutex_lock(&g_bridge_lock);
    g_mod_bridge_version = version;
    pthread_mutex_unlock(&g_bridge_lock);
}

// Battery percent (-1 unknown), charging (0/1) and PowerManager thermal status (-1 unknown, 0 none ..
// 6 shutdown). Returns 1 once the app has reported at least once.
__attribute__((visibility("default"))) int rd_clr_get_battery(int* percent, int* charging, int* thermal) {
    pthread_mutex_lock(&g_bridge_lock);
    if (percent) *percent = g_battery_pct;
    if (charging) *charging = g_battery_charging;
    if (thermal) *thermal = g_thermal;
    int known = g_battery_pct >= 0;
    pthread_mutex_unlock(&g_bridge_lock);
    return known;
}

// Opens Android's share sheet for a file (UTF-8 path inside the game's folder or the app's cache),
// with a short text. Either may be NULL. Returns at once; the sheet opens on the UI thread.
__attribute__((visibility("default"))) void rd_clr_share(const char* path, const char* text) {
    jclass cls = g_activity_class;
    jmethodID m = g_share_method;
    if (!cls || !m) return;
    JNIEnv* env = attach_env();
    if (!env) return;
    jstring jp = path ? (*env)->NewStringUTF(env, path) : NULL;
    jstring jt = text ? (*env)->NewStringUTF(env, text) : NULL;
    (*env)->CallStaticVoidMethod(env, cls, m, jp, jt);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (jp) (*env)->DeleteLocalRef(env, jp);
    if (jt) (*env)->DeleteLocalRef(env, jt);
}

// LoadWatch.cs. Open: the game's own loading is over, but it isn't loaded: either a mod loads the rest in its
// own way, or it failed. Nobody hears "the start is done" (MOD_FLAG_START_DONE, 1<<10) before that is known.
static atomic_int g_load_open;
__attribute__((visibility("default"))) void rd_clr_set_load_open(int open) { atomic_store(&g_load_open, open ? 1 : 0); }

// The game could not finish loading, "text" is its own error (or ""). What is on the screen by now is a main
// menu that can't be used, so the app writes down why and the process ends, as after Quit but with an exit
// code that isn't 0: the launcher comes up again and says what happened. Does not return.
__attribute__((visibility("default"))) void rd_clr_load_failed(const char* text) {
    atomic_store(&g_load_open, 1);
    log_line(ANDROID_LOG_ERROR, "the game could not finish loading, closing it");
    JNIEnv* env = g_activity_class && g_load_failed_method ? attach_env() : NULL;
    if (env) {
        jstring jt = text ? (*env)->NewStringUTF(env, text) : NULL;
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        (*env)->CallStaticVoidMethod(env, g_activity_class, g_load_failed_method, jt);
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    }
    usleep(200 * 1000);   // the last lines may still be on their way to the logs
    _exit(1);
}

// Colonists on the player's maps and the main map's width in cells (-1 = unknown). Cheap; call it
// when a colony loads and now and then after (e.g. once an in-game day).
__attribute__((visibility("default"))) void rd_clr_set_colony_info(int colonists, int map_size) {
    pthread_mutex_lock(&g_bridge_lock);
    g_colonists = colonists;
    g_map_size = map_size;
    pthread_mutex_unlock(&g_bridge_lock);
}

// D20: the colony's day, the animals and the loose things on the player's home maps, the size of its save file
// and the average time of one game step so far (-1 = not known, each on its own). Cheap; about once a minute.
__attribute__((visibility("default"))) void rd_clr_set_colony_load(int day, int animals, int items, int save_kb, int step_us) {
    pthread_mutex_lock(&g_bridge_lock);
    g_colony_load[0] = day;
    g_colony_load[1] = animals;
    g_colony_load[2] = items;
    g_colony_load[3] = save_kb;
    g_colony_load[4] = step_us;
    pthread_mutex_unlock(&g_bridge_lock);
}

// 1 while the app is out of sight (between the activity's onStop and onStart). HeapTidy.cs asks.
static atomic_int g_in_background;
__attribute__((visibility("default"))) int rd_clr_in_background(void) { return atomic_load(&g_in_background); }
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetBackground(JNIEnv* env, jclass clazz, jboolean on) {
    (void)env; (void)clazz;
    atomic_store(&g_in_background, on ? 1 : 0);
}

// 2 while the game writes a save, 1 while the save asked for on leaving (nativeBeginPauseSave) is not answered yet
// (it stays 1 with no mod to answer), 0 otherwise. AwayMemory.cs starts only after it.
__attribute__((visibility("default"))) int rd_clr_save_pending(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_saving == 1 ? 2 : g_save_ack_gen < g_save_gen ? 1 : 0;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

// Asks .NET to write down what it measured about the game's code, for the next start (KeptProfile.cs). The number of
// methods in the file, 0 when too few are new, -1 when this .NET can't: only our own build of it can (tools/dotnet-runtime).
static int (*g_keep_profile)(int);
__attribute__((visibility("default"))) int rd_clr_keep_profile(int at_least) { return g_keep_profile ? g_keep_profile(at_least) : -1; }

// 1 once all mods have changed the game's code (our mod says when): from then on .NET compiles a method that it had to
// compile again in the middle of a long loop in an earlier game at full speed right away. That code has small methods built
// in, so a change that comes later would not be seen in there. -1 when this .NET can't (tools/dotnet-runtime, patch 9).
static int (*g_long_loops)(int);
__attribute__((visibility("default"))) int rd_clr_long_loops(int now) { return g_long_loops ? g_long_loops(now) : -1; }

// 1 while the phone runs short of memory: .NET hands back what its next collections empty instead of keeping it a while
// (HeapTidy.cs, only our own build of it can). -1 when it can't.
static void (*g_hand_back)(int);
__attribute__((visibility("default"))) int rd_clr_hand_back(int on) { if (!g_hand_back) return -1; g_hand_back(on); return on; }


// A line for $HOME/memory.log from managed code (rd_memfile.h).
__attribute__((visibility("default"))) void rd_clr_memory_line(const char* text) { if (text) rd_memfile_line("%s", text); }

// The game's speed (0 paused, 1-4 as TimeSpeed, -1 with no map) and whether it is saving right now. The
// mod calls it when either changes, from any thread, and sets saving before the save blocks the game
// thread. Found by its symbol (a missing one = an older app), so it has no bridge number.
__attribute__((visibility("default"))) void rd_clr_set_game_state(int speed, int saving) {
    pthread_mutex_lock(&g_bridge_lock);
    g_game_speed = speed < 0 ? -1 : speed > 4 ? 4 : speed;
    if (saving && g_saving != 1) { g_saves_begun++; pthread_cond_broadcast(&g_save_cond); }
    g_saving = saving ? 1 : 0;
    pthread_mutex_unlock(&g_bridge_lock);
}

// The frame rate the launcher wants right now: the preset's, Battery's while the battery is low (X5),
// or the screen's slowest while paused on Balanced. -1 = leave the game's own, 0 = no cap. Poll it
// about once a second and apply it when it changes.
__attribute__((visibility("default"))) int rd_clr_get_frame_target(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_frame_target;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

// X6: whether the glass should rest now (see g_low_power_glass). Poll it with the frame target and,
// when it changes mid-game, fade between the looks (F3 Short), never pop.
__attribute__((visibility("default"))) int rd_clr_get_low_power_glass(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_low_power_glass;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetLowPowerGlass(JNIEnv* env, jclass clazz, jint on) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_low_power_glass = on ? 1 : 0;
    pthread_mutex_unlock(&g_bridge_lock);
}

// F3: the phone's animation speed (Settings > Accessibility / Developer options), x 100. At 0 the mod
// makes its motion instant; -1 = unknown (treat as 100).
__attribute__((visibility("default"))) int rd_clr_get_animator_scale_x100(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_animator_scale_x100;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetAnimatorScale(JNIEnv* env, jclass clazz, jint x100) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_animator_scale_x100 = x100 < 0 ? -1 : x100;
    pthread_mutex_unlock(&g_bridge_lock);
}

// X1 + X5 (bridge 9): see g_ease_off. Poll it with the frame target; the launcher has already moved
// the frame target and rd_clr_get_low_power_glass to Battery's, the mod shows the chip and stretches
// its autosave interval. -1 = not told yet (treat as 0 with the switch on).
__attribute__((visibility("default"))) int rd_clr_get_ease_off(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_ease_off;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetEaseOff(JNIEnv* env, jclass clazz, jint value) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_ease_off = (int)value;
    pthread_mutex_unlock(&g_bridge_lock);
}

// Bridge 11: see g_extras. Set once before the game starts; read it at start. A group the real mod
// replaces steps aside on the mod's own check, whatever this says.
__attribute__((visibility("default"))) int rd_clr_get_extras(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_extras;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetExtras(JNIEnv* env, jclass clazz, jint mask) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_extras = mask < 0 ? -1 : (int)mask;
    pthread_mutex_unlock(&g_bridge_lock);
}

// S7 (bridge 10): see g_cover. A plain read, fine to poll every frame. 0 = nothing covers the game.
__attribute__((visibility("default"))) int rd_clr_get_cover(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_cover | g_cover_latch;
    if (!(g_cover & 1)) g_cover_latch = 0;   // focus is back: this read hands over the latched bit
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

// The mod's name for a screen without anything else in it: at most 64 of [A-Za-z0-9._:-]. Its length, 0 = none.
static int copy_tag(const char* tag, char out[SCREEN_TAG_MAX + 1]) {
    int n = 0;
    for (const char* p = tag; p && *p && n < SCREEN_TAG_MAX; p++) {
        char ch = *p;
        int ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')
                 || ch == '.' || ch == '_' || ch == ':' || ch == '-';
        if (ok) out[n++] = ch;
    }
    out[n] = 0;
    return n;
}

// X9: the screen the player is on now, as a coarse tag with nothing personal in it (map, world, research,
// trade, caravan, menu, newcolony, loading, window:<WindowClass>, mod:<packageId>). The mod calls it only
// when the tag changes and finds it by its symbol (a missing one = an older app), so it has no bridge
// number. The pointer is the mod's for the call only: keep a copy, at most 64 of [A-Za-z0-9._:-].
__attribute__((visibility("default"))) void rd_clr_set_screen_tag(const char* tag) {
    char buf[SCREEN_TAG_MAX + 1];
    int n = copy_tag(tag, buf);
    if (n == 0) return;
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    unsigned long long now = (unsigned long long)ts.tv_sec * 1000000000ull + (unsigned long long)ts.tv_nsec;
    pthread_mutex_lock(&g_bridge_lock);
    int same = g_screen_count > 0 && strcmp(g_screen_tag[(g_screen_count - 1) % SCREEN_RING], buf) == 0;
    if (!same) {
        unsigned long long i = g_screen_count % SCREEN_RING;
        memcpy(g_screen_tag[i], buf, (size_t)n + 1);
        g_screen_ns[i] = now;
        g_screen_count++;
    }
    pthread_mutex_unlock(&g_bridge_lock);
    if (!same) LOGI("screen: %s", buf);
}

// D22: the game's own UI could not be drawn (a black screen), "screen" is the tag of the one it happened on. The mod
// calls it once per screen and game, from any thread, and finds it by its symbol (a missing one = an older app). It is
// on disk when this returns: the player often swipes the game away right then, with no time left for a later read.
__attribute__((visibility("default"))) void rd_clr_set_ui_fault(const char* screen) {
    char buf[SCREEN_TAG_MAX + 1];
    if (copy_tag(screen, buf) == 0) return;
    LOGI("the mod says that a screen could not be drawn");
    JNIEnv* env = g_activity_class && g_ui_fault_method ? attach_env() : NULL;
    if (!env) return;
    jstring js = (*env)->NewStringUTF(env, buf);
    if (js) (*env)->CallStaticVoidMethod(env, g_activity_class, g_ui_fault_method, js);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (js) (*env)->DeleteLocalRef(env, js);
}

// A8 (bridge 13): see g_ringer. A plain read, fine to poll every frame. The mod goes quiet on 0 or 1
// when its "Hush on silent" switch is on.
__attribute__((visibility("default"))) int rd_clr_get_ringer_mode(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_ringer;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetRinger(JNIEnv* env, jclass clazz, jint mode) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_ringer = mode < 0 || mode > 2 ? -1 : (int)mode;
    pthread_mutex_unlock(&g_bridge_lock);
}

// See g_input_devices. A plain read, fine to poll every frame.
__attribute__((visibility("default"))) int rd_clr_get_input_devices(void) {
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_input_devices;
    pthread_mutex_unlock(&g_bridge_lock);
    return v;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetInputDevices(JNIEnv* env, jclass clazz, jint bits) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_input_devices = (int)bits & 7;
    pthread_mutex_unlock(&g_bridge_lock);
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetCover(JNIEnv* env, jclass clazz, jint bits) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_cover = (int)bits & 3;
    if (g_cover & 1) g_cover_latch = 1;
    pthread_mutex_unlock(&g_bridge_lock);
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetFrameTarget(JNIEnv* env, jclass clazz, jint fps) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_frame_target = (int)fps;
    pthread_mutex_unlock(&g_bridge_lock);
}

// Colonists and map size, and in an array of seven also the colony's day, animals, loose things, save size and step time.
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeGetColonyInfo(JNIEnv* env, jclass clazz, jintArray out) {
    (void)clazz;
    jsize n = out ? (*env)->GetArrayLength(env, out) : 0;
    if (n < 2) return;
    pthread_mutex_lock(&g_bridge_lock);
    jint v[7] = { g_colonists, g_map_size, g_colony_load[0], g_colony_load[1], g_colony_load[2], g_colony_load[3], g_colony_load[4] };
    pthread_mutex_unlock(&g_bridge_lock);
    (*env)->SetIntArrayRegion(env, out, 0, n < 7 ? 2 : 7, v);
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeGetGameState(JNIEnv* env, jclass clazz, jintArray out) {
    (void)clazz;
    if (!out || (*env)->GetArrayLength(env, out) < 2) return;
    pthread_mutex_lock(&g_bridge_lock);
    jint v[2] = { g_game_speed, g_saving };
    pthread_mutex_unlock(&g_bridge_lock);
    (*env)->SetIntArrayRegion(env, out, 0, 2, v);
}

// X9: the screens named since entry `since`, as "<count>" then one "\n<ns> <tag>" per entry (oldest
// first; those that fell out of the ring are skipped). Tags hold no spaces or line breaks.
JNIEXPORT jstring JNICALL Java_com_rimdroid_ClrActivity_nativeScreenTags(JNIEnv* env, jclass clazz, jlong since) {
    (void)clazz;
    char out[64 + SCREEN_RING * (24 + SCREEN_TAG_MAX)];
    pthread_mutex_lock(&g_bridge_lock);
    unsigned long long count = g_screen_count;
    unsigned long long from = since < 0 ? 0 : (unsigned long long)since;
    if (from > count) from = 0;   // a new game process: start over
    if (count - from > SCREEN_RING) from = count - SCREEN_RING;
    int len = snprintf(out, sizeof out, "%llu", count);
    for (unsigned long long k = from; k < count && len > 0 && len < (int)sizeof out; k++) {
        unsigned long long i = k % SCREEN_RING;
        len += snprintf(out + len, sizeof out - (size_t)len, "\n%llu %s", g_screen_ns[i], g_screen_tag[i]);
    }
    pthread_mutex_unlock(&g_bridge_lock);
    return (*env)->NewStringUTF(env, out);
}

JNIEXPORT jint JNICALL Java_com_rimdroid_ClrActivity_nativeGetModBridgeVersion(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    int v = g_mod_bridge_version;
    pthread_mutex_unlock(&g_bridge_lock);
    return (jint)v;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetBattery(JNIEnv* env, jclass clazz,
                                                                    jint percent, jint charging, jint thermal) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_battery_pct = (int)percent;
    g_battery_charging = charging ? 1 : 0;
    g_thermal = (int)thermal;
    pthread_mutex_unlock(&g_bridge_lock);
}

__attribute__((visibility("default"))) void rd_clr_set_mod_flags(int flags) {
    pthread_mutex_lock(&g_bridge_lock);
    g_mod_flags = flags;
    pthread_mutex_unlock(&g_bridge_lock);
}

__attribute__((visibility("default"))) int rd_clr_poll_action(void) {
    int action = 0;
    pthread_mutex_lock(&g_bridge_lock);
    if (g_action_head != g_action_tail) {
        action = g_action_q[g_action_head];
        g_action_head = (g_action_head + 1) % ACTION_Q_CAP;
    }
    pthread_mutex_unlock(&g_bridge_lock);
    return action;
}

__attribute__((visibility("default"))) void rd_clr_get_touch_hold(int* holding, float* x, float* y) {
    pthread_mutex_lock(&g_bridge_lock);
    if (holding) *holding = g_touch_holding;
    if (x) *x = g_touch_x;
    if (y) *y = g_touch_y;
    pthread_mutex_unlock(&g_bridge_lock);
}

// Which way the finger goes: a drag's press arrives where the finger landed and the pointer waits there with it
// (ClrActivity.TouchInput). 1 once the finger has left that spot, for a tap 0; x and y are where it is, or was
// when it lifted, in buffer pixels from the top left. Both stay until the next finger lands.
__attribute__((visibility("default"))) int rd_clr_get_finger_way(float* x, float* y) {
    pthread_mutex_lock(&g_bridge_lock);
    int moved = g_finger_moved;
    if (x) *x = g_finger_x;
    if (y) *y = g_finger_y;
    pthread_mutex_unlock(&g_bridge_lock);
    return moved;
}

__attribute__((visibility("default"))) void rd_clr_get_safe_insets(int* left, int* top, int* right, int* bottom) {
    pthread_mutex_lock(&g_bridge_lock);
    if (left) *left = g_safe_left;
    if (top) *top = g_safe_top;
    if (right) *right = g_safe_right;
    if (bottom) *bottom = g_safe_bottom;
    pthread_mutex_unlock(&g_bridge_lock);
}

// The display cutout on one side (0 left, 1 top, 2 right, 3 bottom): 1 and its rect (buffer pixels,
// from the top left) when there is one, else 0. The safe insets above stay as they are.
__attribute__((visibility("default"))) int rd_clr_get_cutout_rect(int side, int* x, int* y, int* w, int* h) {
    if (side < 0 || side > 3) return 0;
    pthread_mutex_lock(&g_bridge_lock);
    int cx = g_cutout[side][0], cy = g_cutout[side][1], cw = g_cutout[side][2], ch = g_cutout[side][3];
    pthread_mutex_unlock(&g_bridge_lock);
    if (x) *x = cx;
    if (y) *y = cy;
    if (w) *w = cw;
    if (h) *h = ch;
    return cw > 0 && ch > 0 ? 1 : 0;
}

__attribute__((visibility("default"))) void rd_clr_ack_autosave(void) {
    pthread_mutex_lock(&g_bridge_lock);
    g_save_ack_gen = g_save_gen;
    pthread_cond_broadcast(&g_save_cond);
    pthread_mutex_unlock(&g_bridge_lock);
}

JNIEXPORT jint JNICALL Java_com_rimdroid_ClrActivity_nativeGetModFlags(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    int flags = g_mod_flags;
    pthread_mutex_unlock(&g_bridge_lock);
    if (atomic_load(&g_load_open)) flags &= ~(1 << 10);
    return (jint)flags;
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativePushAction(JNIEnv* env, jclass clazz, jint action) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    push_action_locked((int)action);
    pthread_mutex_unlock(&g_bridge_lock);
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetTouchHold(JNIEnv* env, jclass clazz,
                                                                      jint holding, jfloat x, jfloat y) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_touch_holding = holding;   /* 1 finger down, 2 long press fired (the mod reads both) */
    g_touch_x = x;
    g_touch_y = y;
    pthread_mutex_unlock(&g_bridge_lock);
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetFingerWay(JNIEnv* env, jclass clazz,
                                                                      jint moved, jfloat x, jfloat y) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_finger_moved = moved;
    g_finger_x = x;
    g_finger_y = y;
    pthread_mutex_unlock(&g_bridge_lock);
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetSafeInsets(JNIEnv* env, jclass clazz,
                                                                       jint left, jint top, jint right, jint bottom) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    g_safe_left = (int)left;
    g_safe_top = (int)top;
    g_safe_right = (int)right;
    g_safe_bottom = (int)bottom;
    pthread_mutex_unlock(&g_bridge_lock);
}

JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeSetCutoutRect(JNIEnv* env, jclass clazz,
                                                                       jint side, jint x, jint y, jint w, jint h) {
    (void)env; (void)clazz;
    if (side < 0 || side > 3) return;
    pthread_mutex_lock(&g_bridge_lock);
    g_cutout[side][0] = (int)x;
    g_cutout[side][1] = (int)y;
    g_cutout[side][2] = (int)w;
    g_cutout[side][3] = (int)h;
    pthread_mutex_unlock(&g_bridge_lock);
}

// rd_clr_save_pending for the launcher's side.
JNIEXPORT jint JNICALL Java_com_rimdroid_ClrActivity_nativeSavePending(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz;
    return rd_clr_save_pending();
}

// Asks the mod for the save on leaving and waits until it has begun, or was answered without one. Not
// for its end: the engine runs no frames once it is told to pause, so the save has to come first, but
// from its first moment on it holds the game's thread and whatever the engine is told waits behind it.
JNIEXPORT void JNICALL Java_com_rimdroid_ClrActivity_nativeBeginPauseSave(JNIEnv* env, jclass clazz, jint timeoutMs) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_bridge_lock);
    uint64_t target = ++g_save_gen, begun = g_saves_begun;
    push_action_locked(2);   // ACTION_AUTOSAVE
    if (timeoutMs > 0) {
        struct timespec ts;
        clock_gettime(CLOCK_REALTIME, &ts);
        ts.tv_sec += timeoutMs / 1000;
        ts.tv_nsec += (long)(timeoutMs % 1000) * 1000000L;
        if (ts.tv_nsec >= 1000000000L) { ts.tv_sec += 1; ts.tv_nsec -= 1000000000L; }
        while (g_save_ack_gen < target && g_saves_begun == begun) {
            int rc = pthread_cond_timedwait(&g_save_cond, &g_bridge_lock, &ts);
            if (rc == ETIMEDOUT) break;
        }
    }
    pthread_mutex_unlock(&g_bridge_lock);
}

// A direct call reaches 128 MB on ARM64. For the code it compiles, .NET looks for free room in the 128 MB right below its
// own library, once, while it starts. Other libraries lie there already, so it takes room somewhere else, 1 GB away or more,
// and every call from compiled code into .NET (each new object, for one) takes a detour through a jump stub
// (github.com/dotnet/runtime/issues/138032). So the library goes above 128 MB that nobody has, and they are kept free for it
// until .NET asks. Whatever goes wrong here, .NET is loaded and started as always. RIMVERSE_CODE_NEAR=1 switches it on.
#define CODE_ROOM ((size_t)128 << 20)
static char* g_code_room;   // the 128 MB below the library, NULL = none kept

static void* open_above_code_room(const char* path) {
#ifdef __aarch64__
    const char* wanted = getenv("RIMVERSE_CODE_NEAR");
    if (!wanted || strcmp(wanted, "1") != 0) return NULL;
    const size_t step = (size_t)2 << 20, library = (size_t)16 << 20, all = CODE_ROOM + step + library;
    char* room = mmap(NULL, all, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
    if (room == MAP_FAILED) { log_line(ANDROID_LOG_WARN, "code near .NET: no address space"); return NULL; }
    char* base = (char*)(((uintptr_t)room + CODE_ROOM + step - 1) & ~(uintptr_t)(step - 1));
    android_dlextinfo how = { .flags = ANDROID_DLEXT_RESERVED_ADDRESS, .reserved_addr = base,
                              .reserved_size = (size_t)(room + all - base) };
    void* lib = android_dlopen_ext(path, RTLD_NOW | RTLD_LOCAL, &how);
    if (!lib) {
        char msg[1024];
        snprintf(msg, sizeof(msg), "code near .NET: the library doesn't go there: %s", dlerror());
        log_line(ANDROID_LOG_WARN, msg);
        munmap(room, all);
        return NULL;
    }
    Dl_info at = {0};
    void* known = dlsym(lib, "coreclr_initialize");
    if (known) dladdr(known, &at);
    if (at.dli_fbase == (void*)base) {
        if (base - CODE_ROOM > room) munmap(room, (size_t)(base - CODE_ROOM - room));
        g_code_room = base - CODE_ROOM;
    } else if (at.dli_fbase && ((char*)at.dli_fbase < room || (char*)at.dli_fbase >= room + all)) {
        log_line(ANDROID_LOG_WARN, "code near .NET: the library was loaded before, somewhere else");
        munmap(room, all);
    } else {   // it may lie in there: the room stays taken, that costs only addresses
        log_line(ANDROID_LOG_WARN, "code near .NET: nobody says where the library lies");
    }
    return lib;
#else
    (void)path;
    return NULL;
#endif
}

// Right before .NET starts, which takes these 128 MB as one of the first things it does.
static void free_code_room(void) {
    if (!g_code_room) return;
    char msg[128];
    snprintf(msg, sizeof(msg), "code near .NET: 128 MB free from %p on, right below the library", (void*)g_code_room);
    log_line(ANDROID_LOG_INFO, msg);
    munmap(g_code_room, CODE_ROOM);
    g_code_room = NULL;
}

// Runs the game and never returns: the process ends with it, or as a crash if the runtime could not start.

JNIEXPORT void JNICALL
Java_com_rimdroid_ClrActivity_runClr(JNIEnv* env, jclass clazz, jstring jCoreclr, jstring jAssembly,
                                     jstring jLogFile, jobjectArray jKeys, jobjectArray jValues, jobjectArray jArgs) {
    g_env = env;
    cache_activity_refs(env, clazz);
    const char* coreclrPath = (*env)->GetStringUTFChars(env, jCoreclr, NULL);
    const char* assembly = (*env)->GetStringUTFChars(env, jAssembly, NULL);
    const char* logFile = (*env)->GetStringUTFChars(env, jLogFile, NULL);
    g_log = fopen(logFile, "w");
    redirect_std();
    {   // The game's folder is the working directory, as on a PC (Data/, Mods/, steam_appid.txt).
        char dir[1024];
        snprintf(dir, sizeof(dir), "%s", assembly);
        char* slash = strrchr(dir, '/');
        if (slash) { *slash = 0; if (chdir(dir) != 0) log_line(ANDROID_LOG_WARN, "chdir to the game folder failed"); }
    }

    int nKeys, nValues, nArgs;
    char** keys = to_cstrings(env, jKeys, &nKeys);
    char** values = to_cstrings(env, jValues, &nValues);
    char** args = to_cstrings(env, jArgs, &nArgs);

    void* lib = open_above_code_room(coreclrPath);
    if (!lib) lib = dlopen(coreclrPath, RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        char msg[1024];
        snprintf(msg, sizeof(msg), "dlopen %s failed: %s", coreclrPath, dlerror());
        could_not_start(msg);
    }
    coreclr_initialize_fn init = (coreclr_initialize_fn)dlsym(lib, "coreclr_initialize");
    coreclr_execute_assembly_fn exec = (coreclr_execute_assembly_fn)dlsym(lib, "coreclr_execute_assembly");
    coreclr_set_error_writer_fn set_writer = (coreclr_set_error_writer_fn)dlsym(lib, "coreclr_set_error_writer");
    g_hand_back = (void (*)(int))dlsym(lib, "rimverse_gc_hand_back");
    if (!init || !exec) could_not_start("coreclr_initialize / coreclr_execute_assembly not exported");
    if (set_writer) set_writer(error_writer);
    g_keep_profile = (int (*)(int))dlsym(lib, "rimverse_pgo_keep");
    g_long_loops = (int (*)(int))dlsym(lib, "rimverse_pgo_long_loops");
    rd_watch_set_names((rd_watch_library_fn)dlsym(lib, "rimverse_code_library"));

    void* host = NULL;
    unsigned int domain = 0;
    free_code_room();
    int hr = init(assembly, "RimWorld", nKeys < nValues ? nKeys : nValues,
                  (const char**)keys, (const char**)values, &host, &domain);
    {
        char msg[256];
        snprintf(msg, sizeof(msg), "coreclr_initialize -> 0x%08x", (unsigned)hr);
        if (hr < 0) could_not_start(msg);
        log_line(ANDROID_LOG_INFO, msg);
    }

    // From here on the game owns the process, and when it ends, the process ends at once (_exit).
    // A normal exit() runs every library's exit-time cleanup on the game's thread while Android's
    // UI thread keeps drawing; it then locked a mutex that cleanup had destroyed and the process
    // died with SIGABRT ("pthread_mutex_lock called on a destroyed mutex") after every quit.
    // Environment.Exit calls exit(): this handler, registered after everything loaded so far, runs
    // before their cleanup and stops there. Nothing is lost: the game closes its own files first.
    atexit(exit_now);

    unsigned int exitCode = 0;
    hr = exec(host, domain, nArgs, (const char**)args, assembly, &exitCode);
    {
        char msg[256];
        snprintf(msg, sizeof(msg), "coreclr_execute_assembly -> 0x%08x, exit code %u", (unsigned)hr, exitCode);
        if (hr < 0) could_not_start(msg);
        log_line(ANDROID_LOG_INFO, msg);
    }
    _exit((int)exitCode);   // the game's Main returned: done, the same quick way
}
