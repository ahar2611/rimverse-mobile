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
//
// Columns one number at a time, PowerVR GE8320: the game closed in the main menu, inside the
// driver's shader compiler (libufwriter.so). Tried on a real Galaxy A03s with the 200 shaders a start makes: it
// breaks on every one that reads a whole column out of a row-major matrix, when that matrix is not the first
// member of its uniform block. The planet's stars are the first such shader. The same column is fine as the first
// member, in column-major order, and number by number, as four other shaders read it. So here these shaders read
// that member number by number; the calculation stays the same.
#ifndef RD_SHADERCURES_H
#define RD_SHADERCURES_H

#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define SC_MAGIC 0x07230203u
#define SC_HEADER 5u
enum { SC_EXT_IMPORT = 11, SC_EXT_INST = 12, SC_TYPE_INT = 21, SC_TYPE_FLOAT = 22, SC_TYPE_VECTOR = 23, SC_TYPE_MATRIX = 24,
       SC_TYPE_STRUCT = 30, SC_TYPE_POINTER = 32, SC_CONSTANT = 43, SC_CONSTANT_COMPOSITE = 44, SC_FUNCTION = 54,
       SC_FUNCTION_CALL = 57, SC_VARIABLE = 59, SC_LOAD = 61, SC_COPY_MEMORY = 63, SC_ACCESS_CHAIN = 65, SC_IN_BOUNDS_CHAIN = 66,
       SC_MEMBER_DECORATE = 72, SC_COMPOSITE_CONSTRUCT = 80, SC_COPY_OBJECT = 83 };
enum { SC_UNIFORM = 2, SC_ROW_MAJOR = 4 };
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

// Where the instruction that makes an id starts, for the few kinds sc_split_columns asks about; 0 = none of them.
static uint32_t* sc_makers(const uint32_t* w, size_t n) {
    uint32_t* at = (uint32_t*)calloc(w[3] ? w[3] : 1, 4);
    if (!at) return NULL;
    for (size_t k = SC_HEADER; k < n; k += w[k] >> 16) {
        const uint32_t op = w[k] & 0xffff, len = w[k] >> 16;
        uint32_t id = 0;
        if ((op == SC_TYPE_INT || op == SC_TYPE_VECTOR || op == SC_TYPE_MATRIX || op == SC_TYPE_POINTER) && len == 4) id = w[k + 1];
        else if ((op == SC_TYPE_FLOAT && len >= 3) || (op == SC_TYPE_STRUCT && len >= 2)) id = w[k + 1];
        else if ((op == SC_CONSTANT && len >= 4) || (op == SC_VARIABLE && len >= 4) || ((op == SC_ACCESS_CHAIN || op == SC_IN_BOUNDS_CHAIN) && len >= 5)) id = w[k + 2];
        if (id && id < w[3]) at[id] = (uint32_t)k;
    }
    return at;
}
static const uint32_t* sc_maker(const uint32_t* w, const uint32_t* at, uint32_t id, uint32_t op) {
    return id < w[3] && at[id] && (w[at[id]] & 0xffff) == op ? &w[at[id]] : NULL;
}

// The matrix type an access chain goes into, when it is a row-major member after the first one of a uniform block
// and the chain stops at the whole matrix (*column = 0) or at one of its columns (1).
static const uint32_t* sc_later_row_major(const uint32_t* w, size_t n, const uint32_t* at, const uint32_t* chain, int* column) {
    const uint32_t len = chain[0] >> 16;
    if (len != 5 && len != 6) return NULL;
    const uint32_t* var = sc_maker(w, at, chain[3], SC_VARIABLE);
    const uint32_t* ptr = var ? sc_maker(w, at, var[1], SC_TYPE_POINTER) : NULL;
    const uint32_t* block = ptr && ptr[2] == SC_UNIFORM ? sc_maker(w, at, ptr[3], SC_TYPE_STRUCT) : NULL;
    const uint32_t* member = sc_maker(w, at, chain[4], SC_CONSTANT);
    if (!block || !member || !member[3] || member[3] >= (block[0] >> 16) - 2) return NULL;
    const uint32_t* matrix = sc_maker(w, at, block[2 + member[3]], SC_TYPE_MATRIX);
    const uint32_t* vec = matrix ? sc_maker(w, at, matrix[2], SC_TYPE_VECTOR) : NULL;
    if (!vec || vec[3] > 4 || matrix[3] > 4) return NULL;
    *column = len == 6;
    for (size_t k = SC_HEADER; k < n; k += w[k] >> 16)
        if (w[k] == (4u << 16 | SC_MEMBER_DECORATE) && w[k + 1] == block[1] && w[k + 2] == member[3] && w[k + 3] == SC_ROW_MAJOR) return matrix;
    return NULL;
}

// Reads a later row-major member of a uniform block number by number, in shaders that read a whole column of one.
static int sc_split_columns(const uint32_t* w, size_t n, ScCode* out) {
    uint32_t* at = sc_makers(w, n);
    if (!at) return 0;
    uint32_t next = w[3], number = 0, index = 0, pointer = 0, row[4] = { 0 };
    int columns = 0, other = 0, places = 0, inCode = 0;
    for (size_t k = SC_HEADER; k < n; k += w[k] >> 16) {
        const uint32_t op = w[k] & 0xffff, len = w[k] >> 16;
        int column = 0;
        if (op == SC_ACCESS_CHAIN || op == SC_IN_BOUNDS_CHAIN) {
            const uint32_t* into = len >= 5 ? sc_maker(w, at, w[k + 3], SC_ACCESS_CHAIN) : NULL;
            if (into && sc_later_row_major(w, n, at, into, &column)) other = 1;
            const uint32_t* matrix = sc_later_row_major(w, n, at, &w[k], &column);
            if (!matrix) continue;
            const uint32_t f = sc_maker(w, at, matrix[2], SC_TYPE_VECTOR)[2];
            if (number && number != f) other = 1;
            number = f;
            index = sc_maker(w, at, w[k + 4], SC_CONSTANT)[1];
            columns += column;
        } else if (op == SC_COPY_OBJECT || op == SC_COPY_MEMORY || op == SC_FUNCTION_CALL) {   // not in the shaders this is for
            for (uint32_t j = 1; j < len; j++) {
                const uint32_t* from = sc_maker(w, at, w[k + j], SC_ACCESS_CHAIN);
                if (from && sc_later_row_major(w, n, at, from, &column)) other = 1;
            }
        }
    }
    const uint32_t* whole = sc_maker(w, at, index, SC_TYPE_INT);
    if (!columns || other || !whole || whole[2] != 32) { free(at); return 0; }
    for (size_t k = SC_HEADER; k < n; k += w[k] >> 16) {
        if (w[k] == (4u << 16 | SC_TYPE_POINTER) && w[k + 2] == SC_UNIFORM && w[k + 3] == number) pointer = w[k + 1];
        if (w[k] == (4u << 16 | SC_CONSTANT) && w[k + 1] == index && w[k + 3] < 4) row[w[k + 3]] = w[k + 2];
    }
    sc_put(out, w, SC_HEADER);
    for (size_t k = SC_HEADER; k < n; k += w[k] >> 16) {
        const uint32_t op = w[k] & 0xffff, len = w[k] >> 16;
        int column = 0;
        if (op == SC_FUNCTION && !inCode) {   // what is missing, as the last thing before the code
            inCode = 1;
            if (!pointer) {
                const uint32_t p[4] = { 4u << 16 | SC_TYPE_POINTER, pointer = next++, SC_UNIFORM, number };
                sc_put(out, p, 4);
            }
            for (uint32_t r = 0; r < 4; r++) {
                if (row[r]) continue;
                const uint32_t c[4] = { 4u << 16 | SC_CONSTANT, index, row[r] = next++, r };
                sc_put(out, c, 4);
            }
        }
        if (op == SC_ACCESS_CHAIN || op == SC_IN_BOUNDS_CHAIN) {
            if (sc_later_row_major(w, n, at, &w[k], &column)) {   // the id stays, for its name: the first number
                const uint32_t c[7] = { 7u << 16 | op, pointer, w[k + 2], w[k + 3], w[k + 4], column ? w[k + 5] : row[0], row[0] };
                sc_put(out, c, 7);
                continue;
            }
        } else if (op == SC_LOAD && len >= 4) {
            const uint32_t* from = sc_maker(w, at, w[k + 3], SC_ACCESS_CHAIN);
            if (!from) from = sc_maker(w, at, w[k + 3], SC_IN_BOUNDS_CHAIN);
            const uint32_t* matrix = from ? sc_later_row_major(w, n, at, from, &column) : NULL;
            if (matrix) {
                const uint32_t many = column ? 1 : matrix[3], rows = sc_maker(w, at, matrix[2], SC_TYPE_VECTOR)[3];
                uint32_t cols[7] = { (3 + many) << 16 | SC_COMPOSITE_CONSTRUCT, w[k + 1], w[k + 2] };
                for (uint32_t c = 0; c < many; c++) {
                    uint32_t one[7] = { (3 + rows) << 16 | SC_COMPOSITE_CONSTRUCT, matrix[2], column ? w[k + 2] : (cols[3 + c] = next++) };
                    for (uint32_t r = 0; r < rows; r++) {
                        const uint32_t chain[7] = { 7u << 16 | SC_ACCESS_CHAIN, pointer, next++, from[3], from[4], column ? from[5] : row[c], row[r] };
                        const uint32_t load[4] = { 4u << 16 | SC_LOAD, number, one[3 + r] = next++, chain[2] };
                        sc_put(out, chain, 7);
                        sc_put(out, load, 4);
                    }
                    sc_put(out, one, 3 + rows);
                }
                if (!column) sc_put(out, cols, 3 + many);
                places++;
                continue;
            }
        }
        sc_put(out, &w[k], len);
    }
    free(at);
    if (!out->failed) out->w[3] = next;
    return places;
}

#define SC_VENDOR_ARM 0x13b5u
static int sc_mali_g71_g72(const ScChip* c) { return c->device >> 28 == 6; }   // 0x6000.... and 0x6221....
#define SC_VENDOR_POWERVR 0x1010u
static int sc_powervr_22(const ScChip* c) { return c->device >> 24 == 0x22; }       // GE8320: 0x22104018

typedef struct {
    uint32_t vendor;
    int (*chip)(const ScChip*);                           // NULL = every chip of that maker
    uint32_t hash;                                        // 0 = every shader
    int (*edit)(const uint32_t* w, size_t n, ScCode* out);
    const char* what;
} ShaderCure;

static const ShaderCure kShaderCures[] = {
    { SC_VENDOR_ARM, sc_mali_g71_g72, 0, sc_lift_powers, "powers of 0" },
    { SC_VENDOR_POWERVR, sc_powervr_22, 0, sc_split_columns, "columns number by number" },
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
