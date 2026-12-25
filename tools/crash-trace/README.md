# Reading a crash trace from a phone

When the game crashes in native code, Android keeps a trace (a "tombstone"), and the app's full crash
report brings it along as `tombstone.pb`. It holds addresses, build ids and a little memory around the
registers, but hardly any names: the libraries in the app are stripped.

```
python3 tools/crash-trace/trace.py tombstone.pb names/
```

`names/` is the unpacked **names-for-crash-traces** file of the release build that player has. Every
release build makes one (`build.yml`, input `release`); GitHub keeps it for 90 days, so it is copied away
when the release goes out (docs/RELEASING.md, step 6). It has

- `libcoreclr.so.dbg` and `libclrjit.so.dbg`: .NET's native half as we build it (tools/dotnet-runtime);
- our own C and C++ libraries from before they were stripped.

Files are matched by build id. A later build's files don't fit, even from the same source, and then the
script says "no names for".

The betas up to beta 4 carry Microsoft's own .NET libraries. The script fetches their names from
Microsoft's public symbol server, so for those no folder is needed.

Not covered: the phone's graphics driver and Android's own libraries, which nobody gives names for, and
the game's compiled C# code (`<anonymous:...>`). For that part the end of `player.log` often says what
the game was doing.
