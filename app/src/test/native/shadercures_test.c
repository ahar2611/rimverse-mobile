// Host test for vulkan_wrapper/shadercures.h, with shaders of its own (glslc and spirv-val come with the NDK):
//   glslc --target-env=vulkan1.1 -O0 app/src/test/native/shadercures.frag -o t.spv
//   glslc --target-env=vulkan1.1 -O0 app/src/test/native/shadercures_columns.vert -o c.spv
//   cc -std=gnu11 -g -fsanitize=address,undefined app/src/test/native/shadercures_test.c && ./a.out t.spv cured.spv c.spv cured2.spv
//   spirv-val --target-env vulkan1.1 cured.spv && spirv-val --target-env vulkan1.1 cured2.spv
#include "../../main/cpp/vulkan_wrapper/shadercures.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>

static const ScChip G72 = { 0x13b5, 0x62210010, 0x9801000 }, G71 = { 0x13b5, 0x60000000, 1 }, G52 = { 0x13b5, 0x72120000, 1 },
                    G57 = { 0x13b5, 0x90910010, 1 }, ADRENO = { 0x5143, 0x6010001, 1 }, GE8320 = { 0x1010, 0x22104018, 0x582558 },
                    BXM = { 0x1010, 0x36052104, 1 };
static uint32_t* ask(ScChip c, int all, const uint32_t* w, size_t n, size_t* out, int* places) {
    const char* what = NULL;
    *places = 0;
    uint32_t* r = sc_cured(&c, all, w, n * 4, out, &what, places);
    assert(!r == !what);
    return r;
}

static uint32_t w[1 << 16];

// Cut off anywhere, or with words that are wrong: no reading or writing outside, whatever comes out.
static void damaged(ScChip chip, size_t n) {
    size_t bytes = 0;
    int places = 0;
    for (size_t cut = 0; cut < n; cut++) {
        uint32_t* part = malloc(cut * 4 + 1);
        memcpy(part, w, cut * 4);
        free(ask(chip, 0, part, cut, &bytes, &places));
        free(part);
    }
    srand(1);
    for (int t = 0; t < 200000; t++) {
        uint32_t* bad = malloc(n * 4);
        memcpy(bad, w, n * 4);
        for (int m = rand() % 4; m >= 0; m--) bad[rand() % n] ^= 1u << (rand() % 32);
        free(ask(chip, 0, bad, n, &bytes, &places));
        free(bad);
    }
}

// What an id is made of: [block variable, member, column, row] of a chain or of a load through it; 9 = not given.
typedef struct { uint32_t from[4]; uint32_t parts[4]; int chain, load, built; } Made;
static Made* read_out(const uint32_t* c, size_t n) {
    Made* m = calloc(c[3], sizeof *m);
    uint32_t* value = calloc(c[3], 4);
    for (size_t k = SC_HEADER; k < n; k += c[k] >> 16) {
        const uint32_t op = c[k] & 0xffff, len = c[k] >> 16;
        if (op == SC_CONSTANT) value[c[k + 2]] = c[k + 3];
        else if (op == SC_ACCESS_CHAIN) {
            Made* x = &m[c[k + 2]];
            x->chain = 1;
            x->from[0] = c[k + 3];
            for (uint32_t j = 1; j < 4; j++) x->from[j] = 3 + j < len ? value[c[k + 3 + j]] : 9;
        } else if (op == SC_LOAD && m[c[k + 3]].chain) { m[c[k + 2]] = m[c[k + 3]]; m[c[k + 2]].chain = 0; m[c[k + 2]].load = 1; }
        else if (op == SC_COMPOSITE_CONSTRUCT && len <= 7) { m[c[k + 2]].built = len - 3; memcpy(m[c[k + 2]].parts, &c[k + 3], (len - 3) * 4); }
    }
    free(value);
    return m;
}

static void columns(const char* in, const char* out) {
    FILE* f = fopen(in, "rb");
    const size_t n = fread(w, 4, 1 << 16, f);
    fclose(f);
    size_t bytes = 0;
    int places = 0;
    uint32_t* c = ask(GE8320, 0, w, n, &bytes, &places);
    assert(c && places == 3);   // the camera, its last column, the lamp's third
    f = fopen(out, "wb");
    fwrite(c, 1, bytes, f);
    fclose(f);
    // Every column or matrix that was loaded is now put together from the same numbers in the same order.
    Made *was = read_out(w, n), *now = read_out(c, bytes / 4);
    int whole = 0, one = 0, left = 0;
    for (uint32_t id = 0; id < w[3]; id++) {
        if (!was[id].load) continue;
        const uint32_t* a = was[id].from;
        if (now[id].load) { assert(!memcmp(a, now[id].from, sizeof was[id].from)); left++; continue; }
        assert((a[1] == 1 || a[1] == 2) && a[3] == 9);
        const int cols = a[2] == 9 ? now[id].built : 1, rows = a[1] == 1 ? 4 : 3;
        assert(a[2] != 9 || cols == 4);
        for (int x = 0; x < cols; x++) {
            const Made* col = a[2] == 9 ? &now[now[id].parts[x]] : &now[id];
            assert(col->built == rows);
            for (int r = 0; r < rows; r++) {
                const Made* number = &now[col->parts[r]];
                const uint32_t want[4] = { a[0], a[1], a[2] == 9 ? (uint32_t)x : a[2], (uint32_t)r };
                assert(number->load && !memcmp(number->from, want, sizeof want));
            }
        }
        if (a[2] == 9) whole++; else one++;
    }
    assert(whole == 1 && one == 2 && left == 6);
    free(was);
    free(now);
    // Done once, there is nothing left to do; other chips keep their shader.
    assert(!ask(GE8320, 0, c, bytes / 4, &bytes, &places));
    free(c);
    assert(!ask(BXM, 0, w, n, &bytes, &places) && !ask(ADRENO, 0, w, n, &bytes, &places) && !ask(G72, 0, w, n, &bytes, &places));
    assert((c = ask(ADRENO, 1, w, n, &bytes, &places)));
    free(c);
    damaged(GE8320, n);
}

int main(int argc, char** argv) {
    assert(argc == 5);
    FILE* f = fopen(argv[1], "rb");
    const size_t n = fread(w, 4, 1 << 16, f);
    fclose(f);
    size_t bytes = 0;
    int places = 0;
    uint32_t* c = ask(G72, 0, w, n, &bytes, &places);
    assert(c && places == 4);   // one, two, three and four numbers; the one in 16 bits not
    f = fopen(argv[2], "wb");
    fwrite(c, 1, bytes, f);
    fclose(f);

    // Every 32-bit power's base is a maximum with a tiny number, and everything else is where it was.
    uint32_t glsl = 0, f32 = 0;
    size_t old = SC_HEADER;
    int lifted = 0, same = 0;
    float tiny = 0;
    for (size_t k = SC_HEADER, before = 0; k < bytes / 4; before = k, k += c[k] >> 16) {
        const uint32_t op = c[k] & 0xffff, len = c[k] >> 16;
        if (op == SC_EXT_IMPORT) glsl = c[k + 1];
        if (op == SC_TYPE_FLOAT && c[k + 2] == 32) f32 = c[k + 1];
        const int power = op == SC_EXT_INST && c[k + 3] == glsl && c[k + 4] == SC_GLSL_POW;
        if (old < n && (w[old] & 0xffff) == op && !memcmp(&c[k], &w[old], len * 4)) { old += len; same++; continue; }
        if (power) {
            assert((c[before] & 0xffff) == SC_EXT_INST && c[before + 4] == SC_GLSL_FMAX && c[before + 2] == c[k + 5]);
            assert(c[before + 5] == w[old + 5] && c[before + 1] == c[k + 1] && c[k + 6] == w[old + 6] && c[k + 2] == w[old + 2]);
            old += len;
            lifted++;
        } else if (op == SC_CONSTANT) {
            assert(c[k + 1] == f32);
            memcpy(&tiny, &c[k + 3], 4);
        } else assert(op == SC_CONSTANT_COMPOSITE || (op == SC_EXT_INST && c[k + 4] == SC_GLSL_FMAX));
    }
    assert(old == n && lifted == 4 && same > 50 && tiny > 0 && powf(tiny, 0.8f) < 1e-7f && isfinite(1 / sqrtf(tiny)));
    // A second time there is nothing wrong with it, but the cure can't know: it stays a valid shader.
    size_t again = 0;
    uint32_t* cc = ask(G72, 0, c, bytes / 4, &again, &places);
    assert(cc && places == 4);
    free(cc);
    free(c);

    assert((c = ask(G71, 0, w, n, &bytes, &places)));
    free(c);
    assert(!ask(G52, 0, w, n, &bytes, &places) && !ask(G57, 0, w, n, &bytes, &places) && !ask(ADRENO, 0, w, n, &bytes, &places));
    assert((c = ask(ADRENO, 1, w, n, &bytes, &places)));
    free(c);

    damaged(G72, n);
    columns(argv[3], argv[4]);
    puts("shader cures: ok");
    return 0;
}
