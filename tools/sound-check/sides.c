// Which ear hears a sound on the right of the screen? Plays a tone through waylithaudio.c the way the game does and
// measures both channels. No sound device needed: miniaudio's null device, and the frames are read by hand.
#include "../../app/src/main/cpp/waylithaudio/waylithaudio.c"
#include <math.h>
#include <stdio.h>

typedef struct { float x, y, z; } V;
static uint64_t g_tone, g_mixer;
static int g_bad;

// what the game's MiniAudioBackend does with Unity's coordinates before it calls
static void listener(V p, V f, V u) { wa_set_listener(-p.x, p.y, p.z, -f.x, f.y, f.z, -u.x, u.y, u.z); }
static void place(uint64_t v, V p) { wa_voice_set_3d_position(v, -p.x, p.y, p.z); }

// want: -1 the left ear hears more, 1 the right one, 0 both the same
static void hear(const char* what, V at, int want) {
    enum { FRAMES = 24000, SKIP = 4800 };
    static float b[2 * FRAMES];
    double l = 0, r = 0;
    uint64_t v = wa_voice_play(g_tone, g_mixer, 1, 1);
    wa_voice_set_3d(v, 1, 10, 100, 0);
    place(v, at);
    wa_voice_set_paused(v, 0);
    ma_engine_read_pcm_frames(&g_engine, b, FRAMES, NULL);
    wa_voice_stop(v);
    for (int i = SKIP; i < FRAMES; i++) { l += b[2 * i] * b[2 * i]; r += b[2 * i + 1] * b[2 * i + 1]; }
    l = sqrt(l / (FRAMES - SKIP)); r = sqrt(r / (FRAMES - SKIP));
    int got = r > l * 1.2 ? 1 : l > r * 1.2 ? -1 : 0, ok = got == want && l + r > 0.01;
    if (!ok) g_bad = 1;
    printf("  %-34s left %.3f  right %.3f  %s\n", what, l, r, ok ? "good" : "WRONG");
}

int main(void) {
    static int16_t tone[48000];
    for (int i = 0; i < 48000; i++) tone[i] = (int16_t)(12000 * sin(i * 0.06));
    if (wa_init(48000, 2, 480) != 0) { puts("no engine"); return 1; }
    wa_set_master_paused(1);
    usleep(300 * 1000);
    g_tone = wa_sound_load_pcm(tone, 48000, 1, 48000, 1);
    g_mixer = wa_group_create(0);
    puts("the map: the camera looks down, north is up on the screen");
    listener((V){100, 40, 100}, (V){0, -1, 0}, (V){0, 0, 1});
    hear("right of the middle", (V){140, 0, 100}, 1);
    hear("left of the middle", (V){60, 0, 100}, -1);
    hear("in the middle", (V){100, 0, 100}, 0);
    hear("above the middle", (V){100, 0, 140}, 0);
    hear("below the middle", (V){100, 0, 60}, 0);
    puts("the world: the camera looks at the planet from any side");
    listener((V){0, 0, -200}, (V){0, 0, 1}, (V){0, 1, 0});
    hear("right, from the front", (V){60, 0, -100}, 1);
    hear("left, from the front", (V){-60, 0, -100}, -1);
    listener((V){0, 0, 200}, (V){0, 0, -1}, (V){0, 1, 0});
    hear("right, from the back", (V){-60, 0, 100}, 1);
    hear("left, from the back", (V){60, 0, 100}, -1);
    puts(g_bad ? "WRONG" : "good");
    return g_bad;
}
