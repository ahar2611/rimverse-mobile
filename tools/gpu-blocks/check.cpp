// Runs our libvma (app/src/main/cpp/vma) on a computer, with a software Vulkan driver, the way the game loads:
// pictures that stay, each with an upload buffer that is gone a moment later. Prints how much memory is taken
// from the driver and how much of it is used. See check.sh.
#include <stdlib.h>
#include "../../app/src/main/cpp/vma/vma.cpp"

#define OK(x) do { VkResult r_ = (x); if (r_ != VK_SUCCESS) { printf("%s: %d\n", #x, r_); exit(1); } } while (0)
#define NEED(x) do { if (!(x)) { printf("WRONG: %s\n", #x); exit(1); } } while (0)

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
        VkBufferCreateInfo b = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO };
        b.size = size;
        b.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
        VmaAllocationCreateInfo c = {};
        c.usage = VMA_MEMORY_USAGE_AUTO;
        c.flags = VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT | VMA_ALLOCATION_CREATE_MAPPED_BIT;
        Up u;
        VmaAllocationInfo info;
        OK(vmaCreateBuffer(a, &b, &c, &u.b, &u.m, &info));
        NEED(info.pMappedData && info.size >= size);
        memset(info.pMappedData, 0x5a, size);   // the engine writes it at once
        ups.push_back(u);
    };
    unsigned most = 0;
    for (int i = 0; i < 4000; i++) {
        uint32_t w = 64u << (rand() % 4), h = 64u << (rand() % 4);
        VkImageCreateInfo im = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
        im.imageType = VK_IMAGE_TYPE_2D;
        im.format = VK_FORMAT_R8G8B8A8_UNORM;
        im.extent = { w, h, 1 };
        im.mipLevels = im.arrayLayers = 1;
        im.samples = VK_SAMPLE_COUNT_1_BIT;
        im.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        VmaAllocationCreateInfo c = {};
        c.usage = VMA_MEMORY_USAGE_AUTO;
        VkImage p;
        VmaAllocation m;
        OK(vmaCreateImage(a, &im, &c, &p, &m, nullptr));
        pics.push_back({ p, m });
        upload((VkDeviceSize)w * h * 4);
        if (i % 700 == 699) {   // a frame ends: the uploads are done
            most = std::max(most, taken("  loading"));
            for (Up& u : ups) vmaDestroyBuffer(a, u.b, u.m);
            ups.clear();
        }
    }
    upload(40u << 20);   // too big for the upload blocks: the usual way
    for (Up& u : ups) vmaDestroyBuffer(a, u.b, u.m);
    ups.clear();
    unsigned empty = taken("loaded");
    for (auto& p : pics) vmaDestroyImage(a, p.first, p.second);
    taken("all gone");
    vmaDestroyAllocator(a);
    printf("EMPTY %u\n", empty);
}
