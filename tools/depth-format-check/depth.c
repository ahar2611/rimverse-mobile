// Checks the part of vulkan_wrapper.c for chips without D32_SFLOAT_S8_UINT: the wrapper is built in here over a
// software driver that can be told to lack a format (MISSING=130). The engine's side asks for D32_SFLOAT_S8_UINT as
// the engine does, draws three quads that need the depth and the stencil test, with the old and the new kind of
// render pass, and looks at the picture. The driver's side fails on a format it lacks, where the tablet's driver
// crashed, and notes which one it was given (WANT). See check.sh.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>
static void* driver_symbol(const char* name);
#define dlopen(path, how) ((void*)1)
#define dlsym(lib, name) driver_symbol(name)
#include "../../app/src/main/cpp/vulkan_wrapper/vulkan_wrapper.c"
#undef dlopen
#undef dlsym
uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count, int astc) { return 0; }

static unsigned bad;
static int want, missing, seen[200];
#define WRONG(...) do { printf("WRONG: " __VA_ARGS__); putchar('\n'); bad++; } while (0)

// ---- the driver, without the missing format ----
static PFN_vkGetInstanceProcAddr d_proc; static PFN_vkGetDeviceProcAddr d_dproc; static VkInstance d_inst; static VkDevice d_dev;
#define D(n) ((PFN_vk##n)d_proc(d_inst, "vk" #n))
static VkResult given(VkFormat f, const char* where) {
    if (f != VK_FORMAT_D24_UNORM_S8_UINT && f != VK_FORMAT_D32_SFLOAT_S8_UINT) return VK_SUCCESS;
    seen[f]++;
    if (f == missing) { WRONG("%s in format %d, which the chip lacks", where, f); return VK_ERROR_FORMAT_NOT_SUPPORTED; }
    return VK_SUCCESS;
}
static VkResult VKAPI_CALL m_instance(const VkInstanceCreateInfo* i, const VkAllocationCallbacks* a, VkInstance* o) {
    VkResult r = ((PFN_vkCreateInstance)d_proc(NULL, "vkCreateInstance"))(i, a, o); d_inst = *o; return r;
}
static void VKAPI_CALL m_props(VkPhysicalDevice g, VkFormat f, VkFormatProperties* p) { if (f == missing) memset(p, 0, sizeof *p); else D(GetPhysicalDeviceFormatProperties)(g, f, p); }
static VkResult VKAPI_CALL m_image(VkDevice d, const VkImageCreateInfo* i, const VkAllocationCallbacks* a, VkImage* o) { VkResult r = given(i->format, "image"); return r ? r : D(CreateImage)(d, i, a, o); }
static VkResult VKAPI_CALL m_view(VkDevice d, const VkImageViewCreateInfo* i, const VkAllocationCallbacks* a, VkImageView* o) { VkResult r = given(i->format, "view"); return r ? r : D(CreateImageView)(d, i, a, o); }
static VkResult VKAPI_CALL m_pass(VkDevice d, const VkRenderPassCreateInfo* i, const VkAllocationCallbacks* a, VkRenderPass* o) {
    for (uint32_t k = 0; k < i->attachmentCount; k++) { VkResult r = given(i->pAttachments[k].format, "pass"); if (r) return r; }
    return D(CreateRenderPass)(d, i, a, o);
}
static VkResult VKAPI_CALL m_pass2(VkDevice d, const VkRenderPassCreateInfo2* i, const VkAllocationCallbacks* a, VkRenderPass* o) {
    for (uint32_t k = 0; k < i->attachmentCount; k++) { VkResult r = given(i->pAttachments[k].format, "new pass"); if (r) return r; }
    return D(CreateRenderPass2)(d, i, a, o);
}
static PFN_vkVoidFunction VKAPI_CALL m_proc(void* owner, const char* n) {
    static const struct { const char* n; void* f; } mine[] = {
        { "vkCreateInstance", m_instance }, { "vkGetPhysicalDeviceFormatProperties", m_props }, { "vkCreateImage", m_image }, { "vkCreateImageView", m_view },
        { "vkCreateRenderPass", m_pass }, { "vkCreateRenderPass2", m_pass2 }, { "vkGetInstanceProcAddr", m_proc }, { "vkGetDeviceProcAddr", m_proc } };
    for (unsigned k = 0; k < sizeof mine / sizeof *mine; k++) if (!strcmp(mine[k].n, n)) return (PFN_vkVoidFunction)mine[k].f;
    return d_proc(d_inst, n);
}
static void* driver_symbol(const char* name) {
    if (!d_proc) {
        void* lib = dlopen(getenv("DRIVER"), RTLD_NOW);
        d_proc = lib ? (PFN_vkGetInstanceProcAddr)dlsym(lib, "vk_icdGetInstanceProcAddr") : NULL;
        if (!d_proc) { printf("no driver: %s\n", dlerror()); exit(2); }
    }
    return (void*)m_proc(NULL, name);
}

// ---- the engine ----
static VkInstance inst; static VkDevice dev; static VkPhysicalDevice gpu;
#define I(n) ((PFN_vk##n)vkGetInstanceProcAddr(inst, "vk" #n))
#define OK(x) do { VkResult r_ = (x); if (r_) { WRONG("%.60s = %d", #x, r_); exit(1); } } while (0)
enum { W = 64 };

static VkDeviceMemory memory(VkMemoryRequirements q, VkMemoryPropertyFlags how) {
    VkPhysicalDeviceMemoryProperties p; I(GetPhysicalDeviceMemoryProperties)(gpu, &p);
    uint32_t t = 0; while (t < p.memoryTypeCount && !((q.memoryTypeBits >> t & 1) && (p.memoryTypes[t].propertyFlags & how) == how)) t++;
    VkMemoryAllocateInfo a = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = q.size, .memoryTypeIndex = t };
    VkDeviceMemory m; OK(I(AllocateMemory)(dev, &a, NULL, &m)); return m;
}
static VkImageView picture(VkFormat f, VkImageUsageFlags use, VkImageAspectFlags aspect, VkImage* im) {
    VkImageCreateInfo i = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D, .format = f, .extent = { W, W, 1 }, .mipLevels = 1, .arrayLayers = 1, .samples = 1, .usage = use };
    OK(I(CreateImage)(dev, &i, NULL, im));
    VkMemoryRequirements q; I(GetImageMemoryRequirements)(dev, *im, &q); OK(I(BindImageMemory)(dev, *im, memory(q, 0), 0));
    VkImageViewCreateInfo v = { VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = *im, .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = f, .subresourceRange = { aspect, 0, 1, 0, 1 } };
    VkImageView o; OK(I(CreateImageView)(dev, &v, NULL, &o)); return o;
}
static VkRenderPass pass_old(void) {
    VkAttachmentDescription at[2] = {
        { 0, VK_FORMAT_R8G8B8A8_UNORM, 1, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, 2, 1, 0, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL },
        { 0, VK_FORMAT_D32_SFLOAT_S8_UINT, 1, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, 0, 3 } };
    VkAttachmentReference c = { 0, 2 }, z = { 1, 3 };
    VkSubpassDescription su = { .colorAttachmentCount = 1, .pColorAttachments = &c, .pDepthStencilAttachment = &z };
    VkRenderPassCreateInfo i = { VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, .attachmentCount = 2, .pAttachments = at, .subpassCount = 1, .pSubpasses = &su };
    VkRenderPass p; OK(I(CreateRenderPass)(dev, &i, NULL, &p));
    if (at[1].format != VK_FORMAT_D32_SFLOAT_S8_UINT) WRONG("the engine's own list was changed");
    return p;
}
static VkRenderPass pass_new(void) {
    const VkStructureType D2 = VK_STRUCTURE_TYPE_ATTACHMENT_DESCRIPTION_2, R2 = VK_STRUCTURE_TYPE_ATTACHMENT_REFERENCE_2;
    VkAttachmentDescription2 at[2] = {
        { D2, NULL, 0, VK_FORMAT_R8G8B8A8_UNORM, 1, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, 2, 1, 0, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL },
        { D2, NULL, 0, VK_FORMAT_D32_SFLOAT_S8_UINT, 1, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, 0, 3 } };
    VkAttachmentReference2 c = { R2, NULL, 0, 2, 1 }, z = { R2, NULL, 1, 3, 6 };
    VkSubpassDescription2 su = { VK_STRUCTURE_TYPE_SUBPASS_DESCRIPTION_2, .colorAttachmentCount = 1, .pColorAttachments = &c, .pDepthStencilAttachment = &z };
    VkRenderPassCreateInfo2 i = { VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO_2, .attachmentCount = 2, .pAttachments = at, .subpassCount = 1, .pSubpasses = &su };
    VkRenderPass p; OK(I(CreateRenderPass2)(dev, &i, NULL, &p)); return p;
}
static VkShaderModule module(const uint32_t* code, size_t size) {
    VkShaderModuleCreateInfo i = { VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, .codeSize = size, .pCode = code };
    VkShaderModule m; OK(I(CreateShaderModule)(dev, &i, NULL, &m)); return m;
}
static VkPipeline pipeline(VkRenderPass pass, VkPipelineLayout lay, int marks) {   // marks: 1 writes the stencil, 2 draws only where it is written
    static const uint32_t vs[] =
#include "quad.vert.inc"
    ;
    static const uint32_t fs[] =
#include "quad.frag.inc"
    ;
    static VkShaderModule v, f; if (!v) { v = module(vs, sizeof vs); f = module(fs, sizeof fs); }
    VkPipelineShaderStageCreateInfo st[2] = { { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, .stage = VK_SHADER_STAGE_VERTEX_BIT, .module = v, .pName = "main" },
                                              { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, .stage = VK_SHADER_STAGE_FRAGMENT_BIT, .module = f, .pName = "main" } };
    VkPipelineVertexInputStateCreateInfo vi = { VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO };
    VkPipelineInputAssemblyStateCreateInfo ia = { VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO, .topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP };
    VkViewport vp = { 0, 0, W, W, 0, 1 }; VkRect2D sc = { { 0, 0 }, { W, W } };
    VkPipelineViewportStateCreateInfo vs_ = { VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, .viewportCount = 1, .pViewports = &vp, .scissorCount = 1, .pScissors = &sc };
    VkPipelineRasterizationStateCreateInfo ra = { VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO, .lineWidth = 1 };
    VkPipelineMultisampleStateCreateInfo ms = { VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO, .rasterizationSamples = 1 };
    VkStencilOpState so = { VK_STENCIL_OP_KEEP, marks == 1 ? VK_STENCIL_OP_REPLACE : VK_STENCIL_OP_KEEP, VK_STENCIL_OP_KEEP, marks == 2 ? VK_COMPARE_OP_EQUAL : VK_COMPARE_OP_ALWAYS, 255, 255, 1 };
    VkPipelineDepthStencilStateCreateInfo ds = { VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO, .depthTestEnable = 1, .depthWriteEnable = 1, .depthCompareOp = VK_COMPARE_OP_LESS, .stencilTestEnable = marks != 0, .front = so, .back = so };
    VkPipelineColorBlendAttachmentState ba = { .colorWriteMask = 15 };
    VkPipelineColorBlendStateCreateInfo cb = { VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO, .attachmentCount = 1, .pAttachments = &ba };
    VkGraphicsPipelineCreateInfo g = { VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, .stageCount = 2, .pStages = st, .pVertexInputState = &vi, .pInputAssemblyState = &ia, .pViewportState = &vs_,
        .pRasterizationState = &ra, .pMultisampleState = &ms, .pDepthStencilState = &ds, .pColorBlendState = &cb, .layout = lay, .renderPass = pass };
    VkPipeline p; OK(I(CreateGraphicsPipelines)(dev, VK_NULL_HANDLE, 1, &g, NULL, &p)); return p;
}

int main(void) {
    want = atoi(getenv("WANT")); missing = getenv("MISSING") ? atoi(getenv("MISSING")) : 0;
    VkApplicationInfo app = { VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_2 };
    VkInstanceCreateInfo ii = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
    OK(I(CreateInstance)(&ii, NULL, &inst));
    uint32_t one = 1; I(EnumeratePhysicalDevices)(inst, &one, &gpu);
    float pr = 1; VkDeviceQueueCreateInfo qi = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &pr };
    VkDeviceCreateInfo di = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &qi };
    OK(I(CreateDevice)(gpu, &di, NULL, &dev));
    VkQueue queue; I(GetDeviceQueue)(dev, 0, 0, &queue);
    VkFormatProperties fp; I(GetPhysicalDeviceFormatProperties)(gpu, VK_FORMAT_D32_SFLOAT_S8_UINT, &fp);
    if (!(fp.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT)) WRONG("the engine hears that its format can't be used");

    VkPushConstantRange pc = { VK_SHADER_STAGE_VERTEX_BIT, 0, 36 };
    VkPipelineLayoutCreateInfo li = { VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .pushConstantRangeCount = 1, .pPushConstantRanges = &pc };
    VkPipelineLayout lay; OK(I(CreatePipelineLayout)(dev, &li, NULL, &lay));
    VkCommandPoolCreateInfo pi = { VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO }; VkCommandPool pool; OK(I(CreateCommandPool)(dev, &pi, NULL, &pool));
    VkBufferCreateInfo bi = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = W * W * 4, .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT };
    VkBuffer back; OK(I(CreateBuffer)(dev, &bi, NULL, &back));
    VkMemoryRequirements q; I(GetBufferMemoryRequirements)(dev, back, &q); VkDeviceMemory bm = memory(q, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    OK(I(BindBufferMemory)(dev, back, bm, 0)); uint32_t* px; OK(I(MapMemory)(dev, bm, 0, VK_WHOLE_SIZE, 0, (void**)&px));

    for (int newer = 0; newer < 2; newer++) {
        VkImage ci, zi;
        VkImageView v[2] = { picture(VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, VK_IMAGE_ASPECT_COLOR_BIT, &ci),
                             picture(VK_FORMAT_D32_SFLOAT_S8_UINT, VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT, VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT, &zi) };
        VkRenderPass pass = newer ? pass_new() : pass_old();
        VkFramebufferCreateInfo fi = { VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, .renderPass = pass, .attachmentCount = 2, .pAttachments = v, .width = W, .height = W, .layers = 1 };
        VkFramebuffer fb; OK(I(CreateFramebuffer)(dev, &fi, NULL, &fb));
        VkCommandBufferAllocateInfo ai = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool, .commandBufferCount = 1 };
        VkCommandBuffer cb; OK(I(AllocateCommandBuffers)(dev, &ai, &cb));
        VkCommandBufferBeginInfo b = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO }; OK(I(BeginCommandBuffer)(cb, &b));
        VkClearValue clear[2] = { { .color = { { 0, 0, 0, 1 } } }, { .depthStencil = { 1, 0 } } };
        VkRenderPassBeginInfo rb = { VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, .renderPass = pass, .framebuffer = fb, .renderArea = { { 0, 0 }, { W, W } }, .clearValueCount = 2, .pClearValues = clear };
        I(CmdBeginRenderPass)(cb, &rb, VK_SUBPASS_CONTENTS_INLINE);
        static const struct { float box[4], colour[4], z; int marks; } draw[] = {
            { { -1, -1, 0, 1 }, { 1, 0, 0, 1 }, 0.2f, 1 },      // the left half: red, near, marks the stencil
            { { -1, -1, 1, 1 }, { 0, 1, 0, 1 }, 0.6f, 0 },      // everything: green, far
            { { -1, -1, 1, 0 }, { 0, 0, 1, 1 }, 0.1f, 2 } };    // the top half: blue, nearest, only where marked
        for (int k = 0; k < 3; k++) {
            I(CmdBindPipeline)(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline(pass, lay, draw[k].marks));
            I(CmdPushConstants)(cb, lay, VK_SHADER_STAGE_VERTEX_BIT, 0, 36, &draw[k]);
            I(CmdDraw)(cb, 4, 1, 0, 0);
        }
        I(CmdEndRenderPass)(cb);
        VkBufferImageCopy c = { 0, 0, 0, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, { 0, 0, 0 }, { W, W, 1 } };
        I(CmdCopyImageToBuffer)(cb, ci, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, back, 1, &c);
        OK(I(EndCommandBuffer)(cb));
        VkSubmitInfo s = { VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cb };
        OK(I(QueueSubmit)(queue, 1, &s, VK_NULL_HANDLE)); OK(I(QueueWaitIdle)(queue));
        static const uint32_t right[4] = { 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFF00FF00 };   // blue, green / red, green
        for (int k = 0; k < 4; k++) {
            uint32_t got = px[(k / 2 * W / 2 + W / 4) * W + k % 2 * W / 2 + W / 4];
            if (got != right[k]) WRONG("%s pass: quarter %d is %08x, not %08x", newer ? "new" : "old", k, got, right[k]);
        }
    }
    int other = want == 130 ? 129 : 130;
    if (!seen[want] || seen[other]) WRONG("format %d %d times, %d %d times", want, seen[want], other, seen[other]);
    printf("  D32 given to the driver %d times, D24 %d times, %u wrong\n", seen[130], seen[129], bad);
    return bad != 0;
}
