// Where the graphics chip's own time goes (2026-12-26), a trial for test builds: RIMVERSE_CHIP_TIMES=1.
// "chip wait" in the mod's frame times only says how long our threads waited for the chip, not what it
// was busy with. On weak phones it is the limit when zoomed far out (moto g04, small colony), and the
// cure is a different one for too many corners, too many draws or too many pixels.
//
// With the switch every render pass writes the chip's clock before and after itself, and its draws and
// indices (three for each triangle) are counted. Read back three frames later without waiting. Every ten seconds (=5: every five) one line, tag
// RimDroid/chip: how long the chip was busy a frame, then its passes, the longest first. On tile-based
// chips (all phones) a pass's corners and pixels are worked on at different times, so neighbouring
// passes may overlap: the frame's number counts the overlaps once, the passes' own numbers don't.
//
// Included by vulkan_wrapper.c, or by a test program that defines CT_LOG and CT_FN itself. More than one thread
// records (Galaxy S25, 2026-12-28: two ended a pass at the same moment, and the second wrote in front of the ring):
// each has its own open pass, the ring is behind a lock. The chip counts for one pass at a time per thread.
#ifndef RD_CHIPTIMES_H
#define RD_CHIPTIMES_H
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>

#define CT_RING 512     // passes on their way
#define CT_KINDS 48     // different passes of one line: size, and which one of that size in its frame
#define CT_AFTER 3      // frames before the clock is read
#define CT_LOST 12      // a pass that has no time by then never ran

typedef struct { uint32_t w, h, nth, frame, draws; uint64_t indices; int ended; } CtPass;
typedef struct { uint32_t w, h, nth, n; double ms, draws, indices; } CtKind;

static struct {
    int ready, threads;         // threads: how many have recorded
    VkDevice d;
    VkQueryPool pool;
    double msPerTick;
    uint64_t mask;
    PFN_vkCmdResetQueryPool reset;
    PFN_vkCmdWriteTimestamp write;
    PFN_vkGetQueryPoolResults results;
    CtPass pass[CT_RING];
    uint32_t next, read, frame;
    // the frame whose passes are being added up
    uint32_t addFrame, addN;
    struct { uint64_t from, to; } add[CT_KINDS];
    // since the last line
    CtKind kind[CT_KINDS];
    int kinds;
    unsigned frames, lost;
    double busy, span;
    long long lineAt;
    // since the start, for the mod's tests
    long long allBusyNs;
    unsigned allFrames;
} ct;
static pthread_mutex_t ct_mu = PTHREAD_MUTEX_INITIALIZER;   // all of ct but a pass's own numbers while it is open
static __thread int ct_open = -1;                          // the pass this thread is recording, -1 none
static __thread int ct_seen;

// 0: off, else the seconds between two lines
static int ct_wanted(void) {
    static int on = -1;
    if (on < 0) { const char* e = getenv("RIMVERSE_CHIP_TIMES"); on = e ? atoi(e) : 0; if (on == 1) on = 10; }
    return on > 0 ? on : 0;
}

// The game's device was made. queueFamily: the one its commands go to.
static void ct_device(VkPhysicalDevice pd, VkDevice d, uint32_t queueFamily) {
    if (!ct_wanted()) return;
    __atomic_store_n(&ct.ready, 0, __ATOMIC_RELEASE);
    PFN_vkGetPhysicalDeviceProperties props = (PFN_vkGetPhysicalDeviceProperties)CT_FN("vkGetPhysicalDeviceProperties");
    PFN_vkGetPhysicalDeviceQueueFamilyProperties families = (PFN_vkGetPhysicalDeviceQueueFamilyProperties)CT_FN("vkGetPhysicalDeviceQueueFamilyProperties");
    PFN_vkCreateQueryPool create = (PFN_vkCreateQueryPool)CT_FN("vkCreateQueryPool");
    ct.reset = (PFN_vkCmdResetQueryPool)CT_FN("vkCmdResetQueryPool");
    ct.write = (PFN_vkCmdWriteTimestamp)CT_FN("vkCmdWriteTimestamp");
    ct.results = (PFN_vkGetQueryPoolResults)CT_FN("vkGetQueryPoolResults");
    if (!props || !families || !create || !ct.reset || !ct.write || !ct.results) { CT_LOG("chip: the driver lacks the functions for it"); return; }
    VkPhysicalDeviceProperties p;
    props(pd, &p);
    VkQueueFamilyProperties q[8];
    uint32_t n = 8;
    families(pd, &n, q);
    uint32_t bits = queueFamily < n ? q[queueFamily].timestampValidBits : 0;
    if (!bits || p.limits.timestampPeriod <= 0) { CT_LOG("chip: %s has no clock for its passes", p.deviceName); return; }
    VkQueryPoolCreateInfo info = { VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, NULL, 0, VK_QUERY_TYPE_TIMESTAMP, 2 * CT_RING, 0 };
    if (create(d, &info, NULL, &ct.pool) != VK_SUCCESS) { CT_LOG("chip: no room for the clock's numbers"); return; }
    ct.d = d;
    ct.msPerTick = p.limits.timestampPeriod / 1e6;
    ct.mask = bits >= 64 ? ~0ull : (1ull << bits) - 1;
    ct.next = ct.read = ct.frame = ct.addN = 0;
    ct.kinds = 0;
    __atomic_store_n(&ct.ready, 1, __ATOMIC_RELEASE);
    CT_LOG("chip: every pass of %s is timed, a tick is %.1f ns", p.deviceName, (double)p.limits.timestampPeriod);
}

static inline void ct_draw(uint64_t indices) {
    if (ct_open < 0) return;
    ct.pass[ct_open].draws++;
    ct.pass[ct_open].indices += indices;
}

// Right before a pass begins, outside of any other.
static void ct_begin(VkCommandBuffer cb, uint32_t w, uint32_t h) {
    ct_open = -1;
    if (!__atomic_load_n(&ct.ready, __ATOMIC_ACQUIRE)) return;
    pthread_mutex_lock(&ct_mu);
    if (!ct_seen) {
        ct_seen = 1;
        if (++ct.threads > 1) {
            char name[17] = "";
            prctl(PR_GET_NAME, name, 0, 0, 0);
            CT_LOG("chip: thread no. %d records too, \"%s\", its first pass is %ux%u", ct.threads, name, w, h);
        }
    }
    if (ct.next - ct.read >= CT_RING) { pthread_mutex_unlock(&ct_mu); return; }
    uint32_t i = ct.next % CT_RING, nth = 1;
    for (uint32_t k = ct.next; k != ct.read && ct.pass[(k - 1) % CT_RING].frame == ct.frame; k--) {
        const CtPass* b = &ct.pass[(k - 1) % CT_RING];
        if (b->w == w && b->h == h) { nth = b->nth + 1; break; }
    }
    ct.pass[i] = (CtPass){ w, h, nth, ct.frame, 0, 0, 0 };
    ct.next++;
    pthread_mutex_unlock(&ct_mu);
    ct.reset(cb, ct.pool, 2 * i, 2);
    ct.write(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, ct.pool, 2 * i);
    ct_open = (int)i;
}

// Right after it ended.
static void ct_end(VkCommandBuffer cb) {
    int i = ct_open;
    if (i < 0) return;
    ct_open = -1;
    ct.write(cb, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, ct.pool, 2 * (uint32_t)i + 1);
    __atomic_store_n(&ct.pass[i].ended, 1, __ATOMIC_RELEASE);
}

static int ct_by_start(const void* a, const void* b) {
    uint64_t x = *(const uint64_t*)a, y = *(const uint64_t*)b;
    return x < y ? -1 : x > y;
}

// All passes of a frame are in: what of it was the chip busy.
static void ct_add_up(void) {
    if (!ct.addN) return;
    qsort(ct.add, ct.addN, sizeof ct.add[0], ct_by_start);
    uint64_t from = ct.add[0].from, to = ct.add[0].to, busy = 0;
    for (uint32_t i = 1; i < ct.addN; i++) {
        if (ct.add[i].from > to) { busy += to - from; from = ct.add[i].from; to = ct.add[i].to; }
        else if (ct.add[i].to > to) to = ct.add[i].to;
    }
    busy += to - from;
    ct.busy += (double)busy * ct.msPerTick;
    ct.span += (double)(to - ct.add[0].from) * ct.msPerTick;
    ct.frames++;
    __atomic_fetch_add(&ct.allBusyNs, (long long)((double)busy * ct.msPerTick * 1e6), __ATOMIC_RELAXED);
    __atomic_fetch_add(&ct.allFrames, 1, __ATOMIC_RELAXED);
    ct.addN = 0;
}

static int ct_by_time(const void* a, const void* b) {
    double x = ((const CtKind*)a)->ms, y = ((const CtKind*)b)->ms;
    return x > y ? -1 : x < y;
}

static void ct_line(void) {
    char line[900];
    qsort(ct.kind, (size_t)ct.kinds, sizeof ct.kind[0], ct_by_time);
    double f = ct.frames, draws = 0, indices = 0;
    for (int i = 0; i < ct.kinds; i++) { draws += ct.kind[i].draws; indices += ct.kind[i].indices; }
    int m = snprintf(line, sizeof line, "chip: %u frames, busy %.1f ms a frame (%.1f from first to last), %.0f draws, %.0f thousand indices", ct.frames, ct.busy / f, ct.span / f, draws / f, indices / f / 1000);
    for (int i = 0; i < ct.kinds && i < 7 && m > 0 && m < (int)sizeof line - 1; i++) {
        const CtKind* k = &ct.kind[i];
        m += snprintf(line + m, sizeof line - (size_t)m, " | %ux%u #%u %.1f ms, %.0f draws, %.0f k", k->w, k->h, k->nth, k->ms / f, k->draws / f, k->indices / f / 1000);
    }
    if (ct.lost && m > 0 && m < (int)sizeof line - 1) snprintf(line + m, sizeof line - (size_t)m, " | %u passes without a time", ct.lost);
    CT_LOG("%s", line);
}

// A frame was handed to the screen. now: any clock in ns.
static void ct_present(long long now) {
    if (!__atomic_load_n(&ct.ready, __ATOMIC_ACQUIRE)) return;
    pthread_mutex_lock(&ct_mu);
    ct.frame++;
    while (ct.read != ct.next) {
        uint32_t i = ct.read % CT_RING;
        CtPass* p = &ct.pass[i];
        uint32_t age = ct.frame - p->frame;
        if (age < CT_AFTER) break;
        uint64_t t[4] = { 0, 0, 0, 0 };   // time, there?, time, there?
        if (__atomic_load_n(&p->ended, __ATOMIC_ACQUIRE)) ct.results(ct.d, ct.pool, 2 * i, 2, sizeof t, t, 16, VK_QUERY_RESULT_64_BIT | VK_QUERY_RESULT_WITH_AVAILABILITY_BIT);
        if ((!t[1] || !t[3]) && age < CT_LOST) break;
        ct.read++;
        if (!t[1] || !t[3]) { ct.lost++; continue; }
        if (p->frame != ct.addFrame) { ct_add_up(); ct.addFrame = p->frame; }
        uint64_t from = t[0] & ct.mask, to = t[2] & ct.mask;
        if (to < from) { ct.lost++; continue; }   // the chip's clock started over
        if (ct.addN < CT_KINDS) { ct.add[ct.addN].from = from; ct.add[ct.addN++].to = to; }
        int k = 0;
        while (k < ct.kinds && (ct.kind[k].w != p->w || ct.kind[k].h != p->h || ct.kind[k].nth != p->nth)) k++;
        if (k == ct.kinds) {
            if (k == CT_KINDS) continue;
            ct.kind[ct.kinds++] = (CtKind){ p->w, p->h, p->nth, 0, 0, 0, 0 };
        }
        ct.kind[k].n++;
        ct.kind[k].ms += (double)(to - from) * ct.msPerTick;
        ct.kind[k].draws += p->draws;
        ct.kind[k].indices += (double)p->indices;
    }
    if (!ct.lineAt) ct.lineAt = now;
    if (now - ct.lineAt >= ct_wanted() * 1000000000LL) {
        ct.lineAt = now;
        if (ct.frames) ct_line();
        ct.kinds = 0;
        ct.frames = ct.lost = 0;
        ct.busy = ct.span = 0;
    }
    pthread_mutex_unlock(&ct_mu);
}

// For the mod's tests: how long the chip was busy since the start, and over how many frames. -1: not timed.
__attribute__((visibility("default"))) long long rd_chip_busy_ns(void) { return __atomic_load_n(&ct.ready, __ATOMIC_ACQUIRE) ? __atomic_load_n(&ct.allBusyNs, __ATOMIC_RELAXED) : -1; }
__attribute__((visibility("default"))) unsigned rd_chip_frames(void) { return __atomic_load_n(&ct.allFrames, __ATOMIC_RELAXED); }
#endif
