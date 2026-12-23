// BC blocks decoded with bcdec and encoded again with etcpak, one 4x4 block at a time, in place: BC7,
// BC3 and BC2 become ETC2 RGBA8 (16 bytes), BC1 ETC2 RGB8 (8), BC4 EAC R11 (8), BC5 EAC RG11 (16).
// With `astc` the kinds the engine writes most go straight across instead (bcfast.cpp): BC7 to ASTC 4x4,
// BC4 and BC5 to EAC without a second encoder.
// etcpak takes pixels as BGRA words (its own PNG loader reads them so), and its EAC encoders take the
// channels from the red and green bytes of those words.
#include "bctranscode.h"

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

// A row of blocks: the unit of work the threads share.
struct Row { uint8_t* data; uint32_t blocks, blockBytes; Kind kind; int bc; };

// Upload memory is often not cached for the CPU, where every read waits for the memory itself: whole pieces of a row are
// read at once and written back at once.
void convert(const Row& w) {
    alignas(64) uint8_t piece[4096];
    const uint32_t per = (uint32_t)sizeof piece / w.blockBytes;
    for (uint32_t from = 0; from < w.blocks; from += per) {
        const uint32_t n = std::min(per, w.blocks - from), bytes = n * w.blockBytes;
        uint8_t* data = w.data + (size_t)from * w.blockBytes;
        memcpy(piece, data, bytes);
        switch (w.kind) {
            case ASTC_FAST: for (uint32_t b = 0; b < bytes; b += 16) rd_bc7_to_astc(piece + b); break;
            case R11_FAST: case RG11_FAST: for (uint32_t b = 0; b < bytes; b += 8) rd_bc4_to_eac(piece + b); break;
            default: for (uint32_t b = 0; b < bytes; b += w.blockBytes) block(w.kind, w.bc, piece + b); break;
        }
        memcpy(data, piece, bytes);
    }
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
                out.push_back({ r.data + (size_t)s * r.slicePitch + (size_t)y * r.rowPitch, r.bw, bytes, kind, bc });
    }
}

}  // namespace

extern "C" uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count, int astc) {
    std::vector<Row> work;
    rows(regions, count, astc != 0, work);
    uint64_t total = 0, effort = 0;
    for (const Row& w : work) { total += w.blocks; effort += (uint64_t)w.blocks * (w.kind >= ASTC_FAST ? 1 : 8); }
    if (total == 0) return 0;
    auto run = [&work](std::atomic<size_t>* next) {
        for (size_t i; (i = next->fetch_add(1)) < work.size();) {
            convert(work[i]);
        }
    };
    std::atomic<size_t> next{0};
    // Small uploads (a few icons) on the calling thread; a texture's worth spread over the cores.
    unsigned threads = effort < 32768 ? 1 : std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    std::vector<std::thread> pool;
    for (unsigned t = 1; t < threads; t++) pool.emplace_back(run, &next);
    run(&next);
    for (std::thread& t : pool) t.join();
    return total;
}
