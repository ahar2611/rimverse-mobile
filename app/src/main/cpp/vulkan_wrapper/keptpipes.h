// The file compiled pipelines are kept in from one start to the next, and the note that one is being
// built right now. Plain files only, no Vulkan: tools/kept-pipes-check runs all of it on a PC.
#pragma once
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

// Behind the driver's data: a mark and a check number over the data. The driver only looks at its own
// header, so a file with a damaged middle must never reach it.
typedef struct { uint32_t mark, version; uint64_t sum; } KpTail;
#define KP_MARK 0x50565652u   // "RVVP"

static uint64_t kp_sum(const unsigned char* d, size_t n) {
    uint64_t h = 0xcbf29ce484222325ull ^ n, w;
    for (; n >= 8; d += 8, n -= 8) { memcpy(&w, d, 8); h = (h ^ w) * 0x100000001b3ull; h ^= h >> 29; }
    for (; n; d++, n--) h = (h ^ *d) * 0x100000001b3ull;
    return h;
}

// The driver's data out of the file, for free(); NULL with the reason in *why.
static unsigned char* kp_read(const char* path, size_t most, size_t* n, const char** why) {
    *n = 0;
    FILE* f = fopen(path, "rb");
    if (!f) { *why = "no saved cache yet"; return NULL; }
    struct stat st;
    unsigned char* d = NULL;
    *why = "saved cache unreadable or too big";
    if (fstat(fileno(f), &st) == 0 && st.st_size > (off_t)sizeof(KpTail) && (uint64_t)st.st_size <= most + sizeof(KpTail) &&
        (d = (unsigned char*)malloc((size_t)st.st_size)) && fread(d, 1, (size_t)st.st_size, f) == (size_t)st.st_size) {
        KpTail t;
        size_t size = (size_t)st.st_size - sizeof t;
        memcpy(&t, d + size, sizeof t);
        if (t.mark == KP_MARK && t.version == 1 && t.sum == kp_sum(d, size)) { *n = size; *why = "loaded"; }
        else *why = "saved cache is damaged or from an older Rimverse";
    }
    fclose(f);
    if (!*n) { free(d); d = NULL; }
    return d;
}

// Written beside it and put in its place only when it is whole.
static int kp_write(const char* path, const unsigned char* d, size_t n) {
    char tmp[620];
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    KpTail t = { KP_MARK, 1, kp_sum(d, n) };
    FILE* f = fopen(tmp, "wb");
    int ok = f && fwrite(d, 1, n, f) == n && fwrite(&t, 1, sizeof t, f) == sizeof t;
    if (f) { ok = fflush(f) == 0 && ok; ok = fsync(fileno(f)) == 0 && ok; fclose(f); }
    ok = ok && rename(tmp, path) == 0;
    if (!ok) unlink(tmp);
    return ok;
}

// How many pipelines are being built, in a file: what was written stays when the process dies, so the
// next start sees that the last one ended inside the driver. Returns the file, -1 without one.
static int kp_note_open(const char* path, int* diedInside) {
    uint32_t v = 0;
    *diedInside = 0;
    int fd = open(path, O_RDWR | O_CREAT | O_CLOEXEC, 0600);
    if (fd < 0) return -1;
    if (pread(fd, &v, sizeof v, 0) == (ssize_t)sizeof v && v) *diedInside = 1;
    v = 0;
    if (pwrite(fd, &v, sizeof v, 0) != (ssize_t)sizeof v) { close(fd); unlink(path); return -1; }
    return fd;
}

static void kp_note(int fd, uint32_t building) {
    if (fd >= 0 && pwrite(fd, &building, sizeof building, 0) != (ssize_t)sizeof building) { /* only a note */ }
}
