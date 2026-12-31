#!/bin/bash
# build.sh OUT-FOLDER : chip-app.apk (empty, the phone lab wants one) and chip-test.apk, signed with a key made for them
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p "$1"; OUT=$(realpath "$1"); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
B=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); J=$(ls "$ANDROID_HOME"/platforms/android-3[5-6]/android.jar | tail -1)
NDK=${NDK:-$(ls -d "$ANDROID_HOME"/ndk/27* | tail -1)}; C="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
for a in arm64-v8a:aarch64-linux-android29 armeabi-v7a:armv7a-linux-androideabi29 x86_64:x86_64-linux-android29; do
  mkdir -p "$T/lib/${a%%:*}"; "$C/${a##*:}-clang" -O1 -g0 -Wall -fPIE -pie probe.c -o "$T/lib/${a%%:*}/libprobe.so" -ldl
done
python3 cases.py "$T/assets/cases" "$NDK/shader-tools/linux-x86_64"
mkdir -p "$T/c" "$T/dex"; javac --release 11 -cp "$J" -d "$T/c" Run.java Probe.java
"$B/d8" --min-api 29 --lib "$J" --output "$T/dex" $(find "$T/c" -name '*.class')
keytool -genkeypair -keystore "$T/k" -storepass android -keypass android -alias a -dname CN=check -keyalg RSA -validity 1000 2> /dev/null
"$B/aapt2" link -o "$T/chip-test.raw" --manifest AndroidManifest.xml -I "$J" -A "$T/assets"
(cd "$T/dex" && zip -q "$T/chip-test.raw" classes.dex); (cd "$T" && zip -qr chip-test.raw lib)
"$B/aapt2" link -o "$T/chip-app.raw" --manifest app.xml -I "$J"
for n in chip-test chip-app; do
  "$B/zipalign" -f 4 "$T/$n.raw" "$T/$n.apk"; "$B/apksigner" sign --ks "$T/k" --ks-pass pass:android --out "$OUT/$n.apk" "$T/$n.apk"; rm -f "$OUT/$n.apk.idsig"
done
ls -l "$OUT"
