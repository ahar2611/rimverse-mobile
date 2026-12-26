# .NET's native libraries, built for the app

RimWorld 1.7 runs on Microsoft's .NET runtime for Android. Two of its native libraries, `libcoreclr.so` (the
runtime) and `libclrjit.so` (its compiler), are built here from Microsoft's official source with a few small
patches. Everything else, all of the framework, is the unchanged NuGet package (`fetchDotnetRuntime` in
`app/build.gradle`).

## Why

Microsoft builds these two libraries for Android 5. Before Android 10 there was no fast way for a library to
keep a value per thread, so every such read goes through `pthread_getspecific`. The runtime reads its
per-thread data all the time: for every object it creates, every lock, every call into native code, every
counter while code is still being tuned, and every `[ThreadStatic]` field of the game.

The app needs Android 13, so it can use the fast way:

- `patches/0001`: built for Android 10 and up, per-thread data uses the system's own ELF thread-local storage.
- `patches/0002`: compiled C# on ARM64 reads `[ThreadStatic]` fields itself instead of calling the runtime.
  Android keeps one slot next to the thread pointer free for apps since Android 10 (`TLS_SLOT_APP`; Go uses
  it the same way); the runtime keeps the address of the thread's data there. If another library in the
  process already uses the slot, the runtime leaves it alone and works as before.
- `patches/0003`: every new thread first sets the CPUs it may run on. The kernels of some phones refuse that
  (several makers' versions of 5.10, says the report below), and .NET then didn't start at all:
  `coreclr_initialize -> 0x8007054f` and a black screen, very likely what two reports from Xiaomi phones show. Now the
  thread goes on without. Microsoft fixed the same for .NET 11
  ([dotnet/runtime#125361](https://github.com/dotnet/runtime/pull/125361)), not for .NET 10.
- `patches/0005`: code that a program writes for itself while it runs (`DynamicMethod`) is always compiled with full
  optimization, also when it runs only a few times. The game's loader writes about 760 parsers that way, one for every
  kind of thing in its XML files, and hardly needs them after loading. `DOTNET_QuickDynamicMethods=ParseAnd` compiles
  those whose name begins with `ParseAnd` quickly instead. Ten starts each on a Linux PC: 4.7 s
  of compiling instead of 5.4. `check.dll <report> <name> quick` compiles the same code under both kinds of names.
- Microsoft tunes the compiler with recorded profiles (PGO) on Windows and Linux, but not on Android. `build.sh`
  uses the Linux ARM64 profile for it.

## Building

`build.sh <out folder> arm64 [x64]`; its first lines say what it needs. CI runs it when something in this folder
changes and keeps the result otherwise (`build.yml`), in `dotnet-runtime/` at the top of the repository. Local builds
without that folder use Microsoft's two libraries.

New .NET version: change `dotnetVersion` and the hashes in `app/build.gradle`, and `version.env` here (the commit is
in the package's `.nuspec`). If a patch no longer fits, the build stops.

## Checking

`check/run-on-phone.sh` compares both builds on a phone without the game: per-thread values in many threads, and times
of the runtime's small jobs.

The runtime is MIT licensed, © .NET Foundation and contributors; so are the patches.
