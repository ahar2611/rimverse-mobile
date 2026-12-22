// Host test for vulkan_wrapper/screendepth.h with a stand-in driver that only hands out numbers. The passes are
// the ones a phone's log shows for RimWorld 1.7. Headers as in growpool_test.c:
//   cc -std=gnu11 -g -fsanitize=address,undefined -Iv app/src/test/native/screendepth_test.c && ./a.out
#include <stdio.h>
static int said;
static char last[300];
#define SDLOG(...) (said++, snprintf(last, sizeof last, __VA_ARGS__))
#include "../../main/cpp/vulkan_wrapper/screendepth.h"
#include <assert.h>

static uint64_t next = 0x1000;
static VkAttachmentDescription made[256][4];
static uint32_t madeCount;
static VKAPI_ATTR VkResult VKAPI_CALL create(VkDevice d, const VkRenderPassCreateInfo* i, const VkAllocationCallbacks* a, VkRenderPass* o) {
    memcpy(made[madeCount], i->pAttachments, i->attachmentCount * sizeof *i->pAttachments);
    *o = (VkRenderPass)(uint64_t)(0x900000 + madeCount++);
    return VK_SUCCESS;
}
static const VkAttachmentDescription* of(VkRenderPass p) { return made[(uint64_t)p - 0x900000]; }

static ScreenDepth g;
static void fresh(int use) {
    free(g.images.s); free(g.views.s); free(g.fbs.s);
    memset(&g, 0, sizeof g);
    pthread_mutex_init(&g.mu, NULL);
    g.use = use;
    said = 0;
}
static VkRenderPass pass(int load, int store, VkImageLayout colorEnd, VkFormat depth) {
    VkAttachmentDescription at[2] = {
        { 0, VK_FORMAT_R8G8B8A8_UNORM, 1, VK_ATTACHMENT_LOAD_OP_CLEAR, VK_ATTACHMENT_STORE_OP_STORE, VK_ATTACHMENT_LOAD_OP_DONT_CARE, VK_ATTACHMENT_STORE_OP_DONT_CARE, 0, colorEnd },
        { 0, depth, 1, load, store, VK_ATTACHMENT_LOAD_OP_DONT_CARE, VK_ATTACHMENT_STORE_OP_STORE, 0, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL } };
    VkAttachmentReference c = { 0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL }, z = { 1, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL };
    VkSubpassDescription sub = { .colorAttachmentCount = 1, .pColorAttachments = &c, .pDepthStencilAttachment = depth ? &z : NULL };
    VkRenderPassCreateInfo i = { .attachmentCount = depth ? 2 : 1, .pAttachments = at, .subpassCount = 1, .pSubpasses = &sub };
    VkRenderPass p;
    create(NULL, &i, NULL, &p);
    sd_pass(&g, NULL, create, &i, p);
    return p;
}
static VkImage image(uint32_t usage) {
    VkImageCreateInfo i = { .usage = usage, .format = VK_FORMAT_D32_SFLOAT_S8_UINT };
    VkImage m = (VkImage)(next += 16);
    sd_image(&g, m, &i);
    return m;
}
static VkImageView view(VkImage m) { VkImageView v = (VkImageView)(next += 16); sd_view(&g, v, m); return v; }
static VkFramebuffer fb(VkRenderPass p, VkImageView depth) {
    VkImageView at[2] = { (VkImageView)(next += 16), depth };
    VkFramebufferCreateInfo i = { .renderPass = p, .attachmentCount = depth ? 2 : 1, .pAttachments = at };
    VkFramebuffer f = (VkFramebuffer)(next += 16);
    sd_framebuffer(&g, f, &i);
    return f;
}
#define DEPTH VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT
#define END VK_IMAGE_LAYOUT_PRESENT_SRC_KHR
#define TEX VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL
#define D32S8 VK_FORMAT_D32_SFLOAT_S8_UINT
#define CLEAR VK_ATTACHMENT_LOAD_OP_CLEAR
#define LOAD VK_ATTACHMENT_LOAD_OP_LOAD
#define STORE VK_ATTACHMENT_STORE_OP_STORE
#define NOSTORE VK_ATTACHMENT_STORE_OP_DONT_CARE

int main(void) {
    for (int use = 0; use < 2; use++) {
        fresh(use);
        VkRenderPass screen = pass(CLEAR, STORE, END, D32S8), tex = pass(CLEAR, STORE, TEX, D32S8), on = pass(LOAD, STORE, TEX, D32S8), flat = pass(CLEAR, STORE, TEX, 0);
        VkFramebuffer f[4];
        for (int k = 0; k < 4; k++) f[k] = fb(screen, view(image(DEPTH)));
        for (int k = 0; k < 8; k++) {
            VkRenderPass got = sd_begin(&g, screen, f[k & 3], 2246, 1037);
            assert((got != screen) == use);
            if (use) {
                assert(of(got)[1].storeOp == NOSTORE && of(got)[1].stencilStoreOp == NOSTORE && of(got)[1].loadOp == CLEAR);
                assert(!memcmp(&of(got)[0], &of(screen)[0], sizeof(VkAttachmentDescription)) && of(got)[1].finalLayout == of(screen)[1].finalLayout);
            }
        }
        assert(said == 4);   // one line for each picture
        // Passes into textures stay, also the ones that go on with earlier depth.
        VkImageView shared = view(image(DEPTH));
        VkFramebuffer t = fb(tex, shared), o = fb(on, shared), p0 = fb(flat, VK_NULL_HANDLE);
        assert(sd_begin(&g, tex, t, 1, 1) == tex && sd_begin(&g, on, o, 1, 1) == on && sd_begin(&g, flat, p0, 1, 1) == flat);
        // The screen's depth is gone on with by another pass: known from its framebuffer, before the first frame.
        VkImageView kept = view(image(DEPTH));
        VkFramebuffer s2 = fb(screen, kept);
        fb(on, kept);
        assert(sd_begin(&g, screen, s2, 1, 1) == screen);
        // ... or only from the pass being begun with a framebuffer made for another one.
        VkFramebuffer s3 = fb(screen, view(image(DEPTH)));
        assert((sd_begin(&g, screen, s3, 1, 1) != screen) == use);
        assert(sd_begin(&g, on, s3, 1, 1) == on && sd_begin(&g, screen, s3, 1, 1) == screen);
        // Unknown framebuffer, unknown pass, destroyed picture.
        assert(sd_begin(&g, screen, (VkFramebuffer)7, 1, 1) == screen && sd_begin(&g, (VkRenderPass)9, f[0], 1, 1) == (VkRenderPass)9);
        VkImage dead = image(DEPTH);
        VkFramebuffer s4 = fb(screen, view(dead));
        sd_image_gone(&g, dead);
        assert(sd_begin(&g, screen, s4, 1, 1) == screen);
        // The pass goes, its number comes back as a pass into a texture.
        VkRenderPass twin = sd_pass_gone(&g, screen);
        assert(twin && twin != screen && !sd_pass_gone(&g, screen));
        assert(sd_begin(&g, screen, f[0], 1, 1) == screen);
    }
    // Could be read: never changed, and the first reader is named once.
    for (int how = 0; how < 3; how++) {
        fresh(1);
        VkRenderPass screen = pass(CLEAR, STORE, END, D32S8);
        VkImage m = image(DEPTH | (how == 1 ? VK_IMAGE_USAGE_TRANSFER_SRC_BIT : VK_IMAGE_USAGE_SAMPLED_BIT)), other = image(DEPTH | VK_IMAGE_USAGE_SAMPLED_BIT);
        VkImageView v = view(m), ov = view(other);
        VkFramebuffer f = fb(screen, v);
        assert(sd_begin(&g, screen, f, 5, 5) == screen && said == 1 && strstr(last, "can be read"));
        sd_sampled(&g, ov); sd_sampled(&g, VK_NULL_HANDLE); sd_copied(&g, other);
        assert(said == 1);
        if (how == 0) { sd_sampled(&g, v); sd_sampled(&g, v); assert(said == 2 && strstr(last, "texture")); }
        if (how == 1) { sd_copied(&g, m); assert(said == 2 && strstr(last, "copy")); }
        if (how == 2) { for (int k = 1; k < 20000; k++) assert(sd_begin(&g, screen, f, 5, 5) == screen); assert(said == 2 && strstr(last, "nobody")); }
        // A view with the same number for another picture is not the screen's any more.
        if (how == 2) { sd_view(&g, v, (VkImage)0x5550); sd_sampled(&g, v); assert(said == 2); }
    }
    // Mode 2: such a picture is left out as well after a while without a reader, until the first read.
    for (int how = 0; how < 2; how++) {
        fresh(2);
        VkRenderPass screen = pass(CLEAR, STORE, END, D32S8), on = pass(LOAD, STORE, TEX, D32S8);
        VkImage m = image(DEPTH | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
        VkImageView v = view(m);
        VkFramebuffer f = fb(screen, v);
        for (int k = 0; k < SD_UNREAD; k++) assert(sd_begin(&g, screen, f, 5, 5) == screen);
        for (int k = 0; k < 5; k++) assert(of(sd_begin(&g, screen, f, 5, 5))[1].storeOp == NOSTORE);
        assert(said == 2 && strstr(last, "until somebody does"));
        if (how == 0) sd_sampled(&g, v);
        else sd_begin(&g, on, f, 5, 5);   // a pass that goes on with it
        for (int k = 0; k < 5; k++) assert(sd_begin(&g, screen, f, 5, 5) == screen);
        fresh(2);   // and what nobody can read goes at once
        VkRenderPass s2 = pass(CLEAR, STORE, END, D32S8);
        assert(sd_begin(&g, s2, fb(s2, view(image(DEPTH))), 5, 5) != s2);
    }
    // Nothing to save: no store, or depth that is loaded.
    fresh(1);
    VkRenderPass a = pass(CLEAR, NOSTORE, END, VK_FORMAT_D32_SFLOAT), b = pass(LOAD, STORE, END, D32S8);
    VkFramebuffer fa = fb(a, view(image(DEPTH))), fb_ = fb(b, view(image(DEPTH)));
    assert(sd_begin(&g, a, fa, 1, 1) == a && sd_begin(&g, b, fb_, 1, 1) == b && said == 0);
    // Many framebuffers (portraits come and go), and more passes than the table holds: everything as asked.
    VkRenderPass s = pass(CLEAR, STORE, END, D32S8);
    VkFramebuffer keep = fb(s, view(image(DEPTH)));
    for (int k = 0; k < 5000; k++) fb(s, view(image(DEPTH)));
    assert(sd_begin(&g, s, keep, 1, 1) != s && !g.off);
    for (int k = 0; k < SD_PASSES; k++) pass(CLEAR, STORE, TEX, D32S8);
    assert(g.off && sd_begin(&g, s, keep, 1, 1) == s);
    fresh(0);
    puts("screendepth: ok");
    return 0;
}
