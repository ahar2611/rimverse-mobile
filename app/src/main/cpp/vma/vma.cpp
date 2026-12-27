// libvma.so for Android — Vulkan Memory Allocator 3.4.0 (AMD GPUOpen, MIT, vk_mem_alloc.h unmodified)
// with its C API exported, for RimWorld 1.7's engine (Brutal.Vulkan.Vma P/Invokes 73 vma* functions).
//
// The game's own VMA links the Vulkan loader's functions statically. Here every Vulkan function is
// fetched at run time (VMA_DYNAMIC_VULKAN_FUNCTIONS): the NDK's libvulkan stubs for our minSdk lack the
// Vulkan 1.2/1.3 entry points VMA wants. vmaCreateAllocator is wrapped to fill vkGetInstanceProcAddr /
// vkGetDeviceProcAddr when the caller did not pass them, which is what dynamic loading needs.
//
// Diagnosis (2026-10-14): the game's video memory reached 4.5 GB with a few big mods, against ~0.3 GB
// of compressed textures in its cache. The allocation entry points are wrapped to count what holds the
// memory: images by format and kind, buffers by use, VMA's blocks against what is allocated in them;
// a summary goes to logcat (RimDroid/vma) at most every 5 seconds while allocations happen.
#include <android/log.h>
#include <dlfcn.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <vulkan/vulkan.h>

#include <algorithm>
#include <atomic>
#include <map>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <unordered_map>
#include <vector>

#define VMA_STATIC_VULKAN_FUNCTIONS 0
#define VMA_DYNAMIC_VULKAN_FUNCTIONS 1
// No asserts even in debug builds: after a lost device the engine tears the allocator down with
// allocations still in it, and VMA's assert then aborted the process on the way out ("... were not
// freed before destruction of this memory block!" failed, seen on her screen 2026-10-14).
#define VMA_ASSERT(expr)
#define VMA_CALL_PRE __attribute__((visibility("default")))
#define vmaCreateAllocator vmaCreateAllocator_impl
#define vmaDestroyAllocator vmaDestroyAllocator_impl
#define vmaCreatePool vmaCreatePool_impl
#define vmaDestroyPool vmaDestroyPool_impl
#define vmaCreateImage vmaCreateImage_impl
#define vmaCreateDedicatedImage vmaCreateDedicatedImage_impl
#define vmaAllocateMemoryForImage vmaAllocateMemoryForImage_impl
#define vmaCreateBuffer vmaCreateBuffer_impl
#define vmaCreateBufferWithAlignment vmaCreateBufferWithAlignment_impl
#define vmaCreateDedicatedBuffer vmaCreateDedicatedBuffer_impl
#define vmaAllocateMemoryForBuffer vmaAllocateMemoryForBuffer_impl
#define vmaAllocateMemory vmaAllocateMemory_impl
#define vmaAllocateDedicatedMemory vmaAllocateDedicatedMemory_impl
#define vmaAllocateMemoryPages vmaAllocateMemoryPages_impl
#define vmaDestroyImage vmaDestroyImage_impl
#define vmaDestroyBuffer vmaDestroyBuffer_impl
#define vmaFreeMemory vmaFreeMemory_impl
#define VMA_IMPLEMENTATION
#include "vk_mem_alloc.h"
#include "../memfile/rd_memfile.h"
#undef vmaCreateAllocator
#undef vmaDestroyAllocator
#undef vmaCreatePool
#undef vmaDestroyPool
#undef vmaCreateImage
#undef vmaCreateDedicatedImage
#undef vmaAllocateMemoryForImage
#undef vmaCreateBuffer
#undef vmaCreateBufferWithAlignment
#undef vmaCreateDedicatedBuffer
#undef vmaAllocateMemoryForBuffer
#undef vmaAllocateMemory
#undef vmaAllocateDedicatedMemory
#undef vmaAllocateMemoryPages
#undef vmaDestroyImage
#undef vmaDestroyBuffer
#undef vmaFreeMemory

#define API extern "C" __attribute__((visibility("default")))
#define TAG "RimDroid/vma"

// ---- what the game asks for ---------------------------------------------------------------------------
//
// The game's VmaAllocationCreateInfo (48 bytes, builds 5028 and 5041) ends before minAlignment, which VMA 3.4.0
// added. Read from the game's struct, that was whatever the stack held behind it. With a pointer there, hardly any
// block had a fitting place and nearly every picture took a new one: up to 12 GB taken for 0.4 GB in use, in about
// every second start on emulators. With all bits set, a buffer was put on top of others in use, and the game
// crashed (both seen on a computer, 2026-12-24). So only what the game's struct has is read.
struct Asked : VmaAllocationCreateInfo {
    explicit Asked(const VmaAllocationCreateInfo* game) : VmaAllocationCreateInfo() {
        static_assert(offsetof(VmaAllocationCreateInfo, minAlignment) == 48, "the game's struct has 48 bytes");
        memcpy((void*)this, game, offsetof(VmaAllocationCreateInfo, minAlignment));
    }
};

// ---- less memory taken and not used -------------------------------------------------------------------
//
// Memory is taken from the driver in blocks, and a block goes back only once nothing is left in it. The engine
// keeps a pool of 64 MB blocks for everything up to 32 MB (the rest is in VMA's own blocks of 256 MB), and puts
// pictures, which stay, side by side with the upload buffers they come from, one for each level of a picture
// and gone a moment later. After a load 180 to 310 MB stayed taken and empty for good: 1050 MB for 841 on a
// Galaxy A15, 1204 for 968 on a moto g04 with 4 GB, where Android closed the game while loading (Test Lab,
// 2026-12-23/24). Hence smaller blocks, with memory of its own for whatever is over half of one, and upload
// buffers in blocks of their own, which are empty and given back when the load is over.
//
// The same for the drawings of the planet: our mod takes them off the chip a while after the planet was closed, and says with
// rd_vma_apart when what is made belongs to it. 66 MB of them lay between the drawings of the map, and not one block could go
// back (2026-12-26). VMA keeps the last block of every pool even when it is empty, so once they are gone the mod also has
// the empty pools given up (rd_vma_empty). The next buffer makes a new one.
//
// Blocks of 16 MB still left 150 MB taken and empty for a whole evening on an OPPO with 4 GB: 456 MB for 306, and
// Android can't swap such memory out (a player's report, 2026-12-27). Everything a start and a new colony asked for,
// played back with other sizes: 58 MB empty on average with blocks of 16 MB, 20 with 8, 9 with 4,
// 5 with 2. The driver has to hand out more often then, 400 times instead of 60 with 4 MB.
// RIMVERSE_GPU_BLOCKS=N is blocks of N MB, 0 the engine's own way.

namespace {

// Read when the engine loads this library, which is after the launcher has set the variables.
const VkDeviceSize BLOCK = [] {
    const char* e = getenv("RIMVERSE_GPU_BLOCKS");
    const long mb = e && *e >= '0' && *e <= '9' ? strtol(e, nullptr, 10) : 4;
    return (VkDeviceSize)std::min(mb, 64l) << 20;
}();
const VkDeviceSize UPLOAD_MAX = BLOCK / 2;

bool smallBlocks() { return BLOCK != 0; }

PFN_vkGetDeviceMemoryCommitment g_commitment;   // how much of an on-demand piece of memory the driver has taken

struct UploadPool { VmaAllocator allocator; VmaAllocationCreateInfo wanted; VkBufferUsageFlags usage; VmaPool pool; };
std::mutex g_poolMu;
std::vector<UploadPool> g_pools;          // a few: one for each way the engine asks for such a buffer
std::atomic<bool> g_apart;                // drawings made now belong to the planet
std::shared_mutex g_poolUse;              // shared while something is put into or taken out of a pool, alone while pools are given up
std::map<VmaPool, uint32_t> g_poolType;   // the engine's own pools and their kind of memory

const VkBufferUsageFlags DRAWING = VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT;

// What stays when the planet is closed: small ones are names and buttons, and what the processor writes to in every frame isn't copied there.
const VkDeviceSize DRAWING_MIN = 16ull << 10;

// The pool for this buffer, or null for the usual way.
VmaPool uploadPool(VmaAllocator allocator, const VkBufferCreateInfo* b, const VmaAllocationCreateInfo* a) {
    if (!smallBlocks() || !b || !a || b->pNext || b->flags
        || (b->usage != VK_BUFFER_USAGE_TRANSFER_SRC_BIT && !((b->usage & DRAWING) && (b->usage & VK_BUFFER_USAGE_TRANSFER_DST_BIT) && b->size >= DRAWING_MIN && g_apart.load(std::memory_order_relaxed)))
        || b->sharingMode != VK_SHARING_MODE_EXCLUSIVE || b->size > UPLOAD_MAX
        || (a->flags & (VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT | VMA_ALLOCATION_CREATE_CAN_ALIAS_BIT))) return nullptr;
    std::lock_guard<std::mutex> lock(g_poolMu);
    for (const UploadPool& p : g_pools)
        if (p.allocator == allocator && !(p.usage & DRAWING) == !(b->usage & DRAWING) && p.wanted.pool == a->pool && p.wanted.flags == a->flags && p.wanted.usage == a->usage
            && p.wanted.requiredFlags == a->requiredFlags && p.wanted.preferredFlags == a->preferredFlags
            && p.wanted.memoryTypeBits == a->memoryTypeBits) return p.pool;
    if (g_pools.size() >= 8) return nullptr;
    VmaPoolCreateInfo info = {};
    info.blockSize = BLOCK;
    info.priority = 0.5f;
    VmaPool pool = nullptr;
    // The same kind of memory as without us: the engine's pool's, or what VMA would have picked for this buffer.
    auto theirs = g_poolType.find(a->pool);
    bool known = theirs != g_poolType.end();
    if (known) info.memoryTypeIndex = theirs->second;
    else known = !a->pool && vmaFindMemoryTypeIndexForBufferInfo(allocator, b, a, &info.memoryTypeIndex) == VK_SUCCESS;
    if (!known || vmaCreatePool_impl(allocator, &info, &pool) != VK_SUCCESS) pool = nullptr;
    g_pools.push_back({ allocator, *a, b->usage, pool });   // also a null one, so that it isn't tried again for every buffer
    __android_log_print(ANDROID_LOG_INFO, TAG, "%s %s, memory type %u", b->usage & DRAWING ? "the planet's drawings" : "upload buffers", pool ? "in blocks of their own" : "stay with the rest", info.memoryTypeIndex);
    return pool;
}

}  // namespace

// From our mod: drawings made from now on belong to the planet, or no longer.
API void rd_vma_apart(int on) { g_apart.store(on != 0, std::memory_order_relaxed); }

// Our own pools with nothing in them are given up, with the empty block each of them keeps. Bytes.
API int64_t rd_vma_empty(void) {
    std::unique_lock<std::shared_mutex> alone(g_poolUse);
    std::lock_guard<std::mutex> lock(g_poolMu);
    int64_t bytes = 0;
    for (size_t i = g_pools.size(); i-- > 0;) {
        if (!g_pools[i].pool) continue;
        VmaStatistics st = {};
        vmaGetPoolStatistics(g_pools[i].allocator, g_pools[i].pool, &st);
        if (st.allocationCount) {
            if (g_pools[i].usage & DRAWING) __android_log_print(ANDROID_LOG_INFO, TAG, "%u drawings stay in the planet's blocks: %u of %u MB", st.allocationCount, (unsigned)(st.allocationBytes >> 20), (unsigned)(st.blockBytes >> 20));
            continue;
        }
        bytes += (int64_t)st.blockBytes;
        vmaDestroyPool_impl(g_pools[i].allocator, g_pools[i].pool);
        g_pools.erase(g_pools.begin() + i);
    }
    return bytes;
}

// The engine's pools: blocks of the size we want instead of its 64 MB. A pool without a fixed size may also
// give something big memory of its own, which a fixed one never does.
API VkResult vmaCreatePool(VmaAllocator allocator, const VmaPoolCreateInfo* pCreateInfo, VmaPool* pPool) {
    VmaPoolCreateInfo info = *pCreateInfo;
    bool ours = smallBlocks() && info.blockSize > BLOCK && !(info.flags & VMA_POOL_CREATE_LINEAR_ALGORITHM_BIT) && !info.pMemoryAllocateNext;
    if (ours) {
        info.maxBlockCount *= info.blockSize / BLOCK;   // 0 = any number
        info.blockSize = 0;
    }
    VkResult r = vmaCreatePool_impl(allocator, &info, pPool);
    if (r == VK_SUCCESS) {
        std::lock_guard<std::mutex> lock(g_poolMu);
        g_poolType[*pPool] = info.memoryTypeIndex;
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "a pool of memory type %u: blocks of %u MB asked for, %s (flags %u, at least %u, at most %u blocks)", info.memoryTypeIndex,
                        (unsigned)(pCreateInfo->blockSize >> 20), ours ? "smaller ones given" : "as asked", (unsigned)info.flags, (unsigned)info.minBlockCount, (unsigned)info.maxBlockCount);
    return r;
}

API void vmaDestroyPool(VmaAllocator allocator, VmaPool pool) {
    {
        std::lock_guard<std::mutex> lock(g_poolMu);
        g_poolType.erase(pool);
        for (size_t i = g_pools.size(); pool && i-- > 0;)
            if (g_pools[i].allocator == allocator && g_pools[i].wanted.pool == pool) {   // the upload buffers that belonged in it
                if (g_pools[i].pool) vmaDestroyPool_impl(allocator, g_pools[i].pool);
                g_pools.erase(g_pools.begin() + i);
            }
    }
    vmaDestroyPool_impl(allocator, pool);
}

API void vmaDestroyAllocator(VmaAllocator allocator) {
    {
        std::lock_guard<std::mutex> lock(g_poolMu);
        for (size_t i = g_pools.size(); i-- > 0;)
            if (g_pools[i].allocator == allocator) {
                if (g_pools[i].pool) vmaDestroyPool_impl(allocator, g_pools[i].pool);
                g_pools.erase(g_pools.begin() + i);
            }
    }
    vmaDestroyAllocator_impl(allocator);
}

API VkResult vmaCreateAllocator(const VmaAllocatorCreateInfo* pCreateInfo, VmaAllocator* pAllocator) {
    VmaAllocatorCreateInfo info = *pCreateInfo;
    VmaVulkanFunctions fns = {};
    // Copy only the members the game's VMA has. 3.4.0 appends vkGetPhysicalDeviceProperties2KHR after
    // vkGetMemoryWin32HandleKHR; the game's struct ends before it (27 members). Copying the whole
    // struct read one pointer past the game's table — garbage that VMA then called (RimWorld 1.7.4977,
    // the first build that passes its own table: SIGBUS at 0x100000009). The rest is fetched dynamically.
    size_t gameSize = sizeof(VmaVulkanFunctions);
#if VMA_GET_PHYSICAL_DEVICE_PROPERTIES2
    gameSize = offsetof(VmaVulkanFunctions, vkGetPhysicalDeviceProperties2KHR);
#endif
    if (info.pVulkanFunctions) memcpy(&fns, info.pVulkanFunctions, gameSize);
    if (!fns.vkGetInstanceProcAddr || !fns.vkGetDeviceProcAddr) {
        static void* vk = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        if (vk) {
            if (!fns.vkGetInstanceProcAddr)
                fns.vkGetInstanceProcAddr = (PFN_vkGetInstanceProcAddr)dlsym(vk, "vkGetInstanceProcAddr");
            if (!fns.vkGetDeviceProcAddr)
                fns.vkGetDeviceProcAddr = (PFN_vkGetDeviceProcAddr)dlsym(vk, "vkGetDeviceProcAddr");
        }
    }
    info.pVulkanFunctions = &fns;
    if (smallBlocks() && (!info.preferredLargeHeapBlockSize || info.preferredLargeHeapBlockSize > BLOCK)) info.preferredLargeHeapBlockSize = BLOCK;
    g_commitment = info.device && fns.vkGetDeviceProcAddr ? (PFN_vkGetDeviceMemoryCommitment)fns.vkGetDeviceProcAddr(info.device, "vkGetDeviceMemoryCommitment") : nullptr;
    return vmaCreateAllocator_impl(&info, pAllocator);
}

// ---- depth pictures: memory only when something is written to it ---------------------------------------
//
// A phone's graphics chip keeps depth in its own small tiles while it draws, so a depth picture that is cleared
// at the start of a pass and dropped at its end needs no memory at all. vulkan_wrapper.c makes the passes drop
// it where nothing reads it. Such pictures get "lazily allocated" memory here: the driver takes it only when a
// pass does write its depth out, so one that is read back after all still works, it just costs what it did
// before. Only for pictures that can be used for nothing but drawing into, on chips that have such memory;
// all others go the usual way. Ten depth pictures were 112 MB on a Galaxy S25, 71 MB on a moto g04 (2026-12-24).
// RIMVERSE_DEPTH_MEMORY=0 is the old way.
//
// The engine makes the depth next to each picture for the screen (3 or 4, half of all depth) so that shaders
// could read it too, but nothing in it ever does (looked up in builds 5028 and 5041). These are recognised by
// their format and exactly that pair of uses, and made for drawing only. Should a shader be given one after
// all, vulkan_wrapper.c sees it, goes on writing depth out, and leaves the file rd_depth_read: from the next
// start on they are made as asked.

namespace {

struct OnDemand { VkDevice device; VkDeviceMemory memory; VkDeviceSize bytes; };
std::mutex g_demandMu;
std::unordered_map<VmaAllocation, OnDemand> g_onDemand;
int g_depthLogged;

bool isDepth(VkFormat f) { return f >= VK_FORMAT_D16_UNORM && f <= VK_FORMAT_D32_SFLOAT_S8_UINT; }

// One of the engine's own depth pictures for the screen: asked for as "shaders may read it", which none does.
bool screenDepth(const VkImageCreateInfo* i) {
    static const bool on = [] {
        const char* e = getenv("RIMVERSE_DEPTH_STORE");
        const char* home = getenv("HOME");
        const bool read = home && access((std::string(home) + "/rd_depth_read").c_str(), F_OK) == 0;
        if (read) __android_log_print(ANDROID_LOG_INFO, TAG, "depth pictures as asked: a shader read one in an earlier start");
        return !(e && e[0] == '0') && !read;
    }();
    return on && i && !i->pNext && i->format == VK_FORMAT_D32_SFLOAT_S8_UINT && i->mipLevels == 1 && i->arrayLayers == 1
           && i->usage == (VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT);
}

// The picture in memory of that kind, or false: then the usual way.
bool depthOnDemand(VmaAllocator allocator, const VkImageCreateInfo* image, const VmaAllocationCreateInfo* wanted,
                   VkImage* out, VmaAllocation* allocation, VmaAllocationInfo* allocationInfo) {
    static const bool on = [] { const char* e = getenv("RIMVERSE_DEPTH_MEMORY"); return !(e && e[0] == '0'); }();
    if (!image || !wanted || !allocation || !isDepth(image->format)) return false;
    const VkImageUsageFlags drawing = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT;
    VkResult r = VK_ERROR_FEATURE_NOT_PRESENT;
    if (on && (image->usage & VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT) && !(image->usage & ~drawing)
        && !(wanted->flags & (VMA_ALLOCATION_CREATE_MAPPED_BIT | VMA_ALLOCATION_CREATE_CAN_ALIAS_BIT))) {
        VkImageCreateInfo i = *image;
        i.usage |= VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT;
        VmaAllocationCreateInfo a = {};
        a.usage = VMA_MEMORY_USAGE_GPU_LAZILY_ALLOCATED;
        a.flags = VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT;   // what is taken is told per piece of memory
        a.pUserData = wanted->pUserData;
        a.priority = wanted->priority;
        r = vmaCreateImage_impl(allocator, &i, &a, out, allocation, allocationInfo);
        if (r == VK_SUCCESS) {
            VmaAllocationInfo got;
            vmaGetAllocationInfo(allocator, *allocation, &got);
            VmaAllocatorInfo of;
            vmaGetAllocatorInfo(allocator, &of);
            std::lock_guard<std::mutex> lock(g_demandMu);
            g_onDemand[*allocation] = { of.device, got.deviceMemory, got.size };
        }
    }
    if (g_depthLogged < 16) {
        g_depthLogged++;
        __android_log_print(ANDROID_LOG_INFO, TAG, "depth picture %ux%u, format %d, %u samples, usage 0x%x: %s", image->extent.width, image->extent.height, (int)image->format,
                            (unsigned)image->samples, (unsigned)image->usage, r == VK_SUCCESS ? "memory only when written to" : !on ? "as asked (switched off)"
                            : r == VK_ERROR_FEATURE_NOT_PRESENT ? "as asked" : "as asked (the driver refused)");
    }
    return r == VK_SUCCESS;
}

bool isOnDemand(VmaAllocation a) {
    std::lock_guard<std::mutex> lock(g_demandMu);
    return g_onDemand.count(a) != 0;
}

void forgetOnDemand(VmaAllocation a) {
    std::lock_guard<std::mutex> lock(g_demandMu);
    g_onDemand.erase(a);
}

// How many there are, their size, and how much memory the driver has taken for them.
unsigned onDemandNow(VkDeviceSize* size, VkDeviceSize* taken) {
    std::lock_guard<std::mutex> lock(g_demandMu);
    *size = *taken = 0;
    for (const auto& e : g_onDemand) {
        VkDeviceSize now = e.second.bytes;   // all of it, if the driver can't say
        if (g_commitment) g_commitment(e.second.device, e.second.memory, &now);
        *size += e.second.bytes;
        *taken += now;
    }
    return (unsigned)g_onDemand.size();
}

}  // namespace

// ---- accounting -------------------------------------------------------------------------------------

namespace {

enum Kind { IMAGE, IMAGE_MEMORY, BUFFER, BUFFER_MEMORY, RAW, KINDS };
const char* const KIND_NAMES[KINDS] = { "images", "memory for images", "buffers", "memory for buffers", "raw memory" };

struct Rec {
    Kind kind;
    VkDeviceSize bytes;
    VkFormat format;
    uint32_t width, height, mips, layers, usage;
};

std::mutex g_mu;
std::unordered_map<VmaAllocation, Rec> g_live;
VmaAllocator g_allocator;
uint64_t g_lastLogMs, g_firstLogMs;
VkDeviceSize g_peak;                      // the most that was live at once, counted at every change
VkDeviceSize g_liveBytes, g_uploadBytes;  // now
VkDeviceSize g_topLive, g_topUploads;     // the most since the last report
VkDeviceSize g_peakUploads;
int g_bigLogged;

uint64_t nowMs() {
    timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

const char* formatName(VkFormat f) {
    switch (f) {
        case VK_FORMAT_R8_UNORM: return "R8";
        case VK_FORMAT_R8G8_UNORM: return "RG8";
        case VK_FORMAT_R8G8B8A8_UNORM: return "RGBA8";
        case VK_FORMAT_R8G8B8A8_SRGB: return "RGBA8_SRGB";
        case VK_FORMAT_B8G8R8A8_UNORM: return "BGRA8";
        case VK_FORMAT_B8G8R8A8_SRGB: return "BGRA8_SRGB";
        case VK_FORMAT_R16G16B16A16_SFLOAT: return "RGBA16F";
        case VK_FORMAT_R32G32B32A32_SFLOAT: return "RGBA32F";
        case VK_FORMAT_R32_SFLOAT: return "R32F";
        case VK_FORMAT_D32_SFLOAT: return "D32";
        case VK_FORMAT_D24_UNORM_S8_UINT: return "D24S8";
        case VK_FORMAT_D32_SFLOAT_S8_UINT: return "D32S8";
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK: case VK_FORMAT_BC1_RGBA_UNORM_BLOCK: return "BC1";
        case VK_FORMAT_BC1_RGB_SRGB_BLOCK: case VK_FORMAT_BC1_RGBA_SRGB_BLOCK: return "BC1_SRGB";
        case VK_FORMAT_BC3_UNORM_BLOCK: return "BC3";
        case VK_FORMAT_BC3_SRGB_BLOCK: return "BC3_SRGB";
        case VK_FORMAT_BC4_UNORM_BLOCK: return "BC4";
        case VK_FORMAT_BC5_UNORM_BLOCK: return "BC5";
        case VK_FORMAT_BC7_UNORM_BLOCK: return "BC7";
        case VK_FORMAT_BC7_SRGB_BLOCK: return "BC7_SRGB";
        default: return nullptr;
    }
}

// What an image is for: drawn into, written by compute, or only sampled.
const char* imageRole(uint32_t usage) {
    if (usage & (VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT)) return "target";
    if (usage & VK_IMAGE_USAGE_STORAGE_BIT) return "storage";
    return "texture";
}

const char* bufferRole(uint32_t usage) {
    if (usage & (VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT)) return "vertex/index";
    if (usage & VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT) return "uniform";
    if (usage & VK_BUFFER_USAGE_STORAGE_BUFFER_BIT) return "storage";
    if (usage & VK_BUFFER_USAGE_TRANSFER_SRC_BIT) return "staging (upload)";
    if (usage & VK_BUFFER_USAGE_TRANSFER_DST_BIT) return "readback";
    return "other";
}

unsigned mb(VkDeviceSize b) { return (unsigned)((b + (1 << 19)) >> 20); }

// Caller holds g_mu.
void summary(bool force) {
    uint64_t now = nowMs();
    // Every 5 s while the game loads, then every 30 s: it walks every live allocation, with the lock held.
    if (!g_firstLogMs) g_firstLogMs = now;
    if (!force && now - g_lastLogMs < (now - g_firstLogMs < 120000 ? 5000u : 30000u)) return;
    g_lastLogMs = now;
    VkDeviceSize kind[KINDS] = {}, total = 0;
    unsigned kindCount[KINDS] = {};
    struct Group { VkDeviceSize bytes; unsigned count, big; };
    std::map<std::string, Group> images, buffers;
    for (const auto& e : g_live) {
        const Rec& r = e.second;
        kind[r.kind] += r.bytes;
        kindCount[r.kind]++;
        total += r.bytes;
        char key[96];
        if (r.kind == IMAGE) {
            const char* n = formatName(r.format);
            if (n) snprintf(key, sizeof key, "%s %s", n, imageRole(r.usage));
            else snprintf(key, sizeof key, "fmt%d %s", (int)r.format, imageRole(r.usage));
            Group& g = images[key];
            g.bytes += r.bytes; g.count++;
            if (r.width >= 2048 || r.height >= 2048) g.big++;
        } else if (r.kind == BUFFER) {
            Group& g = buffers[bufferRole(r.usage)];
            g.bytes += r.bytes; g.count++;
        }
    }
    VkDeviceSize blocks = 0, inBlocks = 0;
    if (g_allocator) {
        VmaTotalStatistics st;
        vmaCalculateStatistics(g_allocator, &st);
        blocks = st.total.statistics.blockBytes;
        inBlocks = st.total.statistics.allocationBytes;
    }
    VkDeviceSize demandSize, demandTaken;
    const unsigned demand = onDemandNow(&demandSize, &demandTaken);
    blocks -= std::min(blocks, demandSize - std::min(demandSize, demandTaken));
    inBlocks -= std::min(inBlocks, demandSize - std::min(demandSize, demandTaken));
    __android_log_print(ANDROID_LOG_INFO, TAG,
        "live %u MB (peak %u MB); VMA blocks %u MB holding %u MB | images %u MB (%u), memory for images %u MB (%u), "
        "buffers %u MB (%u), memory for buffers %u MB (%u), raw %u MB (%u)",
        mb(total), mb(g_peak), mb(blocks), mb(inBlocks), mb(kind[IMAGE]), kindCount[IMAGE],
        mb(kind[IMAGE_MEMORY]), kindCount[IMAGE_MEMORY], mb(kind[BUFFER]), kindCount[BUFFER],
        mb(kind[BUFFER_MEMORY]), kindCount[BUFFER_MEMORY], mb(kind[RAW]), kindCount[RAW]);
    if (demand)
        __android_log_print(ANDROID_LOG_INFO, TAG, "  depth on demand: %u pictures of %u MB, %u MB of it taken (not in live)", demand, mb(demandSize), mb(demandTaken));
    static long s_fileAt;
    const bool file = rd_memfile_due(&s_fileAt);
    std::string line;
    std::vector<std::pair<VkDeviceSize, std::string>> order;
    for (const auto& g : images) order.push_back({ g.second.bytes, g.first });
    std::sort(order.rbegin(), order.rend());
    for (size_t i = 0; i < order.size() && i < 8; i++) {
        const Group& g = images[order[i].second];
        __android_log_print(ANDROID_LOG_INFO, TAG, "  images %-20s %5u MB  %5u images, %u of them 2048+",
                            order[i].second.c_str(), mb(g.bytes), g.count, g.big);
        if (file) line += (line.empty() ? "" : ", ") + order[i].second + " " + std::to_string(mb(g.bytes)) + " (" + std::to_string(g.count) + ")";
    }
    if (file)
        rd_memfile_line("graphics: live %u MB (peak %u), blocks %u holding %u; images %u: %s; buffers %u, other %u",
                        mb(total), mb(g_peak), mb(blocks), mb(inBlocks), mb(kind[IMAGE] + kind[IMAGE_MEMORY]), line.c_str(),
                        mb(kind[BUFFER] + kind[BUFFER_MEMORY]), mb(kind[RAW]));
    for (const auto& g : buffers)
        __android_log_print(ANDROID_LOG_INFO, TAG, "  buffers %-19s %5u MB  %5u buffers", g.first.c_str(), mb(g.second.bytes), g.second.count);
    // Between two of these reports a lot comes and goes while the game loads, so the highest value is counted, not sampled.
    __android_log_print(ANDROID_LOG_INFO, TAG, "  most since the last report: live %u MB, uploads %u MB | since the start: uploads %u MB",
                        mb(g_topLive), mb(g_topUploads), mb(g_peakUploads));
    g_topLive = g_liveBytes;
    g_topUploads = g_uploadBytes;
}

bool isUpload(const Rec& r) { return r.kind == BUFFER && !strcmp(bufferRole(r.usage), "staging (upload)"); }

// Caller holds g_mu.
void count(const Rec& r, bool made) {
    if (!made) {
        g_liveBytes -= r.bytes;
        if (isUpload(r)) g_uploadBytes -= r.bytes;
        return;
    }
    g_liveBytes += r.bytes;
    g_topLive = std::max(g_topLive, g_liveBytes);
    g_peak = std::max(g_peak, g_liveBytes);
    if (!isUpload(r)) return;
    g_uploadBytes += r.bytes;
    g_topUploads = std::max(g_topUploads, g_uploadBytes);
    g_peakUploads = std::max(g_peakUploads, g_uploadBytes);
}

void track(VmaAllocator allocator, VmaAllocation a, Kind kind, const VkImageCreateInfo* image, uint32_t bufferUsage) {
    if (!a) return;
    VmaAllocationInfo info;
    vmaGetAllocationInfo(allocator, a, &info);
    Rec r = {};
    r.kind = kind;
    r.bytes = isOnDemand(a) ? 0 : info.size;   // on demand: counted by what is taken, see summary()
    if (image) {
        r.format = image->format;
        r.width = image->extent.width;
        r.height = image->extent.height;
        r.mips = image->mipLevels;
        r.layers = image->arrayLayers;
        r.usage = image->usage;
    } else {
        r.usage = bufferUsage;
    }
    std::lock_guard<std::mutex> lock(g_mu);
    g_allocator = allocator;
    auto old = g_live.find(a);
    if (old != g_live.end()) count(old->second, false);
    g_live[a] = r;
    count(r, true);
    if (image && (r.width >= 4096 || r.height >= 4096) && g_bigLogged < 60) {
        g_bigLogged++;
        const char* n = formatName(r.format);
        __android_log_print(ANDROID_LOG_INFO, TAG, "big image %ux%u x%u layers, %u mips, %s (%d) %s, %u MB",
                            r.width, r.height, r.layers, r.mips, n ? n : "fmt", (int)r.format, imageRole(r.usage), mb(r.bytes));
    }
    summary(false);
}

void untrack(VmaAllocation a) {
    if (!a) return;
    forgetOnDemand(a);
    std::lock_guard<std::mutex> lock(g_mu);
    auto it = g_live.find(a);
    if (it != g_live.end()) {
        count(it->second, false);
        g_live.erase(it);
    }
    summary(false);
}

}  // namespace

API VkResult vmaCreateImage(VmaAllocator allocator, const VkImageCreateInfo* pImageCreateInfo,
                            const VmaAllocationCreateInfo* pAllocationCreateInfo, VkImage* pImage,
                            VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pAllocationCreateInfo);
    VkImageCreateInfo drawnOnly;
    if (screenDepth(pImageCreateInfo)) {
        drawnOnly = *pImageCreateInfo;
        drawnOnly.usage = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        pImageCreateInfo = &drawnOnly;
    }
    VkResult r = depthOnDemand(allocator, pImageCreateInfo, &asked, pImage, pAllocation, pAllocationInfo) ? VK_SUCCESS
               : vmaCreateImage_impl(allocator, pImageCreateInfo, &asked, pImage, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, IMAGE, pImageCreateInfo, 0);
    return r;
}

API VkResult vmaCreateDedicatedImage(VmaAllocator allocator, const VkImageCreateInfo* pImageCreateInfo,
                                     const VmaAllocationCreateInfo* pAllocationCreateInfo, void* pMemoryAllocateNext,
                                     VkImage* pImage, VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pAllocationCreateInfo);
    VkResult r = vmaCreateDedicatedImage_impl(allocator, pImageCreateInfo, &asked, pMemoryAllocateNext,
                                              pImage, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, IMAGE, pImageCreateInfo, 0);
    return r;
}

API VkResult vmaAllocateMemoryForImage(VmaAllocator allocator, VkImage image, const VmaAllocationCreateInfo* pCreateInfo,
                                       VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pCreateInfo);
    VkResult r = vmaAllocateMemoryForImage_impl(allocator, image, &asked, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, IMAGE_MEMORY, nullptr, 0);
    return r;
}

API VkResult vmaCreateBuffer(VmaAllocator allocator, const VkBufferCreateInfo* pBufferCreateInfo,
                             const VmaAllocationCreateInfo* pAllocationCreateInfo, VkBuffer* pBuffer,
                             VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pAllocationCreateInfo);
    std::shared_lock<std::shared_mutex> use(g_poolUse);
    VkResult r = VK_ERROR_UNKNOWN;
    if (VmaPool pool = uploadPool(allocator, pBufferCreateInfo, &asked)) {
        VmaAllocationCreateInfo own = asked;
        own.pool = pool;
        r = vmaCreateBuffer_impl(allocator, pBufferCreateInfo, &own, pBuffer, pAllocation, pAllocationInfo);
    }
    if (r != VK_SUCCESS) r = vmaCreateBuffer_impl(allocator, pBufferCreateInfo, &asked, pBuffer, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, BUFFER, nullptr, pBufferCreateInfo->usage);
    return r;
}

API VkResult vmaCreateBufferWithAlignment(VmaAllocator allocator, const VkBufferCreateInfo* pBufferCreateInfo,
                                          const VmaAllocationCreateInfo* pAllocationCreateInfo, VkDeviceSize minAlignment,
                                          VkBuffer* pBuffer, VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pAllocationCreateInfo);
    std::shared_lock<std::shared_mutex> use(g_poolUse);
    VkResult r = VK_ERROR_UNKNOWN;
    if (VmaPool pool = pBufferCreateInfo && (pBufferCreateInfo->usage & DRAWING) ? uploadPool(allocator, pBufferCreateInfo, &asked) : nullptr) {
        VmaAllocationCreateInfo own = asked;
        own.pool = pool;
        r = vmaCreateBufferWithAlignment_impl(allocator, pBufferCreateInfo, &own, minAlignment, pBuffer, pAllocation, pAllocationInfo);
    }
    if (r != VK_SUCCESS) r = vmaCreateBufferWithAlignment_impl(allocator, pBufferCreateInfo, &asked, minAlignment, pBuffer, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, BUFFER, nullptr, pBufferCreateInfo->usage);
    return r;
}

API VkResult vmaCreateDedicatedBuffer(VmaAllocator allocator, const VkBufferCreateInfo* pBufferCreateInfo,
                                      const VmaAllocationCreateInfo* pAllocationCreateInfo, void* pMemoryAllocateNext,
                                      VkBuffer* pBuffer, VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pAllocationCreateInfo);
    VkResult r = vmaCreateDedicatedBuffer_impl(allocator, pBufferCreateInfo, &asked, pMemoryAllocateNext,
                                               pBuffer, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, BUFFER, nullptr, pBufferCreateInfo->usage);
    return r;
}

API VkResult vmaAllocateMemoryForBuffer(VmaAllocator allocator, VkBuffer buffer, const VmaAllocationCreateInfo* pCreateInfo,
                                        VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pCreateInfo);
    VkResult r = vmaAllocateMemoryForBuffer_impl(allocator, buffer, &asked, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, BUFFER_MEMORY, nullptr, 0);
    return r;
}

API VkResult vmaAllocateMemory(VmaAllocator allocator, const VkMemoryRequirements* pVkMemoryRequirements,
                               const VmaAllocationCreateInfo* pCreateInfo, VmaAllocation* pAllocation,
                               VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pCreateInfo);
    VkResult r = vmaAllocateMemory_impl(allocator, pVkMemoryRequirements, &asked, pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, RAW, nullptr, 0);
    return r;
}

API VkResult vmaAllocateMemoryPages(VmaAllocator allocator, const VkMemoryRequirements* pVkMemoryRequirements,
                                    const VmaAllocationCreateInfo* pCreateInfo, size_t allocationCount,
                                    VmaAllocation* pAllocations, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pCreateInfo);
    return vmaAllocateMemoryPages_impl(allocator, pVkMemoryRequirements, &asked, allocationCount, pAllocations, pAllocationInfo);
}

API VkResult vmaAllocateDedicatedMemory(VmaAllocator allocator, const VkMemoryRequirements* pVkMemoryRequirements,
                                        const VmaAllocationCreateInfo* pCreateInfo, void* pMemoryAllocateNext,
                                        VmaAllocation* pAllocation, VmaAllocationInfo* pAllocationInfo) {
    const Asked asked(pCreateInfo);
    VkResult r = vmaAllocateDedicatedMemory_impl(allocator, pVkMemoryRequirements, &asked, pMemoryAllocateNext,
                                                 pAllocation, pAllocationInfo);
    if (r == VK_SUCCESS) track(allocator, *pAllocation, RAW, nullptr, 0);
    return r;
}

API void vmaDestroyImage(VmaAllocator allocator, VkImage image, VmaAllocation allocation) {
    untrack(allocation);
    vmaDestroyImage_impl(allocator, image, allocation);
}

API void vmaDestroyBuffer(VmaAllocator allocator, VkBuffer buffer, VmaAllocation allocation) {
    untrack(allocation);
    std::shared_lock<std::shared_mutex> use(g_poolUse);
    vmaDestroyBuffer_impl(allocator, buffer, allocation);
}

API void vmaFreeMemory(VmaAllocator allocator, VmaAllocation allocation) {
    untrack(allocation);
    std::shared_lock<std::shared_mutex> use(g_poolUse);
    vmaFreeMemory_impl(allocator, allocation);
}
