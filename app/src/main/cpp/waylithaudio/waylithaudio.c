// libwaylithaudio.so for RimWorld 1.7 on Android: the game's audio API (wa_*, P/Invoke from
// Waylith.Audio.MiniAudio.WaylithAudioNative), rebuilt on miniaudio 0.11.22 (public domain / MIT-0,
// miniaudio/) with stb_vorbis for Ogg. Output goes through AAudio or OpenSL ES, whichever miniaudio
// finds.
//
// How the game uses it (read from Waylith.dll / UnityStubs.dll):
//  - wa_init(48000, 2, 0) once; 0 = success.
//  - Sounds come from Assets.zip: whole clips come in through wa_sound_load_memory (Ogg clips stay
//    packed until they play, see "packed clips"; others are decoded into 16-bit PCM), music is streamed from a copy of the file (wa_sound_load_memory_stream),
//    PCM can also be handed over directly (wa_sound_load_pcm, copy flag = 1).
//  - A sound plays through a voice: AudioSource.Play calls wa_voice_play(sound, group, 1, 1) — the
//    voice starts paused — then sets volume, pitch, loop, 3D, start time, and unpauses it.
//  - There is no "release voice": the game stops voices or forgets finished one-shots, so finished
//    voices are freed in wa_update and their handles just stop answering.
//  - Filters and effects (low/high pass, echo, reverb) answer -3, which the game accepts as "fine".
// Unity's coordinates are left-handed and miniaudio's right-handed: z is negated for the listener
// and voice positions so left and right stay where they belong.
#include <android/log.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "../memfile/rd_memfile.h"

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
    int16_t* pcm; int ownsPcm;            // KIND_PCM (NULL while a packed clip isn't unpacked)
    void* mem; size_t memSize;            // KIND_STREAM_MEMORY and packed clips (own copy)
    // Packed clips (KIND_PCM with mem): see "packed clips" below. Guarded by g_lock.
    int packed, queued, plays;
    int16_t* held;                        // handed out by wa_sound_pcm: whole, never moved or dropped
    uint32_t pcmUsers;                    // voices playing from pcm
    uint64_t pcmFrames, lastPlay;
    struct Sound* nextJob;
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
    ma_decoder decoder; int hasDecoder, fromPcm;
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

static size_t g_unpackedBytes;            // packed clips' PCM held right now (g_lock)
static size_t pcm_bytes(const Sound* s, uint64_t frames) { return (size_t)frames * s->channels * sizeof(int16_t); }

static void sound_free(Sound* s) {
    if (s->packed && s->pcm) g_unpackedBytes -= pcm_bytes(s, s->pcmFrames);
    if (s->ownsPcm) free(s->pcm);
    free(s->held);
    free(s->mem);
    free(s->path);
    free(s);
}

static void voice_free(Voice* v) {
    ma_sound_uninit(&v->snd);
    if (v->hasDecoder) ma_decoder_uninit(&v->decoder);
    if (v->sound->kind == KIND_USER) ma_data_source_uninit(&v->user.base);
    if (v->fromPcm) { ma_audio_buffer_ref_uninit(&v->buffer); v->sound->pcmUsers--; }
    Sound* s = v->sound;
    if (--s->refs == 0 && s->released) sound_free(s);
    tbl_remove(&g_voices, v->handle);
    free(v);
}

static int voice_finished(Voice* v) {
    return !v->looping && ma_sound_at_end(&v->snd);
}

static void packed_log(void);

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
    ma_engine_listener_set_position(&g_engine, 0, px, py, -pz);
    ma_engine_listener_set_direction(&g_engine, 0, fx, fy, -fz);
    ma_engine_listener_set_world_up(&g_engine, 0, ux, uy, -uz);
}

API void wa_update(void) {
    lock();
    for (uint32_t i = 0; i < g_voices.cap; i++) {
        Voice* v = g_voices.items[i];
        if (v && voice_finished(v)) voice_free(v);
    }
    packed_log();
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

API int wa_probe_memory(const void* data, size_t size, uint64_t* frames, uint32_t* channels, uint32_t* rate) {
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

// A whole clip, decoded to 16-bit PCM at its own rate and channel count. NULL (and g_error) on failure.
static int16_t* decode_all(const void* data, size_t size, ma_encoding_format enc, uint64_t* frames, uint32_t* channels, uint32_t* rate) {
    ma_decoder_config c = ma_decoder_config_init(ma_format_s16, 0, 0);
    c.encodingFormat = enc;
    ma_decoder d;
    ma_result r = ma_decoder_init_memory(data, size, &c, &d);
    if (r != MA_SUCCESS) { g_error = r; return NULL; }
    uint64_t known = 0;
    uint32_t ch = 0, sr = 0;
    if (!probe_decoder(&d, &known, &ch, &sr)) { ma_decoder_uninit(&d); g_error = MA_INVALID_FILE; return NULL; }
    uint64_t cap = known ? known : sr, used = 0;
    int16_t* pcm = malloc((size_t)cap * ch * sizeof(int16_t));
    while (pcm) {
        if (used == cap) {
            if (known && used == known) {   // normally the end: one frame more tells
                int16_t extra[MA_MAX_CHANNELS];
                ma_uint64 more = 0;
                if (ma_decoder_read_pcm_frames(&d, extra, 1, &more) != MA_SUCCESS || more == 0) break;
                int16_t* grown = realloc(pcm, (size_t)cap * 2 * ch * sizeof(int16_t));
                if (!grown) { free(pcm); pcm = NULL; break; }
                pcm = grown;
                cap *= 2;
                memcpy(pcm + used * ch, extra, ch * sizeof(int16_t));
                used++;
                known = 0;
                continue;
            }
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
    if (!pcm) { g_error = MA_OUT_OF_MEMORY; return NULL; }
    if (used == 0) { free(pcm); g_error = MA_INVALID_FILE; return NULL; }
    if (used < cap) {
        int16_t* fit = realloc(pcm, (size_t)used * ch * sizeof(int16_t));
        if (fit) pcm = fit;
    }
    *frames = used; *channels = ch; *rate = sr;
    return pcm;
}

// ---- packed clips (2026-12-22) ----
//
// The game hands over every sound effect when it loads, and most never play in a session. Unpacked to
// PCM an Ogg clip is about ten times its file. So it stays packed, and unpacks when it is wanted:
//  - A voice whose clip isn't unpacked decodes it while it plays, like music, so nothing waits.
//  - A short clip is unpacked on its first play, a long one on its second, on a thread of its own;
//    the plays after that use the PCM as before.
//  - At most PACK_KEEP_BYTES of PCM is kept; the clips not played for longest go first, never one
//    that is playing.
//  - wa_sound_pcm (AudioClip.GetData, SetData) unpacks at once and keeps that for good: the caller
//    holds the pointer, and may have written to it, so the clip plays from it too.
// The sound is the same either way: the same decoder, only earlier or later. WAV and other formats are
// unpacked on load as before. RIMVERSE_PACKED_SOUNDS=0 brings the old way back. Tag RimDroid/audio.
#define PACK_KEEP_BYTES ((size_t)48 << 20)
#define PACK_CLIP_MAX ((size_t)12 << 20)      // a clip above this is always decoded while it plays
#define PACK_SHORT ((size_t)1 << 20)          // about 12 s of mono sound
#define PACK_MIN ((size_t)16 << 10)           // below this packing saves nothing worth a decoder

static pthread_cond_t g_jobWake = PTHREAD_COND_INITIALIZER;
static Sound *g_jobs, *g_jobsTail;            // clips to unpack; each holds a reference (g_lock)
static int g_unpackerOn;                      // 0 not started, 1 running, -1 no thread
static uint64_t g_playCount;
static struct { unsigned clips, other, held, plays, streamed, unpacked, dropped, odd; size_t packedBytes, fullBytes, otherBytes; } g_ps;

static int packing_on(void) {
    static int on = -1;
    if (on < 0) {
        const char* e = getenv("RIMVERSE_PACKED_SOUNDS");
        on = !(e && e[0] == '0');
        LOGI("packed sounds %s", on ? "on" : "off (RIMVERSE_PACKED_SOUNDS=0)");
    }
    return on;
}

// Frees unpacked clips, the ones not played for longest first, until `need` more bytes fit. g_lock held.
static void unpacked_make_room(size_t need) {
    while (g_unpackedBytes + need > PACK_KEEP_BYTES) {
        Sound* old = NULL;
        for (uint32_t i = 0; i < g_sounds.cap; i++) {
            Sound* s = g_sounds.items[i];
            if (s && s->packed && s->pcm && s->pcmUsers == 0 && (!old || s->lastPlay < old->lastPlay)) old = s;
        }
        if (!old) return;
        g_unpackedBytes -= pcm_bytes(old, old->pcmFrames);
        free(old->pcm);
        old->pcm = NULL; old->ownsPcm = 0; old->pcmFrames = 0;
        g_ps.dropped++;
    }
}

// Hands a clip its PCM. g_lock held. Frees it when another thread was faster.
static void unpacked_install(Sound* s, int16_t* pcm, uint64_t frames) {
    if (s->pcm) { free(pcm); return; }
    unpacked_make_room(pcm_bytes(s, frames));
    s->pcm = pcm; s->ownsPcm = 1; s->pcmFrames = frames;
    g_unpackedBytes += pcm_bytes(s, frames);
    g_ps.unpacked++;
}

static void* unpacker_main(void* arg) {
    (void)arg;
    lock();
    for (;;) {
        while (!g_jobs) pthread_cond_wait(&g_jobWake, &g_lock);
        Sound* s = g_jobs;
        g_jobs = s->nextJob;
        if (!g_jobs) g_jobsTail = NULL;
        s->nextJob = NULL;
        unlock();
        uint64_t frames = 0;
        uint32_t ch = 0, rate = 0;
        int16_t* pcm = decode_all(s->mem, s->memSize, ma_encoding_format_vorbis, &frames, &ch, &rate);   // mem never changes
        lock();
        if (pcm && frames != s->frames) g_ps.odd++;
        if (pcm && ch == s->channels && !s->released && !s->held) unpacked_install(s, pcm, frames);
        else free(pcm);
        s->queued = 0;
        if (--s->refs == 0 && s->released) sound_free(s);
    }
    return NULL;
}

// Asks for a clip to be unpacked for its next plays. g_lock held.
static void unpack_later(Sound* s) {
    size_t full = pcm_bytes(s, s->frames);
    if (s->pcm || s->held || s->queued || full > PACK_CLIP_MAX || (full > PACK_SHORT && s->plays < 2)) return;
    if (!g_unpackerOn) {
        pthread_t t;
        g_unpackerOn = pthread_create(&t, NULL, unpacker_main, NULL) == 0 ? 1 : -1;
        if (g_unpackerOn > 0) pthread_detach(t);
        else LOGW("no thread to unpack sounds, they are decoded while they play");
    }
    if (g_unpackerOn < 0) return;
    s->queued = 1;
    s->refs++;
    if (g_jobsTail) g_jobsTail->nextJob = s; else g_jobs = s;
    g_jobsTail = s;
    pthread_cond_signal(&g_jobWake);
}

static void packed_log(void) {   // g_lock held; once a minute, when something changed
    static uint64_t next, last;
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    if ((uint64_t)t.tv_sec < next) return;
    next = (uint64_t)t.tv_sec + 60;
    uint64_t now = (uint64_t)g_ps.clips + g_ps.other + g_ps.plays;
    if (now == last) return;
    last = now;
    char line[320];
    snprintf(line, sizeof line, "clips: %u packed, %zu MB instead of %zu MB; %u others %zu MB; unpacked now %zu MB (%u times, "
             "%u dropped, %u of another length), %u held; %u plays, %u decoded while playing", g_ps.clips, g_ps.packedBytes >> 20,
             g_ps.fullBytes >> 20, g_ps.other, g_ps.otherBytes >> 20, g_unpackedBytes >> 20, g_ps.unpacked, g_ps.dropped, g_ps.odd,
             g_ps.held, g_ps.plays, g_ps.streamed);
    LOGI("%s", line);
    rd_memfile_line("%s", line);
}

// The clip kept packed, or NULL when it should be unpacked now (not Ogg, tiny, length unknown).
static Sound* sound_packed(const void* data, size_t size) {
    if (!packing_on() || size < 4 || memcmp(data, "OggS", 4) != 0) return NULL;
    ma_decoder_config c = ma_decoder_config_init(ma_format_s16, 0, 0);
    c.encodingFormat = ma_encoding_format_vorbis;
    ma_decoder d;
    if (ma_decoder_init_memory(data, size, &c, &d) != MA_SUCCESS) return NULL;
    uint64_t frames = 0;
    uint32_t ch = 0, sr = 0;
    int ok = probe_decoder(&d, &frames, &ch, &sr);
    ma_decoder_uninit(&d);
    size_t full = (size_t)frames * ch * sizeof(int16_t);
    if (!ok || full < PACK_MIN || full < size * 2) return NULL;
    Sound* s = calloc(1, sizeof(Sound));
    void* mem = malloc(size);
    if (!s || !mem) { free(s); free(mem); return NULL; }
    memcpy(mem, data, size);
    s->kind = KIND_PCM; s->packed = 1; s->channels = ch; s->rate = sr; s->frames = frames; s->mem = mem; s->memSize = size;
    return s;
}

API uint64_t wa_sound_load_memory(const void* data, size_t size) {
    Sound* s = sound_packed(data, size);
    if (!s) {
        uint64_t used = 0;
        uint32_t ch = 0, sr = 0;
        int16_t* pcm = decode_all(data, size, ma_encoding_format_unknown, &used, &ch, &sr);
        if (!pcm) return 0;
        s = calloc(1, sizeof(Sound));
        if (!s) { free(pcm); return 0; }
        s->kind = KIND_PCM; s->channels = ch; s->rate = sr; s->frames = s->pcmFrames = used; s->pcm = pcm; s->ownsPcm = 1;
    }
    lock();
    if (s->packed) { g_ps.clips++; g_ps.packedBytes += s->memSize; g_ps.fullBytes += pcm_bytes(s, s->frames); }
    else { g_ps.other++; g_ps.otherBytes += pcm_bytes(s, s->frames); }
    unlock();
    return add_sound(s);
}

// Music: decoded while it plays, each voice with its own decoder over a private copy of the file.
API uint64_t wa_sound_load_memory_stream(const void* data, size_t size, int copy) {
    (void)copy;
    uint64_t frames = 0;
    uint32_t ch = 0, sr = 0;
    if (!wa_probe_memory(data, size, &frames, &ch, &sr)) { g_error = MA_INVALID_FILE; return 0; }
    Sound* s = calloc(1, sizeof(Sound));
    void* mem = malloc(size);
    if (!s || !mem) { free(s); free(mem); return 0; }
    memcpy(mem, data, size);
    s->kind = KIND_STREAM_MEMORY; s->channels = ch; s->rate = sr; s->frames = frames; s->mem = mem; s->memSize = size;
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
    s->kind = KIND_PCM; s->channels = channels; s->rate = rate; s->frames = s->pcmFrames = frames;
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
        if (s->refs == 0) sound_free(s);
    }
    unlock();
}

#define SOUND_FIELD(name, type, expr) \
    API type name(uint64_t h) { lock(); Sound* s = tbl_get(&g_sounds, h); type v = s ? (expr) : 0; unlock(); return v; }
SOUND_FIELD(wa_sound_channels, uint32_t, s->channels)
SOUND_FIELD(wa_sound_rate, uint32_t, s->rate)
SOUND_FIELD(wa_sound_length_frames, uint64_t, s->frames)
SOUND_FIELD(wa_sound_kind, int, s->kind == KIND_PCM ? 0 : 1)
API int16_t* wa_sound_pcm(uint64_t h) {
    lock();
    Sound* s = tbl_get(&g_sounds, h);
    if (s && s->packed && !s->held) {
        // As long as wa_sound_length_frames says, whatever the clip decodes to.
        int16_t* whole = calloc((size_t)s->frames * s->channels, sizeof(int16_t));
        uint64_t frames = s->pcmFrames;
        uint32_t ch = s->channels, rate = 0;
        int16_t* pcm = s->pcm ? s->pcm : decode_all(s->mem, s->memSize, ma_encoding_format_vorbis, &frames, &ch, &rate);
        if (whole && pcm && ch == s->channels) {
            memcpy(whole, pcm, pcm_bytes(s, frames < s->frames ? frames : s->frames));
            s->held = whole;
            whole = NULL;
            g_ps.held++;
        }
        if (pcm != s->pcm) free(pcm);
        free(whole);
    }
    int16_t* p = !s || s->kind != KIND_PCM ? NULL : s->packed ? s->held : s->pcm;
    unlock();
    return p;
}
// Added in 1.7 build 4981 (EntryPointNotFoundException, and DLC sounds failed to load without it):
// the bytes a sound keeps in memory. Decoded PCM, or the copied file for an in-memory stream.
SOUND_FIELD(wa_sound_resident_bytes, uint64_t, (s->pcm ? pcm_bytes(s, s->pcmFrames) : 0)
            + (s->held ? pcm_bytes(s, s->frames) : 0) + s->memSize)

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
            if (s->packed) {
                s->plays++;
                s->lastPlay = ++g_playCount;
                g_ps.plays++;
                if (!s->pcm && !s->held) {
                    unpack_later(s);
                    g_ps.streamed++;
                    dc.encodingFormat = ma_encoding_format_vorbis;
                    r = ma_decoder_init_memory(s->mem, s->memSize, &dc, &v->decoder);
                    v->hasDecoder = r == MA_SUCCESS;
                    source = &v->decoder;
                    break;
                }
            }
            r = ma_audio_buffer_ref_init(ma_format_s16, s->channels, s->held ? s->held : s->pcm,
                                         s->held ? s->frames : s->pcmFrames, &v->buffer);
            v->fromPcm = r == MA_SUCCESS;
            v->buffer.sampleRate = s->rate;
            source = &v->buffer;
            break;
        case KIND_STREAM_MEMORY:
            r = ma_decoder_init_memory(s->mem, s->memSize, &dc, &v->decoder);
            v->hasDecoder = r == MA_SUCCESS;
            source = &v->decoder;
            break;
        case KIND_STREAM_FILE:
            r = ma_decoder_init_file(s->path, &dc, &v->decoder);
            v->hasDecoder = r == MA_SUCCESS;
            source = &v->decoder;
            break;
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
        if (v->hasDecoder) ma_decoder_uninit(&v->decoder);
        g_error = r;
        unlock();
        free(v);
        return 0;
    }
    s->refs++;
    if (v->fromPcm) s->pcmUsers++;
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
API void wa_voice_set_3d_position(uint64_t h, float x, float y, float z) { WITH_VOICE(h, ma_sound_set_position(&v->snd, x, y, -z)); }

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
