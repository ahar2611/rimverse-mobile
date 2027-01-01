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

The app needs Android 11, so it can use the fast way:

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
- `patches/0004`: .NET measures how busy code is used before it compiles the good version of it (dynamic PGO), and
  forgets all of it when the game ends. With `DOTNET_PgoKeepPath=<file>` it keeps the measurements: a method that made
  it to the good version in an earlier game skips the one with the counters. See below.
- `patches/0005`: code that a program writes for itself while it runs (`DynamicMethod`) is always compiled with full
  optimization, also when it runs only a few times. The game's loader writes about 760 parsers that way, one for every
  kind of thing in its XML files, and hardly needs them after loading. `DOTNET_QuickDynamicMethods=ParseAnd` compiles
  those whose name begins with `ParseAnd` quickly instead. Ten starts each on a Linux PC: 4.7 s
  of compiling instead of 5.4. `check.dll <report> <name> quick` compiles the same code under both kinds of names.
- `patches/0006`: big blocks that a collection emptied go back to the phone at the next one, instead of being kept for the
  next need, while the app says that the phone runs short (`rimverse_gc_hand_back`, called by `clrhooks/HeapTidy.cs`).
  .NET does that by itself only when 90% of the memory is in use, which a phone with 4 GB never says: it swaps instead.
- `patches/0007`: `rimverse_code_library` says which library the compiled code at an address belongs to. The game's "Which
  mod is slow" (`app/src/main/cpp/clrhost/clrwatch.c`) asks it after some seconds of watching. .NET's own list of all
  methods would have to be written from the start on, 15 MB with 63 mods.
- `patches/0008`: memory pages of 2 MB instead of 4 KB for the heap and for compiled code (`DOTNET_BigPages=hc`). A processor
  remembers the addresses of about a thousand pages; a big colony uses 500 MB all over. Android's kernels give big pages to a
  program that asks, but only for 2 MB of one kind in one piece, which .NET's small steps never leave. On a Linux PC a step of a
  colony with 63 mods took 8 to 10% less time (one game, switched to and fro between game hours), with no more memory. While the
  phone runs short of memory only whole big pages go back to the system (`hcp`: the heap returns to small ones for that time).
  Off without the setting; not switched on for players until a phone with 4 GB has shown the same.
- `patches/0009`: a method with a long loop starts as quick code, and after some 10,000 rounds .NET compiles the good
  version for the rest of it, while the caller waits. Every loop of a method can bring that about again: the one that draws
  the ground of a map was compiled nine times. The kept measurements now also say which methods those were, and in the next
  game they are compiled well the first time, mostly ahead, from the lists of .NET's multi-core JIT. See below.
- Microsoft tunes the compiler with recorded profiles (PGO) on Windows and Linux, but not on Android. `build.sh`
  uses the Linux ARM64 profile for it.

## Measurements kept for the next start

.NET has something like it for its own developers (`DOTNET_WritePGOData`, `DOTNET_ReadPGOData`), but that writes
text (52 MB for a big colony), only when a program ends properly, which a game on Android never does, and reading it
turns the measuring off. `patches/0004` adds one file, `pgokeep.cpp`, and a few lines where it is asked:

- The file has the counters of every method that was measured, with its types as numbers: 1 MB for the same colony.
  It is read in one piece at the start. Damaged, or from another build of these libraries: ignored.
- Only a method that made it to the good version skips the measuring. The others are mostly small ones whose callers
  were compiled well first and took them in. What was counted in them is used for those callers, as in the first
  run, and they are measured again on their own.
- A method is the same one when its assembly (MVID and size), its token and its type arguments are the same, so an
  update of the game or of a mod drops only what it changed.
- Types are looked up when a method needs them, and only in assemblies that are loaded already: which mod loads when
  must not depend on this file.
- What isn't in the file is measured as always. `rimverse_pgo_keep(n)`, called by the app when there is time
  (`clrhooks/KeptProfile.cs`), writes a new file when at least `n` methods were measured since the last one; a method
  that no game asked for in ten games is left out.

- `patches/0009` adds a mark for methods with long loops. Good code has small methods built in, and mods change methods
  while the game starts: code that was made before the change never hears of it. So this begins when the app says that all
  changes are made (`rimverse_pgo_long_loops(1)`, from our mod by way of `clrhost.c`). Calls are counted as before, and a
  busy method still gets its final version. `DOTNET_PgoKeepLoops=0` turns it off, `=2` begins at once (for tests).
  63 mods on a Linux PC, eight starts each, in turns: opening a colony waited 0.12 s
  instead of 0.48 for methods compiled in the middle of a loop, and drew the whole map the first time in 0.40 s instead of
  0.50. The start before it takes as long as before. Building in only .NET's own core library until the app says so was
  tried too: loops that call small methods of the game are slower then, and nothing was won.

## Building

`build.sh <out folder> arm64 [x64]`; its first lines say what it needs. CI runs it when something in this folder
changes and keeps the result otherwise (`build.yml`), in `dotnet-runtime/` at the top of the repository. Local builds
without that folder use Microsoft's two libraries.

New .NET version: change `dotnetVersion` and the hashes in `app/build.gradle`, and `version.env` here (the commit is
in the package's `.nuspec`). If a patch no longer fits, the build stops.

## Checking

`check/run-on-phone.sh` compares both builds on a phone without the game: per-thread values in many threads, and times
of the runtime's small jobs. `check.dll <report> <name> keep` with `DOTNET_PgoKeepPath` set is the check for the kept
measurements: the sum must be the same in every run, and from the second one on fewer methods are compiled. `check.dll <report>
<name> loops` does the same for methods with long loops: from the second run on the thread that needs one compiles it once.

The runtime is MIT licensed, © .NET Foundation and contributors; so are the patches.
