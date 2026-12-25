#!/usr/bin/env bash
# Compares Microsoft's .NET for Android with our build on a phone, without the game and without an app.
#   run-on-phone.sh <adb serial> <dotnet-runtime folder> <runtime pack folder> [rounds]
# dotnet-runtime folder: what build.sh made (CI artifact "dotnet-runtime"). Runtime pack folder: the
# unpacked microsoft.netcore.app.runtime.android-arm64 nupkg of the same version.
set -euo pipefail
export MSYS_NO_PATHCONV=1
serial="$1"; own="$2"; pack="$3/runtimes/android-arm64"; rounds="${4:-3}"
d=/data/local/tmp/rvclr
adb() { command "${ADB:-adb}" -s "$serial" "$@"; }
adb shell "rm -rf $d; mkdir -p $d/fw $d/microsoft $d/ours"
adb push "$pack"/lib/net10.0/*.dll "$pack/native/libSystem.Native.so" $d/fw/ > /dev/null
adb push "$pack/native/libcoreclr.so" "$pack/native/libclrjit.so" $d/microsoft/ > /dev/null
adb push "$own/arm64-v8a/libcoreclr.so" "$own/arm64-v8a/libclrjit.so" $d/ours/ > /dev/null
adb push "$own/tools/arm64-v8a/corerun" "$own/tools/check/check.dll" $d/ > /dev/null
adb shell "chmod 755 $d/corerun"
for r in $(seq "$rounds"); do
    for which in microsoft ours; do
        adb shell "cp $d/$which/*.so $d/fw/; cd $d; HOME=$d TMPDIR=$d DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1 DOTNET_EnableWriteXorExecute=0 LD_LIBRARY_PATH=$d/fw ./corerun -c $d/fw $d/check.dll $d/report.txt '$which, round $r'; echo $which round $r: exit \$?"
    done
done
adb shell "cat $d/report.txt"
adb shell "rm -rf $d"
