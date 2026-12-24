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

#if defined(__aarch64__)
#include <arm_neon.h>
#endif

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

int rangeFor(int count, int room) {   // the finest range that fits, which is the one the decoder assumes
    for (int r = kRangeCount - 1; r > 0; r--) if (packedBits(kRanges[r].base, kRanges[r].bits, count) <= room) return r;
    return 0;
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
    uint16_t snap[kRangeCount][256];     // both of these: the value, and the stored number above it
    uint8_t missAt[17][64];              // the square of the distance to it
    uint8_t rangeOf[2][2][2][6];         // the end colours' range by groups, alpha, planes and way to store the weights
    bool same[64];                       // the two splits are the same, and where they are not:
    int8_t inBc[64][16], inAstc[64][16]; // -1 for the texels in the second group (ASTC's groups are named so that they match BC7's)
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
                snap[r][x] = (uint16_t)(best << 8 | value[r][best]);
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
        for (int n : used) for (int x = 0; x < 64; x++) { const int e = weights[n][levelAt[n][x]] - x; missAt[n][x] = (uint8_t)std::min(e * e, 255); }
        static const int kBits[2][6] = {{26, 32, 42, 48, 58, 64}, {52, 64, 84, 96, 116, 128}};
        for (int g = 0; g < 2; g++) for (int a = 0; a < 2; a++) for (int p = 0; p < 2; p++) for (int i = 0; i < 6; i++)
            rangeOf[g][a][p][i] = (uint8_t)rangeFor((g + 1) * (a ? 8 : 6), 128 - (g ? 29 : 17) - kBits[p][i] - (p ? 2 : 0));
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
        for (int part = 0; part < 64; part++) {
            same[part] = off[part] == 0;
            for (int i = 0; i < 16; i++) {
                inBc[part][i] = (int8_t)-(bc[part] >> i & 1);
                inAstc[part][i] = (int8_t)-((maskOf[part] >> i & 1) ^ (flipped[part] ? 1 : 0));
            }
        }
    }
};

const Tables& tables() { static const Tables t; return t; }

// The numbers as ASTC packs them, from bit 0 up. Whatever follows them in the array, up to a multiple of five, has to be 0.
inline u128 pack(const Tables& t, const uint8_t* v, int count, int n, int base) {
    u128 b = 0;
    int at = 0;
    if (!base) {
        for (int i = 0; i < count; i += 4, at += 4 * n) b |= (u128)(uint32_t)(v[i] | v[i + 1] << n | v[i + 2] << (2 * n) | (uint32_t)v[i + 3] << (3 * n)) << at;
        return b;
    }
    const uint32_t mask = (1u << n) - 1;
    if (base == 3) {
        for (int i = 0; i < count; i += 5, at += 5 * n + 8) {
            const uint32_t a = v[i], c = v[i + 1], d = v[i + 2], e = v[i + 3], f = v[i + 4];
            const uint64_t T = t.trits[(a >> n) + 3 * (c >> n) + 9 * (d >> n) + 27 * (e >> n) + 81 * (f >> n)];
            b |= (u128)((a & mask) | (T & 3) << n | (uint64_t)(c & mask) << (n + 2) | (T >> 2 & 3) << (2 * n + 2) | (uint64_t)(d & mask) << (2 * n + 4) |
                        (T >> 4 & 1) << (3 * n + 4) | (uint64_t)(e & mask) << (3 * n + 5) | (T >> 5 & 3) << (4 * n + 5) |
                        (uint64_t)(f & mask) << (4 * n + 7) | (T >> 7) << (5 * n + 7)) << at;
        }
    } else {
        for (int i = 0; i < count; i += 3, at += 3 * n + 7) {
            const uint32_t a = v[i], c = v[i + 1], d = v[i + 2];
            const uint64_t Q = t.quints[(a >> n) + 5 * (c >> n) + 25 * (d >> n)];
            b |= (u128)((a & mask) | (Q & 7) << n | (uint64_t)(c & mask) << (n + 3) | (Q >> 3 & 3) << (2 * n + 3) | (uint64_t)(d & mask) << (2 * n + 5) |
                        (Q >> 5) << (3 * n + 5)) << at;
        }
    }
    return b;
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
    uint8_t v[12] = {};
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
    b |= pack(t, v, count, kRanges[r].bits, kRanges[r].base) << 17;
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
//
// All sixteen texels at a time: the compiler turns these vectors into NEON.

#pragma GCC diagnostic ignored "-Wpsabi"   // about passing them to code built otherwise: all of it is in this file

typedef uint8_t U8 __attribute__((vector_size(16)));
typedef int8_t I8 __attribute__((vector_size(16)));
typedef int16_t I16 __attribute__((vector_size(32)));
typedef int32_t I32 __attribute__((vector_size(64)));
typedef float F32 __attribute__((vector_size(64)));
typedef int32_t I4 __attribute__((vector_size(16)));
typedef float F4 __attribute__((vector_size(16)));

struct Texels { I16 c[4]; };   // red, green, blue, alpha of the sixteen

#define RD_INLINE inline __attribute__((always_inline))

template <class V, class T> RD_INLINE V load(const T* p) { V v; memcpy(&v, p, sizeof v); return v; }
RD_INLINE I16 every(int16_t v) { return (I16){} + v; }
RD_INLINE I32 times(const I16& a, const I16& b) { return __builtin_convertvector(a, I32) * __builtin_convertvector(b, I32); }
RD_INLINE int sum(const I32& v) {
    I4 q[4];
    memcpy(q, &v, sizeof q);
    q[0] += q[1] + q[2] + q[3];
    return q[0][0] + q[0][1] + q[0][2] + q[0][3];
}
RD_INLINE int sum16(const I16& v) { return sum(__builtin_convertvector(v, I32)); }
RD_INLINE I16 pick(const I16& mask, const I16& yes, const I16& no) { return (yes & mask) | (no & ~mask); }

RD_INLINE U8 lookup16(const uint8_t* table, const U8& at) {
#if defined(__aarch64__)
    return (U8)vqtbl1q_u8(vld1q_u8(table), (uint8x16_t)at);
#else
    U8 v;
    for (int i = 0; i < 16; i++) v[i] = table[at[i]];
    return v;
#endif
}
RD_INLINE U8 lookup64(const uint8_t* table, const U8& at) {
#if defined(__aarch64__)
    return (U8)vqtbl4q_u8(vld1q_u8_x4(table), (uint8x16_t)at);
#else
    U8 v;
    for (int i = 0; i < 16; i++) v[i] = table[at[i]];
    return v;
#endif
}

// Where the texels are along the line between two colours, 0 to 63 (63 and 64 have the same nearest weight in every range).
RD_INLINE U8 places(const I32& along, const F32& scale) {
    I32 at = __builtin_convertvector(__builtin_convertvector(along, F32) * scale + 0.5f, I32);
    at &= at > 0;
    const I32 high = at > 63;
    return __builtin_convertvector((at & ~high) | (63 & high), U8);
}

struct Shape { int levels, mode, bits, base; };   // how the weights are stored
enum { S3, S4, S6, S8, S12, S16 };
const Shape kShapes[] = {{3, W3, 0, 3}, {4, W4, 2, 0}, {6, W6, 1, 3}, {8, W8, 3, 0}, {12, W12, 2, 3}, {16, W16, 4, 0}};

struct Fit {
    U8 w[2];               // stored weights
    int groups = 1, part = 0, shape = S16, ccs = -1;
    bool rgba = false;
    uint8_t v[2][2][4];    // stored end colours, by group
    int range = 0;
    int error = INT32_MAX;
};

// Stores the end colours as closely as there is room for, then gives every texel its best weight.
void tryFit(const Tables& t, Fit& f, const Texels& px, const I16& second, const uint8_t e[2][2][4], Fit& best) {
    const int planes = f.ccs >= 0 ? 2 : 1, levels = kShapes[f.shape].levels;
    f.range = t.rangeOf[f.groups - 1][f.rgba][planes - 1][f.shape];
    const uint16_t* snap = t.snap[f.range];
    I16 from[4], step[4];
    float to64[2][2];   // by group and plane
    for (int g = 0; g < f.groups; g++) {
        int16_t d[2][4];
        for (int k = 0; k < 2; k++) {
            const uint32_t r = snap[e[g][k][0]], gr = snap[e[g][k][1]], bl = snap[e[g][k][2]], al = snap[e[g][k][3]];
            d[k][0] = (int16_t)(r & 255); d[k][1] = (int16_t)(gr & 255); d[k][2] = (int16_t)(bl & 255); d[k][3] = (int16_t)(al & 255);
            const uint32_t v = r >> 8 | (gr & 0xFF00) | (bl & 0xFF00) << 8 | (al & 0xFF00) << 16;
            memcpy(f.v[g][k], &v, 4);
        }
        // The decoder reads the brighter colour first as another encoding, so the darker one goes first.
        const int first = d[1][0] + d[1][1] + d[1][2] < d[0][0] + d[0][1] + d[0][2];
        if (first) { uint32_t x, y; memcpy(&x, f.v[g][0], 4); memcpy(&y, f.v[g][1], 4); memcpy(f.v[g][0], &y, 4); memcpy(f.v[g][1], &x, 4); }
        int len = 0, own = 0;
        for (int c = 0; c < 4; c++) {
            const int s = d[1 ^ first][c] - d[first][c];
            len += s * s;
            if (c == f.ccs) own = s * s;
            const I16 a = every(d[first][c]), b = every((int16_t)s);
            from[c] = g ? pick(second, a, from[c]) : a;
            step[c] = g ? pick(second, b, step[c]) : b;
        }
        len -= own;
        to64[g][0] = len ? 64.0f / (float)len : 0.0f;
        to64[g][1] = own ? 64.0f / (float)own : 0.0f;
    }
    I32 off = {};
    for (int p = 0; p < planes; p++) {
        I32 along = {};
        for (int c = 0; c < 4; c++) if (planes == 1 || (c == f.ccs) == (p == 1)) along += times(px.c[c] - from[c], step[c]);
        F32 scale = (F32){} + to64[0][p];
        if (f.groups == 2) {
            const I32 m = __builtin_convertvector(second, I32);
            scale = (F32)(((I32)((F32){} + to64[1][p]) & m) | ((I32)scale & ~m));
        }
        f.w[p] = lookup64(t.levelAt[levels], places(along, scale));
        const I16 w = __builtin_convertvector(lookup16(t.weights[levels], f.w[p]), I16);
        for (int c = 0; c < 4; c++) if (planes == 1 || (c == f.ccs) == (p == 1)) {
            const I16 x = from[c] + ((step[c] * w + 32) >> 6) - px.c[c];
            const I32 xx = times(x, x);
            off += c == 3 ? xx * 3 : xx;   // alpha shows in all three colours
        }
    }
    f.error = sum(off);
    if (f.error < best.error) best = f;
}

// The end colours that suit the chosen weights best (least squares), tried in their place.
void refine(const Tables& t, const Texels& px, const I16& second, Fit& best) {
    uint8_t e[2][2][4];
    memset(e, 255, sizeof e);
    const int planes = best.ccs >= 0 ? 2 : 1;
    for (int g = 0; g < best.groups; g++) {
        I16 a[2], b[2];
        int aa[2], ab[2], bb[2];
        for (int p = 0; p < planes; p++) {
            b[p] = __builtin_convertvector(lookup16(t.weights[kShapes[best.shape].levels], best.w[p]), I16);
            a[p] = 64 - b[p];
            if (best.groups == 2) { const I16 m = g ? second : ~second; a[p] &= m; b[p] &= m; }
            aa[p] = sum(times(a[p], a[p])); ab[p] = sum(times(a[p], b[p])); bb[p] = sum(times(b[p], b[p]));
        }
        for (int c = 0; c < (best.rgba ? 4 : 3); c++) {
            const int p = best.ccs == c ? 1 : 0;
            const float A = (float)aa[p], M = (float)ab[p], B = (float)bb[p];
            const float ax = (float)sum(times(a[p], px.c[c])) * 64.0f, bx = (float)sum(times(b[p], px.c[c])) * 64.0f;
            const float det = A * B - M * M;
            float x0, x1;
            if (det > 16777.0f) { x0 = (ax * B - bx * M) / det; x1 = (bx * A - ax * M) / det; }
            else x0 = x1 = (ax + bx) / (A + 2 * M + B);
            x0 += 0.5f; x1 += 0.5f;
            e[g][0][c] = (uint8_t)(x0 < 0 ? 0 : x0 > 255 ? 255 : x0);
            e[g][1][c] = (uint8_t)(x1 < 0 ? 0 : x1 > 255 ? 255 : x1);
        }
    }
    Fit f = best;
    tryFit(t, f, px, second, e, best);
}

void write(const Tables& t, const Fit& f, uint8_t* out) {
    const int channels = f.rgba ? 4 : 3, planes = f.ccs >= 0 ? 2 : 1;
    const Shape& shape = kShapes[f.shape];
    u128 b = (u128)(uint32_t)(shape.mode | (planes == 2 ? TWO_PLANES : 0) | (f.groups - 1) << 11);
    uint8_t v[20] = {}, *to = v;
    for (int g = 0; g < f.groups; g++) {
        const uint8_t (*from)[4] = f.v[f.groups == 2 && t.flipped[f.part] ? 1 - g : g];
        for (int c = 0; c < channels; c++) { *to++ = from[0][c]; *to++ = from[1][c]; }
    }
    int at = 17;
    if (f.groups == 2) { b |= (u128)((uint64_t)t.seedOf[f.part] << 13 | (uint64_t)(f.rgba ? 12u : 8u) << 25); at = 29; }
    else b |= (u128)((f.rgba ? 12u : 8u) << 13);
    b |= pack(t, v, f.groups * channels * 2, kRanges[f.range].bits, kRanges[f.range].base) << at;
    uint8_t w[36] = {};
    if (planes == 1) memcpy(w, &f.w[0], 16);
    else for (int i = 0; i < 16; i++) { w[i * 2] = f.w[0][i]; w[i * 2 + 1] = f.w[1][i]; }
    if (f.ccs >= 0) b |= (u128)(uint32_t)f.ccs << (128 - packedBits(shape.base, shape.bits, 32) - 2);
    b |= fromTop((uint64_t)pack(t, w, 16 * planes, shape.bits, shape.base));   // no way to store them takes more than 64 bits
    memcpy(out, &b, 16);
}

// The line through a set of texels (those with -1 in the mask) that is closest to them, as two end colours. One channel can
// be left out, and the last one where all is opaque. Returns the squares of the distances to that line, summed up: whatever
// the weights, no fit along it can do better than that.
float line(const Texels& px, const I16& mask, int channels, int without, uint8_t e[2][4]) {
    I16 q[4];
    int s[4] = {0, 0, 0, 0};
    float cov[4][4] = {};   // times n * n, which makes no difference here
    const I32 one = __builtin_convertvector(mask, I32);
    const int n = -sum(one);
    for (int a = 0; a < channels; a++) {
        q[a] = a == without ? (I16){} : px.c[a] & mask;
        s[a] = sum16(q[a]);
        for (int b = 0; b <= a; b++) cov[a][b] = cov[b][a] = (float)(n * sum(times(q[a], q[b])) - s[a] * s[b]);
    }
    int big = 0;
    for (int c = 1; c < 4; c++) if (cov[c][c] > cov[big][big]) big = c;
    F4 row[4], dir;
    memcpy(row, cov, sizeof row);
    dir = row[big];
    const float spread = cov[0][0] + cov[1][1] + cov[2][2] + cov[3][3];
    for (int k = 0; k < 4; k++) {
        const F4 next = row[0] * dir[0] + row[1] * dir[1] + row[2] * dir[2] + row[3] * dir[3];
        float top = 1e-6f;
        for (int c = 0; c < 4; c++) { const float m = next[c] < 0 ? -next[c] : next[c]; if (m > top) top = m; }
        dir = next * (1.0f / top);
    }
    float mean[4], len = 0, lo = 0, hi = 0;
    for (int c = 0; c < 4; c++) { mean[c] = c < channels ? (float)s[c] / (float)n : 255.0f; len += dir[c] * dir[c]; }
    if (len > 1e-6f) {
        F32 at = {};
        for (int c = 0; c < channels; c++) at += (__builtin_convertvector(q[c], F32) - mean[c]) * dir[c];
        at = (F32)((I32)(at * (1.0f / len)) & one);   // the others at the middle, where they change nothing
        F4 p[4];
        memcpy(p, &at, sizeof p);
        F4 low = p[0], high = p[0];
        for (int i = 1; i < 4; i++) {
            const I4 l = p[i] < low, h = p[i] > high;
            low = (F4)(((I4)p[i] & l) | ((I4)low & ~l));
            high = (F4)(((I4)p[i] & h) | ((I4)high & ~h));
        }
        for (int i = 0; i < 4; i++) { lo = std::min(lo, low[i]); hi = std::max(hi, high[i]); }
    }
    for (int c = 0; c < 4; c++) for (int k = 0; k < 2; k++) {
        const float x = mean[c] + dir[c] * (k ? hi : lo) + 0.5f;
        e[k][c] = (uint8_t)(x < 0 ? 0 : x > 255 ? 255 : x);
    }
    const F4 next = row[0] * dir[0] + row[1] * dir[1] + row[2] * dir[2] + row[3] * dir[3], sq = next * next;
    const float along = len > 1e-6f ? __builtin_sqrtf((sq[0] + sq[1] + sq[2] + sq[3]) / len) : 0;
    return (spread - along) / (float)n;
}

// Tries the ways to store the weights that promise the least: how far the texels are from the nearest weight is known before,
// what the end colours lose by being rounded is a guess.
void tryShapes(const Tables& t, Fit f, const Texels& px, const I16& second, const uint8_t e[2][2][4], const uint8_t* shapes, int count, Fit& best) {
    float hope[6];
    if (count > 1) {
        const int planes = f.ccs >= 0 ? 2 : 1;
        for (int i = 0; i < count; i++) {
            const float r = (float)(kRanges[t.rangeOf[f.groups - 1][f.rgba][planes - 1][shapes[i]]].levels - 1);
            hope[i] = 16.0f * (f.rgba ? 6 : 3) * (2.0f / 3 / 12 * 255 * 255) / (r * r);
        }
        for (int g = 0; g < f.groups; g++) for (int p = 0; p < planes; p++) {
            I32 along = {};
            int len = 0, seen = 0;
            for (int c = 0; c < (f.rgba ? 4 : 3); c++) if (planes == 1 || (c == f.ccs) == (p == 1)) {
                const int d = e[g][1][c] - e[g][0][c];
                along += times(px.c[c] - (int16_t)e[g][0][c], every((int16_t)d));
                len += d * d;
                seen += c == 3 ? d * d * 3 : d * d;
            }
            if (!len) continue;
            const U8 at = places(along, (F32){} + 64.0f / (float)len);
            for (int i = 0; i < count; i++) {
                I16 off = __builtin_convertvector(lookup64(t.missAt[kShapes[shapes[i]].levels], at), I16);
                if (f.groups == 2) off &= g ? second : ~second;
                hope[i] += (float)sum16(off) * (float)seen * (1.0f / 4096);
            }
        }
    }
    for (int k = 0; k < count && k < 2; k++) {
        int m = 0;
        for (int i = 1; i < count; i++) if (hope[i] < hope[m]) m = i;
        if (count > 1) hope[m] = 1e30f;
        f.shape = shapes[m];
        tryFit(t, f, px, second, e, best);
    }
}

// ---- BC7's modes 1, 3, 4 and 7, decoded into vectors ----

// The first texel of each group has its weight stored without the top bit, which is 0. This one is the second group's.
const uint8_t kAnchor[64] = {
    15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 2, 8, 2, 2, 8, 8, 15, 2, 8, 2, 2, 8, 8, 2, 2,
    15, 15, 6, 8, 2, 8, 15, 15, 2, 8, 2, 2, 2, 15, 15, 6, 6, 2, 6, 8, 15, 15, 2, 2, 15, 15, 15, 15, 15, 2, 2, 15};

RD_INLINE uint64_t opened(uint64_t v, int at) {   // a 0 put in at this bit
    const uint64_t low = (1ull << at) - 1;
    return (v & low) | (v & ~low) << 1;
}
RD_INLINE uint64_t bytes2(uint64_t x) {   // eight weights of two bits, a byte each
    x = (x | x << 24) & 0x000000FF000000FFull;
    x = (x | x << 12) & 0x000F000F000F000Full;
    return (x | x << 6) & 0x0303030303030303ull;
}
RD_INLINE uint64_t bytes3(uint64_t x) {
    x = (x | x << 20) & 0x00000FFF00000FFFull;
    x = (x | x << 10) & 0x003F003F003F003Full;
    return (x | x << 5) & 0x0707070707070707ull;
}
RD_INLINE I16 weightsOf(const Tables& t, uint64_t raw, int n) {
    const uint64_t two[2] = {n == 2 ? bytes2(raw & 0xFFFF) : bytes3(raw & 0xFFFFFF), n == 2 ? bytes2(raw >> 16 & 0xFFFF) : bytes3(raw >> 24 & 0xFFFFFF)};
    return __builtin_convertvector(lookup16(t.weights[1 << n], load<U8>(two)), I16);
}
RD_INLINE I16 between(const I16& from, const I16& to, const I16& w) { return from + (((to - from) * w + 32) >> 6); }

void decodeTwo(const Tables& t, const u128& b, int mode, int part, Texels& px, uint8_t e[2][2][4]) {
    const int n = mode == 1 ? 6 : mode == 3 ? 7 : 5, channels = mode == 7 ? 4 : 3;
    int at = mode == 1 ? 8 : mode == 3 ? 10 : 14;
    memset(e, 255, 16);
    for (int c = 0; c < channels; c++) for (int k = 0; k < 4; k++, at += n) e[k >> 1][k & 1][c] = (uint8_t)bits(b, at, n);
    for (int k = 0; k < 4; k++) {
        const int p = mode == 1 ? (int)bits(b, at + (k >> 1), 1) : (int)bits(b, at + k, 1);
        for (int c = 0; c < channels; c++) {
            const int v = e[k >> 1][k & 1][c] << 1 | p;
            e[k >> 1][k & 1][c] = (uint8_t)(mode == 1 ? v << 1 | v >> 6 : mode == 3 ? v : v << 2 | v >> 4);
        }
    }
    const int w = mode == 1 ? 3 : 2;
    const uint64_t raw = opened(opened((uint64_t)(b >> (mode == 1 ? 82 : 98)), w - 1), kAnchor[part] * w + w - 1);
    const I16 ws = weightsOf(t, raw, w), second = __builtin_convertvector(load<I8>(t.inBc[part]), I16);
    for (int c = 0; c < 4; c++) {
        if (c == channels) { px.c[c] = every(255); break; }
        px.c[c] = between(pick(second, every(e[1][0][c]), every(e[0][0][c])), pick(second, every(e[1][1][c]), every(e[0][1][c])), ws);
    }
}

void decodeFour(const Tables& t, const u128& b, Texels& px) {
    const int rot = (int)bits(b, 5, 2);
    const uint64_t two = opened((uint64_t)(b >> 50) & 0x7FFFFFFF, 1), three = opened((uint64_t)(b >> 81), 2);
    const bool swapped = bits(b, 7, 1);
    const I16 w2 = weightsOf(t, two, 2), w3 = weightsOf(t, three, 3), &wc = swapped ? w3 : w2, &wa = swapped ? w2 : w3;
    for (int c = 0; c < 4; c++) {
        const int n = c == 3 ? 6 : 5, at = 8 + c * 10, x = (int)bits(b, at, n), y = (int)bits(b, at + n, n);
        px.c[c] = between(every((int16_t)(x << (8 - n) | x >> (2 * n - 8))), every((int16_t)(y << (8 - n) | y >> (2 * n - 8))), c == 3 ? wa : wc);
    }
    if (rot) std::swap(px.c[3], px.c[rot - 1]);
}

RD_INLINE void extent(const I16& v, int& lo, int& hi) {
    lo = 255; hi = 0;
    for (int i = 0; i < 16; i++) { const int x = v[i]; if (x < lo) lo = x; if (x > hi) hi = x; }
}

void fitted(const Tables& t, uint8_t* block, const u128& b, int mode) {
    Texels px;
    uint8_t own[2][2][4];
    const bool two = mode == 1 || mode == 3 || mode == 7;
    const int part = two ? (int)bits(b, mode + 1, 6) : 0;
    if (two) decodeTwo(t, b, mode, part, px, own);
    else if (mode == 4) decodeFour(t, b, px);
    else {
        uint8_t raw[16][4];
        bcdec_bc7(block, raw, 16);
        for (int i = 0; i < 16; i++) for (int c = 0; c < 4; c++) px.c[c][i] = raw[i][c];
    }
    int lo[4], hi[4];
    for (int c = 0; c < 4; c++) extent(px.c[c], lo[c], hi[c]);
    const bool opaque = lo[3] >= 254;
    if (lo[0] == hi[0] && lo[1] == hi[1] && lo[2] == hi[2] && lo[3] == hi[3]) {
        const uint8_t c[4] = {(uint8_t)lo[0], (uint8_t)lo[1], (uint8_t)lo[2], (uint8_t)lo[3]};
        solid(block, c);
        return;
    }
    const I16 all = ~(I16){}, second = __builtin_convertvector(load<I8>(t.inAstc[part]), I16);
    const int channels = opaque ? 3 : 4;
    Fit best, f;
    f.rgba = !opaque;
    uint8_t e[2][2][4];
    if (two) {
        f.groups = 2; f.part = part;
        if (t.same[part]) {   // then BC7's own end colours are the lines already
            memcpy(e, own, sizeof e);
            if (opaque) for (int k = 0; k < 4; k++) e[k >> 1][k & 1][3] = 255;
        }
        else { line(px, ~second, channels, -1, e[0]); line(px, second, channels, -1, e[1]); }
        static const uint8_t few[] = {S4, S6, S3, S8};
        tryShapes(t, f, px, second, e, few, 4, best);
        f.groups = 1;
    }
    if (line(px, all, channels, -1, e[0]) < (float)best.error) {
        static const uint8_t many[] = {S16, S12, S8};
        tryShapes(t, f, px, second, e, many, opaque ? 1 : 3, best);
    }
    const int rot = mode == 4 ? (int)bits(b, 5, 2) : 0;
    if (!opaque || rot) {   // one channel with weights of its own: alpha, or the one mode 4 chose
        const int c = rot ? rot - 1 : 3;
        if (line(px, all, channels, c, e[0]) < (float)best.error) {
            e[0][0][c] = (uint8_t)lo[c]; e[0][1][c] = (uint8_t)hi[c];
            f.ccs = c;
            static const uint8_t both[] = {S4, S3};
            tryShapes(t, f, px, second, e, both, 2, best);
        }
    }
    refine(t, px, second, best);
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
    uint8_t v[20] = {};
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
    oneGroup(t, block, W12, 58, (uint64_t)pack(t, v, 16, 2, 3), e, true, -1);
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
