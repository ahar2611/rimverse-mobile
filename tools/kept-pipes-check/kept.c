// The kept pipeline cache (vulkan_wrapper.c, keptpipes.h) from one start to the next, with a made-up driver: its
// cache holds the numbers of the pipelines it has made, a number it has is ready at once. Every start is a process
// of its own, as in the game. See check.sh.
#define _GNU_SOURCE
#include "../../app/src/main/cpp/vulkan_wrapper/vulkan_wrapper.c"
#include <sys/wait.h>
uint64_t rd_bc_transcode(const RdBcRegion* regions, uint32_t count, int astc) { return 0; }

typedef struct { uint32_t head[4]; uint8_t uuid[16]; uint32_t have[64], n; } Cache;
static uint32_t driverIs = 7;                 // another driver version has another UUID
static int off;                               // ours isn't used in the next starts, so the engine's own has to be
static int dieAt, dieKept, dieTaking, dieGiving, slowAt, lostAt, refuses, compiled, ready;
static const void* lastUsed;

void vkGetPhysicalDeviceProperties(VkPhysicalDevice pd, VkPhysicalDeviceProperties* p) {
    memset(p, 0, sizeof *p); p->vendorID = 0x5143; p->deviceID = 610; memset(p->pipelineCacheUUID, (int)driverIs, 16);
}
static VkResult VKAPI_CALL d_create(VkDevice d, const VkPipelineCacheCreateInfo* i, const VkAllocationCallbacks* a, VkPipelineCache* out) {
    if (i->initialDataSize && dieTaking) abort();
    if (i->initialDataSize && refuses) return VK_ERROR_INITIALIZATION_FAILED;
    Cache* c = calloc(1, sizeof *c);
    uint32_t h[4] = { 32, 1, 0x5143, 610 }; memcpy(c->head, h, 16); memset(c->uuid, (int)driverIs, 16);
    if (i->initialDataSize) { c->n = (uint32_t)(i->initialDataSize - 32) / 4; memcpy(c->have, (const char*)i->pInitialData + 32, c->n * 4); }
    *out = (VkPipelineCache)c; return VK_SUCCESS;
}
static VkResult VKAPI_CALL d_data(VkDevice d, VkPipelineCache pc, size_t* n, void* to) {
    Cache* c = (Cache*)pc; *n = 32 + c->n * 4;
    if (to && dieGiving) abort();
    if (to) { memcpy(to, c, 32); memcpy((char*)to + 32, c->have, c->n * 4); }
    return VK_SUCCESS;
}
static void VKAPI_CALL d_destroy(VkDevice d, VkPipelineCache c, const VkAllocationCallbacks* a) { free((void*)c); }
static void VKAPI_CALL d_destroyDevice(VkDevice d, const VkAllocationCallbacks* a) {}
static VkResult VKAPI_CALL d_pipes(VkDevice d, VkPipelineCache pc, uint32_t n, const VkComputePipelineCreateInfo* i, const VkAllocationCallbacks* a, VkPipeline* p) {
    Cache* c = (Cache*)pc; uint32_t want = i->stage.flags;
    lastUsed = c;
    if ((int)want == dieAt) abort();
    if ((int)want == slowAt) { sleep(5); abort(); }
    for (uint32_t k = 0; c && k < c->n; k++) if (c->have[k] == want) { if (dieKept) abort(); ready++; return VK_SUCCESS; }
    compiled++; if (c) c->have[c->n++] = want;
    return VK_SUCCESS;
}
static VkResult VKAPI_CALL d_submit(VkQueue q, uint32_t n, const VkSubmitInfo* i, VkFence f) { return VK_ERROR_DEVICE_LOST; }
static PFN_vkVoidFunction VKAPI_CALL d_proc(VkDevice d, const char* n) {
    return (PFN_vkVoidFunction)(!strcmp(n, "vkCreatePipelineCache") ? (void*)d_create : !strcmp(n, "vkGetPipelineCacheData") ? (void*)d_data
                              : !strcmp(n, "vkDestroyPipelineCache") ? (void*)d_destroy : NULL);
}

static int bad;
// One start: the engine's own cache (engine 0 none, 1 empty, 2 with data), then pipelines 1..n; clean = the device is taken down.
static void start(const char* what, int engine, int n, int wantCompiled, int wantReady, int wantDead) {
    fflush(stdout);
    pid_t pid = fork();
    if (!pid) {
        if (wantDead) { freopen("/dev/null", "w", stderr); signal(SIGABRT, SIG_DFL); }
        g_real = dlopen(NULL, RTLD_NOW); g_gdpa = d_proc; g_pcPd = (VkPhysicalDevice)1;
        VkDevice dev = (VkDevice)2;
        PFN_vkCreatePipelineCache create = (PFN_vkCreatePipelineCache)hook("vkCreatePipelineCache", (PFN_vkVoidFunction)d_create);
        PFN_vkCreateComputePipelines pipes = (PFN_vkCreateComputePipelines)hook("vkCreateComputePipelines", (PFN_vkVoidFunction)d_pipes);
        PFN_vkDestroyDevice down = (PFN_vkDestroyDevice)hook("vkDestroyDevice", (PFN_vkVoidFunction)d_destroyDevice);
        PFN_vkQueueSubmit submit = (PFN_vkQueueSubmit)hook("vkQueueSubmit", (PFN_vkVoidFunction)d_submit);
        VkPipelineCache own = VK_NULL_HANDLE;
        uint32_t theirs[10] = { 32, 1, 0x5143, 610, 0, 0, 0, 0, 1, 2 };
        VkPipelineCacheCreateInfo ci = { VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO, NULL, 0, engine == 2 ? sizeof theirs : 0, theirs };
        if (engine) create(dev, &ci, NULL, &own);
        for (int k = 1; k <= n; k++) {
            VkComputePipelineCreateInfo p = { VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, .stage.flags = (uint32_t)k };
            VkPipeline out; pipes(dev, own, 1, &p, NULL, &out);
            if (k == lostAt) submit((VkQueue)3, 0, NULL, VK_NULL_HANDLE);
        }
        int ownUsed = own && lastUsed == (void*)own, mode = getenv("RIMVERSE_PIPECACHE") ? atoi(getenv("RIMVERSE_PIPECACHE")) : 1;
        down(dev, NULL);
        int ok = compiled == wantCompiled && ready == wantReady && (!own || ownUsed == (engine == 2 || mode != 1 || off));
        printf("%s %s: %d compiled, %d ready%s\n", ok ? "ok   " : "WRONG", what, compiled, ready, ownUsed ? ", with the engine's own" : "");
        fflush(stdout); _exit(!ok);
    }
    int s; waitpid(pid, &s, 0);
    if (wantDead) { int ok = WIFSIGNALED(s); printf("%s %s: %s\n", ok ? "ok   " : "WRONG", what, ok ? "closed inside the driver" : "did not close"); bad += !ok; }
    else bad += !(WIFEXITED(s) && WEXITSTATUS(s) == 0);
}
static uint32_t points(void) {
    char p[600]; pc_path(p, sizeof p, ".note");
    KpNote n = { 0 }; FILE* f = fopen(p, "rb"); if (f) { if (fread(&n, sizeof n, 1, f) != 1) n.points = 99; fclose(f); }
    return n.points;
}
static void later(int days) {                 // as if the latest bad end was so long ago
    char p[600]; pc_path(p, sizeof p, ".note"); KpNote n;
    int fd = open(p, O_RDWR); if (pread(fd, &n, sizeof n, 0) != sizeof n) bad++; n.since -= days * 86400LL; kp_note_write(fd, &n); close(fd);
}
static void want(const char* what, uint32_t p) { int ok = points() == p; printf("%s    %s: %u points\n", ok ? "ok   " : "WRONG", what, points()); bad += !ok; }
static void afresh(const char* what) {
    char p[600]; pc_path(p, sizeof p, ".bin"); unlink(p); pc_path(p, sizeof p, ".note"); unlink(p);
    printf("-- %s\n", what);
}
static void change(int how) {                 // 1 one bit, 2 half the file, 3 without our last 16 bytes (as beta 8 wrote it)
    char p[600]; pc_path(p, sizeof p, ".bin");
    FILE* f = fopen(p, "rb"); unsigned char b[4096]; size_t n = fread(b, 1, sizeof b, f); fclose(f);
    if (how == 1) b[n / 2] ^= 4; else n = how == 2 ? n / 2 : n - 16;
    f = fopen(p, "wb"); fwrite(b, 1, n, f); fclose(f);
}

int main(void) {
    start("first start", 1, 5, 5, 0, 0);
    start("second start", 1, 5, 0, 5, 0);
    start("one more pipeline", 1, 6, 1, 5, 0);
    start("the engine passes none", 0, 6, 0, 6, 0);
    start("the engine fills its own", 2, 6, 4, 2, 0);
    start("ours is still there", 1, 6, 0, 6, 0);
    change(1); start("one bit changed", 1, 6, 6, 0, 0);
    change(2); start("cut in half", 1, 6, 6, 0, 0);
    change(3); start("as beta 8 wrote it", 1, 6, 6, 0, 0);
    driverIs = 8; start("another driver version", 1, 6, 6, 0, 0);
    start("and again", 1, 6, 0, 6, 0);
    refuses = 1; start("the driver refuses it", 1, 6, 6, 0, 0); refuses = 0;
    dieAt = 3; start("the driver closes the game with kept data", 1, 6, 0, 0, 1);
    dieAt = 0; start("the start after that", 1, 6, 6, 0, 0);
    start("and the next", 1, 6, 0, 6, 0);
    setenv("RIMVERSE_PIPECACHE", "0", 1); start("switched off", 1, 6, 6, 0, 0);
    setenv("RIMVERSE_PIPECACHE", "2", 1); start("only what the engine has none for", 1, 6, 6, 0, 0);
    unsetenv("RIMVERSE_PIPECACHE"); start("on again", 1, 6, 0, 6, 0);

    afresh("a driver that closes the game when it gives a kept pipeline back"); dieKept = 1;
    start("1", 1, 6, 6, 0, 0); start("2", 1, 6, 0, 0, 1); start("3", 1, 6, 6, 0, 0); start("4", 1, 6, 0, 0, 1);
    off = 1; for (int k = 0; k < 3; k++) start("twice is enough", 1, 6, 6, 0, 0);
    off = dieKept = 0; driverIs = 9; start("the driver is replaced", 1, 6, 6, 0, 0); start("and kept again", 1, 6, 0, 6, 0);
    afresh("closes it when it takes the data"); dieTaking = 1;
    start("1", 1, 6, 6, 0, 0); start("2", 1, 6, 0, 0, 1); start("3", 1, 6, 6, 0, 0); start("4", 1, 6, 0, 0, 1);
    off = 1; for (int k = 0; k < 3; k++) start("twice is enough", 1, 6, 6, 0, 0);
    off = dieTaking = 0;
    afresh("closes it when it gives the data"); dieGiving = 1;
    start("1", 1, 6, 0, 0, 1); start("2", 1, 6, 0, 0, 1);
    off = 1; for (int k = 0; k < 3; k++) start("twice is enough", 1, 6, 6, 0, 0);
    later(29); start("29 days later", 1, 6, 6, 0, 0); later(2); off = dieGiving = 0;
    start("31 days later", 1, 6, 6, 0, 0); start("and kept again", 1, 6, 0, 6, 0);
    afresh("one bad end, then good ones");
    start("1", 1, 6, 6, 0, 0); dieAt = 4; start("2", 1, 6, 0, 0, 1); dieAt = 0;
    start("3", 1, 6, 6, 0, 0); start("4, not as far as the bad one", 1, 2, 0, 2, 0); start("5", 1, 6, 0, 6, 0); want("still counted", 2);
    start("6, after one that got further", 1, 6, 0, 6, 0); want("forgiven", 0);
    afresh("the player gives up during a long build");
    start("1", 1, 6, 6, 0, 0); slowAt = 7; start("2", 1, 7, 0, 0, 1); slowAt = 0;
    start("3", 1, 6, 6, 0, 0); want("counts half", 1); start("4", 1, 6, 0, 6, 0);
    afresh("the graphics device is lost");
    start("1", 1, 6, 6, 0, 0); lostAt = 4; start("2", 1, 6, 0, 6, 0); lostAt = 0; want("counts half", 1);
    start("3, nothing was kept", 1, 6, 6, 0, 0); start("4", 1, 6, 0, 6, 0);
    lostAt = 4; afresh("lost without kept data"); start("1", 1, 6, 6, 0, 0); lostAt = 0; want("not ours", 0); start("2", 1, 6, 0, 6, 0);
    afresh("no note can be left");
    char p[600]; pc_path(p, sizeof p, ".note"); start("1", 1, 6, 6, 0, 0); unlink(p); mkdir(p, 0700);
    off = 1; start("2, so nothing is used", 1, 6, 6, 0, 0); off = 0; rmdir(p); start("3", 1, 6, 0, 6, 0);
    printf(bad ? "%d WRONG\n" : "all good\n", bad);
    return !!bad;
}
