#!/usr/bin/env python3
"""One-off check: what of ours still works while a game runs? A made-up game that only waits, so whatever redraws or uses the processor is the launcher's part."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "loadf.py"), encoding="utf-8").read().split("ap = argparse")[0], "loadf.py", "exec"))


class Over(LoadFails):
    def pid(self):
        for l in self.sh("ps -A -o PID,NAME | grep %s" % PKG, check=False).split("\n"):
            if ":clr" in l:
                return l.split()[0]

    def threads(self, pid):
        out = {}
        for l in self.app("sh -c 'cat /proc/%s/task/*/stat'" % pid, check=False).split("\n"):
            m = re.match(r"(\d+) \((.*)\) \S (.*)", l.strip())
            if m:
                f = m.group(3).split()
                out[m.group(1)] = (m.group(2), int(f[10]) + int(f[11]))
        return out

    def redraws(self, pid):
        t = self.sh("dumpsys gfxinfo %s" % pid, check=False)
        return [int(n) for n in re.findall(r"Total frames rendered: (\d+)", t)]

    def run(self):
        self.setup()
        for turn in (1, 2):
            self.game("stays")
            self.fact("== %d: Play %s" % (turn, "tapped" if self.tap("Play") else "NOT FOUND"))
            pid, t0 = None, time.time()
            while not pid and time.time() - t0 < 60:
                time.sleep(1)
                pid = self.pid()
            for wait in (15, 25):
                time.sleep(wait)
                a, fa, t = self.threads(pid), self.redraws(pid), time.time()
                time.sleep(20)
                b, fb, d = self.threads(pid), self.redraws(pid), time.time() - t
                used = sorted(((b[k][1] - a.get(k, (0, 0))[1], b[k][0]) for k in b), reverse=True)
                self.fact("%d after %d s: views redrawn %s -> %s in %.0f s; threads (1/100 s): %s; all %d" % (
                    turn, wait, fa, fb, d, ", ".join("%s %d" % (n, u) for u, n in used[:14] if u), sum(u for u, _ in used)))
            self.snap("%d-game" % turn)
            self.fact("%d layers: %s" % (turn, [l for l in self.sh("dumpsys SurfaceFlinger --list", check=False).split("\n") if "rimverse" in l.lower() or "rimdroid" in l.lower()]))
            top = self.sh("dumpsys activity %s" % PKG, check=False)
            i = top.find("View Hierarchy")
            self.fact("%d views: %s" % (turn, top[i:i + 5000]))
            self.stop()
            self.start(wait=8)
            self.tap("Not now")
            time.sleep(2)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 14, "1080x2340", 420
c = Over(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
