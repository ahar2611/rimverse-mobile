// The screen pass's depth (Dec 22 2026). The pass that ends on the screen clears its depth picture, draws,
// and then has the GPU write it out to memory (store op STORE). Every frame starts with a clear, so nobody
// reads it again: on a phone that is a full-screen write per frame for nothing, about 555 MB/s in Khronos'
// measurement at 2220x1080 and 60 fps.
//
// Vulkan lets the same framebuffer and pipelines run in a pass that differs only in load and store ops. So
// for such a pass a twin with DONT_CARE is made, and used for a framebuffer when that is safe BY THE RULES,
// not by observation: the depth picture was made without any usage that allows reading it (sampled, copied
// from, input attachment, storage), and no pass that keeps earlier depth (load op LOAD) has ever had it.
// Passes that draw into textures are never touched, some of those do read their depth later.
//
// When the picture could be read, nothing is changed; whether somebody really does is logged, once.
// That is how the engine makes it (S25 and RimWorld 1.7, 2026-12-22: usage 0x24, sampled), and in 20000
// frames nobody read it. RIMVERSE_SCREEN_DEPTH=2, for measuring whether the write costs anything: such a
// picture isn't written out either once nobody has read it for SD_UNREAD frames, and from the first read on
// it is again. That one frame could look wrong, so this is not a setting for players.
#ifndef RD_SCREENDEPTH_H
#define RD_SCREENDEPTH_H

#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

#ifndef SDLOG
#define SDLOG(...) ((void)0)
#endif

#define SD_PASSES 64
#define SD_WATCH 16
#define SD_UNREAD 600
#define SD_CAN_READ (VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT)
#define SD_KNOWN (1ull << 32)    // image map: made with a depth usage and still alive
#define SD_LOADED (1ull << 33)   // image map: a pass that keeps earlier depth has it
#define SD_SAID (1ull << 34)     // image map: the log line about it is out

typedef struct { uint64_t key, val; } SdSlot;           // key 0 = empty
typedef struct { SdSlot* s; uint32_t cap, used; } SdMap; // cap: a power of two; entries are overwritten, never removed

typedef struct {
    VkRenderPass pass, twin;
    uint32_t depth;              // its attachment number
    int loads, screen;
} SdPass;

typedef struct {
    pthread_mutex_t mu;
    int use;                     // 1: run the twin where it is safe; 2: also where nobody has read so far; 0: only say what would be done
    int off;                     // a table is full or memory ran out: everything as the engine asked
    SdMap images, views, fbs;    // image -> usage and flags; depth view -> image; framebuffer -> depth image
    SdPass pass[SD_PASSES];
    uint32_t passes;
    uint64_t watch[SD_WATCH];    // views of screen depth that could be read
    volatile uint32_t watched;
    unsigned saidRead, begun, swapped, saidUnread;
} ScreenDepth;

static SdSlot* sd_find(SdMap* m, uint64_t key) {
    if (!m->cap || !key) return NULL;
    for (uint32_t i = (uint32_t)((key * 0x9E3779B97F4A7C15ull) >> 32) & (m->cap - 1);; i = (i + 1) & (m->cap - 1)) {
        if (m->s[i].key == key) return &m->s[i];
        if (!m->s[i].key) return NULL;
    }
}

static int sd_put(SdMap* m, uint64_t key, uint64_t val) {
    SdSlot* hit = sd_find(m, key);
    if (hit) { hit->val = val; return 1; }
    if ((m->used + 1) * 2 > m->cap) {
        uint32_t cap = m->cap ? m->cap * 2 : 64;
        SdSlot* old = m->s;
        SdSlot* s = cap <= 65536 ? (SdSlot*)calloc(cap, sizeof *s) : NULL;
        if (!s) return 0;
        uint32_t n = m->cap;
        m->s = s; m->cap = cap; m->used = 0;
        for (uint32_t i = 0; i < n; i++) if (old[i].key) sd_put(m, old[i].key, old[i].val);
        free(old);
    }
    uint32_t i = (uint32_t)((key * 0x9E3779B97F4A7C15ull) >> 32) & (m->cap - 1);
    while (m->s[i].key) i = (i + 1) & (m->cap - 1);
    m->s[i].key = key; m->s[i].val = val;
    m->used++;
    return 1;
}

static int sd_has_stencil(VkFormat f) { return f == VK_FORMAT_D16_UNORM_S8_UINT || f == VK_FORMAT_D24_UNORM_S8_UINT || f == VK_FORMAT_D32_SFLOAT_S8_UINT || f == VK_FORMAT_S8_UINT; }
static int sd_has_depth(VkFormat f) { return f >= VK_FORMAT_D16_UNORM && f <= VK_FORMAT_D32_SFLOAT_S8_UINT && f != VK_FORMAT_S8_UINT; }

static void sd_image(ScreenDepth* g, VkImage img, const VkImageCreateInfo* i) {
    int depth = (i->usage & VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT) != 0;
    pthread_mutex_lock(&g->mu);
    if (depth || sd_find(&g->images, (uint64_t)img))   // a number the driver hands out again
        if (!sd_put(&g->images, (uint64_t)img, depth ? (i->usage | SD_KNOWN) : 0)) g->off = 1;
    pthread_mutex_unlock(&g->mu);
}

static void sd_image_gone(ScreenDepth* g, VkImage img) {
    pthread_mutex_lock(&g->mu);
    SdSlot* s = sd_find(&g->images, (uint64_t)img);
    if (s) s->val = 0;
    pthread_mutex_unlock(&g->mu);
}

static void sd_view(ScreenDepth* g, VkImageView v, VkImage img) {
    pthread_mutex_lock(&g->mu);
    SdSlot* s = sd_find(&g->images, (uint64_t)img);
    int depth = s && s->val;
    if (depth || sd_find(&g->views, (uint64_t)v))
        if (!sd_put(&g->views, (uint64_t)v, depth ? (uint64_t)img : 0)) g->off = 1;
    for (uint32_t k = 0; k < g->watched; k++) if (g->watch[k] == (uint64_t)v) g->watch[k] = 0;
    pthread_mutex_unlock(&g->mu);
}

// After the driver made the pass. create: the driver's own vkCreateRenderPass.
static void sd_pass(ScreenDepth* g, VkDevice d, PFN_vkCreateRenderPass create, const VkRenderPassCreateInfo* i, VkRenderPass made) {
    uint32_t depth = VK_ATTACHMENT_UNUSED;
    int screen = 0, loads = 0;
    for (uint32_t s = 0; s < i->subpassCount; s++) {
        const VkAttachmentReference* r = i->pSubpasses[s].pDepthStencilAttachment;
        if (r && r->attachment < i->attachmentCount) depth = r->attachment;
    }
    for (uint32_t k = 0; k < i->attachmentCount; k++) if (i->pAttachments[k].finalLayout == VK_IMAGE_LAYOUT_PRESENT_SRC_KHR) screen = 1;
    VkRenderPass twin = VK_NULL_HANDLE;
    if (depth != VK_ATTACHMENT_UNUSED) {
        const VkAttachmentDescription* at = &i->pAttachments[depth];
        loads = (sd_has_depth(at->format) && at->loadOp == VK_ATTACHMENT_LOAD_OP_LOAD) || (sd_has_stencil(at->format) && at->stencilLoadOp == VK_ATTACHMENT_LOAD_OP_LOAD);
        int stores = (sd_has_depth(at->format) && at->storeOp == VK_ATTACHMENT_STORE_OP_STORE) || (sd_has_stencil(at->format) && at->stencilStoreOp == VK_ATTACHMENT_STORE_OP_STORE);
        screen = screen && !loads && stores && i->subpassCount == 1;
        VkAttachmentDescription* copy = screen ? (VkAttachmentDescription*)malloc(i->attachmentCount * sizeof *copy) : NULL;
        if (copy) {
            memcpy(copy, i->pAttachments, i->attachmentCount * sizeof *copy);
            copy[depth].storeOp = copy[depth].stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
            VkRenderPassCreateInfo info = *i;
            info.pAttachments = copy;
            if (create(d, &info, NULL, &twin) != VK_SUCCESS) twin = VK_NULL_HANDLE;
            free(copy);
        }
    }
    pthread_mutex_lock(&g->mu);
    uint32_t at = g->passes;
    for (uint32_t k = 0; k < g->passes; k++) if (g->pass[k].pass == made || !g->pass[k].pass) { at = k; break; }
    if (depth != VK_ATTACHMENT_UNUSED || at < g->passes) {
        if (at == SD_PASSES) g->off = 1;
        else {
            SdPass p = { depth == VK_ATTACHMENT_UNUSED ? VK_NULL_HANDLE : made, twin, depth, loads, twin != VK_NULL_HANDLE };
            g->pass[at] = p;
            if (at == g->passes) g->passes++;
        }
    }
    pthread_mutex_unlock(&g->mu);
}

// The twin to destroy along with this pass, if there is one.
static VkRenderPass sd_pass_gone(ScreenDepth* g, VkRenderPass p) {
    VkRenderPass twin = VK_NULL_HANDLE;
    if (!p) return twin;
    pthread_mutex_lock(&g->mu);
    for (uint32_t k = 0; k < g->passes; k++) if (g->pass[k].pass == p) { twin = g->pass[k].twin; memset(&g->pass[k], 0, sizeof g->pass[k]); break; }
    pthread_mutex_unlock(&g->mu);
    return twin;
}

static const SdPass* sd_pass_of(const ScreenDepth* g, VkRenderPass p) {
    for (uint32_t k = 0; k < g->passes; k++) if (p && g->pass[k].pass == p) return &g->pass[k];
    return NULL;
}

static void sd_framebuffer(ScreenDepth* g, VkFramebuffer fb, const VkFramebufferCreateInfo* i) {
    pthread_mutex_lock(&g->mu);
    const SdPass* p = sd_pass_of(g, i->renderPass);
    uint64_t img = 0;
    if (p && i->pAttachments && p->depth < i->attachmentCount && !(i->flags & VK_FRAMEBUFFER_CREATE_IMAGELESS_BIT)) {
        SdSlot* v = sd_find(&g->views, (uint64_t)i->pAttachments[p->depth]);
        img = v ? v->val : 0;
        SdSlot* s = sd_find(&g->images, img);
        if (s && p->loads) s->val |= SD_LOADED;
        if (s && p->screen && (s->val & SD_CAN_READ)) {
            uint64_t view = (uint64_t)i->pAttachments[p->depth];
            uint32_t k = 0;
            while (k < g->watched && g->watch[k] && g->watch[k] != view) k++;
            if (k < SD_WATCH) { g->watch[k] = view; if (k == g->watched) g->watched++; }
        }
    }
    if (img || sd_find(&g->fbs, (uint64_t)fb))
        if (!sd_put(&g->fbs, (uint64_t)fb, img)) g->off = 1;
    pthread_mutex_unlock(&g->mu);
}

// The pass to begin: the engine's own, or its twin.
static VkRenderPass sd_begin(ScreenDepth* g, VkRenderPass pass, VkFramebuffer fb, uint32_t w, uint32_t h) {
    VkRenderPass use = pass;
    pthread_mutex_lock(&g->mu);
    const SdPass* p = sd_pass_of(g, pass);
    if (p && !g->off) {
        SdSlot* f = sd_find(&g->fbs, (uint64_t)fb);
        SdSlot* s = f ? sd_find(&g->images, f->val) : NULL;
        if (s && s->val && p->loads) s->val |= SD_LOADED;
        if (p->screen) {
            g->begun++;
            int could = s && (s->val & SD_CAN_READ), safe = s && s->val && !could && !(s->val & SD_LOADED);
            if (s && s->val && !(s->val & SD_SAID)) {
                s->val |= SD_SAID;
                SDLOG("screen depth %ux%u, usage 0x%x: %s", w, h, (unsigned)(s->val & 0xffffffffu),
                      could ? "made so that it can be read, stays as the engine asked"
                      : !safe ? "another pass goes on with it, stays as the engine asked"
                      : g->use ? "nobody can read it after the frame, not written out any more"
                               : "nobody can read it after the frame, still written out (RIMVERSE_SCREEN_DEPTH=1 stops that)");
            }
            if (g->use == 2 && could && !g->saidRead && !(s->val & SD_LOADED) && g->begun > SD_UNREAD) {
                safe = 1;
                if (!g->saidUnread++) SDLOG("screen depth: nobody has read it in %d frames, not written out any more until somebody does", SD_UNREAD);
            }
            if (safe && g->use) { use = p->twin; g->swapped++; }
            if (g->begun == 20000 && g->watched)
                SDLOG("screen depth: after 20000 frames %s", g->saidRead ? "somebody reads it" : "nobody has read it");
        }
    }
    pthread_mutex_unlock(&g->mu);
    return use;
}

static void sd_said_read(ScreenDepth* g, const char* how) {
    pthread_mutex_lock(&g->mu);
    if (!g->saidRead++) SDLOG("screen depth: read (%s)", how);
    pthread_mutex_unlock(&g->mu);
}

// A descriptor that lets a shader read this view. Called for every one written, so it costs nothing while no
// screen depth can be read.
static void sd_sampled(ScreenDepth* g, VkImageView v) {
    if (g->saidRead) return;
    for (uint32_t k = 0, n = g->watched; k < n; k++) if (v && g->watch[k] == (uint64_t)v) { sd_said_read(g, "a shader's texture"); return; }
}

// A copy or blit out of this image.
static void sd_copied(ScreenDepth* g, VkImage img) {
    if (g->saidRead || !g->watched) return;
    int hit = 0;
    pthread_mutex_lock(&g->mu);
    for (uint32_t k = 0; k < g->watched; k++) { SdSlot* v = sd_find(&g->views, g->watch[k]); if (v && v->val == (uint64_t)img) hit = 1; }
    pthread_mutex_unlock(&g->mu);
    if (hit) sd_said_read(g, "a copy");
}
#endif
