#!/bin/bash
# check.sh: left and right in the game's sound, measured on this computer without a sound device.
set -e
cd "$(dirname "$0")"; t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
mkdir -p "$t/inc/android"
printf '#pragma once\n#define ANDROID_LOG_INFO 4\n#define ANDROID_LOG_WARN 5\nstatic int __android_log_print(int l, const char* t, const char* f, ...) { (void)l; (void)t; (void)f; return 0; }\n' > "$t/inc/android/log.h"
gcc -O1 -w -D_GNU_SOURCE "-I$t/inc" sides.c -o "$t/sides" -ldl -lpthread -lm
"$t/sides" 2> /dev/null
