// BC blocks decoded with bcdec and encoded again with etcpak, one 4x4 block at a time, in place: BC7,
// BC3 and BC2 become ETC2 RGBA8 (16 bytes), BC1 ETC2 RGB8 (8), BC4 EAC R11 (8), BC5 EAC RG11 (16).
// With `astc` the kinds the engine writes most go straight across instead (bcfast.cpp): BC7 to ASTC 4x4,
// BC4 and BC5 to EAC without a second encoder.
// etcpak takes pixels as BGRA words (its own PNG loader reads them so), and its EAC encoders take the
// channels from the red and green bytes of those words.
#include "bctranscode.h"

#include <errno.h>
#include <pthread.h>
#include <time.h>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <thread>
#include <vector>

#include <vulkan/vulkan.h>

#define BCDEC_IMPLEMENTATION
#define BCDEC_STATIC
#include "../texcache/etcpak/bcdec.h"
#include "../texcache/etcpak/ProcessRGB.hpp"
#include "bcfast.h"

namespace {

enum Kind { NONE, RGB8, RGBA8, R11, RG11, ASTC_FAST, R11_FAST, RG11_FAST };

Kind kindOf(int format, int* bc, bool astc) {
    switch (format) {
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK: case VK_FORMAT_BC1_RGB_SRGB_BLOCK:
        case VK_FORMAT_BC1_RGBA_UNORM_BLOCK: case VK_FORMAT_BC1_RGBA_SRGB_BLOCK: *bc = 1; return RGB8;
        case VK_FORMAT_BC2_UNORM_BLOCK: case VK_FORMAT_BC2_SRGB_BLOCK: *bc = 2; return RGBA8;
        case VK_FORMAT_BC3_UNORM_BLOCK: case VK_FORMAT_BC3_SRGB_BLOCK: *bc = 3; return RGBA8;
        case VK_FORMAT_BC7_UNORM_BLOCK: case VK_FORMAT_BC7_SRGB_BLOCK: *bc = 7; return astc ? ASTC_FAST : RGBA8;
        case VK_FORMAT_BC4_UNORM_BLOCK: *bc = 4; return astc ? R11_FAST : R11;
        case VK_FORMAT_BC5_UNORM_BLOCK: *bc = 5; return astc ? RG11_FAST : RG11;
        default: return NONE;
    }
}

void block(Kind kind, int bc, uint8_t* blk) {
    uint32_t px[16];
    if (kind == R11) {
        uint8_t r[16];
        bcdec_bc4(blk, r, 4);
        for (int i = 0; i < 16; i++) px[i] = (uint32_t)r[i] << 16;
        CompressEacR(px, (uint64_t*)blk, 1, 4);
        return;
    }
    if (kind == RG11) {
        uint8_t rg[32];
        bcdec_bc5(blk, rg, 8);
        for (int i = 0; i < 16; i++) px[i] = (uint32_t)rg[2 * i] << 16 | (uint32_t)rg[2 * i + 1] << 8;
        CompressEacRg(px, (uint64_t*)blk, 1, 4);
        return;
    }
    uint8_t rgba[64];
    switch (bc) {
        case 1: bcdec_bc1(blk, rgba, 16); break;
        case 2: bcdec_bc2(blk, rgba, 16); break;
        case 3: bcdec_bc3(blk, rgba, 16); break;
        default: bcdec_bc7(blk, rgba, 16); break;
    }
    for (int i = 0; i < 16; i++) {
        const uint8_t* p = rgba + 4 * i;
        px[i] = (uint32_t)p[2] | (uint32_t)p[1] << 8 | (uint32_t)p[0] << 16 | (uint32_t)p[3] << 24;
    }
    if (kind == RGBA8) CompressEtc2Rgba(px, (uint64_t*)blk, 1, 4, true);
    else CompressEtc2Rgb(px, (uint64_t*)blk, 1, 4, true);
}

// Blocks that follow each other in memory, at most a piece of them: rows of a picture, cut where they are longer.
struct Row { uint8_t* data; uint32_t blocks, blockBytes; Kind kind; int bc; };
const uint32_t PIECE = 4096;

// Upload memory is often not cached for the CPU, where every read waits for the memory itself: a whole piece is read at
// once and written back at once.
void convert(const Row& w) {
    alignas(64) uint8_t piece[PIECE];
    const uint32_t bytes = w.blocks * w.blockBytes;
    memcpy(piece, w.data, bytes);
    switch (w.kind) {
        case ASTC_FAST: for (uint32_t b = 0; b < bytes; b += 16) rd_bc7_to_astc(piece + b); break;
        case R11_FAST: case RG11_FAST: for (uint32_t b = 0; b < bytes; b += 8) rd_bc4_to_eac(piece + b); break;
        default: for (uint32_t b = 0; b < bytes; b += w.blockBytes) block(w.kind, w.bc, piece + b); break;
    }
    memcpy(w.data, piece, bytes);
}

void rows(const RdBcRegion* regions, uint32_t count, bool astc, std::vector<Row>& out) {
    for (uint32_t i = 0; i < count; i++) {
        const RdBcRegion& r = regions[i];
        int bc = 0;
        Kind kind = kindOf(r.format, &bc, astc);
        if (kind == NONE) continue;
        uint32_t bytes = (kind == RGB8 || kind == R11 || kind == R11_FAST) ? 8 : 16;
        for (uint32_t s = 0; s < r.slices; s++)
            for (uint32_t y = 0; y < r.bh; y++)
                for (uint32_t x = 0; x < r.bw; x += PIECE / bytes)
                    out.push_back({ r.data + (size_t)s * r.slicePitch + (size_t)y * r.rowPitch + (size_t)x * bytes,
                                    std::min(PIECE / bytes, r.bw - x), bytes, kind, bc });
    }
}

// ---- helper threads ----
// The engine sends most textures to the GPU a few at a time, 36 KB on average: too little to start threads for, and far too
// often to do alone (two seconds of a start on an S25). So the helpers stay, asleep, and join in for a fraction of a
// millisecond. After a few seconds without work they end.

struct Job {
    const Row* rows;
    std::vector<uint32_t> cuts;   // where each share of rows begins, and the end
    std::atomic<uint32_t> next{0};
    void run() {
        const uint32_t shares = (uint32_t)cuts.size() - 1;
        for (uint32_t i; (i = next.fetch_add(1, std::memory_order_relaxed)) < shares;)
            for (uint32_t r = cuts[i]; r < cuts[i + 1]; r++) convert(rows[r]);
    }
};

const unsigned SHARE = 128;       // blocks: 5 to 15 microseconds, so a slow core that takes the last one holds nobody up long
const unsigned PER_HELPER = 1024; // blocks: less isn't worth waking one more, and the first one only from twice that (measured on a Galaxy S25)
const int IDLE_SECONDS = 5;

pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
pthread_cond_t g_work = PTHREAD_COND_INITIALIZER, g_left = PTHREAD_COND_INITIALIZER;
Job* g_job;                       // open for helpers; the caller closes it when nothing is left to take
unsigned g_seats, g_inside, g_alive;

void* helper(void*) {
    pthread_mutex_lock(&g_mu);
    for (;;) {
        if (g_job && g_seats) {
            Job* job = g_job;
            g_seats--; g_inside++;
            pthread_mutex_unlock(&g_mu);
            job->run();
            pthread_mutex_lock(&g_mu);
            if (--g_inside == 0) pthread_cond_broadcast(&g_left);
            continue;
        }
        timespec until;
        clock_gettime(CLOCK_REALTIME, &until);
        until.tv_sec += IDLE_SECONDS;
        if (pthread_cond_timedwait(&g_work, &g_mu, &until) == ETIMEDOUT && !(g_job && g_seats)) break;
    }
    g_alive--;
    pthread_mutex_unlock(&g_mu);
    return nullptr;
}

// The job done by this thread and up to `helpers` more.
void share(Job& job, unsigned helpers) {
    pthread_mutex_lock(&g_mu);
    if (g_job || g_inside) helpers = 0;   // another thread's upload has the helpers just now
    if (helpers) {
        while (g_alive < helpers) {
            pthread_attr_t small;
            pthread_attr_init(&small);
            pthread_attr_setdetachstate(&small, PTHREAD_CREATE_DETACHED);
            pthread_attr_setstacksize(&small, 256 * 1024);
            pthread_t id;
            const int failed = pthread_create(&id, &small, helper, nullptr);
            pthread_attr_destroy(&small);
            if (failed) break;
            pthread_setname_np(id, "rd-pictures");
            g_alive++;
        }
        g_job = &job;
        g_seats = helpers;
        if (helpers >= g_alive) pthread_cond_broadcast(&g_work);
        else for (unsigned i = 0; i < helpers; i++) pthread_cond_signal(&g_work);
    }
    pthread_mutex_unlock(&g_mu);
    job.run();
    if (!helpers) return;
    pthread_mutex_lock(&g_mu);
    g_job = nullptr;                       // who wakes up only now has nothing to do any more
    while (g_inside) pthread_cond_wait(&g_left, &g_mu);
    pthread_mutex_unlock(&g_mu);
}

}  // namespace

extern "C" uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count, int astc) {
    std::vector<Row> work;
    rows(regions, count, astc != 0, work);
    if (work.empty()) return 0;
    Job job;
    job.rows = work.data();
    uint64_t total = 0;
    uint32_t inShare = SHARE;
    for (uint32_t i = 0; i < work.size(); i++) {
        if (inShare >= SHARE) { job.cuts.push_back(i); inShare = 0; }
        inShare += work[i].blocks;
        total += work[i].blocks;
    }
    job.cuts.push_back((uint32_t)work.size());
    static const unsigned cores = std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    share(job, total < 2 * PER_HELPER ? 0 : (unsigned)std::min<uint64_t>(cores - 1, total / PER_HELPER));
    return total;
}
