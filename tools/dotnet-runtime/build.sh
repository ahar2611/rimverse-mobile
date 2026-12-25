#!/usr/bin/env bash
# Builds libcoreclr.so and libclrjit.so, the native half of .NET, for Android from Microsoft's official
# source plus the small patches next to this file. README.md says why.
#
#   build.sh <out folder> [arm64] [x64]
#
# Needs: ANDROID_NDK_ROOT (NDK r27c, the one Microsoft builds with), git, curl, unzip, cmake, ninja,
# python3 and llvm-20 (llvm-profdata-20). WORK = scratch folder (about 4 GB per CPU). SRC_DIR = an unpacked
# "runtime" source tree to use instead of downloading it. CLEAN=1 deletes each CPU's build files afterwards.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd -P)"
. "$here/version.env"
out="${1:?usage: build.sh <out folder> [arm64] [x64]}"; shift
archs=("$@"); [ ${#archs[@]} -gt 0 ] || archs=(arm64)
mkdir -p "$out"; out="$(cd "$out" && pwd -P)"
work="${WORK:-$PWD/dotnet-runtime-work}"; mkdir -p "$work"; work="$(cd "$work" && pwd -P)"
: "${ANDROID_NDK_ROOT:?set ANDROID_NDK_ROOT to NDK r27c}"
export ANDROID_NDK_ROOT
ndk_bin="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"

# 1. The source: the exact commit the official packages of this version were built from.
if [ -n "${SRC_DIR:-}" ]; then
    src="$(cd "$SRC_DIR" && pwd -P)"
else
    src="$work/dotnet/src/runtime"
    if [ ! -d "$work/dotnet/.git" ]; then
        git init -q "$work/dotnet"
        git -C "$work/dotnet" remote add origin https://github.com/dotnet/dotnet
        git -C "$work/dotnet" sparse-checkout set --no-cone \
            '/src/runtime/*' '!/src/runtime/*/' '/src/runtime/eng/' '/src/runtime/src/coreclr/' '/src/runtime/src/native/' \
            '!/src/runtime/src/coreclr/tests/' '/src/runtime/src/libraries/Common/'
    fi
    git -C "$work/dotnet" fetch -q --depth 1 --filter=blob:none origin "$DOTNET_COMMIT"
    git -C "$work/dotnet" checkout -q --force "$DOTNET_COMMIT"
fi
for p in "$here"/patches/*.patch; do
    if (cd "$src" && patch -p1 -R --dry-run -s -f < "$p" > /dev/null 2>&1); then
        echo "already in: $(basename "$p")"
    else
        (cd "$src" && patch -p1 -s -f --no-backup-if-mismatch < "$p"); echo "patched: $(basename "$p")"
    fi
done

# 2. Microsoft's profile data for the compiler (clrjit), recorded on Linux ARM64. It is in a newer format
# than the NDK's clang reads, so it goes through the text format.
pgo="$work/pgo"
if [ ! -s "$pgo/data/coreclr.profdata" ]; then
    rm -rf "$pgo"; mkdir -p "$pgo/data" "$pgo/package"
    curl -fsSL --retry 5 -o "$pgo/package.nupkg" "$PGO_URL"
    echo "$PGO_SHA256  $pgo/package.nupkg" | sha256sum -c -
    unzip -q "$pgo/package.nupkg" -d "$pgo/package"
    "${LLVM_PROFDATA_NEW:-llvm-profdata-20}" merge -text -o "$pgo/coreclr.txt" "$(find "$pgo/package" -name coreclr.profdata | head -n 1)"
    "$ndk_bin/llvm-profdata" merge -o "$pgo/data/coreclr.profdata" "$pgo/coreclr.txt"
    rm -rf "$pgo/package" "$pgo/coreclr.txt" "$pgo/package.nupkg"
fi

# 3. Build and check.
for arch in "${archs[@]}"; do
    case "$arch" in arm64) abi=arm64-v8a;; x64) abi=x86_64;; *) echo "unknown CPU $arch"; exit 1;; esac
    (cd "$src" && ./src/coreclr/build-runtime.sh "-$arch" -release -os android -ninja -component runtime -pgodatapath "$pgo") \
        > "$work/build-$arch.log" 2>&1 || { grep -nE "error:|CMake Error|FAILED" "$work/build-$arch.log" | head -n 40; tail -n 40 "$work/build-$arch.log"; exit 1; }
    bin="$src/artifacts/bin/coreclr/android.$arch.Release"
    mkdir -p "$out/$abi" "$out/tools/$abi"
    for lib in libcoreclr.so libclrjit.so; do
        cp "$bin/$lib" "$out/$abi/$lib"
        # 16 KB pages (Android 15), and nothing outside the phone's own system libraries.
        "$ndk_bin/llvm-readelf" -lW "$out/$abi/$lib" | awk '$1 == "LOAD" && $NF != "0x4000" { bad = 1 } END { exit bad }' \
            || { echo "$abi/$lib isn't aligned to 16 KB pages"; exit 1; }
        needed="$("$ndk_bin/llvm-readelf" -dW "$out/$abi/$lib" | sed -nE 's/.*NEEDED.*\[(.*)\]/\1/p' | sort | tr '\n' ' ')"
        case "$needed" in *c++*|*unwind*) echo "$abi/$lib needs $needed"; exit 1;; esac
        echo "$abi/$lib: $(stat -c %s "$out/$abi/$lib") bytes, needs $needed"
    done
    "$ndk_bin/llvm-readelf" -lW "$out/$abi/libcoreclr.so" | grep -q '^ *TLS ' \
        || { echo "$abi/libcoreclr.so has no thread-local segment: the first patch didn't take"; exit 1; }
    cp "$bin/corerun" "$out/tools/$abi/"
    # Names for crash reports and recordings; not part of the app.
    cp "$bin/libcoreclr.so.dbg" "$bin/libclrjit.so.dbg" "$out/tools/$abi/"
    [ -z "${CLEAN:-}" ] || rm -rf "$src/artifacts"
done
# The check program (run-on-phone.sh there says how), when there is a .NET SDK to compile it.
if command -v dotnet > /dev/null; then
    rm -rf "$work/check"; cp -r "$here/check" "$work/check"
    dotnet build -c Release -v q -o "$out/tools/check" "$work/check/check.csproj" > "$work/check.log" 2>&1 || { cat "$work/check.log"; exit 1; }
    cp "$here/check/run-on-phone.sh" "$out/tools/check/"
fi
printf '%s\n' "$DOTNET_VERSION" > "$out/version.txt"
