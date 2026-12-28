// LAB BUILDS ONLY, never on master. On a Galaxy A31 (Mali) the driver once crashed at the FIRST use of a framebuffer
// that had been made 80 s before: something damaged or freed what it points to in between. On these phones a Vulkan
// handle is the address of the driver's own object. So this keeps a copy of the first bytes of each framebuffer, its
// views, their pictures and its pass, and of what the framebuffer and the views point to, looks at them ten times a second
// and right before each first use, and writes down when one of them changes and to what. It also writes down when a
// framebuffer, or a view or picture that a living framebuffer uses, is destroyed. Reading goes through the kernel, so
// an address that is gone is an answer and not a crash.
#include <sys/uio.h>
#include <sys/syscall.h>

#define FW_FBS 192
#define FW_PARTS 40
#define FW_BYTES 0x100
#define FW_CHILD 0x80

typedef struct { const char* what; uint64_t at; unsigned len, said; int gone; unsigned char was[FW_BYTES]; } FwPart;
typedef struct { uint64_t fb, views[4], images[4]; unsigned nViews, w, h, begins, parts; double made; FwPart p[FW_PARTS]; } FwFb;
static FwFb* g_fw[FW_FBS];
static pthread_mutex_t g_fwMu = PTHREAD_MUTEX_INITIALIZER;
static HMap g_fwViews;       // view -> picture
static int g_fwOn = -1;
static unsigned g_fwLooks, g_fwChanges;

static double fw_now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }

static int fw_read(uint64_t at, void* to, unsigned len) {
    struct iovec me = { to, len }, him = { (void*)(uintptr_t)(at & 0x00ffffffffffffffULL), len };
    return syscall(__NR_process_vm_readv, getpid(), &me, 1L, &him, 1L, 0L) == (long)len;
}

static void fw_say(const char* what, uint64_t fb, uint64_t at, const unsigned char* b, unsigned len) {
    char buf[1500]; int m = 0;
    pd_app(buf, &m, "watch: %s of framebuffer %llx at %llx:", what, (unsigned long long)fb, (unsigned long long)at);
    for (unsigned i = 0; i + 8 <= len; i += 8) { uint64_t v; memcpy(&v, b + i, 8); pd_app(buf, &m, " %llx", (unsigned long long)v); }
    PDIAG("%s", buf);
}

static void fw_part(FwFb* f, const char* what, uint64_t at, unsigned len) {
    if (!at || f->parts >= FW_PARTS) return;
    for (unsigned i = 0; i < f->parts; i++) if (f->p[i].at == at) return;
    FwPart* p = &f->p[f->parts];
    while (len >= 0x20 && !fw_read(at, p->was, len)) len /= 2;
    if (len < 0x20) return;
    p->what = what; p->at = at; p->len = len; p->said = 0; p->gone = 0;
    f->parts++;
}

// What looks like an address in the first bytes of `at`: watched too.
static void fw_children(FwFb* f, const char* what, unsigned part) {
    unsigned char b[FW_BYTES];
    unsigned len = f->p[part].len, n = 0;
    memcpy(b, f->p[part].was, len);
    for (unsigned i = 0; i + 8 <= len && n < 8; i += 8) {
        uint64_t v; memcpy(&v, b + i, 8);
        if ((v & 7) || v < 0x1000000000ULL || v >= 0x800000000000ULL) continue;
        unsigned before = f->parts;
        fw_part(f, what, v, FW_CHILD);
        if (f->parts > before) n++;
    }
}

static void fw_look(FwFb* f, const char* when) {
    for (unsigned i = 0; i < f->parts; i++) {
        FwPart* p = &f->p[i];
        unsigned char b[FW_BYTES];
        int first = !f->begins && when[0] == 'r';
        if (p->gone || (p->said >= 12 && !first)) continue;   // the bytes behind a small object are somebody else's and may change often
        if (!fw_read(p->at, b, p->len)) {
            p->gone = 1; g_fwChanges++;
            PDIAG("watch: %s of framebuffer %llx at %llx can't be read any more (%s, %.1f s after it was made, used %u times)", p->what,
                  (unsigned long long)f->fb, (unsigned long long)p->at, when, fw_now() - f->made, f->begins);
            continue;
        }
        if (!memcmp(b, p->was, p->len)) continue;
        char buf[1500]; int m = 0;
        p->said++; g_fwChanges++;
        pd_app(buf, &m, "watch: %s of framebuffer %llx (%ux%u) at %llx changed (%s, %.1f s after it was made, used %u times):", p->what, (unsigned long long)f->fb,
               f->w, f->h, (unsigned long long)p->at, when, fw_now() - f->made, f->begins);
        for (unsigned k = 0; k + 8 <= p->len; k += 8) {
            uint64_t o, n; memcpy(&o, p->was + k, 8); memcpy(&n, b + k, 8);
            if (o != n) pd_app(buf, &m, " +%x %llx>%llx", k, (unsigned long long)o, (unsigned long long)n);
        }
        PDIAG("%s", buf);
        memcpy(p->was, b, p->len);
    }
}

static void* fw_thread(void* x) {
    (void)x;
    pthread_setname_np(pthread_self(), "fbwatch");
    for (unsigned n = 1;; n++) {
        usleep(100000);
        pthread_mutex_lock(&g_fwMu);
        unsigned live = 0, unused = 0;
        for (int i = 0; i < FW_FBS; i++) if (g_fw[i]) { live++; if (!g_fw[i]->begins) unused++; fw_look(g_fw[i], "in passing"); }
        g_fwLooks++;
        pthread_mutex_unlock(&g_fwMu);
        if (n % 300 == 1) { tw_summary(); PDIAG("watch: %u framebuffers, %u not used yet, %u looks, %u changes", live, unused, g_fwLooks, g_fwChanges); }
    }
    return NULL;
}

static int fw_on(void) {
    if (g_fwOn < 0) {
        const char* e = getenv("RIMVERSE_FB_WATCH");
        g_fwOn = !e || strcmp(e, "0") != 0;
        pthread_t t;
        if (g_fwOn && !pthread_create(&t, NULL, fw_thread, NULL)) pthread_detach(t);
    }
    return g_fwOn;
}

static void fw_view_made(VkImageView view, VkImage img) {
    pthread_mutex_lock(&g_fwMu);
    if (fw_on()) hmap_put(&g_fwViews, (uint64_t)view, (uint64_t)img, 0);
    pthread_mutex_unlock(&g_fwMu);
}

static void fw_fb_made(VkFramebuffer fb, const VkFramebufferCreateInfo* info) {
    pthread_mutex_lock(&g_fwMu);
    if (!fw_on()) { pthread_mutex_unlock(&g_fwMu); return; }
    int at = -1;
    for (int i = 0; i < FW_FBS && at < 0; i++) if (!g_fw[i]) at = i;
    FwFb* f = at < 0 ? NULL : calloc(1, sizeof *f);
    if (f) {
        g_fw[at] = f;
        f->fb = (uint64_t)fb; f->w = info->width; f->h = info->height; f->made = fw_now();
        fw_part(f, "the object", f->fb, FW_BYTES);
        for (uint32_t k = 0; k < info->attachmentCount && k < 4 && info->pAttachments && !(info->flags & VK_FRAMEBUFFER_CREATE_IMAGELESS_BIT); k++) {
            f->views[k] = (uint64_t)info->pAttachments[k];
            MapSlot* img = hmap_find(&g_fwViews, f->views[k]);
            f->images[k] = img ? img->a : 0;
            f->nViews = k + 1;
            fw_part(f, "a view", f->views[k], FW_BYTES);
            fw_part(f, "a picture", f->images[k], FW_BYTES);
        }
        fw_part(f, "the pass", (uint64_t)info->renderPass, FW_BYTES);
        unsigned own = f->parts;
        for (unsigned i = 0; i < own; i++) {
            if (!strcmp(f->p[i].what, "the object")) fw_children(f, "what the object points to", i);
            else if (!strcmp(f->p[i].what, "a view")) fw_children(f, "what a view points to", i);
        }
        PDIAG("watch: framebuffer %llx (%ux%u) made, %u parts, thread %d", (unsigned long long)f->fb, f->w, f->h, f->parts, (int)gettid());
        for (unsigned i = 0; i < own; i++) fw_say(f->p[i].what, f->fb, f->p[i].at, f->p[i].was, f->p[i].len);
    }
    pthread_mutex_unlock(&g_fwMu);
}

static void fw_begin(VkFramebuffer fb, VkRenderPass pass) {
    pthread_mutex_lock(&g_fwMu);
    if (g_fwOn > 0)
        for (int i = 0; i < FW_FBS; i++) {
            FwFb* f = g_fw[i];
            if (!f || f->fb != (uint64_t)fb) continue;
            if (!f->begins) {
                PDIAG("watch: first use of framebuffer %llx (%ux%u), %.1f s after it was made, pass %llx, thread %d", (unsigned long long)f->fb, f->w, f->h,
                      fw_now() - f->made, (unsigned long long)pass, (int)gettid());
                fw_look(f, "right before its first use");
                for (unsigned k = 0; k < f->parts; k++) {
                    unsigned char b[FW_BYTES];
                    if (fw_read(f->p[k].at, b, f->p[k].len)) fw_say(f->p[k].what, f->fb, f->p[k].at, b, f->p[k].len);
                }
            }
            f->begins++;
            break;
        }
    pthread_mutex_unlock(&g_fwMu);
}

static void fw_fb_gone(VkFramebuffer fb) {
    pthread_mutex_lock(&g_fwMu);
    for (int i = 0; i < FW_FBS; i++) if (g_fw[i] && g_fw[i]->fb == (uint64_t)fb) {
        FwFb* f = g_fw[i];
        g_fw[i] = NULL;
        PDIAG("watch: framebuffer %llx (%ux%u) destroyed after %.1f s, used %u times, thread %d", (unsigned long long)f->fb, f->w, f->h, fw_now() - f->made, f->begins, (int)gettid());
        free(f);
        break;
    }
    pthread_mutex_unlock(&g_fwMu);
}

static void fw_other_gone(const char* what, uint64_t h) {
    if (!h) return;
    pthread_mutex_lock(&g_fwMu);
    if (what[0] == 'v') hmap_del(&g_fwViews, h);
    for (int i = 0; i < FW_FBS; i++) if (g_fw[i]) {
        FwFb* f = g_fw[i];
        for (unsigned k = 0; k < f->nViews; k++) if ((what[0] == 'v' ? f->views[k] : f->images[k]) == h)
            PDIAG("watch: %s %llx destroyed while framebuffer %llx (%ux%u, used %u times) still has it, thread %d", what, (unsigned long long)h, (unsigned long long)f->fb, f->w, f->h, f->begins, (int)gettid());
        // its bytes belong to somebody else from now on
        for (unsigned k = 0; k < f->parts; k++) if (f->p[k].at == h) f->p[k].gone = 1;
    }
    pthread_mutex_unlock(&g_fwMu);
}
