#!/usr/bin/env python3
"""One-off check of L20 with the made-up game taking its time: what the start picture says about it, second by second."""
import os, re
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "pair.py"), encoding="utf-8").read().split("\nap = argparse")[0], "pair.py", "exec"))


class Eta(Pair):
    def play(self, tag, steps, at=(), leave=0):
        """One start; at: seconds after Play to take a picture."""
        self.rules("steps:" + steps)
        self.start(wait=5)
        self.sh("logcat -c", check=False)
        if not self.tap("Play"):
            self.fact("%s: no Play on the screen: %s" % (tag, self.on())); return
        t0, seen, left = time.time(), False, list(at)
        limit = sum(int(x) for x in steps.split(",")) + 90
        self.wide = True
        while time.time() - t0 < limit:
            if left and time.time() - t0 >= left[0]:
                try:
                    self.shot("%s-%03ds" % (tag, left[0]))
                except RuntimeError as e:
                    self.fact("%s: no picture at %d s: %s" % (tag, left[0], e))
                left.pop(0)
            if leave and time.time() - t0 > leave:
                self.sh("input keyevent KEYCODE_HOME"); time.sleep(4)
                self.sh("am start -n %s/com.rimdroid.ClrActivity" % PKG, check=False)
                leave = 0
            if self.alive():
                seen = True
            elif seen:
                break
            time.sleep(1)
        self.wide = False
        time.sleep(4)
        log = self.sh("logcat -d -s RimDroid/StartCover:V RimDroid/ClrActivity:I", check=False)
        for l in log.split("\n"):
            if re.search(r"time left|the start took|gone \d+ ms|load times|not checked in|not kept", l):
                self.fact("%s: %s" % (tag, l.split("): ", 1)[-1].split(", longest pause")[0]))
        self.fact("%s: kept: %s" % (tag, self.app("cat files/start-steps.txt", check=False).replace("\n", " | ")))

    def run(self):
        self.ready()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        part = a.steps
        if part == "slow":
            self.play("1-very-first", "5,25,160,8", at=(12, 60, 150, 195))
            self.play("2-second", "4,20,95,6", at=(12, 60, 110))
            self.play("3-third", "4,20,95,6", at=(12, 60, 110))
            self.play("4-runs-over", "4,60,95,6", at=(12, 70, 90))
        if part == "change":
            self.play("1-very-first", "5,20,60,5", at=(12,))
            self.play("2-left-meanwhile", "5,20,60,5", leave=30)
            self.play("3-crash", "5,20,60,5")
            OWN.remove("check.g"); self.write_own()
            self.play("4-one-mod-less", "5,20,60,5", at=(12, 40))
            for m in list(OWN):
                if m.startswith("check."):
                    OWN.remove(m)
            self.write_own()
            self.play("5-few-mods", "3,8,12,3", at=(12,))
            self.play("6-few-again", "3,8,12,3", at=(12,))
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Eta(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    import check
    f.write(check.logcat())
