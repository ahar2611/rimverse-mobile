#!/bin/bash
# check.sh LIBVK_SWIFTSHADER.SO [VULKAN HEADERS]: our libvma on this computer, the old way and ours (see check.cpp)
set -e
cd "$(dirname "$0")"; t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
[ -n "$2" ] && { mkdir "$t/inc"; ln -s "$2/vulkan" "$2/vk_video" "$t/inc/" 2>/dev/null || true; }
g++ -std=c++17 -O1 -w -I. ${2:+-I$t/inc} check.cpp -o "$t/check" -ldl -lpthread
echo "old:"; old=$(RIMVERSE_GPU_BLOCKS=0 "$t/check" "$1" | tee /dev/stderr | sed -n 's/EMPTY //p')
echo "blocks of 16 MB:"; RIMVERSE_GPU_BLOCKS=16 "$t/check" "$1"
echo "ours:"; new=$("$t/check" "$1" | tee /dev/stderr | sed -n 's/EMPTY //p')
[ "$new" -lt 30 ] && [ "$new" -lt "$old" ] && echo "good: $old MB taken and empty before, $new MB now" || { echo "BAD: $old MB before, $new MB now"; exit 1; }
