#!/usr/bin/env python3
"""Turns a phone's crash trace into function names and lines.

    trace.py tombstone.pb [names folder ...] [--all]

tombstone.pb is the trace Android keeps of a native crash; a full crash report from the app has it.
The names folders are searched for the libraries' own debug files, matched by build id: unpack the
"names-for-crash-traces" file of the release build the player has (README.md). Libraries Microsoft built
(.NET in the betas before beta 5) are fetched from Microsoft's public symbol server.
--all prints every thread, not only the one that crashed.

Needs llvm-symbolizer and llvm-readelf: on the PATH, or in $ANDROID_NDK_HOME, $NDK_HOME or $ANDROID_HOME/ndk/*.
"""
import glob, os, re, shutil, subprocess, sys, tempfile, urllib.request

SYMBOL_SERVER = "https://msdl.microsoft.com/download/symbols/_.debug/elf-buildid-sym-%s/_.debug"


def tool(name):
    roots = [os.environ.get("ANDROID_NDK_HOME"), os.environ.get("NDK_HOME")]
    roots += sorted(glob.glob(os.path.join(os.environ.get("ANDROID_HOME", "/root/android-sdk"), "ndk", "*")), reverse=True)
    for r in filter(None, roots):
        for f in glob.glob(os.path.join(r, "toolchains/llvm/prebuilt/*/bin", name)):
            return f
    f = shutil.which(name)
    if not f:
        sys.exit("no " + name + ": set ANDROID_NDK_HOME")
    return f


# --- Android's tombstone.proto, read without protoc ---

def varint(b, i):
    r = s = 0
    while True:
        c = b[i]; i += 1
        r |= (c & 127) << s; s += 7
        if c < 128:
            return r, i


def message(b):
    i, out = 0, []
    while i < len(b):
        key, i = varint(b, i)
        field, wire = key >> 3, key & 7
        if wire == 0:
            v, i = varint(b, i)
        elif wire == 1:
            v = int.from_bytes(b[i:i + 8], "little"); i += 8
        elif wire == 2:
            n, i = varint(b, i); v = b[i:i + n]; i += n
        elif wire == 5:
            v = int.from_bytes(b[i:i + 4], "little"); i += 4
        else:
            sys.exit("not a tombstone.pb")
        out.append((field, v))
    return out


def get(m, field, default=None):
    return next((v for f, v in m if f == field), default)


def text(m, field):
    v = get(m, field, b"")
    return v.decode("utf-8", "replace") if isinstance(v, bytes) else str(v)


# --- names ---

class Names:
    def __init__(self, folders):
        self.symbolizer, readelf = tool("llvm-symbolizer"), tool("llvm-readelf")
        self.files = {}
        for folder in folders:
            for root, _, files in os.walk(folder):
                for f in files:
                    if f.endswith((".so", ".dbg", ".debug")):
                        p = os.path.join(root, f)
                        out = subprocess.run([readelf, "-n", "-S", p], capture_output=True, text=True).stdout
                        m = re.search(r"Build ID: ([0-9a-f]+)", out)
                        if m and ".debug_info" in out:  # the app's own copies have the id but no names
                            self.files[m.group(1)] = p
        self.cache = os.path.join(tempfile.gettempdir(), "crash-trace-names")

    def file(self, lib, build_id):
        if build_id in self.files or not build_id:
            return self.files.get(build_id)
        p = None
        if re.fullmatch(r"[0-9a-f]{40}", build_id) and re.fullmatch(r"lib(coreclr|clrjit|System\..*)\.so", lib):
            p = os.path.join(self.cache, build_id + ".dbg")
            if not os.path.exists(p):
                os.makedirs(self.cache, exist_ok=True)
                try:
                    with urllib.request.urlopen(SYMBOL_SERVER % build_id, timeout=120) as r, open(p + ".part", "wb") as f:
                        shutil.copyfileobj(r, f)
                    os.replace(p + ".part", p)
                except OSError:
                    p = None
        self.files[build_id] = p
        return p

    def lines(self, lib, build_id, pc):
        f = self.file(lib, build_id)
        if not f:
            return []
        # Android has already moved a caller's address back onto its call.
        out = subprocess.run([self.symbolizer, "--obj=" + f, "-C", "-i", "-p", "-s", hex(pc)],
                             capture_output=True, text=True).stdout
        return [l.strip() for l in out.splitlines() if l.strip() and not l.startswith("??")]


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if not args:
        sys.exit(__doc__)
    with open(args[0], "rb") as f:
        t = message(f.read())
    names, crashed = Names(args[1:]), get(t, 6)
    signal, abort = message(get(t, 10, b"")), text(t, 14)
    print(text(t, 2))
    print(text(signal, 2), text(signal, 4), "at 0x%x" % get(signal, 9, 0) if get(signal, 8) else "", ("| " + abort) if abort else "")
    missing = set()
    for field, entry in t:
        if field != 16:
            continue
        entry = message(entry)
        if get(entry, 1) != crashed and "--all" not in sys.argv:
            continue
        thread = message(get(entry, 2, b""))
        print("\nthread %s %s" % (get(entry, 1), text(thread, 2)) + (" (crashed)" if get(entry, 1) == crashed else ""))
        for f, frame in thread:
            if f != 4:
                continue
            frame = message(frame)
            pc, function, lib, build_id = get(frame, 1, 0), text(frame, 4), os.path.basename(text(frame, 6)), text(frame, 8)
            lines = names.lines(lib, build_id, pc)
            if not lines and build_id and not function:
                missing.add("%s %s" % (lib, build_id))
            print("  %08x %-22s %s" % (pc, lib, lines[0] if lines else function))
            for l in lines[1:]:
                print(" " * 34 + l)
    if missing:
        print("\nno names for:\n  " + "\n  ".join(sorted(missing)))


if __name__ == "__main__":
    try:
        main()
    except BrokenPipeError:  # "| head"
        os._exit(0)
