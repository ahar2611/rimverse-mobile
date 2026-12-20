#!/bin/sh
# Precompile RimWorld 1.7's assemblies (ReadyToRun) for a test of the launcher's PrecompiledGame
# switch: the game's assemblies are IL only, so on a phone every method is JIT-compiled the first
# time it runs (stutter when a screen or event first shows up). The framework itself comes precompiled.
#
# usage: r2r_game.sh <game-dll-dir> [arm64|x64]
#   <game-dll-dir>: the *.dll files of the game folder AS THE LAUNCHER LEFT THEM on the device (patched:
#                   pull them after one start, e.g. adb pull <game>/Assembly-CSharp.dll ...). The
#                   precompiled copies go to <game-dll-dir>/r2r/ with a .stamp each; push that folder to
#                   <game>/r2r/ on the device and add RIMVERSE_R2R=1 to the instance's environment field.
#   arm64 (phones, default) or x64 (the x86_64 emulator build).
# Works on Linux and in Git Bash on Windows (curl, unzip, sha256sum). Downloads crossgen2 and the
# .NET runtime pack the launcher ships (app/build.gradle dotnetVersion) into $R2R_CACHE (default
# ~/.cache/rimverse-r2r) on first use.
#
# A precompiled copy is used only while its stamp matches the device's file: when a launcher update
# patches the game differently, or the game updates, the IL file loads again (logcat RimDroid/r2r says
# which). Deleting r2r/ or the switch undoes everything; the game folder itself is never changed.
set -eu
GAME=${1:?usage: r2r_game.sh <game-dll-dir> [arm64|x64]}
ARCH=${2:-arm64}
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
VER=$(sed -n 's/^def dotnetVersion = "\(.*\)"/\1/p' "$ROOT/app/build.gradle")
CACHE=${R2R_CACHE:-$HOME/.cache/rimverse-r2r}
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) HOST=win-x64; EXE=crossgen2.exe ;;
    Linux) HOST=linux-$(uname -m | sed 's/x86_64/x64/; s/aarch64/arm64/'); EXE=crossgen2 ;;
    Darwin) HOST=osx-$(uname -m | sed 's/x86_64/x64/'); EXE=crossgen2 ;;
esac
native() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }

fetch() {   # package id, folder
    [ -d "$2" ] && return
    mkdir -p "$2"
    echo "downloading $1 $VER"
    curl -sfL "https://api.nuget.org/v3-flatcontainer/$1/$VER/$1.$VER.nupkg" -o "$2.nupkg"
    unzip -q -o "$2.nupkg" -d "$2"
    rm -f "$2.nupkg"
}
CG=$CACHE/crossgen2-$HOST-$VER
FWPKG=$CACHE/runtime-android-$ARCH-$VER
fetch "microsoft.netcore.app.crossgen2.$HOST" "$CG"
fetch "microsoft.netcore.app.runtime.android-$ARCH" "$FWPKG"
chmod +x "$CG/tools/$EXE" 2>/dev/null || true
FW=$FWPKG/runtimes/android-$ARCH/lib/net${VER%%.*}.0
test -f "$FW/System.Private.CoreLib.dll" || FW=$(dirname "$(find "$FWPKG" -name System.Private.CoreLib.dll | head -1)")

OUT=$GAME/r2r
mkdir -p "$OUT"
# Is a .dll IL only (managed, no precompiled code)? crossgen2 answers by refusing the others; a
# native or already precompiled file is simply skipped.
done=0; skipped=0
for f in "$GAME"/*.dll; do
    n=$(basename "$f")
    start=$(date +%s)
    if "$CG/tools/$EXE" "$(native "$f")" -o "$(native "$OUT/$n")" \
        -r "$(native "$FW")/*.dll" -r "$(native "$GAME")/*.dll" \
        --targetos:linux --targetarch:"$ARCH" -O --resilient >"$OUT/$n.log" 2>&1; then
        size=$(wc -c < "$f" | tr -d ' ')
        hash=$(sha256sum "$f" | cut -d' ' -f1)
        printf '%s 0 %s\n' "$size" "$hash" > "$OUT/$n.stamp"
        echo "$n: precompiled in $(( $(date +%s) - start )) s ($(wc -c < "$OUT/$n" | tr -d ' ') bytes)"
        rm -f "$OUT/$n.log"
        done=$((done + 1))
    else
        echo "$n: skipped ($(grep -m1 -i 'error' "$OUT/$n.log" || tail -1 "$OUT/$n.log"))"
        rm -f "$OUT/$n" "$OUT/$n.log"
        skipped=$((skipped + 1))
    fi
done
echo "$done precompiled, $skipped skipped -> $OUT"
