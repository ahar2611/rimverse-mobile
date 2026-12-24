// Checks the part of vulkan_wrapper.c that serves copies out of a picture whose biggest level was left out: the
// wrapper is built in here over SwiftShader, a graphics chip in software. Compressed pictures with a colour for every
// quarter go through the ways the engine can copy them (whole, a part, one texel, upside down; old and new command;
// made ready level by level or all at once) and the result is read back. See check.sh.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>
static void* driver(void) { return dlopen(getenv("DRIVER"), RTLD_NOW); }
#define dlopen(path, how) driver()
#include "../../app/src/main/cpp/vulkan_wrapper/vulkan_wrapper.c"
#undef dlopen
uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count, int astc) { return 0; }

static VkInstance inst; static VkDevice dev; static VkPhysicalDevice gpu; static VkQueue queue; static VkCommandBuffer cb;
static unsigned bad, checked;
#define I(n) PFN_vk##n n = (PFN_vk##n)vkGetInstanceProcAddr(inst, "vk" #n)
#define OK(x) do { VkResult r_ = (x); if (r_) { printf("WRONG: %s = %d\n", #x, r_); exit(1); } } while (0)

static uint32_t memory_type(uint32_t bits, VkMemoryPropertyFlags want) {
    I(GetPhysicalDeviceMemoryProperties);
    VkPhysicalDeviceMemoryProperties p; GetPhysicalDeviceMemoryProperties(gpu, &p);
    for (uint32_t i = 0; i < p.memoryTypeCount; i++) if (bits >> i & 1 && (p.memoryTypes[i].propertyFlags & want) == want) return i;
    printf("WRONG: no memory\n"); exit(1);
}
static VkBuffer buffer(VkDeviceSize size, void** at) {
    I(CreateBuffer); I(GetBufferMemoryRequirements); I(AllocateMemory); I(BindBufferMemory); I(MapMemory);
    VkBufferCreateInfo i = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = size, .usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT };
    VkBuffer b; OK(CreateBuffer(dev, &i, NULL, &b));
    VkMemoryRequirements q; GetBufferMemoryRequirements(dev, b, &q);
    VkMemoryAllocateInfo a = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = q.size, .memoryTypeIndex = memory_type(q.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) };
    VkDeviceMemory m; OK(AllocateMemory(dev, &a, NULL, &m)); OK(BindBufferMemory(dev, b, m, 0)); OK(MapMemory(dev, m, 0, VK_WHOLE_SIZE, 0, at));
    return b;
}
static VkImage image(VkFormat f, uint32_t w, uint32_t h, uint32_t mips, VkImageUsageFlags use) {
    I(CreateImage); I(GetImageMemoryRequirements); I(AllocateMemory); I(BindImageMemory);
    VkImageCreateInfo i = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D, .format = f, .extent = { w, h, 1 }, .mipLevels = mips, .arrayLayers = 1, .samples = 1, .usage = use };
    VkImage im; OK(CreateImage(dev, &i, NULL, &im));
    VkMemoryRequirements q; GetImageMemoryRequirements(dev, im, &q);
    VkMemoryAllocateInfo a = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = q.size, .memoryTypeIndex = memory_type(q.memoryTypeBits, 0) };
    VkDeviceMemory m; OK(AllocateMemory(dev, &a, NULL, &m)); OK(BindImageMemory(dev, im, m, 0));
    return im;
}
static void begin(void) {
    I(BeginCommandBuffer);
    VkCommandBufferBeginInfo b = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO }; OK(BeginCommandBuffer(cb, &b));
}
static void run(void) {
    I(EndCommandBuffer); I(QueueSubmit); I(QueueWaitIdle); I(ResetCommandBuffer);
    OK(EndCommandBuffer(cb));
    VkSubmitInfo s = { VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cb };
    OK(QueueSubmit(queue, 1, &s, VK_NULL_HANDLE)); OK(QueueWaitIdle(queue)); OK(ResetCommandBuffer(cb, 0));
}
static void turn(VkImage im, uint32_t from, uint32_t levels, VkImageLayout was, VkImageLayout is, int newer) {
    VkImageSubresourceRange r = { VK_IMAGE_ASPECT_COLOR_BIT, from, levels, 0, 1 };
    if (newer) {
        I(CmdPipelineBarrier2);
        VkImageMemoryBarrier2 b = { VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2, .srcStageMask = VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, .srcAccessMask = VK_ACCESS_2_MEMORY_WRITE_BIT,
            .dstStageMask = VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, .dstAccessMask = VK_ACCESS_2_MEMORY_READ_BIT, .oldLayout = was, .newLayout = is, .image = im, .subresourceRange = r };
        VkDependencyInfo d = { VK_STRUCTURE_TYPE_DEPENDENCY_INFO, .imageMemoryBarrierCount = 1, .pImageMemoryBarriers = &b };
        CmdPipelineBarrier2(cb, &d);
    } else {
        I(CmdPipelineBarrier);
        VkImageMemoryBarrier b = { VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT, .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT, .oldLayout = was, .newLayout = is, .image = im, .subresourceRange = r };
        CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL, 1, &b);
    }
}

// BC1, one colour for each quarter: red, green, blue, white (565)
static const uint16_t colour[4] = { 0xF800, 0x07E0, 0x001F, 0xFFFF };
static const uint32_t rgba[4] = { 0xFF0000FF, 0xFF00FF00, 0xFFFF0000, 0xFFFFFFFF };

static VkImage picture(uint32_t w, uint32_t h, uint32_t mips, int newer) {
    VkImage im = image(VK_FORMAT_BC1_RGBA_UNORM_BLOCK, w, h, mips, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
    void* at; VkBuffer b = buffer((VkDeviceSize)(w / 4 + 1) * (h / 4 + 1) * 8 * 2 + 4096, &at);
    VkBufferImageCopy c[16]; VkDeviceSize off = 0;
    for (uint32_t m = 0; m < mips; m++) {
        uint32_t mw = w >> m ? w >> m : 1, mh = h >> m ? h >> m : 1, bw = (mw + 3) / 4, bh = (mh + 3) / 4;
        c[m] = (VkBufferImageCopy){ off, 0, 0, { VK_IMAGE_ASPECT_COLOR_BIT, m, 0, 1 }, { 0, 0, 0 }, { mw, mh, 1 } };
        for (uint32_t y = 0; y < bh; y++) for (uint32_t x = 0; x < bw; x++) {
            uint16_t v = colour[(y * 2 >= bh) * 2 + (x * 2 >= bw)], block[4] = { v, v, 0, 0 };
            memcpy((char*)at + off + (y * bw + x) * 8, block, 8);
        }
        off += (VkDeviceSize)bw * bh * 8;
    }
    I(CmdCopyBufferToImage);
    begin();
    turn(im, 0, VK_REMAINING_MIP_LEVELS, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, newer);
    CmdCopyBufferToImage(cb, b, im, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, mips, c);
    turn(im, 0, VK_REMAINING_MIP_LEVELS, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, newer);
    run();
    return im;
}

// Copies the part a..b of a level into a 64x64 target and looks at the middle of its four quarters.
static void copy(const char* what, VkImage im, uint32_t level, VkOffset3D a, VkOffset3D b, const int want[4], int newer, int alone) {
    static VkBuffer back; static uint32_t* seen;
    if (!back) back = buffer(64 * 64 * 4, (void**)&seen);
    memset(seen, 0, 64 * 64 * 4);
    VkImage to = image(VK_FORMAT_R8G8B8A8_UNORM, 64, 64, 1, VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT);
    const uint32_t from = alone ? level : 0, levels = alone ? 1 : VK_REMAINING_MIP_LEVELS;
    begin();
    turn(im, from, levels, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, newer);
    turn(to, 0, 1, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, newer);
    if (newer) {
        I(CmdBlitImage2);
        VkImageBlit2 r = { VK_STRUCTURE_TYPE_IMAGE_BLIT_2, NULL, { VK_IMAGE_ASPECT_COLOR_BIT, level, 0, 1 }, { a, b }, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, { { 0, 0, 0 }, { 64, 64, 1 } } };
        VkBlitImageInfo2 i = { VK_STRUCTURE_TYPE_BLIT_IMAGE_INFO_2, NULL, im, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &r, VK_FILTER_LINEAR };
        CmdBlitImage2(cb, &i);
    } else {
        I(CmdBlitImage);
        VkImageBlit r = { { VK_IMAGE_ASPECT_COLOR_BIT, level, 0, 1 }, { a, b }, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, { { 0, 0, 0 }, { 64, 64, 1 } } };
        CmdBlitImage(cb, im, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &r, VK_FILTER_LINEAR);
    }
    turn(im, from, levels, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, newer);
    turn(to, 0, 1, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, newer);
    I(CmdCopyImageToBuffer);
    VkBufferImageCopy c = { 0, 0, 0, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, { 0, 0, 0 }, { 64, 64, 1 } };
    CmdCopyImageToBuffer(cb, to, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, back, 1, &c);
    run();
    for (int q = 0; q < 4; q++) {
        uint32_t got = seen[(q / 2 * 32 + 16) * 64 + q % 2 * 32 + 16];
        checked++;
        if (got != rgba[want[q]]) { printf("WRONG: %s, %s command, %s: quarter %d is %08x, not %08x\n", what, newer ? "new" : "old", alone ? "level alone" : "all levels", q, got, rgba[want[q]]); bad++; }
    }
    I(DestroyImage); DestroyImage(dev, to, NULL);
}

int main(void) {
    VkApplicationInfo app = { VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_3 };
    VkInstanceCreateInfo ii = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
    { I(CreateInstance); OK(CreateInstance(&ii, NULL, &inst)); }
    I(EnumeratePhysicalDevices); I(CreateDevice); I(GetDeviceQueue); I(CreateCommandPool); I(AllocateCommandBuffers);
    uint32_t one = 1; EnumeratePhysicalDevices(inst, &one, &gpu);
    float p = 1; VkDeviceQueueCreateInfo q = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &p };
    VkPhysicalDeviceVulkan13Features f13 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES, .synchronization2 = VK_TRUE };
    VkPhysicalDeviceFeatures f = { .textureCompressionBC = VK_TRUE };
    VkDeviceCreateInfo di = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, &f13, .queueCreateInfoCount = 1, .pQueueCreateInfos = &q, .pEnabledFeatures = &f };
    OK(CreateDevice(gpu, &di, NULL, &dev)); GetDeviceQueue(dev, 0, 0, &queue);
    VkCommandPoolCreateInfo ci = { VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT }; VkCommandPool pool; OK(CreateCommandPool(dev, &ci, NULL, &pool));
    VkCommandBufferAllocateInfo ai = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool, .commandBufferCount = 1 }; OK(AllocateCommandBuffers(dev, &ai, &cb));

    static const struct { uint32_t w, h; } size[] = { { 4096, 4096 }, { 2048, 1024 }, { 3001, 2053 }, { 512, 512 } };   // the last one is not made smaller
    for (int k = 0; k < 4; k++) for (int newer = 0; newer < 2; newer++) {
        const int w = size[k].w, h = size[k].h;
        uint32_t mips = 1; while (w >> mips || h >> mips) mips++;
        VkImage im = picture(w, h, mips, newer);
        for (int alone = 0; alone < 2; alone++) {
            copy("whole", im, 0, (VkOffset3D){ 0, 0, 0 }, (VkOffset3D){ w, h, 1 }, (int[]){ 0, 1, 2, 3 }, newer, alone);
            copy("upside down", im, 0, (VkOffset3D){ 0, h, 0 }, (VkOffset3D){ w, 0, 1 }, (int[]){ 2, 3, 0, 1 }, newer, alone);
            copy("the right half", im, 0, (VkOffset3D){ w / 2 + 8, 0, 0 }, (VkOffset3D){ w, h, 1 }, (int[]){ 1, 1, 3, 3 }, newer, alone);
            copy("the last texel", im, 0, (VkOffset3D){ w - 1, h - 1, 0 }, (VkOffset3D){ w, h, 1 }, (int[]){ 3, 3, 3, 3 }, newer, alone);
            copy("the first texel", im, 0, (VkOffset3D){ 0, 0, 0 }, (VkOffset3D){ 1, 1, 1 }, (int[]){ 0, 0, 0, 0 }, newer, alone);
            copy("level 1", im, 1, (VkOffset3D){ 0, 0, 0 }, (VkOffset3D){ w / 2, h / 2, 1 }, (int[]){ 0, 1, 2, 3 }, newer, alone);
        }
    }
    printf("%u quarters looked at, %u wrong; %u pictures made smaller, %u copies served from the next level\n", checked, bad, g_shrinkCount, g_shrinkBlits);
    return bad != 0;
}
