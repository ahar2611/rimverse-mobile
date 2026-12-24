#!/bin/bash
# check.sh VULKAN_HEADERS LIBVK_SWIFTSHADER.SO: copies out of pictures the launcher made smaller, checked on this computer.
#   VULKAN_HEADERS = the folder with vulkan/ and vk_video/, e.g. the NDK's sysroot/usr/include
set -e
cd "$(dirname "$0")"; t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
mkdir -p "$t/inc/sys"; ln -s "$1/vulkan" "$1/vk_video" "$t/inc/"
printf '#pragma once\n#define PROP_VALUE_MAX 92\nstatic int __system_property_get(const char* n, char* v) { (void)n; v[0] = 0; return 0; }\n' > "$t/inc/sys/system_properties.h"
gcc -O1 -g -w -fsanitize=address,undefined "-I$t/inc" -I../gpu-blocks copies.c -o "$t/copies" -ldl -lpthread -lm
export HOME="$t" ASAN_OPTIONS=detect_leaks=0 DRIVER="$2"
"$t/copies"; RIMDROID_TEX_SHRINK=0 "$t/copies"
echo good
