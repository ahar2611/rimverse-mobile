#!/bin/sh
# Builds the made-up game's two files into the folder given: sh build.sh OUT FRAMEWORK CSC_DLL [DOTNET]
set -eu
HERE=$(cd "$(dirname "$0")" && pwd); OUT=$1; D=${4:-dotnet}
for f in "$2"/*.dll; do echo "-r:\"$f\""; done > "$OUT/refs.rsp"
"$D" "$3" -nologo -noconfig -nostdlib+ -nowarn:0414 -target:library -optimize+ -deterministic+ "-out:$OUT/Assembly-CSharp.dll" "@$OUT/refs.rsp" "$HERE/Game.cs"
"$D" "$3" -nologo -noconfig -nostdlib+ -target:exe -optimize+ -deterministic+ "-out:$OUT/RimWorld.dll" "@$OUT/refs.rsp" "-r:$OUT/Assembly-CSharp.dll" "$HERE/Main.cs"
rm "$OUT/refs.rsp"
