#!/usr/bin/env python3
"""One-off: how much of the screen the game's view gets beside a camera hole (Android 14 emulator).
The made-up game can't run; its screen still opens and is laid out."""
import argparse, os, re, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG

ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "s", False, 15, "1080x2340", 420
c = Check(a)
facts = []


def fact(s):
    facts.append(s)
    c.say(s)


try:
    c.prepare()
    c.look("s", "en", "up", "1.0")
    c.stand_in()
    c.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
    fact(c.sh("cmd overlay list | grep -i cutout", check=False))
    for kind in ("none", "hole", "tall"):
        for k in ("hole", "tall"):
            c.sh("cmd overlay %s com.android.internal.display.cutout.emulation.%s" % ("enable" if k == kind else "disable", k), check=False)
        time.sleep(4)
        c.stop()
        c.sh("logcat -c", check=False)
        c.wide = True
        c.sh("am start -n %s/com.rimdroid.ClrActivity --es rimdroid.instance RimWorld" % PKG, check=False)
        views, best = [], []
        for _ in range(24):
            time.sleep(0.3)
            top = c.sh("dumpsys activity com.rimdroid.ClrActivity", check=False)
            views = re.findall(r"((?:android\.view\.SurfaceView|DecorView@\w+|android\.widget\.FrameLayout)\S*).{0,60}? (-?\d+,-?\d+--?\d+,-?\d+)", top)
            if any("SurfaceView" in v for v, _ in views):
                best = views
                break
        views = best or views
        with open(os.path.join(a.out, "%s-%s-log.txt" % (a.part, kind)), "w") as f:
            f.write(c.sh("logcat -d -v time | grep -i 'rimdroid\\|AndroidRuntime\\|ActivityTaskManager\\|DEBUG\\|rimverse' | tail -300", check=False))
        fact("%s: %s" % (kind, " | ".join("%s %s" % (v.split("{")[0].split(".")[-1], b) for v, b in views[:6])))
        fact("%s: %s" % (kind, re.findall(r"cutout=DisplayCutout\{insets=Rect\([^)]*\)", c.sh("dumpsys display", check=False))[:1]))
        try:
            c.shot("%s-%s" % (a.part, kind))
        except Exception as e:
            fact("no picture: %s" % e)
        with open(os.path.join(a.out, "%s-%s-views.txt" % (a.part, kind)), "w") as f:
            f.write(top)
except Exception as e:
    fact("BROKE %s: %s" % (type(e).__name__, str(e)[:400]))
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w") as f:
    f.write("\n".join(facts + ["PROBLEM " + p for p in c.problems]) + "\n")
