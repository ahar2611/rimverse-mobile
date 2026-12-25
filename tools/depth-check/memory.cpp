// Checks the part of our libvma that gives depth pictures memory on demand, with a software Vulkan driver to which
// a kind of memory is added that is only taken when written to, as phones have it (NO_SUCH_MEMORY=1: without).
// See check.sh.
#include <stdlib.h>
#include <set>
#include "../../app/src/main/cpp/vma/vma.cpp"

#define OK(x) do { VkResult r_ = (x); if (r_ != VK_SUCCESS) { printf("WRONG: %s: %d\n", #x, r_); exit(1); } } while (0)
#define NEED(x) do { if (!(x)) { printf("WRONG: %s (line %d)\n", #x, __LINE__); exit(1); } } while (0)

static PFN_vkGetInstanceProcAddr real_gipa;
static PFN_vkGetDeviceProcAddr real_gdpa;
static VkInstance g_inst;
static uint32_t g_lazy = ~0u;                  // its number
static std::set<VkImage> g_transient;
static VkImageUsageFlags g_usage;              // what the last picture was made for, without "transient"
static std::set<VkDeviceMemory> g_lazyMem;

static void addType(VkPhysicalDeviceMemoryProperties* p) {
    if (getenv("NO_SUCH_MEMORY")) return;
    g_lazy = p->memoryTypeCount++;
    p->memoryTypes[g_lazy] = { VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT | VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT, 0 };
}
static void VKAPI_CALL props(VkPhysicalDevice d, VkPhysicalDeviceMemoryProperties* p) {
    ((PFN_vkGetPhysicalDeviceMemoryProperties)real_gipa(g_inst, "vkGetPhysicalDeviceMemoryProperties"))(d, p); addType(p);
}
static void VKAPI_CALL props2(VkPhysicalDevice d, VkPhysicalDeviceMemoryProperties2* p) {
    ((PFN_vkGetPhysicalDeviceMemoryProperties2)real_gipa(g_inst, "vkGetPhysicalDeviceMemoryProperties2"))(d, p); addType(&p->memoryProperties);
}
template <class F> static F of(VkDevice d, const char* n) { return (F)real_gdpa(d, n); }
static VkResult VKAPI_CALL createImage(VkDevice d, const VkImageCreateInfo* i, const VkAllocationCallbacks* a, VkImage* o) {
    if (i->usage & VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT)
        NEED(!(i->usage & ~(VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT | VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT)));
    g_usage = i->usage & ~VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT;
    VkResult r = of<PFN_vkCreateImage>(d, "vkCreateImage")(d, i, a, o);
    if (r == VK_SUCCESS && (i->usage & VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT)) g_transient.insert(*o);
    return r;
}
static void VKAPI_CALL destroyImage(VkDevice d, VkImage i, const VkAllocationCallbacks* a) { g_transient.erase(i); of<PFN_vkDestroyImage>(d, "vkDestroyImage")(d, i, a); }
static void VKAPI_CALL needs2(VkDevice d, const VkImageMemoryRequirementsInfo2* i, VkMemoryRequirements2* o) {
    of<PFN_vkGetImageMemoryRequirements2>(d, "vkGetImageMemoryRequirements2")(d, i, o);
    if (g_lazy != ~0u && g_transient.count(i->image)) o->memoryRequirements.memoryTypeBits |= 1u << g_lazy;
}
static VkResult VKAPI_CALL allocate(VkDevice d, const VkMemoryAllocateInfo* i, const VkAllocationCallbacks* a, VkDeviceMemory* o) {
    VkMemoryAllocateInfo c = *i;
    bool lazy = c.memoryTypeIndex == g_lazy;
    if (lazy) c.memoryTypeIndex = 0;
    VkResult r = of<PFN_vkAllocateMemory>(d, "vkAllocateMemory")(d, &c, a, o);
    if (r == VK_SUCCESS && lazy) g_lazyMem.insert(*o);
    return r;
}
static void VKAPI_CALL release(VkDevice d, VkDeviceMemory m, const VkAllocationCallbacks* a) { g_lazyMem.erase(m); of<PFN_vkFreeMemory>(d, "vkFreeMemory")(d, m, a); }
static void VKAPI_CALL commitment(VkDevice, VkDeviceMemory m, VkDeviceSize* o) { NEED(g_lazyMem.count(m)); *o = 1 << 20; }

static PFN_vkVoidFunction ours(const char* n) {
    static const struct { const char* n; void* f; } all[] = {
        { "vkGetPhysicalDeviceMemoryProperties", (void*)props }, { "vkGetPhysicalDeviceMemoryProperties2", (void*)props2 }, { "vkGetPhysicalDeviceMemoryProperties2KHR", (void*)props2 },
        { "vkCreateImage", (void*)createImage }, { "vkDestroyImage", (void*)destroyImage },
        { "vkGetImageMemoryRequirements2", (void*)needs2 }, { "vkGetImageMemoryRequirements2KHR", (void*)needs2 },
        { "vkAllocateMemory", (void*)allocate }, { "vkFreeMemory", (void*)release }, { "vkGetDeviceMemoryCommitment", (void*)commitment } };
    for (auto& e : all) if (!strcmp(e.n, n)) return (PFN_vkVoidFunction)e.f;
    return nullptr;
}
static PFN_vkVoidFunction VKAPI_CALL gdpa(VkDevice d, const char* n) { auto f = ours(n); return f ? f : real_gdpa(d, n); }
static PFN_vkVoidFunction VKAPI_CALL gipa(VkInstance i, const char* n) {
    if (!strcmp(n, "vkGetDeviceProcAddr")) return (PFN_vkVoidFunction)gdpa;
    auto f = ours(n);
    return f ? f : real_gipa(i, n);
}

int main(int, char** argv) {
    void* lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    NEED(lib);
    real_gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vk_icdGetInstanceProcAddr");
    uint32_t loader = 5;
    if (auto say = (VkResult (*)(uint32_t*))dlsym(lib, "vk_icdNegotiateLoaderICDInterfaceVersion")) say(&loader);
    VkApplicationInfo app = { VK_STRUCTURE_TYPE_APPLICATION_INFO };
    app.apiVersion = VK_API_VERSION_1_3;
    VkInstanceCreateInfo ii = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO };
    ii.pApplicationInfo = &app;
    OK(((PFN_vkCreateInstance)real_gipa(nullptr, "vkCreateInstance"))(&ii, nullptr, &g_inst));
    real_gdpa = (PFN_vkGetDeviceProcAddr)real_gipa(g_inst, "vkGetDeviceProcAddr");
    uint32_t n = 1;
    VkPhysicalDevice pd;
    ((PFN_vkEnumeratePhysicalDevices)real_gipa(g_inst, "vkEnumeratePhysicalDevices"))(g_inst, &n, &pd);
    float one = 1;
    VkDeviceQueueCreateInfo q = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO };
    q.queueCount = 1;
    q.pQueuePriorities = &one;
    VkDeviceCreateInfo di = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO };
    di.queueCreateInfoCount = 1;
    di.pQueueCreateInfos = &q;
    VkDevice dev;
    OK(((PFN_vkCreateDevice)real_gipa(g_inst, "vkCreateDevice"))(pd, &di, nullptr, &dev));
    VmaVulkanFunctions f = {};
    f.vkGetInstanceProcAddr = gipa;
    f.vkGetDeviceProcAddr = gdpa;
    VmaAllocatorCreateInfo ai = {};
    ai.instance = g_inst;
    ai.physicalDevice = pd;
    ai.device = dev;
    ai.vulkanApiVersion = VK_API_VERSION_1_3;
    ai.pVulkanFunctions = &f;
    VmaAllocator a;
    OK(vmaCreateAllocator(&ai, &a));

    const char* off = getenv("RIMVERSE_DEPTH_MEMORY");
    const bool expect = !getenv("NO_SUCH_MEMORY") && !off;
    const bool asAsked = getenv("RIMVERSE_DEPTH_STORE") || !access((std::string(getenv("HOME")) + "/rd_depth_read").c_str(), F_OK);
    // A pool like the engine's: it must not end up with our pictures.
    VmaPoolCreateInfo pi = {};
    pi.blockSize = 64ull << 20;
    VmaPool pool;
    OK(vmaCreatePool(a, &pi, &pool));
    struct Pic { VkImage i; VmaAllocation m; bool lazy; };
    std::vector<Pic> pics;
    int lazies = 0;
    srand(3);
    for (int step = 0; step < 3000; step++) {
        if (pics.size() > 30 || (!pics.empty() && rand() % 3 == 0)) {
            size_t k = rand() % pics.size();
            if (pics[k].lazy) lazies--;
            vmaDestroyImage(a, pics[k].i, pics[k].m);
            pics.erase(pics.begin() + k);
        } else {
            int kind = rand() % 4;   // depth only drawn into, the screen's (shaders could read it), colour, depth shaders do read
            VkImageCreateInfo im = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
            im.imageType = VK_IMAGE_TYPE_2D;
            im.format = kind == 2 ? VK_FORMAT_R8G8B8A8_UNORM : VK_FORMAT_D32_SFLOAT_S8_UINT;
            im.extent = { 256u << (rand() % 3), 256, 1 };
            im.arrayLayers = im.mipLevels = 1;
            im.samples = VK_SAMPLE_COUNT_1_BIT;
            im.usage = kind == 2 ? VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT
                     : VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | (kind ? VK_IMAGE_USAGE_SAMPLED_BIT : 0) | (kind == 3 ? VK_IMAGE_USAGE_TRANSFER_SRC_BIT : 0);
            VmaAllocationCreateInfo c = {};
            c.usage = VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE;
            c.requiredFlags = VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
            c.pool = rand() % 2 ? pool : nullptr;
            Pic p;
            VmaAllocationInfo info;
            OK(vmaCreateImage(a, &im, &c, &p.i, &p.m, &info));
            p.lazy = g_lazy != ~0u && info.memoryType == g_lazy;
            NEED(p.lazy == (expect && (kind == 0 || (kind == 1 && !asAsked))));
            NEED(g_usage == (kind == 0 || (kind == 1 && !asAsked) ? (VkImageUsageFlags)VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : im.usage));
            NEED((g_transient.count(p.i) != 0) == p.lazy);
            NEED(info.deviceMemory && info.size);
            if (p.lazy) lazies++;
            pics.push_back(p);
        }
        VkDeviceSize size, taken;
        NEED((int)onDemandNow(&size, &taken) == lazies && (int)g_lazyMem.size() == lazies && taken == (VkDeviceSize)lazies << 20);
        VkDeviceSize live = 0;
        for (const auto& e : g_live) live += e.second.bytes;
        NEED(live == g_liveBytes && g_live.size() == pics.size());
    }
    { std::lock_guard<std::mutex> lock(g_mu); summary(true); }
    for (Pic& p : pics) vmaDestroyImage(a, p.i, p.m);
    NEED(g_onDemand.empty() && g_lazyMem.empty() && g_transient.empty() && !g_liveBytes);
    vmaDestroyPool(a, pool);
    vmaDestroyAllocator(a);
    printf("memory: %s\n", asAsked && expect ? "depth asked for as only drawn into is on demand, the screen's as before" : expect ? "depth that is only drawn into is on demand, the rest as before" : off ? "switched off, all as before" : "no such memory, all as before");
}
