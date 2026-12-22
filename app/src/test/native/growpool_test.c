// Host test for vulkan_wrapper/growpool.h: 400,000 random allocations, frees and resets against two stand-in
// drivers, one that counts every descriptor type (like Mali) and one that counts only sets (like Adreno).
// Needs the Vulkan headers (the NDK has them):
//   mkdir v; ln -s $NDK_HOME/toolchains/llvm/prebuilt/*/sysroot/usr/include/{vulkan,vk_video} v/
//   cc -std=gnu11 -g -fsanitize=address,undefined -Iv app/src/test/native/growpool_test.c && ./a.out
#include "../../main/cpp/vulkan_wrapper/growpool.h"
#include <stdio.h>
#include <assert.h>
// A strict driver: counts per type (like Mali) or only sets (like Adreno); sets remember their pool.
typedef struct {
    uint32_t max, live, left[16], cap[16];
    int canFree;
    uint64_t magic;
    uint32_t gen;
} P;
typedef struct {
    P* p;
    uint32_t need[16];
    uint32_t gen;
    int alive;
} S_;
static int strict, livePools, bigTotal, peakTotal;
static long calls;
static S_* pool_of_sets;
static uint32_t want[16];  // what the next set needs
static VKAPI_ATTR VkResult VKAPI_CALL c(VkDevice d, const VkDescriptorPoolCreateInfo* i, const VkAllocationCallbacks* a,
                                        VkDescriptorPool* o) {
    P* p = calloc(1, sizeof *p);
    p->magic = 77;
    p->max = i->maxSets;
    p->canFree = i->flags & 1;
    for (uint32_t k = 0; k < i->poolSizeCount; k++) p->cap[i->pPoolSizes[k].type] += i->pPoolSizes[k].descriptorCount;
    memcpy(p->left, p->cap, sizeof p->cap);
    livePools++;
    bigTotal += i->maxSets;
    if (bigTotal > peakTotal) peakTotal = bigTotal;
    *o = (VkDescriptorPool)p;
    return VK_SUCCESS;
}
static VKAPI_ATTR void VKAPI_CALL de(VkDevice d, VkDescriptorPool q, const VkAllocationCallbacks* a) {
    P* p = (P*)q;
    assert(p->magic == 77);
    p->magic = 0;
    bigTotal -= p->max;
    livePools--;
    free(p);
}
static VKAPI_ATTR VkResult VKAPI_CALL re(VkDevice d, VkDescriptorPool q, VkDescriptorPoolResetFlags f) {
    P* p = (P*)q;
    assert(p->magic == 77);
    p->live = 0;
    p->gen++;
    memcpy(p->left, p->cap, sizeof p->cap);
    return VK_SUCCESS;
}
static VKAPI_ATTR VkResult VKAPI_CALL al(VkDevice d, const VkDescriptorSetAllocateInfo* i, VkDescriptorSet* o) {
    P* p = (P*)i->descriptorPool;
    calls++;
    assert(p->magic == 77);
    uint32_t n = i->descriptorSetCount;
    if (p->live + n > p->max) return VK_ERROR_OUT_OF_POOL_MEMORY;
    if (strict)
        for (int t = 0; t < 16; t++)
            if (want[t] * n > p->left[t]) return VK_ERROR_OUT_OF_POOL_MEMORY;
    for (uint32_t k = 0; k < n; k++) {
        S_* s = calloc(1, sizeof *s);
        s->p = p;
        s->gen = p->gen;
        s->alive = 1;
        memcpy(s->need, want, sizeof want);
        for (int t = 0; t < 16 && strict; t++) p->left[t] -= want[t];
        o[k] = (VkDescriptorSet)s;
    }
    p->live += n;
    return VK_SUCCESS;
}
static VKAPI_ATTR VkResult VKAPI_CALL fr(VkDevice d, VkDescriptorPool q, uint32_t n, const VkDescriptorSet* s) {
    P* p = (P*)q;
    assert(p->magic == 77 && p->canFree);
    for (uint32_t k = 0; k < n; k++) {
        S_* x = (S_*)s[k];
        if (!x) continue;
        assert(x->alive && x->p == p && x->gen == p->gen);
        x->alive = 0;
        for (int t = 0; t < 16 && strict; t++) p->left[t] += x->need[t];
        p->live--;
        free(x);
    }
    return VK_SUCCESS;
}
static unsigned rnd(void) {
    static uint32_t x = 2463534242u;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    return x;
}
int main(void) {
    GpDriver v = {c, de, re, al, fr};
    VkDevice d = 0;
    VkDescriptorPoolSize D[] = {{6, 16384}, {1, 262144}, {7, 131072}, {2, 262144}, {0, 16384}};
    VkDescriptorPoolCreateInfo I = {.sType = 33, .flags = 1, .maxSets = 16384, .poolSizeCount = 5, .pPoolSizes = D};
    for (strict = 0; strict < 2; strict++) {
        VkResult r;
        GrowPool* g = gp_new(&v, d, &I, &r);
        assert(g && g->total == 64);
        static VkDescriptorSet live[20000];
        int n = 0;
        peakTotal = bigTotal;
        int resets = 0, peak = 0;
        long ops = 0;
        // like the S25: climbs to ~570, falls, random churn, then to the declared limit
        for (int round = 0; round < 400000; round++) {
            int target = round < 50000 ? 570 : round < 250000 ? 170 : round < 390000 ? 3000 : 16384;
            memset(want, 0, sizeof want);
            want[6] = 1;
            want[1] = rnd() % 17;
            want[7] = rnd() % 5;
            want[2] = rnd() % 8;
            if (n < target && (rnd() % 3 || n == 0 || round >= 390000)) {
                uint32_t k = 1 + (rnd() % 20 == 0 ? rnd() % 6 : 0);
                VkDescriptorSet o[8];
                VkDescriptorSetAllocateInfo a = {.descriptorSetCount = k, .descriptorPool = g->part[0]};
                r = gp_alloc(g, &v, d, &a, o);
                if (r == VK_SUCCESS) {
                    for (uint32_t q = 0; q < k; q++) live[n++] = o[q];
                } else
                    assert(strict || n + k > 16384 - GP_PARTS * 8);
                ops++;
                if (n > peak) peak = n;
            } else if (n) {
                uint32_t k = 1 + rnd() % 4;
                VkDescriptorSet o[5];
                if ((int)k > n) k = n;
                for (uint32_t q = 0; q < k; q++) {
                    int j = rnd() % n;
                    o[q] = live[j];
                    live[j] = live[--n];
                }
                o[k] = 0;
                assert(gp_free(g, &v, d, k + 1, o) == VK_SUCCESS);
            }
            if (rnd() % 100000 == 0) {
                for (int q = 0; q < n; q++) free((void*)live[q]);
                n = 0;
                gp_reset(g, &v, d, 0);
                resets++;
            }
            if (round == 49999 || round == 249999 || round == 389999 || round == 399999)
                printf(
                    "strict %d round %d: live %d peak %d, holds %u in %u parts, map %u/%u, driver calls per alloc "
                    "%.2f\n",
                    strict, round, n, peak, g->total, g->parts, g->mapUsed, g->mapCap, (double)calls / ops);
            uint32_t sum = 0;
            if (round % 997 == 0) {
                for (uint32_t q = 0; q < g->parts; q++) {
                    sum += g->live[q];
                    assert(g->live[q] == ((P*)g->part[q])->live);
                }
                assert((int)sum == n);
            }
        }
        printf("strict %d resets %d\n", strict, resets);
        for (int q = 0; q < n; q++) assert(gp_free(g, &v, d, 1, &live[q]) == VK_SUCCESS);
        assert(g->mapUsed == 0);
        gp_destroy(g, &v, d);
        assert(livePools == 0 && bigTotal == 0);
        calls = 0;
    }
    // one set wanting more of a type than an empty 64-set part has
    strict = 1;
    VkResult r;
    GrowPool* g = gp_new(&v, d, &I, &r);
    memset(want, 0, sizeof want);
    want[1] = 3000;
    VkDescriptorSet o;
    VkDescriptorSetAllocateInfo a = {.descriptorSetCount = 1};
    r = gp_alloc(g, &v, d, &a, &o);
    printf("a set with 3000 textures: %d, holds %u in %u parts\n", r, g->total, g->parts);
    assert(r == 0);
    gp_free(g, &v, d, 1, &o);
    want[1] = 400000;
    r = gp_alloc(g, &v, d, &a, &o);
    printf("an impossible set: %d, holds %u\n", r, g->total);
    assert(r == VK_ERROR_OUT_OF_POOL_MEMORY);
    gp_destroy(g, &v, d);
    assert(livePools == 0);
    puts("ok");
    return 0;
}
