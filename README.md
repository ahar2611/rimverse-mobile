# Rimverse Mobile

Play [RimWorld](https://rimworldgame.com) on your Android phone, with an interface made for touch.

Rimverse Mobile is an unofficial, free launcher. Sign in with Steam, and it downloads the copy of
RimWorld you own, plus your expansions, onto your phone. Then it starts the game with the Rimverse
Mobile interface: controls sized for thumbs, glass panels, and the layouts you know from the PC.

**Download:** [rimverse.app](https://rimverse.app), or the latest APK on
the [Releases page](https://github.com/ahar2611/rimverse-mobile/releases).

> [!NOTE]
> Rimverse Mobile is in public beta. It needs your own copy of RimWorld on Steam. It doesn't include
> the game, and it doesn't sell it.

<p align="center">
  <img src="docs/media/panels-grow.gif" width="720" alt="In the game: the Build and Orders panels grow out of their buttons on the left rail">
</p>

<p align="center">
  <img src="docs/media/launcher-home-portrait.jpg" width="240" alt="The launcher's Home screen with the last colony and a Play button">
  <img src="docs/media/launcher-mods.jpg" width="240" alt="The Mods page with built-in extras and Workshop mods">
  <img src="docs/media/launcher-settings.jpg" width="240" alt="Settings with performance presets and haptics">
</p>

<p align="center">
  <img src="docs/media/game-build.jpg" width="720" alt="Building walls with the Build panel and drag shapes">
  <img src="docs/media/game-work.jpg" width="720" alt="The Work tab, where you tap or drag to set priorities">
</p>

## What you need

- An Android 13 or newer phone with a 64-bit (ARM64) chip
- 6 GB of RAM or more (8 GB or more plays smoother as the colony grows)
- About 5 to 10 GB of free space
- RimWorld 1.7 on Steam or GOG (and any expansions you want to play)

RimWorld is heavy on the processor, so a big, old colony asks more of the phone than a fresh one.
The closer your phone is to a current flagship, the better it plays.

## What it does

- Signs in to Steam and downloads the game and your expansions right on the phone
- Keeps your saves in sync with Steam Cloud, so you can carry a colony between PC and phone
- Browses the Steam Workshop and adds mods in one tap, sorted into a working load order
- Shows your colonies with their pictures, so you can pick one up where you left off
- Updates itself: you get a note when a new version is out, and you can switch on beta updates

## Community

- [Discord](https://discord.gg/R2zjz4Xjsg): news, beta builds, help and ideas
- [Ko-fi](https://ko-fi.com/lanney): Rimverse Mobile is free. If you'd like to support it, you can
  do so here.

Found a problem? Use **Settings > Report a problem** in the app right after it happens, or tell us on
Discord.

## Privacy

No ads and no advertising trackers. What the app sends, to whom and when is listed on the
[privacy page](https://rimverse.app/privacy).

## Credits

Rimverse Mobile is built on [RimDroid](https://github.com/udarmolota/RimDroid) by
**[udarmolota](https://github.com/udarmolota)**, who created RimDroid and brought RimWorld 1.7 to
Android. Thanks also to **[Wishing-Qi](https://github.com/Wishing-Qi/RimDroid)** for the RimWorld 1.7
one-finger building placement and two-finger map panning.

Third-party work it relies on:

- [box64](https://github.com/ptitSeb/box64): x86_64 to ARM64 emulation backend
- [Mono (Unity fork)](https://github.com/Unity-Technologies/mono): native ARM64 runtime
- [Mesa / Zink](https://gitlab.freedesktop.org/mesa/mesa) and Turnip: GPU rendering and the Adreno Vulkan driver
- [MobileGlues](https://github.com/MobileGL-Dev/MobileGlues) by [MobileGL-Dev](https://github.com/MobileGL-Dev): OpenGL to OpenGL ES renderer
- [Winlator](https://github.com/brunodev85/winlator) by [BrunoSX](https://github.com/brunodev85) (LGPL-2.1): in-process X11 server
- [liblinkernsbypass](https://github.com/bylaws/liblinkernsbypass): Android linker namespace access
- [Harmony](https://github.com/pardeike/Harmony): mod patching
- [apomelov](https://github.com/apomelov): multi-zip installs, "Install missing" and smarter Workshop updates
- [Zomdroid](https://github.com/udarmolota/zomdroid) (MIT): gamepad remapper and on-screen controls editor
- [Inter](https://rsms.me/inter/) (OFL-1.1) and [Keyline icons](LICENSES/Keyline-Icons-MIT.txt) (MIT)
- [Use This Instead](https://steamcommunity.com/sharedfiles/filedetails/?id=3396308787) by Mlie ([MIT](LICENSES/Use-This-Instead-MIT.txt)): the list of mods that replace older ones

Full licence texts are in [LICENSES/](LICENSES/) and [NOTICE](NOTICE).

## Licence

The launcher is free software under the [GNU GPL version 3](LICENSE), with the additional
permissions listed in [NOTICE](NOTICE). The Rimverse Mobile in-game interface that ships inside the
app is a separate work under its own licence: it's free to use with Rimverse Mobile.

## Build

- Android Studio, **JDK 21** (see `gradle.properties`)
- `box64/` is a fork ([udarmolota/rimdroid-box64](https://github.com/udarmolota/rimdroid-box64));
  `libzfa.so` (Mesa + Zink) is built in GitHub Actions
- Release builds are signed in CI with the Rimverse Mobile key; a local build is signed with a
  debug key and can't update an installed release

## Disclaimer

"Portions of the materials used to create this content/mod are trademarks and/or copyrighted works of Ludeon Studios Inc. All rights reserved by Ludeon. This content/mod is not official and is not endorsed by Ludeon."

RimWorld and its related names and trademarks belong to Ludeon Studios Inc. Rimverse Mobile needs your own copy of RimWorld.
