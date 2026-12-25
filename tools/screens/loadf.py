#!/usr/bin/env python3
"""One-off check: a game that can't finish loading, from Play to the launcher's card, with a tiny game of our own (madeup/)."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "light.py"), encoding="utf-8").read().split("ap = argparse")[0], "light.py", "exec"))

LANGS = "ca cs da de el es et fi fr hu it ja ko nb nl pl pt ro ru sk sv tr uk zh-CN zh-TW".split()


class LoadFails(Light):
    def snap(self, name):
        """The screen as it is: the game's own screen is sideways."""
        d = os.path.join(self.a.out, "shots")
        os.makedirs(d, exist_ok=True)
        self.sh("screencap -p /sdcard/s.png")
        self.adb("pull", "/sdcard/s.png", os.path.join(d, name + ".png"))

    def game(self, what):
        self.app('echo "%s" > %s/madeup.txt' % (what, GAME))

    def alive(self):
        return ":clr" in self.sh("ps -A -o NAME | grep %s" % PKG, check=False)

    def round(self, button, tag, what, pictures=(4, 8)):
        """Starts the game with a button and follows it to its end, without touching anything."""
        self.game(what)
        self.sh("logcat -c", check=False)
        self.fact("== %s: the game %s, %s" % (tag, what, button + (" tapped" if self.tap(button) else " NOT FOUND")))
        t0, seen, due = time.time(), None, list(pictures)
        while time.time() - t0 < 90:
            now = time.time() - t0
            if self.alive():
                seen = seen or now
                if due and now - seen > due[0]:
                    self.snap("%s-game-%ds" % (tag, due.pop(0)))
            elif seen:
                break
            time.sleep(0.3)
        self.fact("%s: the game's process was seen after %.0f s and gone after %.0f s" % (tag, seen or -1, time.time() - t0))
        for s in (1, 4):
            time.sleep(s)
            self.fact("%s: in front %s" % (tag, self.front()))
        self.snap(tag + "-afterwards")
        log = self.sh("logcat -d -v time", check=False).split("\n")
        self.fact("%s: %s" % (tag, "\n    ".join(l[:260] for l in log if re.search(r"madeup:|load:|finish loading|last game ended|coreclr_|Fatal signal", l))))
        self.fact("%s: the game's mods %s" % (tag, (self.pref("pd_run_mods") or "").split("&#10;")))
        self.state(tag)
        for k in ("pd_crash_open_cause", "pd_crash_open_step", "pd_crash_last_summary", "pd_crash_last_where", "pd_crash_last_reason"):
            self.fact("%s: %s = %s" % (tag, k, self.pref(k)))
        self.fact("%s: on screen: %s" % (tag, [t for t, _ in self.nodes() if t]))

    def setup(self):
        self.prepare()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.app("rm -f files/pretend-crash", check=False)
        self.start(wait=8)
        self.state("0 before")

    def run(self):
        self.setup()
        if self.a.part == "loadlangs":
            self.round("Play", "1-fails", "fails", ())
            for lang in LANGS:
                self.look("l", lang, "up", "1.0")
                self.start(wait=5)
                self.shot("card-" + lang)
            return
        self.round("Play", "1-fails", "fails")
        self.looks("1-card")
        self.round("Core mods only", "2-fails-core", "fails")
        self.looks("2-card")
        self.tap("Reinstall the game, keeping saves and mods")
        time.sleep(4)
        self.shot("2-storage")
        self.fact("2 storage: on screen: %s" % [t for t, _ in self.nodes() if t])
        self.stop()
        self.start(wait=6)
        self.tap("Not now"); time.sleep(2)
        self.round("Play", "3-slow", "slow")
        self.round("Play", "4-fine", "fine")
        self.round("Play", "5-dies", "dies")
        self.tap("Not now"); time.sleep(3)
        self.start(wait=5)
        self.round("Play", "6-fails-again", "fails")
        self.tap("Not now"); time.sleep(3)
        self.round("Play", "7-and-again", "fails")
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 14, "1080x2340", 420
c = LoadFails(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
