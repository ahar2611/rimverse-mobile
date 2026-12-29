#!/bin/bash
# build.sh OUT.apk [PREFS-FILE-NAME] : the test file, signed with a key made for it
set -euo pipefail
cd "$(dirname "$0")"; OUT=$(realpath -m "$1"); T=$(mktemp -d); B=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); J=$(ls "$ANDROID_HOME"/platforms/android-3[5-6]/android.jar | tail -1)
sed "s/@PREFS@/${2:-com.rimdroid.PREFS.xml}/" Run.java > "$T/Run.java"
mkdir -p "$T/c" "$T/dex"; javac --release 11 -cp "$J" -d "$T/c" "$T/Run.java"
"$B/d8" --min-api 33 --lib "$J" --output "$T/dex" $(find "$T/c" -name '*.class')
"$B/aapt2" link -o "$T/a.apk" --manifest AndroidManifest.xml -I "$J" -A assets
(cd "$T/dex" && zip -q "$T/a.apk" classes.dex); "$B/zipalign" -f 4 "$T/a.apk" "$T/b.apk"
keytool -genkeypair -keystore "$T/k" -storepass android -keypass android -alias a -dname CN=check -keyalg RSA -validity 1000 2> /dev/null
"$B/apksigner" sign --ks "$T/k" --ks-pass pass:android --out "$OUT" "$T/b.apk"; rm -r "$T"; ls -l "$OUT"
