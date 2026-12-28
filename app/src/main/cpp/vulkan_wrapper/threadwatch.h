// LAB BUILDS ONLY, never on master. Vulkan leaves it to the program that a command pool (with everything recorded into
// its command buffers), a descriptor pool and a queue are used by one thread at a time; the driver doesn't check, and a
// second thread in there at the same moment damages the driver's own memory. This writes down when that happens, and
// which threads use what one after the other. RIMVERSE_THREAD_WATCH=0 turns it off.
#define TW_MAX 2048
struct TwUse { uint64_t h; const char *kind, *what; int tid, depth, last; unsigned uses, switches; };
static TwUse g_tw[TW_MAX];
static unsigned g_twCount, g_twClashes, g_twSaid;
static pthread_mutex_t g_twMu = PTHREAD_MUTEX_INITIALIZER;
static HMap g_twAt;      // handle -> its place + 1
static HMap g_twPools;   // command buffer -> its pool
static uint64_t g_twQueue;
static int g_twOn = -1;
static __thread int t_twTid;
static struct { int tid; unsigned passes; } g_twPass[8];

static int tw_tid(void) { if (!t_twTid) t_twTid = (int)gettid(); return t_twTid; }

static TwIn tw_in(const char* kind, uint64_t h, const char* what) {
    TwIn in = { NULL };
    if (g_twOn < 0) { const char* e = getenv("RIMVERSE_THREAD_WATCH"); g_twOn = !e || strcmp(e, "0") != 0; }
    if (!h || !g_twOn) return in;
    const int me = tw_tid();
    pthread_mutex_lock(&g_twMu);
    MapSlot* at = hmap_find(&g_twAt, h);
    TwUse* u = at ? &g_tw[at->a - 1] : NULL;
    if (!u && g_twCount < TW_MAX) {
        u = &g_tw[g_twCount++];
        u->h = h; u->kind = kind;
        hmap_put(&g_twAt, h, g_twCount, 0);
    }
    if (u) {
        if (u->depth && u->tid != me) {
            g_twClashes++;
            if (g_twSaid < 60) {
                g_twSaid++;
                PDIAG("watch: AT THE SAME TIME: %s %llx, thread %d in %s while thread %d is still in %s", kind, (unsigned long long)h, me, what, u->tid, u->what);
            }
        } else {
            if (u->last && u->last != me && ++u->switches <= 2 && g_twSaid < 60) {
                g_twSaid++;
                PDIAG("watch: %s %llx goes from thread %d (%s) to thread %d (%s)", kind, (unsigned long long)h, u->last, u->what, me, what);
            }
            u->tid = u->last = me; u->what = what; u->depth++; u->uses++;
            in.u = u;
        }
    }
    pthread_mutex_unlock(&g_twMu);
    return in;
}

static void tw_out(TwIn* in) {
    if (!in->u) return;
    pthread_mutex_lock(&g_twMu);
    if (in->u->depth > 0) in->u->depth--;
    pthread_mutex_unlock(&g_twMu);
}

static uint64_t tw_pool(VkCommandBuffer cb) {
    pthread_mutex_lock(&g_twMu);
    MapSlot* s = hmap_find(&g_twPools, (uint64_t)(uintptr_t)cb);
    uint64_t p = s ? s->a : 0;
    pthread_mutex_unlock(&g_twMu);
    return p;
}

static void tw_buffers(VkCommandPool p, uint32_t n, const VkCommandBuffer* cbs) {
    pthread_mutex_lock(&g_twMu);
    for (uint32_t i = 0; i < n; i++) hmap_put(&g_twPools, (uint64_t)(uintptr_t)cbs[i], (uint64_t)p, 0);
    pthread_mutex_unlock(&g_twMu);
}

// A pass begins: which threads do that, and since when a second one does.
static void tw_pass(VkCommandBuffer cb, const VkRenderPassBeginInfo* info) {
    const int me = tw_tid();
    pthread_mutex_lock(&g_twMu);
    for (int i = 0; i < 8; i++) {
        if (g_twPass[i].tid && g_twPass[i].tid != me) continue;
        if (!g_twPass[i].tid) {
            g_twPass[i].tid = me;
            PDIAG("watch: thread %d begins its first pass (it is number %d to do so), %ux%u, framebuffer %llx, command buffer %llx", me, i + 1,
                  info->renderArea.extent.width, info->renderArea.extent.height, (unsigned long long)info->framebuffer, (unsigned long long)(uintptr_t)cb);
        }
        g_twPass[i].passes++;
        break;
    }
    pthread_mutex_unlock(&g_twMu);
}

static void tw_summary(void) {
    char buf[700]; int m = 0;
    pthread_mutex_lock(&g_twMu);
    pd_app(buf, &m, "watch: threads: used at the same time %u times; passes", g_twClashes);
    for (int i = 0; i < 8 && g_twPass[i].tid; i++) pd_app(buf, &m, " %d:%u", g_twPass[i].tid, g_twPass[i].passes);
    pd_app(buf, &m, "; handed over");
    unsigned n = 0;
    for (unsigned i = 0; i < g_twCount && n < 12; i++) if (g_tw[i].switches) { n++; pd_app(buf, &m, " %s %llx %u of %u", g_tw[i].kind, (unsigned long long)g_tw[i].h, g_tw[i].switches, g_tw[i].uses); }
    pthread_mutex_unlock(&g_twMu);
    PDIAG("%s", buf);
}
