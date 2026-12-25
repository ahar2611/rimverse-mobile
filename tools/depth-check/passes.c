// Checks the part of vulkan_wrapper.c that lets render passes drop depth nobody reads, on a computer and without
// a graphics chip: the wrapper is built in here over a pretend driver that remembers what every depth picture
// holds. 200,000 random steps the way the engine works (pictures for the screen with the one pass that clears,
// others with all three kinds of passes, some that shaders read too; made and destroyed, handles used again).
// Wrong is: a pass or a shader reads depth the engine had kept and we had dropped, a pass begun with a handle
// that is gone, a pass of ours left over at the end. Now and then a shader is given one of the screen's after all:
// its depth has to be kept from then on, and the file for the next start has to be there. See check.sh.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>
static void* fake_symbol(const char* name);
#define dlopen(path, how) ((void*)1)
#define dlsym(lib, name) fake_symbol(name)
#include "../../app/src/main/cpp/vulkan_wrapper/vulkan_wrapper.c"
#undef dlopen
#undef dlsym
uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count, int astc) { return 0; }

#define N 4096
enum { FREE, IMAGE, VIEW, PASS, FB };
typedef struct {
    int kind, depthOnly, valid, engineValid;   // image: what it holds now, and what it would hold without us
    int of;                                    // view: image; framebuffer: image
    int loads, stores;                         // pass
} Thing;
static Thing T[N];
static int freeList[N], freeCount;
static unsigned begun, dropped, readBack, bad;

static int fresh(int kind) {
    int i = freeList[--freeCount];
    memset(&T[i], 0, sizeof T[i]);
    T[i].kind = kind;
    return i;
}
static void gone(uint64_t h, int kind) {
    if (h >= N || T[h].kind != kind) { printf("WRONG: destroyed %d as %d, is %d\n", (int)h, kind, T[h].kind); bad++; return; }
    T[h].kind = FREE;
    freeList[freeCount++] = (int)h;   // the next one gets the same handle
}
#define H(type, i) ((type)(uint64_t)(i))

static VkResult VKAPI_CALL f_image(VkDevice d, const VkImageCreateInfo* i, const VkAllocationCallbacks* a, VkImage* o) { *o = H(VkImage, fresh(IMAGE)); return VK_SUCCESS; }
static VkResult VKAPI_CALL f_view(VkDevice d, const VkImageViewCreateInfo* i, const VkAllocationCallbacks* a, VkImageView* o) {
    int v = fresh(VIEW); T[v].of = (int)(uint64_t)i->image; *o = H(VkImageView, v); return VK_SUCCESS;
}
static VkResult VKAPI_CALL f_pass(VkDevice d, const VkRenderPassCreateInfo* i, const VkAllocationCallbacks* a, VkRenderPass* o) {
    int p = fresh(PASS);
    const VkAttachmentDescription* at = &i->pAttachments[1];
    T[p].loads = at->loadOp == VK_ATTACHMENT_LOAD_OP_LOAD;
    T[p].stores = at->storeOp == VK_ATTACHMENT_STORE_OP_STORE;
    if (i->pAttachments[0].storeOp != VK_ATTACHMENT_STORE_OP_STORE) { printf("WRONG: colour dropped\n"); bad++; }
    *o = H(VkRenderPass, p);
    return VK_SUCCESS;
}
static VkResult VKAPI_CALL f_fb(VkDevice d, const VkFramebufferCreateInfo* i, const VkAllocationCallbacks* a, VkFramebuffer* o) {
    int f = fresh(FB); T[f].of = T[(uint64_t)i->pAttachments[1]].of; *o = H(VkFramebuffer, f); return VK_SUCCESS;
}
static void VKAPI_CALL f_noimage(VkDevice d, VkImage h, const VkAllocationCallbacks* a) { gone((uint64_t)h, IMAGE); }
static void VKAPI_CALL f_noview(VkDevice d, VkImageView h, const VkAllocationCallbacks* a) { gone((uint64_t)h, VIEW); }
static void VKAPI_CALL f_nopass(VkDevice d, VkRenderPass h, const VkAllocationCallbacks* a) { gone((uint64_t)h, PASS); }
static void VKAPI_CALL f_nofb(VkDevice d, VkFramebuffer h, const VkAllocationCallbacks* a) { gone((uint64_t)h, FB); }
static int askedPass;
static void VKAPI_CALL f_begin(VkCommandBuffer cb, const VkRenderPassBeginInfo* i, VkSubpassContents c) {
    Thing* p = &T[(uint64_t)i->renderPass];
    Thing* f = &T[(uint64_t)i->framebuffer];
    if (p->kind != PASS || f->kind != FB || T[f->of].kind != IMAGE) { printf("WRONG: begins with something that is gone\n"); bad++; return; }
    Thing* asked = &T[askedPass];
    Thing* img = &T[f->of];
    begun++;
    if (p->loads != asked->loads) { printf("WRONG: another way of beginning\n"); bad++; }
    if (p->loads) { readBack++; if (img->engineValid && !img->valid) { printf("WRONG: reads back depth that was dropped\n"); bad++; } }
    if (asked->stores && !p->stores) dropped++;
    img->valid = p->stores;
    img->engineValid = asked->stores;
}
static PFN_vkVoidFunction VKAPI_CALL f_proc(void* owner, const char* n);
static void VKAPI_CALL f_nothing(void) {}
static PFN_vkVoidFunction VKAPI_CALL f_proc(void* owner, const char* n) {
    static const struct { const char* n; void* f; } all[] = {
        { "vkCreateImage", f_image }, { "vkCreateImageView", f_view }, { "vkCreateRenderPass", f_pass }, { "vkCreateFramebuffer", f_fb },
        { "vkDestroyImage", f_noimage }, { "vkDestroyImageView", f_noview }, { "vkDestroyRenderPass", f_nopass }, { "vkDestroyFramebuffer", f_nofb },
        { "vkCmdBeginRenderPass", f_begin }, { "vkGetDeviceProcAddr", f_proc }, { "vkGetInstanceProcAddr", f_proc } };
    for (unsigned k = 0; k < sizeof all / sizeof *all; k++) if (!strcmp(all[k].n, n)) return (PFN_vkVoidFunction)all[k].f;
    return (PFN_vkVoidFunction)f_nothing;
}
static void* fake_symbol(const char* name) { return (void*)f_proc(NULL, name); }

#define SETS 40
typedef struct { int live, kinds, sampled, shown; VkImage img, col; VkImageView v, cv; VkFramebuffer fb[3]; } Set;

int main(void) {
    if (chdir(getenv("HOME"))) return 1;
    unlink("rd_depth_read");
    for (int i = N - 1; i > 0; i--) freeList[freeCount++] = i;
    VkInstance inst = (VkInstance)(uintptr_t)8;
    VkDevice dev = (VkDevice)(uintptr_t)16;
#define GET(n) PFN_vk##n n = (PFN_vk##n)vkGetInstanceProcAddr(inst, "vk" #n)
    GET(CreateImage); GET(CreateImageView); GET(CreateRenderPass); GET(CreateFramebuffer); GET(CmdBeginRenderPass);
    GET(UpdateDescriptorSets); GET(DestroyImage); GET(DestroyImageView); GET(DestroyRenderPass); GET(DestroyFramebuffer);
    VkRenderPass pass[4];   // clear both, keep both, keep the colour, and the one that drops its depth itself
    for (int k = 0; k < 4; k++) {
        VkAttachmentDescription at[2] = {
            { 0, VK_FORMAT_R8G8B8A8_UNORM, 1, k ? VK_ATTACHMENT_LOAD_OP_LOAD : VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, 2, 1, k ? 5 : 0, 5 },
            { 0, VK_FORMAT_D32_SFLOAT_S8_UINT, 1, k == 1 ? VK_ATTACHMENT_LOAD_OP_LOAD : VK_ATTACHMENT_LOAD_OP_CLEAR,
              k == 3 ? VK_ATTACHMENT_STORE_OP_DONT_CARE : VK_ATTACHMENT_STORE_OP_STORE, 2, 1, k == 1 ? 3 : 0, 3 } };
        VkAttachmentReference c = { 0, 2 }, z = { 1, 3 };
        VkSubpassDescription su = { .colorAttachmentCount = 1, .pColorAttachments = &c, .pDepthStencilAttachment = &z };
        VkRenderPassCreateInfo i = { VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, .attachmentCount = 2, .pAttachments = at, .subpassCount = 1, .pSubpasses = &su };
        CreateRenderPass(dev, &i, NULL, &pass[k]);
    }
    static Set s[SETS];
    unsigned shown = 0, screenBegun = 0, screenDropped = 0, otherDropped = 0;
    srand(5);
    for (int step = 0; step < 200000; step++) {
        if (step == 100000 && !access("rd_depth_read", F_OK)) { printf("WRONG: the file is there before a shader read any\n"); bad++; }
        Set* x = &s[rand() % SETS];
        if (!x->live) {
            x->kinds = rand() % 2 ? 3 : 1;      // the screen's pictures have the clearing pass only
            x->sampled = rand() % 4 == 0;
            VkImageCreateInfo i = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D, .format = VK_FORMAT_D32_SFLOAT_S8_UINT, .extent = { 1612, 720, 1 },
                                    .mipLevels = 1, .arrayLayers = 1, .samples = 1, .usage = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | (x->sampled ? VK_IMAGE_USAGE_SAMPLED_BIT : 0) };
            VkImageCreateInfo ci = i;
            ci.format = VK_FORMAT_R8G8B8A8_UNORM; ci.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
            CreateImage(dev, &i, NULL, &x->img); CreateImage(dev, &ci, NULL, &x->col);
            VkImageViewCreateInfo v = { VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = x->img, .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = i.format };
            VkImageViewCreateInfo cv = v; cv.image = x->col; cv.format = ci.format;
            CreateImageView(dev, &v, NULL, &x->v); CreateImageView(dev, &cv, NULL, &x->cv);
            VkImageView both[2] = { x->cv, x->v };
            for (int k = 0; k < x->kinds; k++) {
                VkFramebufferCreateInfo f = { VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, .renderPass = pass[k], .attachmentCount = 2, .pAttachments = both, .width = 1612, .height = 720, .layers = 1 };
                CreateFramebuffer(dev, &f, NULL, &x->fb[k]);
            }
            x->live = 1; x->shown = 0;
        } else if (rand() % 50 == 0) {
            for (int k = 0; k < x->kinds; k++) DestroyFramebuffer(dev, x->fb[k], NULL);
            DestroyImageView(dev, x->v, NULL); DestroyImageView(dev, x->cv, NULL);
            DestroyImage(dev, x->img, NULL); DestroyImage(dev, x->col, NULL);
            x->live = 0;
        } else if (step > 100000 && rand() % 200 == 0) {
            VkDescriptorImageInfo of[2] = { { VK_NULL_HANDLE, x->cv, 5 }, { VK_NULL_HANDLE, x->v, 4 } };
            VkWriteDescriptorSet w = { VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .descriptorCount = 2, .descriptorType = VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, .pImageInfo = of };
            UpdateDescriptorSets(dev, 1, &w, 0, NULL);
            x->shown = 1;
            shown++;
        } else {
            int k = rand() % x->kinds;
            unsigned was = dropped;
            VkRenderPassBeginInfo b = { VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, .renderPass = pass[k], .framebuffer = x->fb[k], .renderArea = { { 0, 0 }, { 1612, 720 } } };
            askedPass = (int)(uint64_t)pass[k];
            CmdBeginRenderPass((VkCommandBuffer)(uintptr_t)24, &b, VK_SUBPASS_CONTENTS_INLINE);
            if (x->kinds == 1 && !x->sampled && !x->shown) { screenBegun++; screenDropped += dropped - was; } else otherDropped += dropped - was;
            Thing* img = &T[(uint64_t)x->img];
            if ((x->sampled || x->shown) && img->engineValid && !img->valid) { printf("WRONG: a shader reads depth that was dropped\n"); bad++; }
        }
        if (bad > 20) break;
    }
    for (int k = 0; k < 4; k++) DestroyRenderPass(dev, pass[k], NULL);
    for (int i = 0; i < N; i++) if (T[i].kind == PASS) { printf("WRONG: a pass is left over\n"); bad++; }
    int off = getenv("RIMVERSE_DEPTH_STORE") != NULL;
    printf("%u passes begun, %u read depth back; the screen's: %u, %u of them without writing depth out; others without: %u\n", begun, readBack, screenBegun, screenDropped, otherDropped);
    if (!shown || access("rd_depth_read", F_OK)) { printf("WRONG: the file for the next start\n"); bad++; }
    if (otherDropped || screenDropped != (off ? 0 : screenBegun) || !readBack) { printf("WRONG: not the passes that should drop it\n"); bad++; }
    return bad ? 1 : 0;
}
