#!/bin/bash
# check.sh NDK DRIVER.SO: a graphics chip without the engine's depth format, checked on this computer.
#   DRIVER.SO = a software Vulkan driver that has D24_UNORM_S8_UINT and D32_SFLOAT_S8_UINT, e.g. Mesa's libvulkan_lvp.so
set -e
cd "$(dirname "$0")"; t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
inc="$1/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/include"
mkdir -p "$t/inc/sys"; ln -s "$inc/vulkan" "$inc/vk_video" "$t/inc/"
printf '#pragma once\n#define PROP_VALUE_MAX 92\nstatic int __system_property_get(const char* n, char* v) { (void)n; v[0] = 0; return 0; }\n' > "$t/inc/sys/system_properties.h"
for s in vert frag; do "$1/shader-tools/linux-x86_64/glslc" -mfmt=c quad.$s -o "$t/inc/quad.$s.inc"; done
gcc -O1 -g -w -fsanitize=address,undefined "-I$t/inc" -I../gpu-blocks depth.c -o "$t/depth" -ldl -lpthread -lm
export HOME="$t" ASAN_OPTIONS=detect_leaks=0 DRIVER="$2"
echo "a chip with both:";            WANT=130 "$t/depth"
echo "the same, asked to use D24:";  WANT=129 RIMVERSE_DEPTH24=1 "$t/depth"
echo "a chip with D24 only:";        WANT=129 MISSING=130 "$t/depth"
echo "a chip with D32 only:";        WANT=130 MISSING=129 RIMVERSE_DEPTH24=1 "$t/depth"
echo good
