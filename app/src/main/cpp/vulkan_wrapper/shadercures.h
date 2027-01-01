// Shaders changed for one kind of graphics chip (Jan 1 2027). Some drivers get a calculation wrong that every
// other one gets right. A cure is an edit of the SPIR-V just before the driver sees it, so nothing of the game's
// shaders is kept here and a cure still fits after an update of the game.
//
// kShaderCures is the list: which chips (maker, and a test of device and driver version), which shader (the
// FNV-1a hash of its SPIR-V, as in the RimDroid/vkpipe lines; 0 = every shader) and the edit. An edit returns
// how many places it changed; 0 leaves the shader as it was. Several cures may fit one shader, they go in order.
//
// RIMVERSE_SHADER_CURES=0 turns all of them off, =all uses them on every chip (to see on a chip that is fine
// that the picture stays the same).
//
// Powers of zero, Mali-G71 and G72: RimWorld's planet was black on a Galaxy Tab S6 Lite (Mali-G72, driver
// r38p1). All its land was missing, with the names, hills, rivers and roads on it, while the sea was fine. Such
// a pixel is "not a number": the planet goes into a picture of 16-bit floats, and whatever is blended on top stays
// "not a number". The land's shader raises a value to the power 1.5 that is exactly 0 on all land and never on
// the sea. The right answer is 0; x * x / sqrt(x), which a driver may make of it, is not. So no power gets a 0
// here: the base is at least 1e-10, and what comes out is far below anything a picture can show.
#ifndef RD_SHADERCURES_H
#define RD_SHADERCURES_H

#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define SC_MAGIC 0x07230203u
#define SC_HEADER 5u
enum { SC_EXT_IMPORT = 11, SC_EXT_INST = 12, SC_TYPE_FLOAT = 22, SC_TYPE_VECTOR = 23, SC_CONSTANT = 43,
       SC_CONSTANT_COMPOSITE = 44, SC_FUNCTION = 54 };
enum { SC_GLSL_POW = 26, SC_GLSL_FMAX = 40 };

typedef struct { uint32_t vendor, device, driver; } ScChip;       // from VkPhysicalDeviceProperties
typedef struct { uint32_t* w; size_t n, room; int failed; } ScCode;   // a module being written

static void sc_put(ScCode* c, const uint32_t* w, size_t n) {
    if (c->failed) return;
    if (c->n + n > c->room) {
        size_t room = (c->n + n) * 2;
        uint32_t* more = (uint32_t*)realloc(c->w, room * 4);
        if (!more) { c->failed = 1; return; }
        c->w = more;
        c->room = room;
    }
    memcpy(c->w + c->n, w, n * 4);
    c->n += n;
}

static uint32_t sc_hash(const void* code, size_t bytes) {
    uint32_t h = 2166136261u;
    const uint8_t* p = (const uint8_t*)code;
    for (size_t k = 0; k < bytes; k++) { h ^= p[k]; h *= 16777619u; }
    return h;
}

// Whole instructions from the first word after the header to the end, and room for a few more ids.
static int sc_sound(const uint32_t* w, size_t n) {
    if (n <= SC_HEADER || w[0] != SC_MAGIC || w[3] > 0x3fffffu) return 0;
    size_t k = SC_HEADER;
    while (k < n && (w[k] >> 16)) k += w[k] >> 16;
    return k == n;
}

// pow(x, y) becomes pow(max(x, 1e-10), y).
static int sc_lift_powers(const uint32_t* w, size_t n, ScCode* out) {
    uint32_t glsl = 0, f32 = 0, vec[5] = { 0 }, least[5] = { 0 }, next = w[3];
    int powers = 0, inCode = 0;
    for (size_t k = SC_HEADER; k < n; k += w[k] >> 16) {
        const uint32_t op = w[k] & 0xffff, len = w[k] >> 16;
        if (op == SC_EXT_IMPORT && len >= 3 && !strncmp((const char*)&w[k + 2], "GLSL.std.450", (len - 2) * 4)) glsl = w[k + 1];
        else if (op == SC_TYPE_FLOAT && len == 3 && w[k + 2] == 32) f32 = w[k + 1];
        else if (op == SC_TYPE_VECTOR && len == 4 && f32 && w[k + 2] == f32 && w[k + 3] <= 4) vec[w[k + 3]] = w[k + 1];
        else if (op == SC_EXT_INST && len == 7 && glsl && w[k + 3] == glsl && w[k + 4] == SC_GLSL_POW) powers++;
    }
    if (!powers || !f32) return 0;
    vec[1] = f32;
    powers = 0;
    sc_put(out, w, SC_HEADER);
    for (size_t k = SC_HEADER; k < n; k += w[k] >> 16) {
        const uint32_t op = w[k] & 0xffff, len = w[k] >> 16;
        if (op == SC_FUNCTION && !inCode) {   // the constants, as the last thing before the code
            inCode = 1;
            const float tiny = 1e-10f;
            uint32_t one[4] = { 4u << 16 | SC_CONSTANT, f32, least[1] = next++, 0 };
            memcpy(&one[3], &tiny, 4);
            sc_put(out, one, 4);
            for (uint32_t m = 2; m <= 4; m++) {
                if (!vec[m]) continue;
                const uint32_t many[7] = { (3 + m) << 16 | SC_CONSTANT_COMPOSITE, vec[m], least[m] = next++, least[1], least[1], least[1], least[1] };
                sc_put(out, many, 3 + m);
            }
        }
        if (inCode && op == SC_EXT_INST && len == 7 && w[k + 3] == glsl && w[k + 4] == SC_GLSL_POW) {
            uint32_t m = 1;
            while (m <= 4 && (!vec[m] || vec[m] != w[k + 1])) m++;
            if (m <= 4) {   // not the 16-bit kinds
                const uint32_t max[7] = { 7u << 16 | SC_EXT_INST, w[k + 1], next, glsl, SC_GLSL_FMAX, w[k + 5], least[m] };
                uint32_t pow[7];
                memcpy(pow, &w[k], sizeof pow);
                pow[5] = next++;
                sc_put(out, max, 7);
                sc_put(out, pow, 7);
                powers++;
                continue;
            }
        }
        sc_put(out, &w[k], len);
    }
    if (!out->failed) out->w[3] = next;
    return powers;
}

#define SC_VENDOR_ARM 0x13b5u
static int sc_mali_g71_g72(const ScChip* c) { return c->device >> 28 == 6; }   // 0x6000.... and 0x6221....

typedef struct {
    uint32_t vendor;
    int (*chip)(const ScChip*);                           // NULL = every chip of that maker
    uint32_t hash;                                        // 0 = every shader
    int (*edit)(const uint32_t* w, size_t n, ScCode* out);
    const char* what;
} ShaderCure;

static const ShaderCure kShaderCures[] = {
    { SC_VENDOR_ARM, sc_mali_g71_g72, 0, sc_lift_powers, "powers of 0" },
};

// The shader this chip gets instead, to be freed by the caller, or NULL when it can have the game's own.
static uint32_t* sc_cured(const ScChip* chip, int everyChip, const uint32_t* code, size_t bytes, size_t* outBytes, const char** what, int* places) {
    uint32_t* now = NULL;
    size_t n = bytes / 4;
    if ((bytes & 3) || !sc_sound(code, n)) return NULL;
    const uint32_t hash = sc_hash(code, bytes);
    for (size_t k = 0; k < sizeof kShaderCures / sizeof *kShaderCures; k++) {
        const ShaderCure* cure = &kShaderCures[k];
        if (cure->hash && cure->hash != hash) continue;
        if (!everyChip && (cure->vendor != chip->vendor || (cure->chip && !cure->chip(chip)))) continue;
        ScCode out = { NULL, 0, 0, 0 };
        const int changed = cure->edit(now ? now : code, n, &out);
        if (!changed || out.failed) { free(out.w); continue; }
        free(now);
        now = out.w;
        n = out.n;
        *what = cure->what;
        *places = changed;
    }
    if (now) *outBytes = n * 4;
    return now;
}

#endif
