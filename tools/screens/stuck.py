#!/usr/bin/env python3
"""One-off check: the game can't even start (.NET gives up, or the game's main file is damaged). What does the player see?"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "light.py"), encoding="utf-8").read().split("ap = argparse")[0], "light.py", "exec"))


class Stuck(Light):
    def snap(self, name):
        """The screen as it is: the game's own screen is sideways."""
        d = os.path.join(self.a.out, "shots")
        os.makedirs(d, exist_ok=True)
        self.sh("screencap -p /sdcard/s.png")
        self.adb("pull", "/sdcard/s.png", os.path.join(d, name + ".png"))

    def play(self, tag):
        self.sh("logcat -c", check=False)
        self.fact("== %s: Play %s" % (tag, "tapped" if self.tap("Play") else "NOT FOUND"))
        for s in (6, 24):
            time.sleep(s)
            self.snap("%s-after-%ds" % (tag, s))
            self.fact("%s: in front %s | the app's processes: %s" % (tag, self.front(), " ".join(self.sh("ps -A -o PID,NAME | grep %s" % PKG, check=False).split())))
        self.fact("%s: %s" % (tag, [l[-230:] for l in self.sh("logcat -d -v brief", check=False).split("\n")
                                   if re.search(r"coreclr_|clrhost|could not start|Fatal signal|Abort message|CrashWatch", l)][:14]))
        self.back()
        self.card(tag)
        self.fact("%s: failed starts %s" % (tag, (self.pref("pd_failed_starts") or "").replace("&quot;", "")))
        self.tap("Not now")
        time.sleep(3)
        self.stop()

    def run(self):
        self.prepare()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.app("rm -f files/pretend-crash", check=False)
        self.start(wait=8)
        self.play("1-main-file-empty")
        self.app("head -c 40000 /dev/urandom > %s/RimWorld.dll" % GAME, check=False)
        self.start(wait=6)
        self.play("2-main-file-junk")
        self.prefs(**{"inst:RimWorld:env_vars": "DOTNET_GCName=libnotthere.so"})
        self.start(wait=6)
        self.play("3-net-gives-up")
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 14, "1080x2340", 420
c = Stuck(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
