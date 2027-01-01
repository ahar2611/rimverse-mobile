// librdglibc.so — glibc's ABI for the libc calls where Android's bionic differs, for mods on
// RimWorld 1.7 (.NET) that P/Invoke "libc" as on desktop Linux. MonoMod inside Harmony asks for
// __errno_location (bionic calls it __errno), sysconf with glibc's numbering of the names, and mmap
// with a 32-bit offset; without them Harmony patches nothing. RimDroidClrHooks maps "libc" and
// "libdl.so.2" of those assemblies here; any other symbol is found in this library's dependencies
// (bionic's libc.so and libdl.so). Same translation box64 gives native Mono on 1.6
// (wrappedlibmonobdwgc.c).
//
// mkstemp also hands MonoMod the Android build of its exception helper (librdexhelper.so, see
// exhelper.c): MonoMod writes its glibc build to a mkstemp file and loads it from there. close
// leaves out a second close of that file.
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <limits.h>
#include <pthread.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#define API __attribute__((visibility("default")))
#define TAG "RimDroid/glibc"

// The exported names are glibc's; the C names differ so that bionic's own declarations of
// sysconf and mmap (whose signatures these do not share) stay out of the way.
API int* glibc_errno_location(void) __asm__("__errno_location");
API long glibc_sysconf(int name) __asm__("sysconf");
API void* glibc_mmap(void* addr, size_t length, int prot, int flags, int fd, int offset) __asm__("mmap");
API int glibc_mkstemp(char* path_template) __asm__("mkstemp");
API int glibc_close(int fd) __asm__("close");

static long (*real_sysconf)(int);
static void* (*real_mmap)(void*, size_t, int, int, int, off_t);
static int (*real_mkstemp)(char*);
static int (*real_close)(int);

// The helper files MonoMod was given and hasn't closed through us yet, see glibc_close.
static struct { int given, fd; dev_t dev; ino_t ino; } helper_files[4];
static pthread_mutex_t helper_files_lock = PTHREAD_MUTEX_INITIALIZER;

__attribute__((constructor)) static void init(void) {
    void* libc = dlopen("libc.so", RTLD_NOW | RTLD_NOLOAD);
    if (libc) {
        real_sysconf = (long (*)(int))dlsym(libc, "sysconf");
        real_mmap = (void* (*)(void*, size_t, int, int, int, off_t))dlsym(libc, "mmap");
        real_mkstemp = (int (*)(char*))dlsym(libc, "mkstemp");
        real_close = (int (*)(int))dlsym(libc, "close");
    }
    int ok = real_sysconf && real_mmap && real_mkstemp && real_close;
    __android_log_print(ok ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, TAG,
                        "glibc ABI for libc P/Invokes: %s", ok ? "ready" : "bionic libc not found");
}

static void remember_helper_file(int fd) {
    struct stat file;
    if (fstat(fd, &file) != 0) return;
    pthread_mutex_lock(&helper_files_lock);
    int at = -1;
    for (int i = 0; i < 4; i++) {
        if (helper_files[i].given && helper_files[i].fd == fd) { at = i; break; }
        if (!helper_files[i].given && at < 0) at = i;
    }
    if (at >= 0) {
        helper_files[at].given = 1;
        helper_files[at].fd = fd;
        helper_files[at].dev = file.st_dev;
        helper_files[at].ino = file.st_ino;
    }
    pthread_mutex_unlock(&helper_files_lock);
}

// MonoMod.Core drops its native exception helper (built for glibc, unloadable here) into a
// "mm-exhelper.so.XXXXXX" file and loads it by that name. The name becomes a link to our Android
// build next to this library; the descriptor MonoMod writes its own copy through now belongs to a
// file without a name, which disappears when MonoMod closes it.
int glibc_mkstemp(char* path_template) {
    if (!real_mkstemp) {
        errno = ENOSYS;
        return -1;
    }
    int fd = real_mkstemp(path_template);
    const char* base = strrchr(path_template, '/');
    base = base ? base + 1 : path_template;
    if (fd < 0 || strncmp(base, "mm-exhelper", 11) != 0) return fd;
    remember_helper_file(fd);
    Dl_info self;
    char helper[PATH_MAX];
    if (!dladdr((void*)glibc_mkstemp, &self) || !self.dli_fname) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "MonoMod's exception helper: cannot locate librdglibc.so");
        return fd;
    }
    const char* slash = strrchr(self.dli_fname, '/');
    int dir = slash ? (int)(slash - self.dli_fname) : 0;
    snprintf(helper, sizeof helper, "%.*s/librdexhelper.so", dir, self.dli_fname);
    if (access(helper, R_OK) != 0 || unlink(path_template) != 0 || symlink(helper, path_template) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "MonoMod's exception helper: cannot use %s: %s",
                            helper, strerror(errno));
        return fd;
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "MonoMod's exception helper: %s -> %s", path_template, helper);
    return fd;
}

// Harmony 2.4's MonoMod closes its helper file twice: its FileStream does, then MonoMod itself
// (Prepatcher brings such a Harmony; Harmony 3 has it right). Between the two another thread can
// get the same number for a file of its own, in a start mostly the graphics driver: that one was
// closed then, and Android ends the game for it ("fdsan: attempted to close file descriptor").
// So the second close is left out: the number no longer stands for the helper file.
int glibc_close(int fd) {
    if (!real_close) {
        errno = ENOSYS;
        return -1;
    }
    int given = 0;
    dev_t dev = 0;
    ino_t ino = 0;
    pthread_mutex_lock(&helper_files_lock);
    for (int i = 0; i < 4 && !given; i++) {
        if (!helper_files[i].given || helper_files[i].fd != fd) continue;
        given = 1;
        dev = helper_files[i].dev;
        ino = helper_files[i].ino;
        helper_files[i].given = 0;
    }
    pthread_mutex_unlock(&helper_files_lock);
    struct stat now;
    if (given && (fstat(fd, &now) != 0 || now.st_dev != dev || now.st_ino != ino)) {
        __android_log_print(ANDROID_LOG_INFO, TAG, "MonoMod's exception helper: file %d is closed already, second close left out", fd);
        return 0;
    }
    return real_close(fd);
}

int* glibc_errno_location(void) {
    return &errno;
}

// glibc numbers sysconf's names differently from bionic; translate the ones desktop code asks for.
long glibc_sysconf(int name) {
    int bionic;
    switch (name) {
        case 0: bionic = _SC_ARG_MAX; break;
        case 2: bionic = _SC_CLK_TCK; break;
        case 4: bionic = _SC_OPEN_MAX; break;
        case 30: bionic = _SC_PAGESIZE; break;
        case 31: bionic = _SC_RTSIG_MAX; break;
        case 83: bionic = _SC_NPROCESSORS_CONF; break;
        case 84: bionic = _SC_NPROCESSORS_ONLN; break;
        case 85: bionic = _SC_PHYS_PAGES; break;
        case 86: bionic = _SC_AVPHYS_PAGES; break;
        default:
            __android_log_print(ANDROID_LOG_WARN, TAG, "sysconf(%d): glibc name not translated, returning -1", name);
            errno = EINVAL;
            return -1;
    }
    return real_sysconf ? real_sysconf(bionic) : -1;
}

// MonoMod declares the offset as a 32-bit int: the upper half of the register is not ours to trust.
void* glibc_mmap(void* addr, size_t length, int prot, int flags, int fd, int offset) {
    if (!real_mmap) {
        errno = ENOSYS;
        return (void*)-1;
    }
    return real_mmap(addr, length, prot, flags, fd, (off_t)offset);
}
