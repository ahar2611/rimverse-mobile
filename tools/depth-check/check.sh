#!/bin/bash
# check.sh VULKAN_HEADERS LIBVK_SWIFTSHADER.SO: depth that nobody reads, checked on this computer.
#   VULKAN_HEADERS = the folder with vulkan/ and vk_video/, e.g. the NDK's sysroot/usr/include
set -e
cd "$(dirname "$0")"; t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
mkdir -p "$t/inc/sys"; ln -s "$1/vulkan" "$1/vk_video" "$t/inc/"
printf '#pragma once\n#define PROP_VALUE_MAX 92\nstatic int __system_property_get(const char* n, char* v) { (void)n; v[0] = 0; return 0; }\n' > "$t/inc/sys/system_properties.h"
flags="-O1 -g -w -fsanitize=address,undefined -I$t/inc -I../gpu-blocks"
gcc $flags passes.c -o "$t/passes" -ldl -lpthread -lm
g++ -std=c++17 $flags memory.cpp -o "$t/memory" -ldl -lpthread
export HOME="$t" ASAN_OPTIONS=detect_leaks=0
"$t/memory" "$2"; NO_SUCH_MEMORY=1 "$t/memory" "$2"; RIMVERSE_DEPTH_MEMORY=0 "$t/memory" "$2"; RIMVERSE_DEPTH_STORE=0 "$t/memory" "$2"
"$t/passes"; RIMVERSE_DEPTH_STORE=0 "$t/passes"
"$t/memory" "$2"   # the start after a shader was given one of the screen's
echo good
