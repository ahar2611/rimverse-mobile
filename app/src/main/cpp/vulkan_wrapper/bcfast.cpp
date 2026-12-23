// BC7 -> ASTC 4x4 and BC4 -> EAC R11, block by block, in place.
//
// Both BC7 and ASTC store a block as two end colours and a weight per texel, and for the block kinds an encoder uses most
// the weights are the same numbers in both (2, 3 and 4 bits: 0 21 43 64, 0 9 18 .. 64, 0 4 9 .. 64). So for BC7's modes 5
// and 6 only the end colours are written again, in the steps ASTC has room for, and the weights are copied. That is far
// quicker than decoding and encoding the picture (which is what bctranscode.cpp did for them, into ETC2), and keeps much
// more of it: 44 to 45 dB against 36 to 39 dB for ETC2 on 112 test pictures.
// The rarer kinds (two or three pairs of end colours, mode 4) are decoded and fitted: the same two groups of texels where
// ASTC has them, one group otherwise, whichever is closer.
//
// BC4 -> EAC: eight shades between two values in both. The best EAC settings for a pair of values are worked out once and
// remembered, so a mask texture costs a table lookup per block. Black and white stay exactly that.
//
// ASTC: Khronos Data Format Specification 1.4, chapter 23. BC7: chapter 20. EAC: chapter 21.
#include "bcfast.h"

#include <algorithm>
#include <atomic>
#include <cstring>

#define BCDEC_IMPLEMENTATION
#define BCDEC_STATIC
#include "../texcache/etcpak/bcdec.h"

namespace {

typedef unsigned __int128 u128;

inline uint32_t bits(const u128& b, int at, int n) { return (uint32_t)(b >> at) & ((1u << n) - 1); }

// ---- ASTC's number packing: a range of values as plain bits, or bits and a trit or a quint ----

struct Range { int levels, bits, base; };   // base 3: a trit per value, 5: a quint, 0: none
const Range kRanges[] = {
    {6, 1, 3}, {8, 3, 0}, {10, 1, 5}, {12, 2, 3}, {16, 4, 0}, {20, 2, 5}, {24, 3, 3}, {32, 5, 0}, {40, 3, 5}, {48, 4, 3},
    {64, 6, 0}, {80, 4, 5}, {96, 5, 3}, {128, 7, 0}, {160, 5, 5}, {192, 6, 3}, {256, 8, 0},
};
const int kRangeCount = sizeof kRanges / sizeof kRanges[0];

int packedBits(int base, int bitsEach, int count) {
    return bitsEach * count + (base == 3 ? (8 * count + 4) / 5 : base == 5 ? (7 * count + 2) / 3 : 0);
}

struct Tables {
    uint8_t trits[243], quints[125];
    uint8_t value[kRangeCount][256];     // what the decoder makes of a stored number
    uint8_t nearest[kRangeCount][256];   // the stored number closest to a value
    uint8_t weights[17][16];             // the weights (0..64) of a range, by its number of levels
    uint8_t levelAt[17][65];             // the stored weight closest to each of 0..64
    uint8_t w16to12[16], w16to8[16];
    uint16_t seedOf[64];                 // the ASTC partition closest to each of BC7's 64 two-way splits
    uint16_t maskOf[64];                 // its texels in the second group
    bool flipped[64];                    // ASTC's first group is BC7's second

    Tables() {
        for (int t = 255; t >= 0; t--) {   // downwards: the smallest code wins, so a short run ends in zeros
            int C, t0, t1, t2, t3, t4;
            if (((t >> 2) & 7) == 7) { C = ((t >> 5) & 7) << 2 | (t & 3); t4 = t3 = 2; }
            else { C = t & 31; if (((t >> 5) & 3) == 3) { t4 = 2; t3 = t >> 7; } else { t4 = t >> 7; t3 = (t >> 5) & 3; } }
            if ((C & 3) == 3) { t2 = 2; t1 = C >> 4; t0 = ((C >> 3) & 1) << 1 | (((C >> 2) & 1) & ~((C >> 3) & 1)); }
            else if (((C >> 2) & 3) == 3) { t2 = 2; t1 = 2; t0 = C & 3; }
            else { t2 = C >> 4; t1 = (C >> 2) & 3; t0 = ((C >> 1) & 1) << 1 | ((C & 1) & ~((C >> 1) & 1)); }
            trits[t0 + 3 * t1 + 9 * t2 + 27 * t3 + 81 * t4] = (uint8_t)t;
        }
        for (int q = 127; q >= 0; q--) {
            int q0, q1, q2, C;
            if (((q >> 1) & 3) == 3 && ((q >> 5) & 3) == 0) {
                int b0 = q & 1;
                q2 = b0 << 2 | (((q >> 4) & 1) & ~b0) << 1 | (((q >> 3) & 1) & ~b0);
                q1 = q0 = 4;
            } else {
                if (((q >> 1) & 3) == 3) { q2 = 4; C = ((q >> 3) & 3) << 3 | (~(q >> 5) & 3) << 1 | (q & 1); }
                else { q2 = (q >> 5) & 3; C = q & 31; }
                if ((C & 7) == 5) { q1 = 4; q0 = (C >> 3) & 3; } else { q1 = (C >> 3) & 3; q0 = C & 7; }
            }
            quints[q0 + 5 * q1 + 25 * q2] = (uint8_t)q;
        }
        for (int r = 0; r < kRangeCount; r++) {
            for (int v = 0; v < kRanges[r].levels; v++) value[r][v] = colour(kRanges[r], v);
            for (int x = 0; x < 256; x++) {
                int best = 0, d = 999;
                for (int v = 0; v < kRanges[r].levels; v++) {
                    int e = value[r][v] - x; if (e < 0) e = -e;
                    if (e < d) { d = e; best = v; }
                }
                nearest[r][x] = (uint8_t)best;
            }
        }
        static const uint8_t plain[4][16] = {{0, 32, 63}, {0, 21, 43, 64}, {0, 9, 18, 27, 37, 46, 55, 64},
                                             {0, 4, 8, 12, 17, 21, 25, 29, 35, 39, 43, 47, 52, 56, 60, 64}};
        memcpy(weights[3], plain[0], 16); memcpy(weights[4], plain[1], 16); memcpy(weights[8], plain[2], 16); memcpy(weights[16], plain[3], 16);
        for (int v = 0; v < 6; v++) weights[6][v] = weight(v, 1, 50);
        for (int v = 0; v < 12; v++) weights[12][v] = weight(v, 2, 23);
        static const uint8_t used[] = {3, 4, 6, 8, 12, 16};
        for (int n : used) for (int x = 0; x <= 64; x++) {
            int d = 99;
            for (int v = 0; v < n; v++) { int e = weights[n][v] - x; if (e < 0) e = -e; if (e < d) { d = e; levelAt[n][x] = (uint8_t)v; } }
        }
        static const int w4[16] = {0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64};
        for (int i = 0; i < 16; i++) {
            w16to12[i] = levelAt[12][w4[i]];
            w16to8[i] = (uint8_t)((w4[i] * 7 + 32) / 64);
        }
        splits();
    }

    static uint8_t colour(const Range& r, int v) {
        int n = r.bits;
        if (!r.base) { int x = v << (8 - n); for (int s = n; s < 8; s += n) x |= v << (8 - n) >> s; return (uint8_t)x; }
        int m = v & ((1 << n) - 1), D = v >> n, A = (m & 1) ? 511 : 0, h = m >> 1, B = 0, C = 0;
        if (r.base == 3) switch (n) {
            case 1: C = 204; break;
            case 2: C = 93; B = h << 8 | h << 4 | h << 2 | h << 1; break;                 // b000b0bb0
            case 3: C = 44; B = h << 7 | h << 2 | h; break;                               // cb000cbcb
            case 4: C = 22; B = h << 6 | h; break;                                        // dcb000dcb
            case 5: C = 11; B = h << 5 | h >> 2; break;                                   // edcb000ed
            default: C = 5; B = h << 4 | h >> 4; break;                                   // fedcb000f
        } else switch (n) {
            case 1: C = 113; break;
            case 2: C = 54; B = h << 8 | h << 3 | h << 2; break;                          // b0000bb00
            case 3: C = 26; B = h << 7 | h << 1 | h >> 1; break;                          // cb0000cbc
            case 4: C = 13; B = h << 6 | h >> 1; break;                                   // dcb0000dc
            default: C = 6; B = h << 5 | h >> 3; break;                                   // edcb0000e
        }
        int T = (D * C + B) ^ A;
        return (uint8_t)((A & 0x80) | (T >> 2));
    }

    static uint8_t weight(int v, int n, int C) {
        int m = v & ((1 << n) - 1), D = v >> n, A = (m & 1) ? 127 : 0, h = m >> 1, B = n == 2 ? h << 6 | h << 2 | h : 0;
        int T = (D * C + B) ^ A;
        T = (A & 0x20) | (T >> 2);
        return (uint8_t)(T > 32 ? T + 1 : T);
    }

    static int group(uint32_t seed, int x, int y) {   // the specification's select_partition for two groups of a small block
        x <<= 1; y <<= 1;
        uint32_t p = seed + 1024;
        p ^= p >> 15; p -= p << 17; p += p << 7; p += p << 4; p ^= p >> 5; p += p << 16; p ^= p >> 7; p ^= p >> 3; p ^= p << 6; p ^= p >> 17;
        uint32_t s1 = p & 15, s2 = (p >> 4) & 15, s3 = (p >> 8) & 15, s4 = (p >> 12) & 15;
        s1 *= s1; s2 *= s2; s3 *= s3; s4 *= s4;
        int a = (seed & 2) ? 4 : 5, sh1 = (seed & 1) ? a : 5, sh2 = (seed & 1) ? 5 : a;
        s1 >>= sh1; s2 >>= sh2; s3 >>= sh1; s4 >>= sh2;
        return ((s1 * x + s2 * y + (p >> 14)) & 63) >= ((s3 * x + s4 * y + (p >> 10)) & 63) ? 0 : 1;
    }

    void splits() {
        uint16_t bc[64];
        for (int part = 0; part < 64; part++) {   // BC7's splits, read off its decoder: mode 3, first group black, second white
            u128 b = (u128)8 | (u128)part << 4;
            for (int c = 0; c < 3; c++) b |= (u128)0x3FFF << (10 + c * 28 + 14);
            b |= (u128)3 << 96;                   // the second group's last bits
            uint8_t raw[16], px[64];
            memcpy(raw, &b, 16);
            bcdec_bc7(raw, px, 16);
            bc[part] = 0;
            for (int i = 0; i < 16; i++) if (px[i * 4] > 127) bc[part] |= (uint16_t)(1 << i);
        }
        int off[64];
        for (int part = 0; part < 64; part++) off[part] = 99;
        for (uint32_t seed = 0; seed < 1024; seed++) {
            uint16_t m = 0;
            for (int i = 0; i < 16; i++) m |= (uint16_t)(group(seed, i & 3, i >> 2) << i);
            if (m == 0 || m == 0xFFFF) continue;
            for (int part = 0; part < 64; part++) {
                int d = __builtin_popcount(m ^ bc[part]), e = 16 - d;
                bool flip = e < d;
                if (flip) d = e;
                if (d < off[part]) { off[part] = d; seedOf[part] = (uint16_t)seed; maskOf[part] = m; flipped[part] = flip; }
            }
        }
    }
};

const Tables& tables() { static const Tables t; return t; }

int rangeFor(int count, int room) {   // the finest range that fits, which is the one the decoder assumes
    for (int r = kRangeCount - 1; r > 0; r--) if (packedBits(kRanges[r].base, kRanges[r].bits, count) <= room) return r;
    return 0;
}

inline void put(u128& b, int& at, uint32_t v, int n) { b |= (u128)v << at; at += n; }

void pack(const Tables& t, u128& b, int at, const uint8_t* v, int count, int n, int base) {
    if (!base) { for (int i = 0; i < count; i++) put(b, at, v[i], n); return; }
    const uint32_t mask = (1u << n) - 1;
    if (base == 3) {
        static const uint8_t len[5] = {2, 2, 1, 2, 1}, from[5] = {0, 2, 4, 5, 7};
        for (int i = 0; i < count; i += 5) {
            int k = count - i < 5 ? count - i : 5, code = 0;
            for (int j = k - 1; j >= 0; j--) code = code * 3 + (v[i + j] >> n);
            uint32_t T = t.trits[code];
            for (int j = 0; j < k; j++) { put(b, at, v[i + j] & mask, n); put(b, at, (T >> from[j]) & ((1u << len[j]) - 1), len[j]); }
        }
    } else {
        static const uint8_t len[3] = {3, 2, 2}, from[3] = {0, 3, 5};
        for (int i = 0; i < count; i += 3) {
            int k = count - i < 3 ? count - i : 3, code = 0;
            for (int j = k - 1; j >= 0; j--) code = code * 5 + (v[i + j] >> n);
            uint32_t Q = t.quints[code];
            for (int j = 0; j < k; j++) { put(b, at, v[i + j] & mask, n); put(b, at, (Q >> from[j]) & ((1u << len[j]) - 1), len[j]); }
        }
    }
}

inline uint64_t reversed(uint64_t v) {
#if __has_builtin(__builtin_bitreverse64)
    return __builtin_bitreverse64(v);
#else
    v = (v >> 1 & 0x5555555555555555ull) | (v & 0x5555555555555555ull) << 1;
    v = (v >> 2 & 0x3333333333333333ull) | (v & 0x3333333333333333ull) << 2;
    v = (v >> 4 & 0x0F0F0F0F0F0F0F0Full) | (v & 0x0F0F0F0F0F0F0F0Full) << 4;
    return __builtin_bswap64(v);
#endif
}

inline u128 fromTop(uint64_t weights) { return (u128)reversed(weights) << 64; }   // the weights fill the block from its last bit down

// Weight ranges on a 4x4 grid: the block mode's bits.
enum { W3 = 0x051, W4 = 0x042, W6 = 0x043, W8 = 0x053, W12 = 0x251, W16 = 0x242, TWO_PLANES = 0x400 };

// One group of texels: end colours, and weights as a ready bit stream. rgba false: opaque, three channels.
inline void oneGroup(const Tables& t, uint8_t* out, int mode, int weightBits, uint64_t weights, uint8_t e[2][4], bool rgba, int ccs) {
    const int channels = rgba ? 4 : 3, count = channels * 2, extra = ccs >= 0 ? 2 : 0;
    const int r = rangeFor(count, 128 - 17 - weightBits - extra);
    uint8_t v[8];
    int sum[2] = {0, 0};
    for (int c = 0; c < channels; c++)
        for (int k = 0; k < 2; k++) {
            v[c * 2 + k] = t.nearest[r][e[k][c]];
            if (c < 3) sum[k] += t.value[r][v[c * 2 + k]];
        }
    if (sum[1] < sum[0]) {   // the decoder reads the brighter colour first as another encoding: the other way round, then
        for (int c = 0; c < channels; c++) { uint8_t x = v[c * 2]; v[c * 2] = v[c * 2 + 1]; v[c * 2 + 1] = x; }
        weights = ~weights;
        if (weightBits < 64) weights &= (1ull << weightBits) - 1;
    }
    u128 b = (u128)(uint32_t)(mode | (ccs >= 0 ? TWO_PLANES : 0)) | (u128)(rgba ? 12u : 8u) << 13;
    pack(t, b, 17, v, count, kRanges[r].bits, kRanges[r].base);
    if (ccs >= 0) b |= (u128)(uint32_t)ccs << (128 - weightBits - 2);
    b |= fromTop(weights);
    memcpy(out, &b, 16);
}

void solid(uint8_t* out, const uint8_t c[4]) {
    u128 b = (u128)0xFFFFFFFFFFFFFDFCull;
    for (int i = 0; i < 4; i++) b |= (u128)(uint32_t)(c[i] * 257) << (64 + 16 * i);
    memcpy(out, &b, 16);
}

// ---- the kinds that have to be fitted ----

struct Fit {
    int groups = 1, seed = 0, mask = 0, mode = W16, weightBase = 0, weightBits = 4, levels = 16, ccs = -1;
    bool rgba = false;
    uint8_t v[16];         // stored end colours, group by group
    uint8_t w[2][16];      // stored weights
    int range = 0;
    int error = INT32_MAX;
};

// Stores the end colours as closely as there is room for, then gives every texel its best weight.
void tryFit(const Tables& t, Fit f, const uint8_t px[16][4], const uint8_t e[2][2][4], Fit& best) {
    const int channels = f.rgba ? 4 : 3, planes = f.ccs >= 0 ? 2 : 1, count = f.groups * channels * 2;
    const int wbits = packedBits(f.weightBase, f.weightBits, 16 * planes);
    f.range = rangeFor(count, 128 - (f.groups == 2 ? 29 : 17) - wbits - (f.ccs >= 0 ? 2 : 0));
    const uint8_t* level = t.levelAt[f.levels];
    const uint8_t* wv = t.weights[f.levels];
    int total = 0;
    for (int g = 0; g < f.groups; g++) {
        uint8_t* v = f.v + g * channels * 2;
        int d[2][4], sum[2] = {0, 0};
        for (int c = 0; c < channels; c++) for (int k = 0; k < 2; k++) {
            v[c * 2 + k] = t.nearest[f.range][e[g][k][c]];
            d[k][c] = t.value[f.range][v[c * 2 + k]];
            if (c < 3) sum[k] += d[k][c];
        }
        if (sum[1] < sum[0]) for (int c = 0; c < channels; c++) {
            uint8_t x = v[c * 2]; v[c * 2] = v[c * 2 + 1]; v[c * 2 + 1] = x;
            int y = d[0][c]; d[0][c] = d[1][c]; d[1][c] = y;
        }
        if (!f.rgba) d[0][3] = d[1][3] = 255;
        for (int p = 0; p < planes; p++) {
            int step[4], len = 0;
            for (int c = 0; c < 4; c++) { step[c] = planes == 2 && (c == f.ccs) != (p == 1) ? 0 : d[1][c] - d[0][c]; len += step[c] * step[c]; }
            const float to64 = len ? 64.0f / (float)len : 0.0f;
            for (int i = 0; i < 16; i++) {
                if (f.groups == 2 && ((f.mask >> i) & 1) != g) continue;
                int along = 0;
                for (int c = 0; c < 4; c++) along += (px[i][c] - d[0][c]) * step[c];
                int at = (int)((float)along * to64 + 0.5f);
                const uint8_t k = level[at < 0 ? 0 : at > 64 ? 64 : at];
                f.w[p][i] = k;
                for (int c = 0; c < 4; c++) {
                    if (planes == 2 && (c == f.ccs) != (p == 1)) continue;
                    const int x = d[0][c] + ((step[c] * wv[k] + 32) >> 6) - px[i][c];
                    total += c == 3 ? 3 * x * x : x * x;   // alpha shows in all three colours
                }
            }
        }
        if (total >= best.error) return;
    }
    f.error = total;
    best = f;
}

// The end colours that suit the chosen weights best (least squares), tried in their place.
void refine(const Tables& t, const uint8_t px[16][4], Fit& best) {
    const uint8_t* wv = t.weights[best.levels];
    uint8_t e[2][2][4];
    memset(e, 255, sizeof e);
    for (int g = 0; g < best.groups; g++) for (int c = 0; c < (best.rgba ? 4 : 3); c++) {
        const uint8_t* w = best.w[best.ccs == c ? 1 : 0];
        float aa = 0, ab = 0, bb = 0, ax = 0, bx = 0;
        for (int i = 0; i < 16; i++) {
            if (best.groups == 2 && ((best.mask >> i) & 1) != g) continue;
            const float b = (float)wv[w[i]] * (1.0f / 64.0f), a = 1.0f - b, x = px[i][c];
            aa += a * a; ab += a * b; bb += b * b; ax += a * x; bx += b * x;
        }
        const float det = aa * bb - ab * ab;
        float x0, x1;
        if (det > 1e-3f) { x0 = (ax * bb - bx * ab) / det; x1 = (bx * aa - ax * ab) / det; }
        else x0 = x1 = (ax + bx) / (aa + 2 * ab + bb);
        x0 += 0.5f; x1 += 0.5f;
        e[g][0][c] = (uint8_t)(x0 < 0 ? 0 : x0 > 255 ? 255 : x0);
        e[g][1][c] = (uint8_t)(x1 < 0 ? 0 : x1 > 255 ? 255 : x1);
    }
    tryFit(t, best, px, e, best);
}

void write(const Tables& t, const Fit& f, uint8_t* out) {
    const int channels = f.rgba ? 4 : 3, planes = f.ccs >= 0 ? 2 : 1;
    u128 b = (u128)(uint32_t)(f.mode | (planes == 2 ? TWO_PLANES : 0)) | (u128)(uint32_t)(f.groups - 1) << 11;
    int at;
    if (f.groups == 2) { b |= (u128)(uint32_t)f.seed << 13 | (u128)(f.rgba ? 12u : 8u) << 25; at = 29; }
    else { b |= (u128)(f.rgba ? 12u : 8u) << 13; at = 17; }
    pack(t, b, at, f.v, f.groups * channels * 2, kRanges[f.range].bits, kRanges[f.range].base);
    uint8_t w[32];
    for (int i = 0; i < 16; i++) for (int p = 0; p < planes; p++) w[i * planes + p] = f.w[p][i];
    u128 s = 0;
    pack(t, s, 0, w, 16 * planes, f.weightBits, f.weightBase);
    const int wbits = packedBits(f.weightBase, f.weightBits, 16 * planes);
    if (f.ccs >= 0) b |= (u128)(uint32_t)f.ccs << (128 - wbits - 2);
    b |= (u128)reversed((uint64_t)s) << 64 | (u128)reversed((uint64_t)(s >> 64));
    memcpy(out, &b, 16);
}

// The line through a set of texels that is closest to them, as two end colours.
void line(const uint8_t px[16][4], uint32_t mask, uint8_t e[2][4]) {
    float mean[4] = {0, 0, 0, 0}, n = 0;
    for (int i = 0; i < 16; i++) if (mask >> i & 1) { for (int c = 0; c < 4; c++) mean[c] += px[i][c]; n++; }
    for (float& m : mean) m /= n;
    float cov[4][4] = {};
    for (int i = 0; i < 16; i++) if (mask >> i & 1)
        for (int a = 0; a < 4; a++) for (int b = a; b < 4; b++) cov[a][b] += (px[i][a] - mean[a]) * (px[i][b] - mean[b]);
    for (int a = 0; a < 4; a++) for (int b = 0; b < a; b++) cov[a][b] = cov[b][a];
    int big = 0;
    for (int c = 1; c < 4; c++) if (cov[c][c] > cov[big][big]) big = c;
    float dir[4];
    for (int c = 0; c < 4; c++) dir[c] = cov[big][c];
    for (int k = 0; k < 4; k++) {
        float next[4], top = 1e-6f;
        for (int a = 0; a < 4; a++) {
            next[a] = 0;
            for (int b = 0; b < 4; b++) next[a] += cov[a][b] * dir[b];
            float m = next[a] < 0 ? -next[a] : next[a];
            if (m > top) top = m;
        }
        for (int a = 0; a < 4; a++) dir[a] = next[a] / top;
    }
    float len = 0, lo = 1e9f, hi = -1e9f;
    for (float x : dir) len += x * x;
    for (int i = 0; i < 16; i++) if (mask >> i & 1) {
        float s = 0;
        for (int c = 0; c < 4; c++) s += (px[i][c] - mean[c]) * dir[c];
        if (len > 1e-6f) s /= len; else s = 0;
        if (s < lo) lo = s;
        if (s > hi) hi = s;
    }
    for (int c = 0; c < 4; c++) for (int k = 0; k < 2; k++) {
        float x = mean[c] + dir[c] * (k ? hi : lo) + 0.5f;
        e[k][c] = (uint8_t)(x < 0 ? 0 : x > 255 ? 255 : x);
    }
}

void shape(Fit& f, int levels) {
    f.levels = levels;
    switch (levels) {
        case 3: f.mode = W3; f.weightBits = 0; f.weightBase = 3; break;
        case 4: f.mode = W4; f.weightBits = 2; f.weightBase = 0; break;
        case 6: f.mode = W6; f.weightBits = 1; f.weightBase = 3; break;
        case 8: f.mode = W8; f.weightBits = 3; f.weightBase = 0; break;
        case 12: f.mode = W12; f.weightBits = 2; f.weightBase = 3; break;
        default: f.mode = W16; f.weightBits = 4; f.weightBase = 0; break;
    }
}

void fitted(const Tables& t, uint8_t* block, const u128& b, int mode) {
    uint8_t px[16][4];
    bcdec_bc7(block, px, 16);
    bool opaque = true, same = true;
    for (int i = 0; i < 16; i++) { opaque &= px[i][3] >= 254; same &= !memcmp(px[i], px[0], 4); }
    if (same) { solid(block, px[0]); return; }
    Fit best, f;
    f.rgba = !opaque;
    uint8_t e[2][2][4];
    line(px, 0xFFFF, e[0]);
    shape(f, 16); tryFit(t, f, px, e, best);
    if (!opaque) { shape(f, 12); tryFit(t, f, px, e, best); shape(f, 8); tryFit(t, f, px, e, best); }
    if (mode == 1 || mode == 3 || mode == 7) {
        const int part = (int)bits(b, mode + 1, 6), m = t.maskOf[part];
        f.groups = 2; f.seed = t.seedOf[part]; f.mask = m;
        line(px, (uint32_t)~m & 0xFFFF, e[0]);
        line(px, (uint32_t)m, e[1]);
        shape(f, 3); tryFit(t, f, px, e, best);
        shape(f, 4); tryFit(t, f, px, e, best);
        shape(f, 6); tryFit(t, f, px, e, best);
        shape(f, 8); tryFit(t, f, px, e, best);
    }
    const int rot = mode == 4 ? (int)bits(b, 5, 2) : 0;
    if (!opaque || rot) {   // one channel with weights of its own: alpha, or the one mode 4 chose
        const int c = rot ? rot - 1 : 3;
        uint8_t q[16][4];
        memcpy(q, px, sizeof q);
        int lo = 255, hi = 0;
        for (int i = 0; i < 16; i++) { int x = px[i][c]; if (x < lo) lo = x; if (x > hi) hi = x; q[i][c] = 0; }
        line(q, 0xFFFF, e[0]);
        e[0][0][c] = (uint8_t)lo; e[0][1][c] = (uint8_t)hi;
        f.groups = 1; f.ccs = c;
        shape(f, 4); tryFit(t, f, px, e, best);
        shape(f, 3); tryFit(t, f, px, e, best);
    }
    refine(t, px, best);
    write(t, best, block);
}

// ---- mode 6: one pair of end colours, sixteen weights of four bits ----

inline void mode6(const Tables& t, uint8_t* block, const u128& b) {
    uint8_t e[2][4];
    const uint32_t p0 = bits(b, 63, 1), p1 = bits(b, 64, 1);
    for (int c = 0; c < 4; c++) {
        e[0][c] = (uint8_t)(bits(b, 7 + c * 14, 7) << 1 | p0);
        e[1][c] = (uint8_t)(bits(b, 14 + c * 14, 7) << 1 | p1);
    }
    const uint64_t raw = (uint64_t)(b >> 65), w = (raw & 7) | (raw >> 3) << 4;   // the first weight is stored without its top bit
    if (e[0][3] >= 254 && e[1][3] >= 254) { oneGroup(t, block, W16, 64, w, e, false, -1); return; }
    // Four channels leave less room: where the two colours are close, fewer weights and finer colours are nearer the picture.
    int span = 0;
    for (int c = 0; c < 4; c++) { int d = e[1][c] - e[0][c]; span += d * d; }
    if (span >= 7100) { oneGroup(t, block, W16, 64, w, e, true, -1); return; }
    uint8_t v[16];
    const bool few = span < 1190;
    const uint8_t* to = few ? t.w16to8 : t.w16to12;
    for (int i = 0; i < 16; i++) v[i] = to[(w >> (i * 4)) & 15];
    if (few) {
        uint64_t s = 0;
        for (int i = 0; i < 16; i++) s |= (uint64_t)v[i] << (i * 3);
        oneGroup(t, block, W8, 48, s, e, true, -1);
        return;
    }
    // Twelve weights are not plain bits, so turning them round is not a plain "not": put the darker colour first beforehand.
    const int r = rangeFor(8, 128 - 17 - 58);
    int sum[2] = {0, 0};
    for (int c = 0; c < 3; c++) for (int k = 0; k < 2; k++) sum[k] += t.value[r][t.nearest[r][e[k][c]]];
    if (sum[1] < sum[0]) {
        for (int c = 0; c < 4; c++) { uint8_t x = e[0][c]; e[0][c] = e[1][c]; e[1][c] = x; }
        for (int i = 0; i < 16; i++) v[i] = to[15 - ((w >> (i * 4)) & 15)];
    }
    u128 s = 0;
    pack(t, s, 0, v, 16, 2, 3);
    oneGroup(t, block, W12, 58, (uint64_t)s, e, true, -1);
}

// ---- mode 5: colour and alpha with two bits of weight each ----

inline uint64_t spread2(uint32_t v) {   // two bits, two bits free, ...
    uint64_t x = v;
    x = (x | x << 16) & 0x0000FFFF0000FFFFull;
    x = (x | x << 8) & 0x00FF00FF00FF00FFull;
    x = (x | x << 4) & 0x0F0F0F0F0F0F0F0Full;
    x = (x | x << 2) & 0x3333333333333333ull;
    return x;
}

inline void mode5(const Tables& t, uint8_t* block, const u128& b) {
    uint8_t e[2][4];
    for (int c = 0; c < 3; c++) for (int k = 0; k < 2; k++) { uint32_t v = bits(b, 8 + c * 14 + k * 7, 7); e[k][c] = (uint8_t)(v << 1 | v >> 6); }
    e[0][3] = (uint8_t)bits(b, 50, 8);
    e[1][3] = (uint8_t)bits(b, 58, 8);
    const uint32_t rc = (uint32_t)(b >> 66) & 0x7FFFFFFF, ra = (uint32_t)(b >> 97);
    uint32_t wc = (rc & 1) | (rc >> 1) << 2, wa = (ra & 1) | (ra >> 1) << 2;
    static const int kW[4] = {0, 21, 43, 64};
    // A side whose weights are all the same is one value.
    if (wc == (wc & 3) * 0x55555555u) for (int c = 0; c < 3; c++) e[0][c] = e[1][c] = (uint8_t)((e[0][c] * (64 - kW[wc & 3]) + e[1][c] * kW[wc & 3] + 32) >> 6);
    if (wa == (wa & 3) * 0x55555555u) e[0][3] = e[1][3] = (uint8_t)((e[0][3] * (64 - kW[wa & 3]) + e[1][3] * kW[wa & 3] + 32) >> 6);
    const bool oneColour = e[0][0] == e[1][0] && e[0][1] == e[1][1] && e[0][2] == e[1][2], oneAlpha = e[0][3] == e[1][3];
    const int rot = (int)bits(b, 6, 2);
    if (rot) for (int k = 0; k < 2; k++) { uint8_t x = e[k][3]; e[k][3] = e[k][rot - 1]; e[k][rot - 1] = x; }
    if (oneColour && oneAlpha) { solid(block, e[0]); return; }
    const bool rgba = e[0][3] < 254 || e[1][3] < 254;
    // One set of weights is enough: then there is room for the end colours exactly as they are.
    if (oneAlpha || wa == wc) { oneGroup(t, block, W4, 32, wc, e, rgba, -1); return; }
    if (oneColour) { oneGroup(t, block, W4, 32, wa, e, rgba, -1); return; }
    oneGroup(t, block, W4, 64, spread2(wc) | spread2(wa) << 2, e, rgba, rot ? rot - 1 : 3);
}

// ---- BC4 -> EAC ----

const int8_t kEac[16][4] = {   // the four steps up of each table; the four down are -x - 1
    {2, 5, 8, 14}, {2, 6, 9, 12}, {1, 4, 7, 12}, {1, 3, 5, 12}, {2, 5, 7, 11}, {2, 6, 8, 10}, {3, 6, 7, 10}, {2, 4, 7, 10},
    {1, 5, 7, 9}, {1, 4, 7, 9}, {1, 3, 7, 9}, {1, 4, 6, 9}, {2, 3, 6, 9}, {0, 1, 2, 9}, {3, 5, 7, 8}, {2, 4, 6, 8},
};

// The EAC settings closest to the eight shades between two BC4 values: base, step and table in the low 16 bits, then the
// EAC number (3 bits) of each of the eight shades.
uint64_t eacFor(int r0, int r1) {
    int want[8];   // on EAC's scale, 0..2047
    for (int i = 0; i < 8; i++) {
        int num, den;
        if (r0 > r1) { den = 7; num = i == 0 ? r0 * 7 : i == 1 ? r1 * 7 : r0 * (8 - i) + r1 * (i - 1); }
        else if (i > 5) { den = 1; num = i == 6 ? 0 : 255; }
        else { den = 5; num = i == 0 ? r0 * 5 : i == 1 ? r1 * 5 : r0 * (6 - i) + r1 * (i - 1); }
        want[i] = (num * 2047 * 2 + 255 * den) / (2 * 255 * den);
    }
    const int lo = *std::min_element(want, want + 8), hi = *std::max_element(want, want + 8);
    const int wide = lo == 0 || hi == 2047 ? 2 : 0;   // black and white should come out as exactly that: look further there
    uint64_t best = 0;
    int64_t least = INT64_MAX;
    for (int table = 15; table >= 0; table--) {   // the last table has the most even steps, so it is usually close already
        const int reach = 2 * kEac[table][3] + 1;
        const int about = (hi - lo) / (8 * reach);
        for (int step = wide && about ? about - 1 : about; step <= about + 1 + wide && step < 16; step++) {
            const int unit = step ? step * 8 : 1;
            const int middle = ((lo + hi) / 2 - 4 + unit / 2) >> 3;
            for (int base = middle - 1 - wide; base <= middle + 1 + wide; base++) {
                if (base < 0 || base > 255) continue;
                int64_t error = 0;
                uint64_t at = 0;
                for (int i = 0; i < 8 && error < least; i++) {
                    int near = 0, off = 1 << 20;
                    for (int k = 0; k < 8; k++) {
                        const int up = kEac[table][k & 3];
                        int x = base * 8 + 4 + (k & 4 ? up : -up - 1) * unit;
                        x = (x < 0 ? 0 : x > 2047 ? 2047 : x) - want[i];
                        if (x < 0) x = -x;
                        if (x < off) { off = x; near = k; }
                    }
                    error += (int64_t)off * off;
                    at |= (uint64_t)near << (16 + 3 * i);
                }
                if (error < least) { least = error; best = at | (uint64_t)base << 8 | (uint64_t)step << 4 | (uint64_t)table; }
            }
        }
    }
    return best;
}

}  // namespace

void rd_bc4_to_eac(uint8_t* block) {
    // One word per pair of values (a "used" bit and the settings), so threads share it without a lock.
    static std::atomic<uint64_t> known[65536];
    const uint32_t pair = (uint32_t)block[0] | (uint32_t)block[1] << 8;
    std::atomic<uint64_t>& slot = known[pair];
    uint64_t s = slot.load(std::memory_order_relaxed);
    if (!s) { s = 1ull << 63 | eacFor(block[0], block[1]); slot.store(s, std::memory_order_relaxed); }
    uint64_t in, out = s & 0xFFFF;
    memcpy(&in, block, 8);
    in >>= 16;
    // BC4 goes along the rows from the lowest bit up, EAC down the columns from the highest bit.
    for (int x = 0; x < 4; x++) for (int y = 0; y < 4; y++)
        out = out << 3 | ((s >> (16 + 3 * ((in >> (3 * (y * 4 + x))) & 7))) & 7);
    out = __builtin_bswap64(out);
    memcpy(block, &out, 8);
}

void rd_bc7_to_astc(uint8_t* block) {
    static const Tables& t = tables();
    u128 b;
    memcpy(&b, block, 16);
    const int mode = block[0] ? __builtin_ctz(block[0]) : 8;
    if (mode == 6) mode6(t, block, b);
    else if (mode == 5) mode5(t, block, b);
    else if (mode == 8) { static const uint8_t none[4] = {0, 0, 0, 0}; solid(block, none); }   // not a BC7 block: decoders give clear black
    else fitted(t, block, b, mode);
}
