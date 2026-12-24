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

- x86_64 image, Android 14+; give it RAM: `emulator -avd <name> -memory 8192 -cores 6`.
  The game alone uses ~3 GB.
- Host GPU (default `-gpu auto`) is needed for Vulkan.

## Two game emulators

The test PC has two x86_64 AVDs set up the same way (same launcher build, game copy,
mods, test save and screen size 1080x2400, density 420):

| Serial | AVD | Start with |
|---|---|---|
| `emulator-5554` | `Pixel_9_Pro_XL` | `emulator -avd Pixel_9_Pro_XL -port 5554 -memory 8192 -cores 6` |
| `emulator-5556` | `Pixel_9_Pro_XL_2` (folder `Pixel_9_Pro_XL_2_2.avd`) | `emulator -avd Pixel_9_Pro_XL_2 -port 5556 -memory 8192 -cores 6` |

- Every adb call names its serial (`adb -s emulator-5556 ...`). Never restart adb while
  another emulator is in use. The mod repo's `tools/emulator/emu.sh` takes
  `SERIAL=emulator-5556`.
- Back up app data before a test, and make the backup fail loud if it's empty. Restore
  after the test, including `wm size`/`wm density`, then `sync` and do a normal shutdown.
  Killing the emulator (`adb emu kill`) or powering off the PC has left game files at 0 bytes.
- 5556 has only about 3 GB free: large mod sets can fill it.
- Both share the PC's GPU. Don't measure speed (TPS/FPS) on one while the other, or a
  desktop RimWorld, is running a game.

## Game speed (TPS)

At 3x the game runs at most 360 ticks a second (multiplier 6). It's 720 while every colonist
sleeps and nothing is dangerous, so keep runs out of the night. Measure with no windows
open (the Debug log can open itself when a save lists missing mods): unpause for exactly
180 s, save under a new name, and divide the `ticksGame` difference between the two saves by 180.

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
