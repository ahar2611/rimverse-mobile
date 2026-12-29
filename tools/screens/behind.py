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
