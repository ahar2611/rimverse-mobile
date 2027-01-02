// The file compiled pipelines are kept in from one start to the next, and the note that one is being
// built right now. Plain files only, no Vulkan: tools/kept-pipes-check runs all of it on a PC.
#pragma once
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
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

// What a start leaves for the next one, in a file of its own: written with pwrite, so it stays when the process
// dies. It tells whether the last start ended inside the driver, and how often that happened with kept data.
typedef struct {
    uint32_t mark;
    uint8_t driver[24];   // vendor, device and UUID: another driver starts from nothing
    uint32_t inside;      // calls into the driver that have to do with the cache, right now
    uint32_t slow;        // the one running takes long: whoever closes the game then may well be the player
    uint32_t kept;        // this start uses kept data
    uint32_t built;       // pipelines built in this start
    uint32_t points;      // KP_FAST or KP_SLOW for each bad end
    uint32_t need;        // pipelines built at the latest bad end: a good start has to get further
    int64_t since;        // when the latest bad end was counted, seconds
} KpNote;
#define KP_NOTE_MARK 0x4e565652u   // "RVVN"
#define KP_FAST 2u        // the process died inside the driver
#define KP_SLOW 1u        // it ended during a long build, or the graphics device was lost
#define KP_ENOUGH 4u      // from here on nothing is kept any more with this driver
#define KP_AGAIN (30 * 86400)   // until so much later: it may have been bad luck, and a phone may never get another driver

static int kp_note_write(int fd, const KpNote* n) { return pwrite(fd, n, sizeof *n, 0) == (ssize_t)sizeof *n; }

// Reads what the last start left, counts it, and begins this start's. Returns the file, -1 without one.
// *ended: the last start ended inside the driver, so what it kept must go.
static int kp_note_open(const char* path, const uint8_t driver[24], KpNote* n, int* ended) {
    *ended = 0;
    int fd = open(path, O_RDWR | O_CREAT | O_CLOEXEC, 0600);
    if (fd < 0) return -1;
    if (pread(fd, n, sizeof *n, 0) != (ssize_t)sizeof *n || n->mark != KP_NOTE_MARK || memcmp(n->driver, driver, 24)) {
        memset(n, 0, sizeof *n);
        n->mark = KP_NOTE_MARK;
        memcpy(n->driver, driver, 24);
    }
    int64_t now = (int64_t)time(NULL);
    if (n->inside) {
        *ended = 1;
        n->since = now;
        if (n->points < KP_ENOUGH) n->points += n->slow ? KP_SLOW : KP_FAST;
        if (n->need < n->built) n->need = n->built;
    } else if (n->kept && n->built > n->need && n->points < KP_ENOUGH) n->points = n->need = 0;   // kept data went well, further than last time
    if (n->points >= KP_ENOUGH && (now - n->since > KP_AGAIN || now < n->since)) n->points = n->need = 0;
    n->inside = n->slow = n->kept = n->built = 0;
    if (!kp_note_write(fd, n)) { close(fd); unlink(path); return -1; }
    return fd;
}
