#!/usr/bin/env python3
"""One-off check: how long the launcher and the game's own process take to start, two builds in turns on one emulator."""
import argparse, os, re, statistics, subprocess, time

PKG = "com.rimverse.mobile"
ap = argparse.ArgumentParser()
for k in ("apk", "apk2", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
os.makedirs(a.out, exist_ok=True)
facts = []


def fact(s):
    facts.append(s)
    print(s, flush=True)


def adb(*args, timeout=180):
    return subprocess.run(("adb",) + args, capture_output=True, text=True, timeout=timeout, errors="replace").stdout


def sh(cmd):
    return adb("shell", cmd)


def stamp(log, pattern):
    m = re.search(r"^\s*(\d+\.\d+)[^\n]*" + pattern, log, re.M)
    return float(m[1]) if m else None


def one(start, proc):
    """ms from Android's "Start proc" to the end of the app's own start code in that process."""
    sh("am force-stop " + PKG)
    time.sleep(1.5)
    adb("logcat", "-c")
    said = sh(start)
    time.sleep(3)
    log = adb("logcat", "-d", "-v", "epoch")
    begun = stamp(log, r"Start proc \d+:%s/" % re.escape(proc))
    m = re.search(r"Start proc (\d+):%s/" % re.escape(proc), log)
    if not m:
        return None, None, said, log
    pid = m[1]
    mine = "\n".join(l for l in log.split("\n") if re.match(r"\s*\d+\.\d+\s+%s\s" % pid, l))
    return begun, mine, said, log


adb("root")
time.sleep(4)
adb("wait-for-device")
sh("settings put global package_verifier_enable 0; settings put global window_animation_scale 0")
fact("phone: %s, Android %s, cores %s" % (sh("getprop ro.product.model").strip(), sh("getprop ro.build.version.release").strip(), sh("nproc").strip()))
got = {}
for turn in range(int(a.steps)):
    for name, apk in (("before", a.apk2), ("after", a.apk)):
        adb("uninstall", PKG)
        said = adb("install", "-g", apk, timeout=400)
        if turn == 0:
            fact("%s: %s, installed %s" % (name, re.findall(r"versionName=\S+", sh("dumpsys package " + PKG))[:1], said.strip()[-7:]))
        home = sh("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER " + PKG).split()[-1]
        for i in range(6):
            begun, mine, said, log = one("am start -W -n " + home, PKG)
            m = re.search(r"TotalTime: (\d+)", said)
            if i and m:      # the first start after an install unpacks things
                got.setdefault((name, "launcher, first screen"), []).append(int(m[1]))
            if turn == 0 and i == 1:
                fact("%s launcher, full provider loaded at start: %s" % (name, "Installed full BouncyCastle" in (mine or "")))
                fact("%s launcher, fix-up thread ran: %s" % (name, "gamefix asset extracted" in (mine or "")))
        for i in range(6):
            begun, mine, said, log = one("am start -n %s/com.rimdroid.ClrActivity" % PKG, PKG + ":clr")
            end = stamp(mine or "", "Secondary process")
            if begun and end and i:
                got.setdefault((name, "game process, app's own start code done"), []).append(round((end - begun) * 1000))
            if turn == 0 and i == 1:
                fact("%s game process, full provider loaded at start: %s" % (name, "Installed full BouncyCastle" in (mine or "")))
                fact("%s game process, fix-up thread ran: %s" % (name, "gamefix asset extracted" in (mine or "")))
                open(os.path.join(a.out, "clr-%s.txt" % name), "w").write(mine or log)
for (name, what), v in sorted(got.items(), key=lambda x: x[0][::-1]):
    fact("%-45s %-7s median %5d ms  (%s)" % (what, name, statistics.median(v), " ".join(map(str, v))))
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(facts) + "\n")
