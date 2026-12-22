// Descriptor pools that grow (Dec 21 2026). The engine reserves its big pools up front: five of 16384 sets
// and ten of 2048 in a vanilla colony with the five expansions. Adreno backs a pool with memory for every
// descriptor it declares, ~23 KB a set here. Cut to an eighth and a half they still took 478 MB on an S25,
// with 570 sets in use in the fullest, 168 in the next, and 22 or fewer in all the others.
//
// So the engine's pool becomes a row of driver pools: GP_FIRST sets at first, half as many again each time
// it runs out, up to what the engine declared. A pool the engine uses fully still gets all it asked for,
// which a fixed cut does not give. Every driver pool has the declared mix of descriptor types.
//
// The engine synchronises the calls on one pool itself (Vulkan's rule), so a GrowPool has no lock. Sets of a
// pool with VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT are freed one by one and must go back to the
// driver pool they came from: `map` has that for every set not from the first.
#ifndef RD_GROWPOOL_H
#define RD_GROWPOOL_H

#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

#define GP_FIRST 64u
#define GP_PARTS 24
#define GP_SIZES 34
#define GP_ONE_GO 2048u    // the largest part made for a set that did not fit an empty smaller one

typedef struct { uint64_t set; uint32_t part; } GpSlot;   // set 0 = empty

typedef struct {
    PFN_vkCreateDescriptorPool create;
    PFN_vkDestroyDescriptorPool destroy;
    PFN_vkResetDescriptorPool reset;
    PFN_vkAllocateDescriptorSets alloc;
    PFN_vkFreeDescriptorSets free;
} GpDriver;

typedef struct {
    VkDescriptorPool part[GP_PARTS];
    uint32_t max[GP_PARTS], live[GP_PARTS];
    uint8_t full[GP_PARTS];                 // the driver refused a set here; until one comes back
    uint32_t parts, cur, total, declared;   // total: sets all parts hold together
    VkDescriptorPoolCreateFlags flags;
    uint32_t sizeCount;
    VkDescriptorPoolSize sizes[GP_SIZES];   // as declared, for `declared` sets
    GpSlot* map;
    uint32_t mapCap, mapUsed;               // a power of two; at most half full
} GrowPool;

static uint32_t gp_hash(uint64_t s) { return (uint32_t)((s * 0x9E3779B97F4A7C15ull) >> 32); }

static void gp_map_put(GpSlot* map, uint32_t cap, uint64_t set, uint32_t part) {
    uint32_t i = gp_hash(set) & (cap - 1);
    while (map[i].set && map[i].set != set) i = (i + 1) & (cap - 1);
    map[i].set = set;
    map[i].part = part;
}

// Room for n more sets; 0 when there is no memory for it.
static int gp_map_room(GrowPool* g, uint32_t n) {
    uint32_t cap = g->mapCap ? g->mapCap : 128;
    while ((g->mapUsed + n) * 2 > cap) cap *= 2;
    if (cap == g->mapCap) return 1;
    GpSlot* m = (GpSlot*)calloc(cap, sizeof *m);
    if (!m) return 0;
    for (uint32_t i = 0; i < g->mapCap; i++) if (g->map[i].set) gp_map_put(m, cap, g->map[i].set, g->map[i].part);
    free(g->map);
    g->map = m;
    g->mapCap = cap;
    return 1;
}

// The part a set came from, forgetting it.
static uint32_t gp_map_take(GrowPool* g, uint64_t set) {
    if (!g->mapUsed) return 0;
    uint32_t mask = g->mapCap - 1, i = gp_hash(set) & mask;
    while (g->map[i].set && g->map[i].set != set) i = (i + 1) & mask;
    if (!g->map[i].set) return 0;
    uint32_t part = g->map[i].part;
    for (uint32_t j = i;;) {   // close the gap: move back what the emptied slot would hide
        j = (j + 1) & mask;
        if (!g->map[j].set) break;
        uint32_t home = gp_hash(g->map[j].set) & mask;
        if (((j - home) & mask) >= ((j - i) & mask)) { g->map[i] = g->map[j]; i = j; }
    }
    g->map[i].set = 0;
    g->mapUsed--;
    return part;
}

static VkResult gp_add(GrowPool* g, const GpDriver* v, VkDevice d, uint32_t sets) {
    if (g->parts == GP_PARTS) return VK_ERROR_OUT_OF_POOL_MEMORY;
    VkDescriptorPoolSize sizes[GP_SIZES];
    for (uint32_t i = 0; i < g->sizeCount; i++) {
        uint64_t n = ((uint64_t)g->sizes[i].descriptorCount * sets + g->declared - 1) / g->declared;
        sizes[i].type = g->sizes[i].type;
        sizes[i].descriptorCount = n ? (uint32_t)n : 1;
    }
    VkDescriptorPoolCreateInfo info = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, .flags = g->flags,
            .maxSets = sets, .poolSizeCount = g->sizeCount, .pPoolSizes = sizes };
    uint32_t i = g->parts;
    VkResult r = v->create(d, &info, NULL, &g->part[i]);
    if (r != VK_SUCCESS) return r;
    g->max[i] = sets;
    g->live[i] = 0;
    g->full[i] = 0;
    g->parts++;
    g->total += sets;
    return VK_SUCCESS;
}

static void gp_drop_last(GrowPool* g, const GpDriver* v, VkDevice d) {
    g->parts--;
    g->total -= g->max[g->parts];
    v->destroy(d, g->part[g->parts], NULL);
}

static void gp_destroy(GrowPool* g, const GpDriver* v, VkDevice d) {
    while (g->parts) gp_drop_last(g, v, d);
    free(g->map);
    free(g);
}

// The first part's handle is the engine's handle. NULL when the pool can't be made this way; *r says why.
static GrowPool* gp_new(const GpDriver* v, VkDevice d, const VkDescriptorPoolCreateInfo* info, VkResult* r) {
    GrowPool* g = info->poolSizeCount <= GP_SIZES && info->maxSets ? (GrowPool*)calloc(1, sizeof *g) : NULL;
    if (!g) { *r = VK_ERROR_OUT_OF_HOST_MEMORY; return NULL; }
    g->declared = info->maxSets;
    g->flags = info->flags;
    g->sizeCount = info->poolSizeCount;
    memcpy(g->sizes, info->pPoolSizes, info->poolSizeCount * sizeof *g->sizes);
    *r = gp_add(g, v, d, info->maxSets < GP_FIRST ? info->maxSets : GP_FIRST);
    if (*r != VK_SUCCESS) { free(g); return NULL; }
    return g;
}

static int gp_refused(VkResult r) {   // drivers without VK_KHR_maintenance1 say the other two for a full pool
    return r == VK_ERROR_OUT_OF_POOL_MEMORY || r == VK_ERROR_FRAGMENTED_POOL ||
           r == VK_ERROR_OUT_OF_DEVICE_MEMORY || r == VK_ERROR_OUT_OF_HOST_MEMORY;
}

static VkResult gp_try(GrowPool* g, const GpDriver* v, VkDevice d, const VkDescriptorSetAllocateInfo* info, VkDescriptorSet* out, uint32_t part) {
    uint32_t n = info->descriptorSetCount;
    int tracked = part && (g->flags & VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT);
    if (tracked && !gp_map_room(g, n)) return VK_ERROR_OUT_OF_HOST_MEMORY;
    VkDescriptorSetAllocateInfo copy = *info;
    copy.descriptorPool = g->part[part];
    VkResult r = v->alloc(d, &copy, out);
    if (r != VK_SUCCESS) { if (gp_refused(r)) g->full[part] = 1; return r; }
    g->live[part] += n;
    g->cur = part;
    if (tracked) {
        for (uint32_t i = 0; i < n; i++) gp_map_put(g->map, g->mapCap, (uint64_t)out[i], part);
        g->mapUsed += n;
    }
    return VK_SUCCESS;
}

static VkResult gp_alloc(GrowPool* g, const GpDriver* v, VkDevice d, const VkDescriptorSetAllocateInfo* info, VkDescriptorSet* out) {
    uint32_t n = info->descriptorSetCount;
    VkResult r = VK_ERROR_OUT_OF_POOL_MEMORY;
    for (uint32_t t = 0, c = g->cur; t < g->parts; t++, c = c + 1 < g->parts ? c + 1 : 0) {
        if (g->full[c] || g->live[c] + n > g->max[c]) continue;
        r = gp_try(g, v, d, info, out, c);
        if (r == VK_SUCCESS || !gp_refused(r)) return r;
    }
    // A new part. A set can want more of one type than a small part has: then once more, larger.
    uint32_t step = (g->total / 2 + GP_FIRST - 1) / GP_FIRST * GP_FIRST;
    if (step < n) step = n;
    for (int large = 0; large < 2; large++) {
        uint32_t left = g->declared - g->total, sets = large ? GP_ONE_GO : step;
        if (sets > left) sets = left;
        if (sets < n || (large && sets <= step)) return r;
        VkResult made = gp_add(g, v, d, sets);
        if (made != VK_SUCCESS) return made;
        r = gp_try(g, v, d, info, out, g->parts - 1);
        if (r == VK_SUCCESS) return r;
        gp_drop_last(g, v, d);
        if (!gp_refused(r)) return r;
    }
    return r;
}

static VkResult gp_free(GrowPool* g, const GpDriver* v, VkDevice d, uint32_t n, const VkDescriptorSet* sets) {
    for (uint32_t i = 0; i < n; i++) {
        if (!sets[i]) continue;
        uint32_t c = gp_map_take(g, (uint64_t)sets[i]);
        VkResult r = v->free(d, g->part[c], 1, &sets[i]);
        if (r != VK_SUCCESS) return r;
        if (g->live[c]) g->live[c]--;
        g->full[c] = 0;
        if (c < g->cur) g->cur = c;   // fill the first parts first
    }
    return VK_SUCCESS;
}

static VkResult gp_reset(GrowPool* g, const GpDriver* v, VkDevice d, VkDescriptorPoolResetFlags f) {
    for (uint32_t i = 0; i < g->parts; i++) {
        VkResult r = v->reset(d, g->part[i], f);
        if (r != VK_SUCCESS) return r;
        g->live[i] = 0;
        g->full[i] = 0;
    }
    g->cur = 0;
    if (g->map) memset(g->map, 0, g->mapCap * sizeof *g->map);
    g->mapUsed = 0;
    return VK_SUCCESS;
}

#endif
