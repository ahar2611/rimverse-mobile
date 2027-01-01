// pow: what this phone's graphics chip makes of powers of 0, in a pixel and in a compute shader, and with the app's own cure put in (shadercures.h).
#include <dlfcn.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <vulkan/vulkan.h>
#include "../../app/src/main/cpp/vulkan_wrapper/shadercures.h"
#include "shaders.h"   // made by build.sh: ps0..ps3, cs0..cs3, full

static PFN_vkGetInstanceProcAddr gipa; static VkInstance inst; static VkPhysicalDevice pd; static VkDevice dev; static ScChip chip;
#define F(name) ((PFN_##name)gipa(inst, #name))
#define OK(x) do { VkResult r_ = (x); if (r_) { printf("%s: %d\n", #x, r_); exit(2); } } while (0)
#define N 16
static VkPhysicalDeviceMemoryProperties mp;

static uint32_t kind(uint32_t bits, VkMemoryPropertyFlags want) {
    for (uint32_t k = 0; k < mp.memoryTypeCount; k++) if (bits >> k & 1 && (mp.memoryTypes[k].propertyFlags & want) == want) return k;
    printf("no memory of that kind\n"); exit(2);
}
static VkBuffer buffer(VkDeviceSize n, VkBufferUsageFlags use, void** at) {
    VkBufferCreateInfo i = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, 0, 0, n, use, VK_SHARING_MODE_EXCLUSIVE, 0, 0 }; VkBuffer b; OK(F(vkCreateBuffer)(dev, &i, 0, &b));
    VkMemoryRequirements q; F(vkGetBufferMemoryRequirements)(dev, b, &q);
    VkMemoryAllocateInfo a = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, 0, q.size, kind(q.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) };
    VkDeviceMemory m; OK(F(vkAllocateMemory)(dev, &a, 0, &m)); OK(F(vkBindBufferMemory)(dev, b, m, 0)); OK(F(vkMapMemory)(dev, m, 0, VK_WHOLE_SIZE, 0, at)); memset(*at, 0, n); return b;
}
static VkShaderModule module(const uint32_t* w, size_t n, int cure) {
    void* changed = 0; const char* what = 0; int places = 0; size_t m = 0;
    if (cure) {
        changed = sc_cured(&chip, cure > 1, w, n, &m, &what, &places);
        printf("  the app's cure%s: %s, %d places\n", cure > 1 ? " (made to)" : "", changed ? what : "not for this chip", places);
    }
    VkShaderModuleCreateInfo i = { VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, 0, 0, changed ? m : n, changed ? changed : w }; VkShaderModule s;
    OK(F(vkCreateShaderModule)(dev, &i, 0, &s)); free(changed); return s;
}
static void say(const char* what, const float* in, const float* out) {
    printf("%s\n", what);
    for (int k = 0; k < N && (k == 0 || in[4 * k + 1] != 0); k++) {
        printf("  x %g (y %g):", in[4 * k], in[4 * k + 1]);
        for (int c = 0; c < 4; c++) { uint32_t b; memcpy(&b, &out[4 * k + c], 4); printf(" %g", out[4 * k + c]); if (!isfinite(out[4 * k + c])) printf("[%08x]", b); }
        printf("\n");
    }
}

int main(void) {
    alarm(60);
    const char* so = getenv("PROBE_VULKAN"); void* lib = dlopen(so ? so : "libvulkan.so", RTLD_NOW); if (!lib) { printf("no Vulkan: %s\n", dlerror()); return 2; }
    gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr"); if (!gipa) gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vk_icdGetInstanceProcAddr");
    VkApplicationInfo ai = { VK_STRUCTURE_TYPE_APPLICATION_INFO, 0, "pow", 1, "pow", 1, VK_API_VERSION_1_1 };
    VkInstanceCreateInfo ii = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, 0, 0, &ai, 0, 0, 0, 0 }; OK(((PFN_vkCreateInstance)gipa(0, "vkCreateInstance"))(&ii, 0, &inst));
    uint32_t n = 1; F(vkEnumeratePhysicalDevices)(inst, &n, &pd); if (!n) { printf("no chip\n"); return 2; }
    VkPhysicalDeviceProperties p; F(vkGetPhysicalDeviceProperties)(pd, &p); F(vkGetPhysicalDeviceMemoryProperties)(pd, &mp);
    printf("chip %s, vendor 0x%x, device 0x%x, driver 0x%x, Vulkan %u.%u.%u\n", p.deviceName, p.vendorID, p.deviceID, p.driverVersion, VK_VERSION_MAJOR(p.apiVersion), VK_VERSION_MINOR(p.apiVersion), VK_VERSION_PATCH(p.apiVersion));
    chip.vendor = p.vendorID; chip.device = p.deviceID; chip.driver = p.driverVersion;
    uint32_t fam = 0, fn = 16; VkQueueFamilyProperties fp[16]; F(vkGetPhysicalDeviceQueueFamilyProperties)(pd, &fn, fp);
    while (fam < fn && (fp[fam].queueFlags & 3) != 3) fam++;
    float pr = 1; VkDeviceQueueCreateInfo qi = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, 0, 0, fam, 1, &pr };
    VkDeviceCreateInfo di = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, 0, 0, 1, &qi, 0, 0, 0, 0, 0 }; OK(F(vkCreateDevice)(pd, &di, 0, &dev));
    VkQueue q; F(vkGetDeviceQueue)(dev, fam, 0, &q);

    // 0 itself is what the planet's land has everywhere; -0.3 is cut off to 0 by the shader, as a dot product facing away is.
    static const float xs[][2] = { {0, 1.5f}, {-0.0f, 1.5f}, {-0.3f, 2}, {0, 0.8f}, {0, 15}, {1e-10f, 1.5f}, {1e-4f, 1.5f}, {0.25f, 1.5f}, {0.5f, 15}, {1, 1.5f} };
    float *in, *out, *pic; VkBuffer ub = buffer(N * 16, VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT, (void**)&in), sb = buffer(N * 16, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, (void**)&out), tb = buffer(N * 16, VK_BUFFER_USAGE_TRANSFER_DST_BIT, (void**)&pic);
    for (unsigned k = 0; k < sizeof xs / sizeof *xs; k++) { in[4 * k] = xs[k][0]; in[4 * k + 1] = xs[k][1]; }

    VkDescriptorSetLayoutBinding lb[2] = { { 0, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0 }, { 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, 0 } };
    VkDescriptorSetLayoutCreateInfo li = { VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, 0, 0, 2, lb }; VkDescriptorSetLayout sl; OK(F(vkCreateDescriptorSetLayout)(dev, &li, 0, &sl));
    VkPipelineLayoutCreateInfo pi = { VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, 0, 0, 1, &sl, 0, 0 }; VkPipelineLayout pl; OK(F(vkCreatePipelineLayout)(dev, &pi, 0, &pl));
    VkDescriptorPoolSize ps[2] = { { VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 1 }, { VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1 } };
    VkDescriptorPoolCreateInfo dp = { VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, 0, 0, 1, 2, ps }; VkDescriptorPool pool; OK(F(vkCreateDescriptorPool)(dev, &dp, 0, &pool));
    VkDescriptorSetAllocateInfo da = { VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, 0, pool, 1, &sl }; VkDescriptorSet set; OK(F(vkAllocateDescriptorSets)(dev, &da, &set));
    VkDescriptorBufferInfo bi[2] = { { ub, 0, VK_WHOLE_SIZE }, { sb, 0, VK_WHOLE_SIZE } };
    VkWriteDescriptorSet wr[2] = { { VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, 0, set, 0, 0, 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 0, &bi[0], 0 }, { VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, 0, set, 1, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 0, &bi[1], 0 } };
    F(vkUpdateDescriptorSets)(dev, 2, wr, 0, 0);

    // The picture: N x 1 points of four full numbers.
    VkImageCreateInfo mi = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, 0, 0, VK_IMAGE_TYPE_2D, VK_FORMAT_R32G32B32A32_SFLOAT, { N, 1, 1 }, 1, 1, 1, VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, 0, 0, 0, VK_IMAGE_LAYOUT_UNDEFINED };
    VkImage im; OK(F(vkCreateImage)(dev, &mi, 0, &im)); VkMemoryRequirements mq; F(vkGetImageMemoryRequirements)(dev, im, &mq);
    VkMemoryAllocateInfo ma = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, 0, mq.size, kind(mq.memoryTypeBits, 0) }; VkDeviceMemory mm; OK(F(vkAllocateMemory)(dev, &ma, 0, &mm)); OK(F(vkBindImageMemory)(dev, im, mm, 0));
    VkImageViewCreateInfo vw = { VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, 0, 0, im, VK_IMAGE_VIEW_TYPE_2D, VK_FORMAT_R32G32B32A32_SFLOAT, { 0 }, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 } }; VkImageView view; OK(F(vkCreateImageView)(dev, &vw, 0, &view));
    VkAttachmentDescription at = { 0, VK_FORMAT_R32G32B32A32_SFLOAT, 1, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, VK_ATTACHMENT_LOAD_OP_DONT_CARE, VK_ATTACHMENT_STORE_OP_DONT_CARE, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL };
    VkAttachmentReference ar = { 0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL }; VkSubpassDescription sp = { 0, VK_PIPELINE_BIND_POINT_GRAPHICS, 0, 0, 1, &ar, 0, 0, 0, 0 };
    VkSubpassDependency dep = { 0, VK_SUBPASS_EXTERNAL, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, 0 };
    VkRenderPassCreateInfo ri = { VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, 0, 0, 1, &at, 1, &sp, 1, &dep }; VkRenderPass rp; OK(F(vkCreateRenderPass)(dev, &ri, 0, &rp));
    VkFramebufferCreateInfo fi = { VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, 0, 0, rp, 1, &view, N, 1, 1 }; VkFramebuffer fb; OK(F(vkCreateFramebuffer)(dev, &fi, 0, &fb));
    VkCommandPoolCreateInfo ci = { VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, 0, 0, fam }; VkCommandPool cp; OK(F(vkCreateCommandPool)(dev, &ci, 0, &cp));

    static const char* names[] = { "pow(x,0.8) pow(x,1.5) pow(x,15) pow(x,y)", "the same with the cure", "log2(x) exp2(1.5*log2(x)) 1/sqrt(x) x*x/sqrt(x)", "sqrt(x) x*sqrt(x) pow(vec3(x),1.5) x" };
    for (int run = 0; run < 5; run++) {   // the last one: the cure put in even if this chip isn't on its list
        int way = run == 4 ? 1 : run, cure = run == 1 ? 1 : run == 4 ? 2 : 0; char t[200];
        for (int pixel = 1; pixel >= 0; pixel--) {
            const uint32_t* w = pixel ? kPs[way] : kCs[way]; size_t wn = pixel ? kPsN[way] : kCsN[way]; VkPipeline pipe;
            snprintf(t, sizeof t, "%s: %s", pixel ? "pixel" : "compute", names[way]);
            if (pixel) {
                VkPipelineShaderStageCreateInfo st[2] = { { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, 0, 0, VK_SHADER_STAGE_VERTEX_BIT, module(kFull, sizeof kFull, 0), "main", 0 }, { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, 0, 0, VK_SHADER_STAGE_FRAGMENT_BIT, module(w, wn, cure), "main", 0 } };
                VkPipelineVertexInputStateCreateInfo vi = { VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO, 0, 0, 0, 0, 0, 0 };
                VkPipelineInputAssemblyStateCreateInfo ia = { VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO, 0, 0, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST, 0 };
                VkViewport vp = { 0, 0, N, 1, 0, 1 }; VkRect2D sc = { { 0, 0 }, { N, 1 } }; VkPipelineViewportStateCreateInfo vs = { VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, 0, 0, 1, &vp, 1, &sc };
                VkPipelineRasterizationStateCreateInfo rs = { VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO }; rs.lineWidth = 1;
                VkPipelineMultisampleStateCreateInfo ms = { VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO, 0, 0, 1 };
                VkPipelineColorBlendAttachmentState ca = { 0 }; ca.colorWriteMask = 15; VkPipelineColorBlendStateCreateInfo cb = { VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO, 0, 0, 0, 0, 1, &ca };
                VkGraphicsPipelineCreateInfo gi = { VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, 0, 0, 2, st, &vi, &ia, 0, &vs, &rs, &ms, 0, &cb, 0, pl, rp, 0, 0, 0 }; OK(F(vkCreateGraphicsPipelines)(dev, 0, 1, &gi, 0, &pipe));
            } else {
                VkComputePipelineCreateInfo gi = { VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, 0, 0, { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, 0, 0, VK_SHADER_STAGE_COMPUTE_BIT, module(w, wn, cure), "main", 0 }, pl, 0, 0 };
                OK(F(vkCreateComputePipelines)(dev, 0, 1, &gi, 0, &pipe));
            }
            VkCommandBufferAllocateInfo ca = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, 0, cp, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1 }; VkCommandBuffer c; OK(F(vkAllocateCommandBuffers)(dev, &ca, &c));
            VkCommandBufferBeginInfo be = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO }; OK(F(vkBeginCommandBuffer)(c, &be));
            VkPipelineBindPoint bp = pixel ? VK_PIPELINE_BIND_POINT_GRAPHICS : VK_PIPELINE_BIND_POINT_COMPUTE;
            F(vkCmdBindDescriptorSets)(c, bp, pl, 0, 1, &set, 0, 0); F(vkCmdBindPipeline)(c, bp, pipe);
            if (pixel) {
                VkClearValue cl = { .color = { .float32 = { 7, 7, 7, 7 } } }; VkRenderPassBeginInfo rb = { VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, 0, rp, fb, { { 0, 0 }, { N, 1 } }, 1, &cl };
                F(vkCmdBeginRenderPass)(c, &rb, VK_SUBPASS_CONTENTS_INLINE); F(vkCmdDraw)(c, 3, 1, 0, 0); F(vkCmdEndRenderPass)(c);
                VkBufferImageCopy cc = { 0, 0, 0, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, { 0, 0, 0 }, { N, 1, 1 } }; F(vkCmdCopyImageToBuffer)(c, im, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, tb, 1, &cc);
            } else F(vkCmdDispatch)(c, N, 1, 1);
            VkMemoryBarrier mb = { VK_STRUCTURE_TYPE_MEMORY_BARRIER, 0, VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT };
            F(vkCmdPipelineBarrier)(c, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &mb, 0, 0, 0, 0); OK(F(vkEndCommandBuffer)(c));
            VkSubmitInfo su = { VK_STRUCTURE_TYPE_SUBMIT_INFO, 0, 0, 0, 0, 1, &c, 0, 0 }; OK(F(vkQueueSubmit)(q, 1, &su, 0)); OK(F(vkQueueWaitIdle)(q));
            say(t, in, pixel ? pic : out);
        }
    }
    printf("powers done\n"); fflush(stdout); _exit(0);
}
