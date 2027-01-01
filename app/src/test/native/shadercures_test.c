// Host test for vulkan_wrapper/shadercures.h, with a shader of its own (glslc and spirv-val come with the NDK):
//   glslc --target-env=vulkan1.1 -O0 app/src/test/native/shadercures.frag -o t.spv
//   cc -std=gnu11 -g -fsanitize=address,undefined app/src/test/native/shadercures_test.c && ./a.out t.spv cured.spv
//   spirv-val --target-env vulkan1.1 cured.spv
#include "../../main/cpp/vulkan_wrapper/shadercures.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>

static const ScChip G72 = { 0x13b5, 0x62210010, 0x9801000 }, G71 = { 0x13b5, 0x60000000, 1 }, G52 = { 0x13b5, 0x72120000, 1 },
                    G57 = { 0x13b5, 0x90910010, 1 }, ADRENO = { 0x5143, 0x6010001, 1 };
static uint32_t* ask(ScChip c, int all, const uint32_t* w, size_t n, size_t* out, int* places) {
    const char* what = NULL;
    *places = 0;
    uint32_t* r = sc_cured(&c, all, w, n * 4, out, &what, places);
    assert(!r == !what);
    return r;
}

int main(int argc, char** argv) {
    assert(argc == 3);
    static uint32_t w[1 << 16];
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

    // Cut off anywhere, or with words that are wrong: no reading or writing outside, whatever comes out.
    for (size_t cut = 0; cut < n; cut++) {
        uint32_t* part = malloc(cut * 4 + 1);
        memcpy(part, w, cut * 4);
        free(ask(G72, 0, part, cut, &bytes, &places));
        free(part);
    }
    srand(1);
    for (int t = 0; t < 200000; t++) {
        uint32_t* bad = malloc(n * 4);
        memcpy(bad, w, n * 4);
        for (int m = rand() % 4; m >= 0; m--) bad[rand() % n] ^= 1u << (rand() % 32);
        free(ask(G72, 0, bad, n, &bytes, &places));
        free(bad);
    }
    puts("shader cures: ok");
    return 0;
}
