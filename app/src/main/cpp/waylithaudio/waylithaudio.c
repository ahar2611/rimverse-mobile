// libwaylithaudio.so for RimWorld 1.7 on Android: the game's audio API (wa_*, P/Invoke from
// Waylith.Audio.MiniAudio.WaylithAudioNative), rebuilt on miniaudio 0.11.22 (public domain / MIT-0,
// miniaudio/) with stb_vorbis for Ogg. Output goes through AAudio or OpenSL ES, whichever miniaudio
// finds.
//
// How the game uses it (read from Waylith.dll / UnityStubs.dll):
//  - wa_init(48000, 2, 0) once; 0 = success.
//  - Sounds come from Assets.zip. Everything in Ogg, music and effects alike, stays packed and is decoded
//    while it plays (wa_sound_load_memory_stream); only WAV files are decoded whole into 16-bit PCM
//    (wa_sound_load_memory), and PCM can be handed over directly (wa_sound_load_pcm, copy flag = 1).
//  - The stream's copy flag is 0 when the bytes lie in a mapping of the game's own file, which stays for
//    as long as the sound: those are played from there. Until 2026-12-22 every file was copied.
//  - A sound plays through a voice: AudioSource.Play calls wa_voice_play(sound, group, 1, 1) — the
//    voice starts paused — then sets volume, pitch, loop, 3D, start time, and unpauses it.
//  - There is no "release voice": the game stops voices or forgets finished one-shots, so finished
//    voices are freed in wa_update and their handles just stop answering.
//  - Filters and effects (low/high pass, echo, reverb) answer -3, which the game accepts as "fine".
// Unity's coordinates are left-handed and miniaudio's right-handed. The game turns them itself: it
// negates x of the listener and of every voice before it calls (MiniAudioBackend.SetListener and
// Voice.SetPosition). They go on as they come; mirroring z here as well put left and right the wrong
// way round until 2026-12-24 (tools/sound-check).
#include <android/log.h>
#include <pthread.h>
#include <sched.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "../memfile/rd_memfile.h"

// miniaudio asks how its caller's thread is scheduled and wants the same for its own threads. Some phones (Xiaomi,
// Motorola) put SCHED_RESET_ON_FORK on the game's thread; that number has no priorities, miniaudio takes -1, and Android
// refuses the thread. Without its threads no output opens, not even the silent one, and the game ended at every start
// ("miniaudio failed to initialize (-2)", 2026-12-28). A thread without wishes is what every other phone gets anyway.
static int start_thread(pthread_t* t, const pthread_attr_t* wishes, void* (*run)(void*), void* arg) {
    int r = pthread_create(t, wishes, run, arg);
    if (r != 0) __android_log_print(ANDROID_LOG_WARN, "RimDroid/audio", "test: a thread was refused (%d)", r);
    if (getenv("RIMVERSE_TEST_THREAD_OLD")) return r;     // the test build only: as it was before
    return r != 0 && wishes ? pthread_create(t, NULL, run, arg) : r;
}
#define pthread_create start_thread

#define STB_VORBIS_HEADER_ONLY
#include "miniaudio/stb_vorbis.c"
#define MINIAUDIO_IMPLEMENTATION
#define MA_NO_ENCODING
#define MA_NO_GENERATION
#include "miniaudio/miniaudio.h"
#undef STB_VORBIS_HEADER_ONLY
#include "miniaudio/stb_vorbis.c"

#define API __attribute__((visibility("default")))
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RimDroid/audio", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "RimDroid/audio", __VA_ARGS__)

#define WA_UNSUPPORTED (-3)   // Voice.Ok() takes 0 and -3 as success

// ---- handles: (generation << 32) | (slot + 1), so a stale handle never reaches a reused slot ----

typedef struct { void** items; uint32_t* gens; uint32_t cap; } Table;

static uint64_t tbl_add(Table* t, void* p) {
    uint32_t i = 0;
    while (i < t->cap && t->items[i]) i++;
    if (i == t->cap) {
        uint32_t cap = t->cap ? t->cap * 2 : 64;
        void** items = realloc(t->items, cap * sizeof(void*));
        uint32_t* gens = realloc(t->gens, cap * sizeof(uint32_t));
        if (!items || !gens) { if (items) t->items = items; if (gens) t->gens = gens; return 0; }
        memset(items + t->cap, 0, (cap - t->cap) * sizeof(void*));
        for (uint32_t k = t->cap; k < cap; k++) gens[k] = 1;
        t->items = items; t->gens = gens; t->cap = cap;
    }
    t->items[i] = p;
    return ((uint64_t)t->gens[i] << 32) | (uint64_t)(i + 1);
}
static void* tbl_get(Table* t, uint64_t h) {
    uint32_t i = (uint32_t)h - 1, g = (uint32_t)(h >> 32);
    if (!h || i >= t->cap || t->gens[i] != g) return NULL;
    return t->items[i];
}
static void tbl_remove(Table* t, uint64_t h) {
    uint32_t i = (uint32_t)h - 1;
    if (!h || i >= t->cap || t->gens[i] != (uint32_t)(h >> 32)) return;
    t->items[i] = NULL;
    t->gens[i]++;
}

// ---- state ----

enum { KIND_PCM = 0, KIND_STREAM_MEMORY = 1, KIND_STREAM_FILE = 2, KIND_USER = 3 };

typedef int (*wa_read_fn)(void* user, float* buffer, uint32_t frames);
typedef int (*wa_seek_fn)(void* user, uint64_t frame);

typedef struct Sound {
    int kind;
    uint32_t channels, rate;
    uint64_t frames;
    int16_t* pcm; int ownsPcm;            // KIND_PCM
    const void* mem; size_t memSize;      // KIND_STREAM_MEMORY
    void* ownMem;                         // the same when it is our own copy, else NULL
    int vorbis;                           // known to be Ogg Vorbis: no other format is tried
    char* path;                           // KIND_STREAM_FILE
    wa_read_fn read; wa_seek_fn seek; void* user;   // KIND_USER
    int refs, released;
} Sound;

typedef struct {
    ma_data_source_base base;
    Sound* sound;
    uint64_t cursor;
} UserSource;

typedef struct Group Group;
struct Group {
    ma_sound_group group;
    float volume;
    int muted;
};

typedef struct Voice {
    ma_sound snd;
    Sound* sound;
    struct Group* group;                  // where its output goes (NULL: straight to the output)
    ma_audio_buffer_ref buffer;
    ma_decoder* decoder;                  // KIND_STREAM_*, on its own so that it can outlive the voice
    UserSource user;
    uint64_t handle;
    float volume;
    int muted, looping;
} Voice;

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static ma_engine g_engine;
static ma_context g_context;   // the engine's, made here so its log reaches logcat
static ma_log g_log;
static int g_ready, g_error, g_haveContext, g_haveLog;
static Table g_sounds, g_voices, g_groups;

static void lock(void) { pthread_mutex_lock(&g_lock); }
static void unlock(void) { pthread_mutex_unlock(&g_lock); }

// Starting a Vorbis decoder unpacks the sound's code tables: about 0.3 ms on a computer, more on a phone, on the
// game's own thread and again for every shot and footstep. So a short sound's decoder is kept when its voice ends,
// and the next voice of the same sound plays with it from the start. At most SPARES (about 200 KB each), the one
// that waited longest goes first. RIMVERSE_SPARE_DECODERS=0: a new one every time. All with g_lock held.
#define SPARES 24
#define SPARE_SECONDS 20
static struct { Sound* sound; ma_decoder* decoder; uint64_t age; } g_spares[SPARES];
static uint64_t g_spareAge, g_played, g_reused;

static void decoder_free(ma_decoder* d) {
    ma_decoder_uninit(d);
    free(d);
}

static int spares_on(void) {
    static int on = -1;
    if (on < 0) {
        const char* e = getenv("RIMVERSE_SPARE_DECODERS");
        on = !(e && e[0] == '0');
        if (!on) LOGI("a new decoder for every sound played (RIMVERSE_SPARE_DECODERS=0)");
    }
    return on;
}

static ma_decoder* spare_take(const Sound* s) {
    if (!s->vorbis) return NULL;
    int best = -1;
    for (int i = 0; i < SPARES; i++)
        if (g_spares[i].sound == s && (best < 0 || g_spares[i].age > g_spares[best].age)) best = i;
    if (best < 0) return NULL;
    ma_decoder* d = g_spares[best].decoder;
    memset(&g_spares[best], 0, sizeof g_spares[best]);
    ma_data_source_set_looping(d, MA_FALSE);   // the last voice may have looped
    if (ma_decoder_seek_to_pcm_frame(d, 0) == MA_SUCCESS) return d;
    decoder_free(d);
    return NULL;
}

// Nothing plays from it any more. Keeps it or frees it.
static void spare_give(Sound* s, ma_decoder* d) {
    if (s->released || !s->vorbis || s->frames > (uint64_t)s->rate * SPARE_SECONDS || !spares_on()) { decoder_free(d); return; }
    int at = 0;
    for (int i = 0; i < SPARES && g_spares[at].decoder; i++)
        if (!g_spares[i].decoder || g_spares[i].age < g_spares[at].age) at = i;
    if (g_spares[at].decoder) decoder_free(g_spares[at].decoder);
    g_spares[at].sound = s; g_spares[at].decoder = d; g_spares[at].age = ++g_spareAge;
}

// Of one sound, or all of them. A decoder reads from the sound's memory: always before that goes.
static void spares_drop(const Sound* s) {
    for (int i = 0; i < SPARES; i++) {
        if (!g_spares[i].decoder || (s && g_spares[i].sound != s)) continue;
        decoder_free(g_spares[i].decoder);
        memset(&g_spares[i], 0, sizeof g_spares[i]);
    }
}

static void sound_free(Sound* s) {
    if (s->ownsPcm) free(s->pcm);
    free(s->ownMem);
    free(s->path);
    free(s);
}

static void voice_free(Voice* v) {
    ma_sound_uninit(&v->snd);
    if (v->decoder) spare_give(v->sound, v->decoder);
    if (v->sound->kind == KIND_USER) ma_data_source_uninit(&v->user.base);
    if (v->sound->kind == KIND_PCM) ma_audio_buffer_ref_uninit(&v->buffer);
    Sound* s = v->sound;
    if (--s->refs == 0 && s->released) sound_free(s);
    tbl_remove(&g_voices, v->handle);
    free(v);
}

static int voice_finished(Voice* v) {
    return !v->looping && ma_sound_at_end(&v->snd);
}

// ---- the user-callback data source (CreateStreamSound: video audio) ----

static ma_result us_read(ma_data_source* ds, void* out, ma_uint64 frameCount, ma_uint64* framesRead) {
    UserSource* u = (UserSource*)ds;
    Sound* s = u->sound;
    float* o = (float*)out;
    ma_uint64 total = 0;
    while (total < frameCount) {
        uint32_t want = (uint32_t)(frameCount - total > 4096 ? 4096 : frameCount - total);
        int got = s->read(s->user, o + total * s->channels, want);
        if (got <= 0) break;
        uint64_t frames = (uint64_t)got / s->channels;   // the managed Read answers samples
        if (frames == 0) break;
        total += frames;
        if (frames < want) break;
    }
    u->cursor += total;
    if (framesRead) *framesRead = total;
    return total == 0 && frameCount > 0 ? MA_AT_END : MA_SUCCESS;
}
static ma_result us_seek(ma_data_source* ds, ma_uint64 frame) {
    UserSource* u = (UserSource*)ds;
    if (!u->sound->seek || u->sound->seek(u->sound->user, frame) != 0) return MA_ERROR;
    u->cursor = frame;
    return MA_SUCCESS;
}
static ma_result us_format(ma_data_source* ds, ma_format* f, ma_uint32* ch, ma_uint32* rate, ma_channel* map, size_t cap) {
    UserSource* u = (UserSource*)ds;
    *f = ma_format_f32; *ch = u->sound->channels; *rate = u->sound->rate;
    ma_channel_map_init_standard(ma_standard_channel_map_default, map, cap, u->sound->channels);
    return MA_SUCCESS;
}
static ma_result us_cursor(ma_data_source* ds, ma_uint64* c) { *c = ((UserSource*)ds)->cursor; return MA_SUCCESS; }
static ma_result us_length(ma_data_source* ds, ma_uint64* l) {
    *l = ((UserSource*)ds)->sound->frames;
    return *l ? MA_SUCCESS : MA_NOT_IMPLEMENTED;
}
static const ma_data_source_vtable g_userVtable = { us_read, us_seek, us_format, us_cursor, us_length, NULL, 0 };

// ---- engine ----

API void wa_set_allocator(void* alloc, void* realloc_, void* free_) { (void)alloc; (void)realloc_; (void)free_; }

static void on_ma_log(void* user, ma_uint32 level, const char* message) {
    (void)user;
    if (level <= MA_LOG_LEVEL_WARNING) LOGW("miniaudio: %s", message);
    else if (level == MA_LOG_LEVEL_INFO) LOGI("miniaudio: %s", message);
}

// Counts the times the output asked for sound: the engine's own clock stands still while nothing plays.
static ma_uint32 g_asked;   // atomic

static void on_output(ma_device* d, void* out, const void* in, ma_uint32 frames) {
    (void)in;
    ma_atomic_fetch_add_32(&g_asked, 1);
    ma_engine_read_pcm_frames((ma_engine*)d->pUserData, out, frames, NULL);
}

static ma_result engine_on(const ma_backend* backends, ma_uint32 count, uint32_t sampleRate, uint32_t channels,
                           int periodFrames) {
    if (!g_haveLog && ma_log_init(NULL, &g_log) == MA_SUCCESS) {
        ma_log_register_callback(&g_log, ma_log_callback_init(on_ma_log, NULL));
        g_haveLog = 1;
    }
    ma_context_config cc = ma_context_config_init();
    if (g_haveLog) cc.pLog = &g_log;
    ma_result r = ma_context_init(backends, count, &cc, &g_context);
    if (r != MA_SUCCESS) { LOGW("ma_context_init failed: %d", r); return r; }
    g_haveContext = 1;
    ma_engine_config c = ma_engine_config_init();
    c.pContext = &g_context;
    c.sampleRate = sampleRate;
    c.channels = channels;
    c.dataCallback = on_output;
    if (periodFrames > 0) c.periodSizeInFrames = (ma_uint32)periodFrames;
    r = ma_engine_init(&c, &g_engine);
    if (r != MA_SUCCESS) {
        LOGW("ma_engine_init failed: %d (%s)", r, ma_result_description(r));
        ma_context_uninit(&g_context);
        g_haveContext = 0;
    }
    return r;
}

// ---- keeping the output running ----
//
// One thread owns starting and stopping the output; wa_set_master_paused only says what it should be.
// When Android moves the sound elsewhere (headphones, a cable, a screen recording) while the game is
// away, the return can go wrong inside miniaudio: the start fails on the old stream, miniaudio's own
// job thread closes that stream and opens a new one, sees a device that isn't "started" yet and leaves
// the new one alone, and nobody ever starts it. The game then stayed silent until the app was
// restarted (S25, 2026-12-21). So the start waits for a running re-route, is tried again when it
// fails, and an output that should play but asks for no sound for 1.5 s is started again, then
// opened anew.

#define KEEPER_TICK_MS 500
#define KEEPER_STALL_TICKS 3

static pthread_mutex_t g_keepLock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_keepWake;     // on the monotonic clock, set up in keeper_start
static pthread_t g_keeper;
static int g_keeperOn, g_keeperQuit, g_wantPaused;   // guarded by g_keepLock
static ma_uint32 g_recoveries;                       // atomic

static int is_aaudio(ma_device* d) {
#ifdef MA_HAS_AAUDIO
    return d->pContext->backend == ma_backend_aaudio;
#else
    (void)d; return 0;
#endif
}

// A re-route and a start or stop never overlap: the job thread holds this lock while it swaps streams.
static ma_result output_run(ma_device* d, int run) {
#ifdef MA_HAS_AAUDIO
    if (is_aaudio(d)) ma_mutex_lock(&d->aaudio.rerouteLock);
#endif
    ma_result r = run ? ma_device_start(d) : ma_device_stop(d);
#ifdef MA_HAS_AAUDIO
    if (is_aaudio(d)) ma_mutex_unlock(&d->aaudio.rerouteLock);
#endif
    return r;
}

// Throws the stream away and opens a new one on the current default output. The device is stopped.
static ma_result output_reopen(ma_device* d) {
#ifdef MA_HAS_AAUDIO
    if (is_aaudio(d)) return ma_device_reinit__aaudio(d, ma_device_type_playback);
#endif
    (void)d;
    return MA_SUCCESS;
}

static void* keeper_main(void* arg) {
    ma_device* d = (ma_device*)arg;
    ma_uint32 last = ma_atomic_load_32(&g_asked);
    int running = 1, still = 0, tries = 0, wait = 0;   // the engine starts its device in ma_engine_init
    pthread_mutex_lock(&g_keepLock);
    while (!g_keeperQuit) {
        int paused = g_wantPaused;
        pthread_mutex_unlock(&g_keepLock);

        if (paused) {
            if (running) {
                ma_result r = output_run(d, 0);
                if (r != MA_SUCCESS) LOGW("audio output did not stop cleanly: %d", r);
                running = 0;
            }
        } else if (!running) {
            ma_result r = output_run(d, 1);
            if (r != MA_SUCCESS) LOGW("audio output did not start (%d), trying again", r);
            running = 1; still = r == MA_SUCCESS ? 0 : KEEPER_STALL_TICKS - 1;
            tries = 0; wait = 0;
            last = ma_atomic_load_32(&g_asked);
        } else {
            ma_uint32 now = ma_atomic_load_32(&g_asked);
            if (now != last) {
                if (tries > 0) {
                    LOGI("audio output plays again after %d tries", tries);
                    ma_atomic_fetch_add_32(&g_recoveries, 1);
                }
                still = 0; tries = 0; wait = 0;
            } else if (++still >= KEEPER_STALL_TICKS + wait) {
                tries++;
                int state = (int)ma_device_get_state(d);
                output_run(d, 0);
                ma_result opened = tries > 1 ? output_reopen(d) : MA_SUCCESS;
                ma_result r = output_run(d, 1);
                if (r != MA_SUCCESS && tries == 1) { opened = output_reopen(d); r = output_run(d, 1); }
                // A few quick lines, then one per minute at most.
                LOGW("audio output took no sound (state %d), restarted it: try %d, open %d, start %d",
                     state, tries, opened, r);
                still = 0;
                if (tries >= 3) wait = wait ? (wait < 60 ? wait * 2 : 120) : 4;
            }
            last = now;
        }

        pthread_mutex_lock(&g_keepLock);
        if (g_keeperQuit || g_wantPaused != paused) continue;
        if (paused) {
            pthread_cond_wait(&g_keepWake, &g_keepLock);
        } else {
            struct timespec t;
            clock_gettime(CLOCK_MONOTONIC, &t);
            t.tv_nsec += KEEPER_TICK_MS * 1000000L;
            if (t.tv_nsec >= 1000000000L) { t.tv_sec++; t.tv_nsec -= 1000000000L; }
            pthread_cond_timedwait(&g_keepWake, &g_keepLock, &t);
        }
    }
    pthread_mutex_unlock(&g_keepLock);
    return NULL;
}

static void keeper_start(void) {
    ma_device* d = ma_engine_get_device(&g_engine);
    if (!d || g_keeperOn) return;
    pthread_condattr_t a;
    pthread_condattr_init(&a);
    pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
    pthread_cond_init(&g_keepWake, &a);
    pthread_condattr_destroy(&a);
    g_keeperQuit = 0;
    g_wantPaused = 0;
    g_keeperOn = pthread_create(&g_keeper, NULL, keeper_main, d) == 0;
    if (!g_keeperOn) { LOGW("no thread to watch the audio output"); pthread_cond_destroy(&g_keepWake); }
}

static void keeper_stop(void) {
    if (!g_keeperOn) return;
    pthread_mutex_lock(&g_keepLock);
    g_keeperQuit = 1;
    pthread_cond_signal(&g_keepWake);
    pthread_mutex_unlock(&g_keepLock);
    pthread_join(g_keeper, NULL);
    pthread_cond_destroy(&g_keepWake);
    g_keeperOn = 0;
}

// The output sometimes refused to open on a game's first start and worked on the next one (Android 17
// player, 2026-11-02), and a failure here ends the game. So: a few tries, then OpenSL ES alone, and at
// last miniaudio's null device, which takes the sound at playback speed and plays nothing.
API int wa_init(uint32_t sampleRate, uint32_t channels, int periodFrames) {
    if (getenv("RIMVERSE_TEST_THREAD_MARK")) {             // the test build only: what Xiaomi and Motorola do
        struct sched_param p = { 0 };
        int r = sched_setscheduler(0, SCHED_OTHER | 0x40000000, &p);
        LOGW("test: the thread has the mark (%d), scheduling is now 0x%x", r, sched_getscheduler(0));
    }
    lock();
    if (g_ready) { unlock(); return 0; }
    static const ma_backend opensl[] = { ma_backend_opensl };
    static const ma_backend silent[] = { ma_backend_null };
    ma_result r = MA_ERROR;
    for (int i = 0; i < 3 && r != MA_SUCCESS; i++) {
        if (i > 0) { LOGW("audio output did not open, try %d", i + 1); usleep(300 * 1000); }
        r = engine_on(NULL, 0, sampleRate, channels, periodFrames);
    }
    if (r != MA_SUCCESS) {
        LOGW("audio output did not open, trying OpenSL ES");
        r = engine_on(opensl, 1, sampleRate, channels, periodFrames);
    }
    if (r != MA_SUCCESS) {
        LOGW("no audio output, the game runs without sound");
        r = engine_on(silent, 1, sampleRate, channels, periodFrames);
    }
    if (r != MA_SUCCESS) {
        g_error = r;
        unlock();
        return r;
    }
    g_ready = 1;
    ma_device* d = ma_engine_get_device(&g_engine);
    LOGI("audio up: %u Hz, %u channels, period %u frames, backend %s", ma_engine_get_sample_rate(&g_engine),
         ma_engine_get_channels(&g_engine), d ? d->playback.internalPeriodSizeInFrames : 0,
         d ? ma_get_backend_name(d->pContext->backend) : "?");
    keeper_start();
    unlock();
    return 0;
}

API void wa_shutdown(void) {
    lock();
    if (!g_ready) { unlock(); return; }
    keeper_stop();
    for (uint32_t i = 0; i < g_voices.cap; i++) if (g_voices.items[i]) voice_free(g_voices.items[i]);
    spares_drop(NULL);
    for (uint32_t i = 0; i < g_groups.cap; i++) if (g_groups.items[i]) {
        Group* g = g_groups.items[i];
        ma_sound_group_uninit(&g->group);
        free(g);
        g_groups.items[i] = NULL;
    }
    ma_engine_uninit(&g_engine);
    if (g_haveContext) { ma_context_uninit(&g_context); g_haveContext = 0; }
    g_ready = 0;
    unlock();
}

API int wa_last_error(void) { return g_error; }
// 1.7.4995 polls these each frame to log a lost or restarted output device. An ordinary change of
// output is miniaudio's own business; the count is the times the keeper had to bring the sound back.
API uint32_t wa_device_recoveries(void) { return ma_atomic_load_32(&g_recoveries); }
API uint32_t wa_device_lost(void) { return 0; }
API uint32_t wa_channels(void) { return g_ready ? ma_engine_get_channels(&g_engine) : 0; }
API uint32_t wa_sample_rate(void) { return g_ready ? ma_engine_get_sample_rate(&g_engine) : 0; }
API uint32_t wa_period_frames(void) {
    ma_device* d = g_ready ? ma_engine_get_device(&g_engine) : NULL;
    return d ? d->playback.internalPeriodSizeInFrames : 0;
}
API uint64_t wa_time_frames(void) { return g_ready ? ma_engine_get_time_in_pcm_frames(&g_engine) : 0; }

API void wa_set_master_volume(float v) { if (g_ready) ma_engine_set_volume(&g_engine, v); }
API void wa_set_master_paused(int paused) {
    if (!g_ready) return;
    if (!g_keeperOn) {
        if (paused) ma_engine_stop(&g_engine); else ma_engine_start(&g_engine);
        return;
    }
    pthread_mutex_lock(&g_keepLock);
    if (g_wantPaused != !!paused) {
        g_wantPaused = !!paused;
        LOGI("audio output %s", paused ? "pauses" : "resumes");
        pthread_cond_signal(&g_keepWake);
    }
    pthread_mutex_unlock(&g_keepLock);
}

API void wa_set_listener(float px, float py, float pz, float fx, float fy, float fz, float ux, float uy, float uz) {
    if (!g_ready) return;
    ma_engine_listener_set_position(&g_engine, 0, px, py, pz);
    ma_engine_listener_set_direction(&g_engine, 0, fx, fy, fz);
    ma_engine_listener_set_world_up(&g_engine, 0, ux, uy, uz);
}

static void sounds_log(void);

API void wa_update(void) {
    lock();
    for (uint32_t i = 0; i < g_voices.cap; i++) {
        Voice* v = g_voices.items[i];
        if (v && voice_finished(v)) voice_free(v);
    }
    sounds_log();
    unlock();
}

API int wa_playing_count(void) {
    int n = 0;
    lock();
    for (uint32_t i = 0; i < g_voices.cap; i++) {
        Voice* v = g_voices.items[i];
        if (v && !voice_finished(v) && ma_sound_is_playing(&v->snd)) n++;
    }
    unlock();
    return n;
}

// ---- sounds ----

static uint64_t add_sound(Sound* s) {
    lock();
    uint64_t h = tbl_add(&g_sounds, s);
    unlock();
    if (!h) sound_free(s);
    return h;
}

static int probe_decoder(ma_decoder* d, uint64_t* frames, uint32_t* channels, uint32_t* rate) {
    ma_format f;
    ma_uint32 ch = 0, sr = 0;
    ma_uint64 len = 0;
    if (ma_decoder_get_data_format(d, &f, &ch, &sr, NULL, 0) != MA_SUCCESS) return 0;
    if (ma_decoder_get_length_in_pcm_frames(d, &len) != MA_SUCCESS) len = 0;
    if (frames) *frames = len;
    if (channels) *channels = ch;
    if (rate) *rate = sr;
    return ch > 0 && sr > 0;
}

static uint32_t u32le(const uint8_t* p) { return p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }

// One Ogg page at p: its size, or 0 when it isn't one that lies inside the data.
static size_t ogg_page(const uint8_t* p, size_t left) {
    if (left < 27 || memcmp(p, "OggS", 4) != 0 || p[4] != 0) return 0;
    size_t n = 27 + (size_t)p[26];
    if (n > left) return 0;
    for (int i = 0; i < p[26]; i++) n += p[27 + i];
    return n <= left ? n : 0;
}

// Length, channels and rate of an ordinary Ogg Vorbis file, read from its first and last page. Opening a
// decoder for that builds all its tables, about 2 ms a clip on a Galaxy S25, and the game loads over a
// thousand clips while it starts. The checks and the answer are stb_vorbis's; whatever isn't plain (no
// last page right at the end, several streams, unknown length) answers 0 and goes the old way.
static int probe_vorbis(const void* data, size_t size, uint64_t* frames, uint32_t* channels, uint32_t* rate) {
    const uint8_t* d = (const uint8_t*)data;
    if (!d || size < 58) return 0;
    size_t first = ogg_page(d, size);
    if (first != 58 || d[5] != 2 || d[26] != 1) return 0;          // the stream's first page, one packet of 30
    const uint8_t* h = d + 28;
    if (h[0] != 1 || memcmp(h + 1, "vorbis", 6) != 0 || u32le(h + 7) != 0) return 0;
    uint32_t ch = h[11], sr = u32le(h + 12);
    int log0 = h[28] & 15, log1 = h[28] >> 4;
    if (!ch || ch > STB_VORBIS_MAX_CHANNELS || !sr || log0 < 6 || log1 > 13 || log0 > log1 || !(h[29] & 1)) return 0;
    const uint8_t* second = d + first;
    size_t n = ogg_page(second, size - first);
    if (!n || second[26] < 1 || n < 27u + second[26] + 7u || memcmp(second + 14, d + 14, 4) != 0
        || memcmp(second + 27 + second[26], "\3vorbis", 7) != 0) return 0;
    // A page is under 64 KB, so the last one begins in the last 64 KB, and it ends where the file ends.
    size_t stop = size - first > 65536 ? size - 65536 : first;
    for (size_t at = size - 27; at >= stop; at--) {
        const uint8_t* p = d + at;
        if (p[0] != 'O' || ogg_page(p, size - at) != size - at) continue;
        if (memcmp(p + 14, d + 14, 4) != 0 || u32le(p + 10) != 0 || u32le(p + 6) >= 0xfffffffeu) return 0;
        *frames = u32le(p + 6);
        *channels = ch;
        *rate = sr;
        return *frames > 0;
    }
    return 0;
}

// RIMVERSE_QUICK_SOUNDS=0: a decoder for every clip, as before.
static int quick_on(void) {
    static int on = -1;
    if (on < 0) {
        const char* e = getenv("RIMVERSE_QUICK_SOUNDS");
        on = !(e && e[0] == '0');
        if (!on) LOGI("a decoder is opened to learn a clip's length (RIMVERSE_QUICK_SOUNDS=0)");
    }
    return on;
}

API int wa_probe_memory(const void* data, size_t size, uint64_t* frames, uint32_t* channels, uint32_t* rate) {
    uint64_t f;
    uint32_t ch, sr;
    if (quick_on() && probe_vorbis(data, size, &f, &ch, &sr)) {
        if (frames) *frames = f;
        if (channels) *channels = ch;
        if (rate) *rate = sr;
        return 1;
    }
    ma_decoder_config c = ma_decoder_config_init(ma_format_f32, 0, 0);
    ma_decoder d;
    if (ma_decoder_init_memory(data, size, &c, &d) != MA_SUCCESS) return 0;
    int ok = probe_decoder(&d, frames, channels, rate);
    ma_decoder_uninit(&d);
    return ok;
}

API int wa_probe_file(const char* path, uint64_t* frames, uint32_t* channels, uint32_t* rate) {
    ma_decoder_config c = ma_decoder_config_init(ma_format_f32, 0, 0);
    ma_decoder d;
    if (ma_decoder_init_file(path, &c, &d) != MA_SUCCESS) return 0;
    int ok = probe_decoder(&d, frames, channels, rate);
    ma_decoder_uninit(&d);
    return ok;
}

// A whole clip, decoded to 16-bit PCM at its own rate and channel count.
API uint64_t wa_sound_load_memory(const void* data, size_t size) {
    ma_decoder_config c = ma_decoder_config_init(ma_format_s16, 0, 0);
    ma_decoder d;
    ma_result r = ma_decoder_init_memory(data, size, &c, &d);
    if (r != MA_SUCCESS) { g_error = r; return 0; }
    uint64_t known = 0;
    uint32_t ch = 0, sr = 0;
    if (!probe_decoder(&d, &known, &ch, &sr)) { ma_decoder_uninit(&d); g_error = MA_INVALID_FILE; return 0; }
    uint64_t cap = known ? known : sr, used = 0;
    int16_t* pcm = malloc((size_t)cap * ch * sizeof(int16_t));
    while (pcm) {
        if (used == cap) {
            cap *= 2;
            int16_t* grown = realloc(pcm, (size_t)cap * ch * sizeof(int16_t));
            if (!grown) { free(pcm); pcm = NULL; break; }
            pcm = grown;
        }
        ma_uint64 got = 0;
        r = ma_decoder_read_pcm_frames(&d, pcm + used * ch, cap - used, &got);
        used += got;
        if (r != MA_SUCCESS || got == 0) break;
    }
    ma_decoder_uninit(&d);
    if (!pcm) { g_error = MA_OUT_OF_MEMORY; return 0; }
    if (used == 0) { free(pcm); g_error = MA_INVALID_FILE; return 0; }
    Sound* s = calloc(1, sizeof(Sound));
    if (!s) { free(pcm); return 0; }
    s->kind = KIND_PCM; s->channels = ch; s->rate = sr; s->frames = used; s->pcm = pcm; s->ownsPcm = 1;
    return add_sound(s);
}

// RIMVERSE_MAPPED_SOUNDS=0: copy every file, as before.
static int mapped_on(void) {
    static int on = -1;
    if (on < 0) {
        const char* e = getenv("RIMVERSE_MAPPED_SOUNDS");
        on = !(e && e[0] == '0');
        LOGI("sounds %s", on ? "play from the game's mapped files" : "are copied (RIMVERSE_MAPPED_SOUNDS=0)");
    }
    return on;
}

// What the loaded sounds hold, for the log and $HOME/memory.log: once a minute, when it changed. g_lock held.
static void sounds_log(void) {
    static uint64_t next, last;
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    if ((uint64_t)t.tv_sec < next) return;
    next = (uint64_t)t.tv_sec + 60;
    unsigned mapped = 0, copied = 0, whole = 0, other = 0;
    size_t mappedB = 0, copiedB = 0, wholeB = 0;
    for (uint32_t i = 0; i < g_sounds.cap; i++) {
        const Sound* s = g_sounds.items[i];
        if (!s) continue;
        if (s->kind == KIND_STREAM_MEMORY && !s->ownMem) { mapped++; mappedB += s->memSize; }
        else if (s->kind == KIND_STREAM_MEMORY) { copied++; copiedB += s->memSize; }
        else if (s->kind == KIND_PCM) { whole++; wholeB += (size_t)s->frames * s->channels * sizeof(int16_t); }
        else other++;
    }
    uint64_t now = (uint64_t)mapped + copied + whole + other + mappedB + copiedB + wholeB;
    if (now == last) return;
    last = now;
    char line[256];
    snprintf(line, sizeof line, "sounds: %u in the game's files (%zu MB), %u copied (%zu MB), %u unpacked (%zu MB), %u other",
             mapped, mappedB >> 20, copied, copiedB >> 20, whole, wholeB >> 20, other);
    LOGI("%s", line);
    rd_memfile_line("%s", line);
}

// Music: decoded while it plays, each voice with its own decoder over a private copy of the file.
API uint64_t wa_sound_load_memory_stream(const void* data, size_t size, int copy) {
    if (!copy && !mapped_on()) copy = 1;
    uint64_t frames = 0;
    uint32_t ch = 0, sr = 0;
    int vorbis = quick_on() && probe_vorbis(data, size, &frames, &ch, &sr);
    if (!vorbis && !wa_probe_memory(data, size, &frames, &ch, &sr)) { g_error = MA_INVALID_FILE; return 0; }
    Sound* s = calloc(1, sizeof(Sound));
    void* own = copy ? malloc(size) : NULL;
    if (!s || (copy && !own)) { free(s); free(own); return 0; }
    if (own) memcpy(own, data, size);
    s->kind = KIND_STREAM_MEMORY; s->channels = ch; s->rate = sr; s->frames = frames;
    s->mem = own ? own : data; s->ownMem = own; s->memSize = size; s->vorbis = vorbis;
    return add_sound(s);
}

API uint64_t wa_sound_load_file_stream(const char* path) {
    uint64_t frames = 0;
    uint32_t ch = 0, sr = 0;
    if (!path || !wa_probe_file(path, &frames, &ch, &sr)) { g_error = MA_INVALID_FILE; return 0; }
    Sound* s = calloc(1, sizeof(Sound));
    if (!s) return 0;
    s->kind = KIND_STREAM_FILE; s->channels = ch; s->rate = sr; s->frames = frames; s->path = strdup(path);
    return add_sound(s);
}

API uint64_t wa_sound_load_pcm(const void* data, uint64_t frames, uint32_t channels, uint32_t rate, int copy) {
    if (!data || !frames || !channels || !rate) return 0;
    Sound* s = calloc(1, sizeof(Sound));
    if (!s) return 0;
    s->kind = KIND_PCM; s->channels = channels; s->rate = rate; s->frames = frames;
    if (copy) {
        size_t bytes = (size_t)frames * channels * sizeof(int16_t);
        s->pcm = malloc(bytes);
        if (!s->pcm) { free(s); return 0; }
        memcpy(s->pcm, data, bytes);
        s->ownsPcm = 1;
    } else {
        s->pcm = (int16_t*)data;
    }
    return add_sound(s);
}

API uint64_t wa_sound_create_user(uint32_t channels, uint32_t rate, uint64_t frames, void* read, void* seek, void* user) {
    if (!read || !channels || !rate) return 0;
    Sound* s = calloc(1, sizeof(Sound));
    if (!s) return 0;
    s->kind = KIND_USER; s->channels = channels; s->rate = rate; s->frames = frames;
    s->read = (wa_read_fn)read; s->seek = (wa_seek_fn)seek; s->user = user;
    return add_sound(s);
}

API void wa_sound_release(uint64_t h) {
    lock();
    Sound* s = tbl_get(&g_sounds, h);
    if (s) {
        tbl_remove(&g_sounds, h);
        s->released = 1;
        spares_drop(s);
        if (s->refs == 0) sound_free(s);
        else if (s->kind == KIND_STREAM_MEMORY && !s->ownMem) {
            // The game may unmap the file now: nothing plays from it any more. The last voice frees the sound.
            for (uint32_t i = 0, left = s->refs; i < g_voices.cap && left; i++) {
                Voice* v = g_voices.items[i];
                if (v && v->sound == s) { left--; voice_free(v); }
            }
        }
    }
    unlock();
}

#define SOUND_FIELD(name, type, expr) \
    API type name(uint64_t h) { lock(); Sound* s = tbl_get(&g_sounds, h); type v = s ? (expr) : 0; unlock(); return v; }
SOUND_FIELD(wa_sound_channels, uint32_t, s->channels)
SOUND_FIELD(wa_sound_rate, uint32_t, s->rate)
SOUND_FIELD(wa_sound_length_frames, uint64_t, s->frames)
SOUND_FIELD(wa_sound_kind, int, s->kind == KIND_PCM ? 0 : 1)
SOUND_FIELD(wa_sound_pcm, int16_t*, s->kind == KIND_PCM ? s->pcm : NULL)
// Added in 1.7 build 4981 (EntryPointNotFoundException, and DLC sounds failed to load without it):
// the bytes a sound keeps in memory. Decoded PCM, or the copied file for an in-memory stream.
SOUND_FIELD(wa_sound_resident_bytes, uint64_t, s->kind == KIND_PCM ? s->frames * s->channels * sizeof(int16_t)
            : s->kind == KIND_STREAM_MEMORY ? (uint64_t)s->memSize : 0)

// ---- groups ----

API uint64_t wa_group_create(uint64_t parent) {
    if (!g_ready) return 0;
    Group* g = calloc(1, sizeof(Group));
    if (!g) return 0;
    lock();
    Group* p = parent ? tbl_get(&g_groups, parent) : NULL;
    if (ma_sound_group_init(&g_engine, 0, p ? &p->group : NULL, &g->group) != MA_SUCCESS) { unlock(); free(g); return 0; }
    g->volume = 1.0f;
    uint64_t h = tbl_add(&g_groups, g);
    unlock();
    return h;
}

API void wa_group_release(uint64_t h) {
    lock();
    Group* g = tbl_get(&g_groups, h);
    if (g) {
        // Its voices go straight to the output from now on.
        for (uint32_t i = 0; i < g_voices.cap; i++) {
            Voice* v = g_voices.items[i];
            if (v && v->group == g) {
                ma_node_attach_output_bus(&v->snd, 0, ma_engine_get_endpoint(&g_engine), 0);
                v->group = NULL;
            }
        }
        ma_sound_group_uninit(&g->group);
        tbl_remove(&g_groups, h);
        free(g);
    }
    unlock();
}

#define WITH_GROUP(h, body) do { lock(); Group* g = tbl_get(&g_groups, h); if (g) { body; } unlock(); } while (0)
API void wa_group_set_volume(uint64_t h, float v) { WITH_GROUP(h, g->volume = v; if (!g->muted) ma_sound_group_set_volume(&g->group, v)); }
API void wa_group_set_mute(uint64_t h, int m) { WITH_GROUP(h, g->muted = m; ma_sound_group_set_volume(&g->group, m ? 0.0f : g->volume)); }
API void wa_group_set_pitch(uint64_t h, float p) { WITH_GROUP(h, ma_sound_group_set_pitch(&g->group, p > 0.01f ? p : 0.01f)); }
API void wa_group_set_paused(uint64_t h, int p) { WITH_GROUP(h, if (p) ma_sound_group_stop(&g->group); else ma_sound_group_start(&g->group)); }

// ---- voices ----

API uint64_t wa_voice_play(uint64_t soundHandle, uint64_t groupHandle, int startPaused, int startPaused2) {
    if (!g_ready) return 0;
    lock();
    Sound* s = tbl_get(&g_sounds, soundHandle);
    Group* g = groupHandle ? tbl_get(&g_groups, groupHandle) : NULL;
    Voice* v = s ? calloc(1, sizeof(Voice)) : NULL;
    if (!v) { unlock(); return 0; }
    v->sound = s;
    ma_data_source* source = NULL;
    ma_result r = MA_ERROR;
    ma_decoder_config dc = ma_decoder_config_init(ma_format_f32, 0, 0);
    switch (s->kind) {
        case KIND_PCM:
            r = ma_audio_buffer_ref_init(ma_format_s16, s->channels, s->pcm, s->frames, &v->buffer);
            v->buffer.sampleRate = s->rate;
            source = &v->buffer;
            break;
        case KIND_STREAM_MEMORY:
        case KIND_STREAM_FILE: {
            ma_decoder* d = spare_take(s);
            g_played++;
            if (d) { g_reused++; r = MA_SUCCESS; }
            else if ((d = malloc(sizeof(ma_decoder)))) {
                if (s->vorbis) dc.encodingFormat = ma_encoding_format_vorbis;
                r = s->kind == KIND_STREAM_FILE ? ma_decoder_init_file(s->path, &dc, d) : ma_decoder_init_memory(s->mem, s->memSize, &dc, d);
                if (r != MA_SUCCESS) { free(d); d = NULL; }
            }
            if (g_played == 100 || g_played == 1000 || g_played == 10000)
                LOGI("%llu sounds played, %llu of them without starting a decoder", (unsigned long long)g_played, (unsigned long long)g_reused);
            v->decoder = d;
            source = d;
            break;
        }
        case KIND_USER: {
            ma_data_source_config c = ma_data_source_config_init();
            c.vtable = &g_userVtable;
            v->user.sound = s;
            r = ma_data_source_init(&c, &v->user.base);
            source = &v->user.base;
            break;
        }
    }
    if (r == MA_SUCCESS)
        r = ma_sound_init_from_data_source(&g_engine, source, MA_SOUND_FLAG_NO_SPATIALIZATION, g ? &g->group : NULL, &v->snd);
    if (r != MA_SUCCESS) {
        if (v->decoder) decoder_free(v->decoder);
        g_error = r;
        unlock();
        free(v);
        return 0;
    }
    s->refs++;
    v->group = g;
    v->volume = 1.0f;
    v->handle = tbl_add(&g_voices, v);
    if (!v->handle) { voice_free(v); unlock(); return 0; }
    if (!startPaused && !startPaused2) ma_sound_start(&v->snd);
    uint64_t h = v->handle;
    unlock();
    return h;
}

#define WITH_VOICE(h, body) do { lock(); Voice* v = tbl_get(&g_voices, h); if (v) { body; } unlock(); } while (0)

API void wa_voice_stop(uint64_t h) { WITH_VOICE(h, voice_free(v)); }
API int wa_voice_is_playing(uint64_t h) { int p = 0; WITH_VOICE(h, p = !voice_finished(v)); return p; }
API void wa_voice_set_paused(uint64_t h, int p) { WITH_VOICE(h, if (p) ma_sound_stop(&v->snd); else ma_sound_start(&v->snd)); }
API void wa_voice_set_volume(uint64_t h, float vol) { WITH_VOICE(h, v->volume = vol; if (!v->muted) ma_sound_set_volume(&v->snd, vol)); }
API void wa_voice_set_mute(uint64_t h, int m) { WITH_VOICE(h, v->muted = m; ma_sound_set_volume(&v->snd, m ? 0.0f : v->volume)); }
API void wa_voice_set_pitch(uint64_t h, float p) { WITH_VOICE(h, ma_sound_set_pitch(&v->snd, p > 0.01f ? p : 0.01f)); }
API void wa_voice_set_pan(uint64_t h, float pan) { WITH_VOICE(h, ma_sound_set_pan(&v->snd, pan)); }
API void wa_voice_set_loop(uint64_t h, int loop) { WITH_VOICE(h, v->looping = loop; ma_sound_set_looping(&v->snd, loop)); }
API void wa_voice_set_priority(uint64_t h, int p) { (void)h; (void)p; }
API void wa_voice_set_start_time(uint64_t h, uint64_t frames) { WITH_VOICE(h, ma_sound_set_start_time_in_pcm_frames(&v->snd, frames)); }
API void wa_voice_set_doppler(uint64_t h, float f) { WITH_VOICE(h, ma_sound_set_doppler_factor(&v->snd, f)); }

API void wa_voice_set_group(uint64_t h, uint64_t groupHandle) {
    WITH_VOICE(h, {
        Group* g = groupHandle ? tbl_get(&g_groups, groupHandle) : NULL;
        ma_node_attach_output_bus(&v->snd, 0, g ? (ma_node*)&g->group : ma_engine_get_endpoint(&g_engine), 0);
        v->group = g;
    });
}

// enabled: 3D at all (the game passes enabled && spatial blend > 0); linear: Unity's Linear rolloff,
// otherwise Logarithmic, which is miniaudio's inverse-distance model.
API void wa_voice_set_3d(uint64_t h, int enabled, float minDistance, float maxDistance, int linear) {
    WITH_VOICE(h, {
        ma_sound_set_spatialization_enabled(&v->snd, enabled ? MA_TRUE : MA_FALSE);
        if (enabled) {
            ma_sound_set_min_distance(&v->snd, minDistance > 0.0f ? minDistance : 0.01f);
            ma_sound_set_max_distance(&v->snd, maxDistance > minDistance ? maxDistance : minDistance + 0.01f);
            ma_sound_set_attenuation_model(&v->snd, linear ? ma_attenuation_model_linear : ma_attenuation_model_inverse);
            ma_sound_set_rolloff(&v->snd, 1.0f);
        }
    });
}
API void wa_voice_set_3d_position(uint64_t h, float x, float y, float z) { WITH_VOICE(h, ma_sound_set_position(&v->snd, x, y, z)); }

API uint64_t wa_voice_get_position_frames(uint64_t h) {
    ma_uint64 c = 0;
    WITH_VOICE(h, ma_sound_get_cursor_in_pcm_frames(&v->snd, &c));
    return c;
}
API int wa_voice_set_position_frames(uint64_t h, uint64_t frame) {
    int r = -1;
    WITH_VOICE(h, r = ma_sound_seek_to_pcm_frame(&v->snd, frame) == MA_SUCCESS ? 0 : -1);
    return r;
}

API void wa_voice_set_mix_matrix(uint64_t h, const float* m, uint32_t in, uint32_t out) { (void)h; (void)m; (void)in; (void)out; }
API int wa_voice_set_lowpass(uint64_t h, int on, float cutoff, float q) { (void)h; (void)on; (void)cutoff; (void)q; return WA_UNSUPPORTED; }
API int wa_voice_set_highpass(uint64_t h, int on, float cutoff, float q) { (void)h; (void)on; (void)cutoff; (void)q; return WA_UNSUPPORTED; }
API int wa_voice_set_echo(uint64_t h, int on, float a, float b, float c, float d) {
    (void)h; (void)on; (void)a; (void)b; (void)c; (void)d; return WA_UNSUPPORTED;
}
API int wa_voice_set_reverb(uint64_t h, int on, float a, float b, float c, float d, float e, float f) {
    (void)h; (void)on; (void)a; (void)b; (void)c; (void)d; (void)e; (void)f; return WA_UNSUPPORTED;
}
// The output tap (reading back what a voice plays) is not offered: EnableOutputTap sees a failure.
API int wa_voice_tap_enable(uint64_t h, uint32_t frames) { (void)h; (void)frames; return -1; }
API int wa_voice_tap_read(uint64_t h, float* out, uint32_t frames, uint32_t channels) { (void)h; (void)out; (void)frames; (void)channels; return 0; }
