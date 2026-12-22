// $HOME/memory.log: what the game's memory is made of, a few lines a minute, in a file of its own.
//
// The same numbers go to logcat, but some makers drop apps' own log lines (a nubia NX711J, Dec 22 2026:
// the game was killed at 4.95 GB and its report had nothing on what the 4.95 GB were), and a killed
// process leaves no other trace. ClrActivity starts the file for each game (the last game's becomes
// memory.prev.log) and adds the process and phone totals; libvma, libvulkan and libwaylithaudio add
// theirs through this header. The bug report takes both files (LogExporter).
#ifndef RD_MEMFILE_H
#define RD_MEMFILE_H

#include <fcntl.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>

#define RD_MEMFILE_EVERY_S 30

// True when *last is RD_MEMFILE_EVERY_S old, and moves it on. The caller holds its own lock.
static inline int rd_memfile_due(long* last) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    if (*last && (long)t.tv_sec - *last < RD_MEMFILE_EVERY_S) return 0;
    *last = (long)t.tv_sec;
    return 1;
}

// One line, in one write: lines of different threads never mix.
__attribute__((format(printf, 1, 2)))
static inline void rd_memfile_line(const char* fmt, ...) {
    const char* home = getenv("HOME");
    char path[512], line[1400];
    if (!home || snprintf(path, sizeof path, "%s/memory.log", home) >= (int)sizeof path) return;
    time_t now = time(NULL);
    struct tm tm;
    if (!localtime_r(&now, &tm)) return;
    size_t n = strftime(line, sizeof line, "%H:%M:%S ", &tm);
    va_list ap;
    va_start(ap, fmt);
    int k = vsnprintf(line + n, sizeof line - n - 1, fmt, ap);
    va_end(ap);
    if (k < 0) return;
    n += (size_t)k < sizeof line - n - 1 ? (size_t)k : sizeof line - n - 2;
    line[n++] = '\n';
    int fd = open(path, O_WRONLY | O_APPEND | O_CLOEXEC);   // ClrActivity makes the file: no file, no log
    if (fd < 0) return;
    ssize_t w = write(fd, line, n);
    (void)w;
    close(fd);
}

#endif
