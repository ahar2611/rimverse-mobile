#!/usr/bin/env python3
"""One-off check: pictures the launcher draws on a page nobody touches, and whether its glass is right after scrolling,
turning pages and coming back from a game (steps "idle", "glass")."""
import os, subprocess
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "behind.py"), encoding="utf-8").read().split("\nap = argparse")[0], "behind.py", "exec"))
ACTION = "com.rimverse.TEXTFIT"
PAGES_ALL = ["home", "colonies", "mods", "settings", "store", "storage"]


class Idle(Behind):
    def go(self, page):
        self.sh("am broadcast -a %s -p %s --es label go --es page %s" % (ACTION, PKG, page))

    def still(self, tag, seconds=10):
        """Pictures and processor time while nobody touches the page."""
        self.sh("dumpsys gfxinfo %s reset > /dev/null" % PKG, check=False)
        pid = self.pid(PKG)
        a_, pa = self.used(pid)
        t0 = time.time()
        time.sleep(seconds)
        b_, pb = self.used(pid)
        s = time.time() - t0
        n = re.findall(r"Total frames rendered: (\d+)", self.sh("dumpsys gfxinfo %s" % PKG, check=False))
        main = sum(pb[k] - pa.get(k, 0) for k in pb if k.endswith("/" + pid))
        self.fact("%-22s %5.1f pictures a second, %5.1f %% of one core, main thread %5.1f %%" % (
            tag, int(n[0]) / s if n else -1, (b_ - a_) / s / 10, main / s / 10))

    def idle(self):
        self.start(wait=10)
        for p in PAGES_ALL:
            self.go(p); time.sleep(8)
            self.still(p)
            self.snap("idle-" + p)
            if p in ("mods", "settings", "store"):
                for _ in range(2):
                    self.sh("input swipe 540 1700 540 600 250"); time.sleep(3)
                self.still(p + " scrolled")
                self.snap("idle-%s-scrolled" % p)
        self.go("home"); time.sleep(8)
        self.still("home again")
        self.crashes("idle")

    def right(self, tag):
        """The app's own check mode: a glass over the wrong part of the background shows coloured lines."""
        self.snap(tag)
        log = os.path.join(a.out, tag + "-glass.txt")
        with open(log, "w", encoding="utf-8") as o:
            o.write(self.sh("logcat -d -s GlassCheck", check=False))
        r = subprocess.run([sys.executable, os.path.join(HERE, "..", "glass_check.py"), os.path.join(a.out, "shots", tag + ".png"), log],
                           capture_output=True, text=True)
        lines = (r.stdout + r.stderr).strip().split("\n")
        self.fact("%s: %s%s" % (tag, lines[-1], "".join("\n    " + l for l in lines if l.startswith("FAIL"))))

    def glass(self):
        self.stop()
        self.sh("logcat -G 16M; logcat -c", check=False)
        self.app("echo 0 > files/glass-check")
        self.start(wait=10)
        self.right("glass-start")
        for p in PAGES_ALL[1:] + ["home"]:
            self.go(p); time.sleep(5)
            self.right("glass-" + p)
            if p != "home":
                for n in range(3):
                    self.sh("input swipe 540 1700 540 700 300"); time.sleep(2.5)
                    self.right("glass-%s-down%d" % (p, n + 1))
                self.sh("input swipe 540 700 540 1900 120"); time.sleep(3)
                self.right("glass-%s-up" % p)
        # Behind a game the pages are let go; coming back everything is there again.
        for what in ("fine", "stays"):
            self.game(what)
            self.go("home"); time.sleep(3)
            self.fact("Play tapped %s, game %s" % (self.tap("Play"), what))
            t0 = time.time()
            while not self.alive() and time.time() - t0 < 30:
                time.sleep(0.2)
            while self.alive() and time.time() - t0 < 200:
                time.sleep(1)
            time.sleep(8)
            self.fact("%s: back after %.0f s, in front %s, sheets %d" % (what, time.time() - t0, self.front(), self.sheets()))
            self.right("glass-back-" + what)
            if self.sheets():
                self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
                self.right("glass-back-%s-closed" % what)
            self.go("colonies"); time.sleep(4)
            self.right("glass-back-%s-colonies" % what)
        # Another app in front, then back.
        self.go("mods"); time.sleep(4)
        self.sh("am start -W -a android.settings.SETTINGS", check=False); time.sleep(8)
        self.start(wait=5)
        self.right("glass-after-other-app")
        self.crashes("glass")

    def run(self):
        self.setup()
        if "idle" in A_STEPS:
            self.idle()
        if "glass" in A_STEPS:
            self.glass()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
A_STEPS = a.steps
a.name, a.motion, a.minutes, a.size, a.density = "l", True, 30, "1080x2340", 420
c = Idle(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
