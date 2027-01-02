#!/bin/bash
# check.sh NDK: the kept pipeline cache from start to start, checked on this computer with a made-up driver.
set -e
cd "$(dirname "$0")"; t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
inc="$1/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include"
mkdir -p "$t/inc/sys"; ln -s "$inc/vulkan" "$inc/vk_video" "$t/inc/"
printf '#pragma once\n#define PROP_VALUE_MAX 92\nstatic int __system_property_get(const char* n, char* v) { (void)n; v[0] = 0; return 0; }\n' > "$t/inc/sys/system_properties.h"
gcc -O1 -g -w -fsanitize=address,undefined -rdynamic "-I$t/inc" -I../gpu-blocks kept.c -o "$t/kept" -ldl -lpthread -lm
HOME="$t" ASAN_OPTIONS=detect_leaks=0 "$t/kept"
