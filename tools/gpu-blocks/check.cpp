// Runs our libvma (app/src/main/cpp/vma) on a computer, with a software Vulkan driver, the way the game loads:
// a pool of the engine's with 64 MB blocks for everything up to 32 MB, pictures in it that stay, each with an
// upload buffer for every level that is gone a moment later, then some big pictures. Prints how much memory is
// taken from the driver and how much of it is used. See check.sh.
// The structs it passes are as long as the game's, with something else right behind them, and no two pictures or
// buffers may share a byte.
#include <stdlib.h>
#include "../../app/src/main/cpp/vma/vma.cpp"

#define OK(x) do { VkResult r_ = (x); if (r_ != VK_SUCCESS) { printf("%s: %d\n", #x, r_); exit(1); } } while (0)
#define NEED(x) do { if (!(x)) { printf("WRONG: %s\n", #x); exit(1); } } while (0)

// The game's struct: 48 bytes, and whatever the stack holds behind it.
struct Game {
    char bytes[48];
    uint64_t behind;
    explicit Game(const VmaAllocationCreateInfo& c) {
        static const uint64_t STACK[] = { 0, 0x7ffecd3b1a40, 0x7f1809e65288, ~0ull, 1, 0xffffffff00000000 };
        static unsigned turn;
        memcpy(bytes, &c, sizeof bytes);
        behind = STACK[turn++ % 6];
    }
    operator const VmaAllocationCreateInfo*() const { return (const VmaAllocationCreateInfo*)bytes; }
};

// Who has which bytes of which block.
std::map<std::pair<VkDeviceMemory, VkDeviceSize>, VkDeviceSize> g_places;
void place(const VmaAllocationInfo& i) {
    auto at = g_places.lower_bound({ i.deviceMemory, i.offset });
    if (at != g_places.end() && at->first.first == i.deviceMemory) NEED(i.offset + i.size <= at->first.second);
    if (at != g_places.begin() && (--at)->first.first == i.deviceMemory) NEED(at->first.second + at->second <= i.offset);
    g_places[{ i.deviceMemory, i.offset }] = i.size;
}
void leave(VmaAllocator a, VmaAllocation m) {
    VmaAllocationInfo i;
    vmaGetAllocationInfo(a, m, &i);
    g_places.erase({ i.deviceMemory, i.offset });
}

int main(int argc, char** argv) {
    void* lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    NEED(lib);
    auto gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vk_icdGetInstanceProcAddr");
    NEED(gipa);
    uint32_t loader = 5;   // what the Vulkan loader does first
    if (auto say = (VkResult (*)(uint32_t*))dlsym(lib, "vk_icdNegotiateLoaderICDInterfaceVersion")) say(&loader);
    VkApplicationInfo app = { VK_STRUCTURE_TYPE_APPLICATION_INFO };
    app.apiVersion = VK_API_VERSION_1_3;
    VkInstanceCreateInfo ii = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO };
    ii.pApplicationInfo = &app;
    VkInstance inst;
    OK(((PFN_vkCreateInstance)gipa(nullptr, "vkCreateInstance"))(&ii, nullptr, &inst));
    uint32_t n = 1;
    VkPhysicalDevice pd;
    ((PFN_vkEnumeratePhysicalDevices)gipa(inst, "vkEnumeratePhysicalDevices"))(inst, &n, &pd);
    float one = 1;
    VkDeviceQueueCreateInfo q = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO };
    q.queueCount = 1;
    q.pQueuePriorities = &one;
    VkDeviceCreateInfo di = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO };
    di.queueCreateInfoCount = 1;
    di.pQueueCreateInfos = &q;
    VkDevice dev;
    OK(((PFN_vkCreateDevice)gipa(inst, "vkCreateDevice"))(pd, &di, nullptr, &dev));

    VmaVulkanFunctions f = {};
    f.vkGetInstanceProcAddr = gipa;
    f.vkGetDeviceProcAddr = (PFN_vkGetDeviceProcAddr)gipa(inst, "vkGetDeviceProcAddr");
    VmaAllocatorCreateInfo ai = {};
    ai.instance = inst;
    ai.physicalDevice = pd;
    ai.device = dev;
    ai.vulkanApiVersion = VK_API_VERSION_1_3;
    ai.pVulkanFunctions = &f;
    VmaAllocator a;
    OK(vmaCreateAllocator(&ai, &a));

    VmaPoolCreateInfo pi = {};
    pi.blockSize = 64ull << 20;
    pi.priority = 1;
    VkBufferCreateInfo any = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO };
    any.size = 4096;
    any.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
    // As in GpuTextureService.RentStagingBuffer on a chip whose memory the processor can write to.
    VmaAllocationCreateInfo up = {};
    up.usage = VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE;
    up.flags = VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT;
    up.requiredFlags = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
    up.preferredFlags = up.requiredFlags | VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
    up.priority = 1;
    OK(vmaFindMemoryTypeIndexForBufferInfo(a, &any, &up, &pi.memoryTypeIndex));
    VmaPool pool;
    OK(vmaCreatePool(a, &pi, &pool));

    auto taken = [&](const char* when) {
        VmaTotalStatistics st;
        vmaCalculateStatistics(a, &st);
        printf("%-28s %4u MB taken, %4u MB used, %u blocks\n", when, mb(st.total.statistics.blockBytes), mb(st.total.statistics.allocationBytes), st.total.statistics.blockCount);
        return mb(st.total.statistics.blockBytes) - mb(st.total.statistics.allocationBytes);
    };
    struct Up { VkBuffer b; VmaAllocation m; };
    std::vector<Up> ups;
    std::vector<std::pair<VkImage, VmaAllocation>> pics;
    srand(7);
    auto upload = [&](VkDeviceSize size) {
        VkBufferCreateInfo b = any;
        b.size = size;
        VmaAllocationCreateInfo c = up;
        c.pool = size <= (32u << 20) ? pool : nullptr;
        Up u;
        VmaAllocationInfo info;
        OK(vmaCreateBuffer(a, &b, Game(c), &u.b, &u.m, &info));
        place(info);
        NEED(info.size >= size && info.memoryType == pi.memoryTypeIndex);
        void* p;
        OK(vmaMapMemory(a, u.m, &p));
        memset(p, 0x5a, size);   // the engine writes it at once
        vmaUnmapMemory(a, u.m);
        ups.push_back(u);
    };
    auto picture = [&](uint32_t w, uint32_t h) {
        VkImageCreateInfo im = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
        im.imageType = VK_IMAGE_TYPE_2D;
        im.format = VK_FORMAT_R8G8B8A8_UNORM;
        im.extent = { w, h, 1 };
        im.arrayLayers = 1;
        im.samples = VK_SAMPLE_COUNT_1_BIT;
        im.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        while (im.mipLevels < 4 && (w >> im.mipLevels) && (h >> im.mipLevels)) im.mipLevels++;
        VmaAllocationCreateInfo c = {};
        c.usage = VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE;
        c.requiredFlags = c.preferredFlags = VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
        c.priority = 1;
        c.pool = (VkDeviceSize)w * h * 4 < (24u << 20) ? pool : nullptr;
        VkImage p;
        VmaAllocation m;
        VmaAllocationInfo info;
        OK(vmaCreateImage(a, &im, Game(c), &p, &m, &info));
        place(info);
        pics.push_back({ p, m });
        for (uint32_t l = 0; l < im.mipLevels; l++) upload((VkDeviceSize)(w >> l) * (h >> l) * 4);
    };
    unsigned most = 0;
    for (int i = 0; i < 4000; i++) {
        picture(64u << (rand() % 4), 64u << (rand() % 4));
        if (i % 900 == 0) picture(2048, 2048);
        if (i % 700 == 699) {   // a frame ends: the uploads are done
            most = std::max(most, taken("  loading"));
            for (Up& u : ups) leave(a, u.m), vmaDestroyBuffer(a, u.b, u.m);
            ups.clear();
        }
    }
    upload(40u << 20);   // too big for the upload blocks: the usual way
    for (Up& u : ups) leave(a, u.m), vmaDestroyBuffer(a, u.b, u.m);
    ups.clear();
    unsigned empty = taken("loaded");
    // The planet is opened, buttons and drawings of the map are made in between, and it is closed again: only what belongs to it may
    // have been in its blocks, and all of them go back.
    auto drawing = [&](VkDeviceSize size, std::vector<Up>& to) {
        VkBufferCreateInfo b = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO };
        b.size = size;
        b.usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT | (to.size() % 2 ? VK_BUFFER_USAGE_INDEX_BUFFER_BIT : VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
        VmaAllocationCreateInfo c = {};
        c.usage = VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE;
        c.priority = 1;
        c.pool = pool;
        Up u;
        VmaAllocationInfo info;
        OK(vmaCreateBuffer(a, &b, Game(c), &u.b, &u.m, &info));
        place(info);
        to.push_back(u);
    };
    std::vector<Up> planet, rest;
    auto blocks = [&] { VmaTotalStatistics st; vmaCalculateStatistics(a, &st); return st.total.statistics.blockBytes; };
    for (int i = 0; i < 600; i++) drawing(2000 + rand() % 200000, rest);
    rd_vma_empty();                                     // the empty upload block, so that it doesn't count below
    VkDeviceSize before = blocks();
    rd_vma_apart(1);
    for (int i = 0; i < 700; i++) drawing(16384 + rand() % 160000, planet), drawing(500 + rand() % 9000, rest);
    rd_vma_apart(0);
    taken("planet open");
    for (Up& u : planet) leave(a, u.m), vmaDestroyBuffer(a, u.b, u.m);
    rd_vma_empty();
    taken("planet closed");
    if (smallBlocks()) NEED(blocks() <= before + (16u << 20));   // the buttons may have needed one
    for (Up& u : rest) leave(a, u.m), vmaDestroyBuffer(a, u.b, u.m);
    for (auto& p : pics) leave(a, p.second), vmaDestroyImage(a, p.first, p.second);
    taken("all gone");
    vmaDestroyPool(a, pool);
    vmaDestroyAllocator(a);
    printf("EMPTY %u\n", empty);
}
