#!/bin/bash
# check.sh: does the sound start whatever the phone did to the game's thread, and left and right in it. Measured on this
# computer, without a sound device.
set -e
cd "$(dirname "$0")"; t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
mkdir -p "$t/inc/android"
printf '#pragma once\n#define ANDROID_LOG_INFO 4\n#define ANDROID_LOG_WARN 5\nstatic int __android_log_print(int l, const char* t, const char* f, ...) { (void)l; (void)t; (void)f; return 0; }\n' > "$t/inc/android/log.h"
for c in start sides; do
    wrap=; [ $c = start ] && wrap=-Wl,--wrap=pthread_create,--wrap=pthread_attr_setschedparam
    gcc -O1 -w -D_GNU_SOURCE "-I$t/inc" $c.c -o "$t/$c" $wrap -ldl -lpthread -lm
    "$t/$c" 2> /dev/null
done
