#!/usr/bin/env python3
"""One-off check: how much processor the launcher uses behind a game that runs (RV-AMSTP4: closed for 10 % over five minutes)."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "loadf.py"), encoding="utf-8").read().split("\nap = argparse")[0], "loadf.py", "exec"))


class Behind(LoadFails):
    def pid(self, name):
        for l in self.sh("ps -A -o PID,NAME", check=False).split("\n"):
            w = l.split()
            if len(w) == 2 and w[1] == name:
                return w[0]

    def used(self, pid):
        """Processor time so far in ms, all of it and by thread."""
        per = {}
        for l in self.sh("cat /proc/%s/task/*/stat" % pid, check=False).split("\n"):
            m = re.match(r"(\d+) \((.*)\) \S (.*)", l)
            if m:
                f = m[3].split()
                per[m[2] + "/" + m[1]] = 10 * (int(f[10]) + int(f[11]))
        w = self.sh("cat /proc/%s/stat" % pid, check=False).rsplit(")", 1)[-1].split()
        return 10 * (int(w[11]) + int(w[12])), per

    def measure(self, tag, seconds=50):
        pid = self.pid(PKG)
        if not pid:
            self.fact("%s: no launcher process" % tag)
            return
        a, pa = self.used(pid)
        t0 = time.time()
        time.sleep(seconds)
        b, pb = self.used(pid)
        s = time.time() - t0
        top = sorted(((pb[k] - pa.get(k, 0), k) for k in pb), reverse=True)[:5]
        self.fact("%s: the launcher used %d ms in %.0f s = %.2f %% of one core; by thread %s" % (tag, b - a, s, (b - a) / s / 10, [(k, v) for v, k in top if v]))

    def look_inside(self, tag):
        """Which methods run in the launcher behind the game, and how many pictures it draws."""
        f = "/data/local/tmp/%s.trace" % tag
        self.sh("rm -f %s; dumpsys gfxinfo %s reset > /dev/null" % (f, PKG), check=False)
        self.fact("%s: profile %s" % (tag, self.sh("touch %s; chmod 666 %s; am profile start %s %s 2>&1" % (f, f, self.pid(PKG), f), check=False).strip()))
        time.sleep(15)
        self.fact("%s: stop %s" % (tag, self.sh("am profile stop %s 2>&1" % self.pid(PKG), check=False).strip()))
        time.sleep(5)
        self.fact("%s: file %s" % (tag, self.sh("ls -l %s" % f, check=False).strip()))
        self.adb("pull", f, os.path.join(a.out, tag + ".trace"))
        g = self.sh("dumpsys gfxinfo %s" % PKG, check=False)
        self.fact("%s: %s" % (tag, re.findall(r"Total frames rendered: \d+", g)[:2]))
        with open(os.path.join(a.out, tag + "-activity.txt"), "w", encoding="utf-8") as o:
            o.write(self.sh("dumpsys activity activities | grep -A60 'com.rimverse.mobile/' | head -200", check=False))

    def once(self, tag):
        self.start(wait=8)
        self.game("stays")
        self.tap("Play")
        t0 = time.time()
        while not self.alive() and time.time() - t0 < 30:
            time.sleep(0.2)
        time.sleep(25)
        self.fact("%s: game alive %s, in front %s" % (tag, self.alive(), self.front()))
        self.measure(tag + " behind the game")
        self.snap(tag + "-game")
        if "inside" in A_STEPS:
            self.look_inside("inside")
            return
        self.fact("%s: game still alive %s" % (tag, self.alive()))
        # Back to Home while the game runs: Play is as it was.
        self.sh("am force-stop " + PKG, check=False)
        time.sleep(3)
        self.start(wait=8)
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(25)
        self.measure(tag + " after the home button, no game", 30)

    def run(self):
        self.setup()
        self.fact("pause_bg_animations: '%s'" % self.sh("getprop framework.pause_bg_animations.enabled", check=False))
        self.once("as it comes")
        if "inside" in A_STEPS:
            return
        # A phone whose maker switched Android's own brake off. Zygote reads it once.
        self.sh("setprop framework.pause_bg_animations.enabled false; stop; sleep 3; start", check=False)
        time.sleep(20)
        for _ in range(60):
            if self.sh("getprop sys.boot_completed; dumpsys window | grep -c mCurrentFocus", check=False).split()[-1:] not in ([], ["0"]):
                break
            time.sleep(2)
        time.sleep(15)
        self.sh("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard", check=False)
        self.fact("pause_bg_animations: '%s'" % self.sh("getprop framework.pause_bg_animations.enabled", check=False))
        self.once("without the brake")
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
A_STEPS = a.steps
a.name, a.motion, a.minutes, a.size, a.density = "l", True, 30, "1080x2340", 420
c = Behind(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
