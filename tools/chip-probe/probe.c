// probe DIR CASE [threads times]: builds the one pipeline that DIR/CASE.case describes and says how that went.
// A graphics driver that breaks on a shader takes the whole process with it, so every case gets a process of its own.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <ucontext.h>
#include <unistd.h>
#include <vulkan/vulkan.h>

static void* lib;
static PFN_vkGetInstanceProcAddr gipa;
static VkInstance inst;
static VkPhysicalDevice pd;
static VkDevice dev;
#define F(name) ((PFN_##name)gipa(inst, #name))
#define DIE(...) do { printf(__VA_ARGS__); printf("\n"); fflush(stdout); exit(2); } while (0)

static uint32_t* words(const char* dir, const char* name, size_t* n) {
    char p[600]; snprintf(p, sizeof p, "%s/%s", dir, name);
    FILE* f = fopen(p, "rb"); if (!f) DIE("no file %s", name);
    fseek(f, 0, SEEK_END); long s = ftell(f); rewind(f);
    uint32_t* w = malloc(s + 4); if (fread(w, 1, s, f) != (size_t)s) DIE("short file %s", name);
    fclose(f); *n = (size_t)s;
    // For trying this tool out without such a chip: "breaks" on a shader with this instruction.
    const char* e = getenv("PROBE_PRETEND");
    if (e) for (size_t k = 5; k < (size_t)s / 4 && w[k] >> 16; k += w[k] >> 16) if ((int)(w[k] & 0xffff) == atoi(e)) setenv("PROBE_BREAKS", "1", 1);
    return w;
}

static struct {
    size_t vsN, fsN, csN; uint32_t *vs, *fs, *cs;
    VkDescriptorSetLayoutBinding b[8][16]; uint32_t bn[8], sets;
    VkPushConstantRange push[4]; uint32_t pushes;
    VkVertexInputBindingDescription vb[8]; uint32_t vbs;
    VkVertexInputAttributeDescription va[16]; uint32_t vas;
    VkPipelineColorBlendAttachmentState cb[4]; VkFormat color[4]; uint32_t colors;
    VkFormat depth; VkSampleCountFlagBits samples;
    VkPipelineRasterizationStateCreateInfo rs; VkPipelineDepthStencilStateCreateInfo ds;
} C;

static void read_case(const char* dir, const char* name) {
    char p[600], line[600]; snprintf(p, sizeof p, "%s/%s.case", dir, name);
    FILE* f = fopen(p, "r"); if (!f) DIE("no case %s", name);
    C.samples = 1; C.rs.lineWidth = 1; C.rs.sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO; C.ds.sType = VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO;
    while (fgets(line, sizeof line, f)) {
        char k[32], file[300]; int o = 0; unsigned a, b, c, d, e, g, h, i;
        if (sscanf(line, "%31s %n", k, &o) < 1) continue;
        const char* r = line + o;
        if (!strcmp(k, "vs") && sscanf(r, "%299s", file) == 1) C.vs = words(dir, file, &C.vsN);
        else if (!strcmp(k, "fs") && sscanf(r, "%299s", file) == 1) C.fs = words(dir, file, &C.fsN);
        else if (!strcmp(k, "cs") && sscanf(r, "%299s", file) == 1) C.cs = words(dir, file, &C.csN);
        else if (!strcmp(k, "sets")) C.sets = (uint32_t)atoi(r);
        else if (!strcmp(k, "b") && sscanf(r, "%u %u %u %u %u", &a, &b, &c, &d, &e) == 5) {   // set binding type count stages
            VkDescriptorSetLayoutBinding* x = &C.b[a][C.bn[a]++]; x->binding = b; x->descriptorType = (VkDescriptorType)c; x->descriptorCount = d; x->stageFlags = e;
        } else if (!strcmp(k, "push") && sscanf(r, "%u %u %u", &a, &b, &c) == 3) C.push[C.pushes++] = (VkPushConstantRange){ a, b, c };
        else if (!strcmp(k, "vb") && sscanf(r, "%u %u %u", &a, &b, &c) == 3) C.vb[C.vbs++] = (VkVertexInputBindingDescription){ a, b, (VkVertexInputRate)c };
        else if (!strcmp(k, "va") && sscanf(r, "%u %u %u %u", &a, &b, &c, &d) == 4) C.va[C.vas++] = (VkVertexInputAttributeDescription){ a, b, (VkFormat)c, d };
        else if (!strcmp(k, "color") && sscanf(r, "%u %u %u %u %u %u %u %u", &a, &b, &c, &d, &e, &g, &h, &i) == 8) {   // format enable src dst op asrc adst mask
            C.cb[C.colors] = (VkPipelineColorBlendAttachmentState){ b, (VkBlendFactor)c, (VkBlendFactor)d, (VkBlendOp)e, (VkBlendFactor)g, (VkBlendFactor)h, (VkBlendOp)e, i };
            C.color[C.colors++] = (VkFormat)a;
        } else if (!strcmp(k, "depth") && sscanf(r, "%u %u %u %u", &a, &b, &c, &d) == 4) {   // format test write op
            C.depth = (VkFormat)a; C.ds.depthTestEnable = b; C.ds.depthWriteEnable = c; C.ds.depthCompareOp = (VkCompareOp)d;
        } else if (!strcmp(k, "raster") && sscanf(r, "%u %u", &a, &b) == 2) { C.rs.cullMode = a; C.rs.frontFace = (VkFrontFace)b; }
        else if (!strcmp(k, "samples")) C.samples = (VkSampleCountFlagBits)atoi(r);
    }
    fclose(f);
}

static VkShaderModule module(const uint32_t* w, size_t n) {
    VkShaderModuleCreateInfo i = { VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, 0, 0, n, w }; VkShaderModule m;
    VkResult r = F(vkCreateShaderModule)(dev, &i, 0, &m); if (r) DIE("module refused %d", r);
    return m;
}

static VkResult build(VkPipelineLayout pl, VkRenderPass rp) {
    VkPipeline p = 0; VkResult r;
    if (getenv("PROBE_BREAKS")) raise(SIGSEGV);
    if (C.cs) {
        VkComputePipelineCreateInfo i = { VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, 0, 0, { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, 0, 0, VK_SHADER_STAGE_COMPUTE_BIT, module(C.cs, C.csN), "main", 0 }, pl, 0, 0 };
        r = F(vkCreateComputePipelines)(dev, 0, 1, &i, 0, &p);
    } else {
        VkPipelineShaderStageCreateInfo st[2] = { { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, 0, 0, VK_SHADER_STAGE_VERTEX_BIT, module(C.vs, C.vsN), "main", 0 },
                                                  { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, 0, 0, VK_SHADER_STAGE_FRAGMENT_BIT, module(C.fs, C.fsN), "main", 0 } };
        VkPipelineVertexInputStateCreateInfo vi = { VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO, 0, 0, C.vbs, C.vb, C.vas, C.va };
        VkPipelineInputAssemblyStateCreateInfo ia = { VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO, 0, 0, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST, 0 };
        VkPipelineViewportStateCreateInfo vp = { VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, 0, 0, 1, 0, 1, 0 };
        VkPipelineMultisampleStateCreateInfo ms = { VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO, 0, 0, C.samples };
        VkPipelineColorBlendStateCreateInfo cb = { VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO, 0, 0, 0, 0, C.colors, C.cb };
        VkDynamicState dy[2] = { VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR };
        VkPipelineDynamicStateCreateInfo ds = { VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO, 0, 0, 2, dy };
        VkGraphicsPipelineCreateInfo i = { VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, 0, 0, 2, st, &vi, &ia, 0, &vp, &C.rs, &ms, &C.ds, &cb, &ds, pl, rp, 0, 0, 0 };
        r = F(vkCreateGraphicsPipelines)(dev, 0, 1, &i, 0, &p);
    }
    if (!r && !p) return VK_ERROR_UNKNOWN;
    if (p) F(vkDestroyPipeline)(dev, p, 0);
    return r;
}

static VkPipelineLayout gPl; static VkRenderPass gRp; static int gTimes; static volatile int gBad;
static void* often(void* a) { (void)a; for (int k = 0; k < gTimes; k++) if (build(gPl, gRp)) gBad = 1; return 0; }

// Says where it broke and ends at once: Android's own crash writer takes a second or more each time.
static void broke(int sig, siginfo_t* i, void* u) {
    ucontext_t* c = u; uintptr_t pc = 0;
#if defined(__aarch64__)
    pc = c->uc_mcontext.pc;
#elif defined(__arm__)
    pc = c->uc_mcontext.arm_pc;
#elif defined(__x86_64__)
    pc = c->uc_mcontext.gregs[REG_RIP];
#endif
    Dl_info d = { 0 }; char o[300]; const char* f = dladdr((void*)pc, &d) && d.dli_fname ? strrchr(d.dli_fname, '/') ? strrchr(d.dli_fname, '/') + 1 : d.dli_fname : "?";
    int n = sig == SIGALRM ? snprintf(o, sizeof o, "no end after 25 s\n")
          : snprintf(o, sizeof o, "signal %d at 0x%lx in %s+0x%lx\n", sig, (unsigned long)(uintptr_t)i->si_addr, f, (unsigned long)(pc - (uintptr_t)d.dli_fbase));
    if (write(1, o, n)) {}
    _exit(128 + sig);
}

int main(int argc, char** argv) {
    static char stack[65536]; stack_t st = { .ss_sp = stack, .ss_size = sizeof stack }; sigaltstack(&st, 0);
    struct sigaction sa; memset(&sa, 0, sizeof sa); sa.sa_sigaction = broke; sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    int sigs[] = { SIGSEGV, SIGABRT, SIGBUS, SIGILL, SIGFPE, SIGTRAP, SIGALRM };
    for (unsigned k = 0; k < sizeof sigs / sizeof *sigs; k++) sigaction(sigs[k], &sa, 0);
    alarm(25);
    if (argc < 3) DIE("probe DIR CASE [threads times]");
    const char* so = getenv("PROBE_VULKAN");
    lib = dlopen(so ? so : "libvulkan.so", RTLD_NOW); if (!lib) DIE("no Vulkan: %s", dlerror());
    gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr"); if (!gipa) gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vk_icdGetInstanceProcAddr");
    VkApplicationInfo ai = { VK_STRUCTURE_TYPE_APPLICATION_INFO, 0, "probe", 1, "probe", 1, VK_API_VERSION_1_1 };
    VkInstanceCreateInfo ii = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, 0, 0, &ai, 0, 0, 0, 0 };
    VkResult r = ((PFN_vkCreateInstance)gipa(0, "vkCreateInstance"))(&ii, 0, &inst); if (r) DIE("no instance %d", r);
    uint32_t n = 1; r = F(vkEnumeratePhysicalDevices)(inst, &n, &pd); if (n < 1) DIE("no chip %d", r);
    VkPhysicalDeviceProperties p; F(vkGetPhysicalDeviceProperties)(pd, &p);
    if (!strcmp(argv[2], "-")) {
        printf("chip %s, vendor 0x%x, device 0x%x, driver 0x%x, Vulkan %u.%u.%u\n", p.deviceName, p.vendorID, p.deviceID, p.driverVersion,
               VK_VERSION_MAJOR(p.apiVersion), VK_VERSION_MINOR(p.apiVersion), VK_VERSION_PATCH(p.apiVersion));
        int f[] = { 37, 44, 50, 76, 97, 124, 126, 129, 130 };
        for (unsigned k = 0; k < sizeof f / sizeof *f; k++) { VkFormatProperties q; F(vkGetPhysicalDeviceFormatProperties)(pd, (VkFormat)f[k], &q); printf("format %d: 0x%x\n", f[k], q.optimalTilingFeatures); }
        return 0;
    }
    read_case(argv[1], argv[2]);
    // The depth format of the case may not be there on this chip: the other one, as the app does it.
    if (C.depth) { VkFormatProperties q; F(vkGetPhysicalDeviceFormatProperties)(pd, C.depth, &q); if (!(q.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT)) C.depth = C.depth == VK_FORMAT_D32_SFLOAT_S8_UINT ? VK_FORMAT_D24_UNORM_S8_UINT : VK_FORMAT_D32_SFLOAT_S8_UINT; }
    float pr = 1; VkDeviceQueueCreateInfo qi = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, 0, 0, 0, 1, &pr };
    VkPhysicalDeviceFeatures have, want = { 0 }; F(vkGetPhysicalDeviceFeatures)(pd, &have); want.shaderInt16 = have.shaderInt16; want.shaderStorageImageWriteWithoutFormat = have.shaderStorageImageWriteWithoutFormat;
    VkDeviceCreateInfo di = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, 0, 0, 1, &qi, 0, 0, 0, 0, &want };
    r = F(vkCreateDevice)(pd, &di, 0, &dev); if (r) DIE("no device %d", r);
    VkDescriptorSetLayout sl[8];
    for (uint32_t k = 0; k < C.sets; k++) {
        VkDescriptorSetLayoutCreateInfo i = { VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, 0, 0, C.bn[k], C.b[k] };
        if ((r = F(vkCreateDescriptorSetLayout)(dev, &i, 0, &sl[k]))) DIE("no set layout %d", r);
    }
    VkPipelineLayoutCreateInfo pi = { VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, 0, 0, C.sets, sl, C.pushes, C.push };
    if ((r = F(vkCreatePipelineLayout)(dev, &pi, 0, &gPl))) DIE("no pipeline layout %d", r);
    if (!C.cs) {
        VkAttachmentDescription at[5]; VkAttachmentReference cr[4], dr = { C.colors, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL }; memset(at, 0, sizeof at);
        for (uint32_t k = 0; k <= C.colors; k++) {
            at[k].samples = C.samples; at[k].format = k < C.colors ? C.color[k] : C.depth; at[k].loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; at[k].stencilLoadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
            at[k].finalLayout = k < C.colors ? VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL : VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
            if (k < C.colors) cr[k] = (VkAttachmentReference){ k, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL };
        }
        VkSubpassDescription sp = { 0, VK_PIPELINE_BIND_POINT_GRAPHICS, 0, 0, C.colors, cr, 0, C.depth ? &dr : 0, 0, 0 };
        VkRenderPassCreateInfo ri = { VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, 0, 0, C.colors + (C.depth ? 1 : 0), at, 1, &sp, 0, 0 };
        if ((r = F(vkCreateRenderPass)(dev, &ri, 0, &gRp))) DIE("no render pass %d", r);
    }
    printf("building\n"); fflush(stdout);   // seen without an answer after it: broke in there
    struct timespec a, b; clock_gettime(CLOCK_MONOTONIC, &a);
    int threads = argc > 3 ? atoi(argv[3]) : 1; gTimes = argc > 4 ? atoi(argv[4]) : 1;
    if (threads > 1) { pthread_t t[16]; for (int k = 0; k < threads; k++) pthread_create(&t[k], 0, often, 0); for (int k = 0; k < threads; k++) pthread_join(t[k], 0); r = gBad ? VK_ERROR_UNKNOWN : 0; }
    else for (int k = 0; k < gTimes && !r; k++) r = build(gPl, gRp);
    clock_gettime(CLOCK_MONOTONIC, &b);
    if (r) DIE("refused %d", r);
    printf("fine %ld ms\n", (b.tv_sec - a.tv_sec) * 1000 + (b.tv_nsec - a.tv_nsec) / 1000000); fflush(stdout);
    _exit(0);   // no tidying up: a driver that breaks there is another matter
}
