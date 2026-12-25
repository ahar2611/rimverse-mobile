#!/bin/bash
# check.sh FONT FONT FONT: one copy of a font file however many fonts use it, checked on this computer. The fonts are any
# three .ttf files over 100 kB with different sizes.
set -e
here=$(cd "$(dirname "$0")" && pwd); t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
i=$here/../../app/src/main/cpp/imgui
flags="-std=c++17 -O1 -g -w -fsanitize=address,undefined -fno-sanitize=alignment,shift -I$i -DIMGUI_DISABLE_OBSOLETE_FUNCTIONS -DIMGUI_USE_WCHAR32"
for f in imgui imgui_draw imgui_tables imgui_widgets; do g++ $flags -c "$i/$f.cpp" -o "$t/$f.o" & done
g++ $flags -c "$here/check.cpp" -o "$t/check.o"; wait
g++ -fsanitize=address,undefined "$t"/*.o -o "$t/check"
"$t/check" "$@"
