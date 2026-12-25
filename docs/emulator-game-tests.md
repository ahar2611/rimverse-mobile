# Game tests on an x86_64 emulator (no phone)

The game (RimWorld 1.7, .NET 10 "Waylith" engine) runs natively on an x86_64 Android
emulator when the launcher is built with x86_64 libraries. Checked Dec 14 2026 on an
Android 15 x86_64 Google Play image (host GPU, Vulkan 1.3): main menu in ~20 s,
Harmony + Mobile UI load, a new colony runs at ~60 FPS at 3x.

ARM translation on an x86_64 image does not work for the game (.NET uses SIGSEGV for
NullReferenceException; the translator can't handle it), and arm64 system images are
too slow. So the emulator needs this x86_64 build.

## Build

Dispatch `build.yml` with `emulator: true`. The debug APK then carries both
`arm64-v8a` and `x86_64` libraries and both .NET runtimes:

- `assets/dotnet/framework` (android-arm64) and `assets/dotnet/framework-x64`
  (android-x64); `DotnetEngine` picks by `os.arch`.
- `librdexhelper` uses `exhelper_x86_64.S` (MonoMod's exception helper ABI:
  target in rax, args in rdi..r9, exception in DWARF reg 0).
- `libslang` is a stub that reports the build tag only, so the engine starts.
  Mod shaders that are compiled at run time (glass blur) do not compile here.
- box64 and `librimdroidlinker` are left out; linkernsbypass skips its ARM64
  linker walk.

Add `test_app: true` for Rimverse Test: the same app as `com.rimverse.mobile.test` with an orange TEST
icon, so it installs next to the real one and its data can be cleared or removed freely. It never signs in
to Steam, sends nothing by itself and updates nothing by itself; `adb shell run-as` works in both APKs. The
artifacts are then called `Rimverse-Test-...`.

Locally: `./gradlew assembleDebug -PemulatorAbi=true` (and `-PtestApp=true`).

The debug APK is signed with `tools/signing/ci-debug.keystore`, so it installs over
other CI debug builds (not over the release-key build).

## Emulator

- x86_64 image, Android 14+; give it RAM: `emulator -avd <name> -memory 8192 -cores 8`.
  The game alone uses ~3 GB.
- Host GPU (default `-gpu auto`) is needed for Vulkan.

## Game files

The launcher normally downloads the game through Steam. On a test emulator, copy the
managed game from a desktop RimWorld 1.7 install instead:

- Copy `Data/`, the managed (.NET) `*.dll` files and the loose text/json files.
  Leave out `*.exe`, native Windows DLLs (any DLL without a .NET header), `Mods/`
  and the `vulkan/` folder. About 0.8 GB.
- `adb push` it to `/data/local/tmp/rw17`, then as the app
  (`adb shell run-as com.rimverse.mobile ...`) copy it into
  `files/instances/RimWorld/`.
- Put `Mods/Harmony` and `Mods/RimWorldMobileUI` in that folder (the launcher's own
  bundled copies), and list `brrainz.harmony`, the core + DLC ids and
  `ahar2611.rimworldmobileui` in
  `unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml`.
- First start shows "Steam API could not initialize": tap Ignore.

Delete `/data/local/tmp/rw17` after copying.

## Measuring

- Frame rate: `adb shell dumpsys SurfaceFlinger --timestats -clear -enable`, wait,
  `--timestats -dump` (look for the `ClrActivity` SurfaceView layer's `averageFPS`),
  then `--timestats -disable`.
- Logs: `adb logcat` (tags `RimDroid/*`, `DOTNET`) and `files/instances/RimWorld/dotnet.log`.

## What still needs the phone

Touch feel, real phone speed/heat, the glass blur shaders (Slang), and anything about
the phone's own screen size (use `wm size` / `wm density` on the emulator to get close).
