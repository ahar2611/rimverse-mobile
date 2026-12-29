#!/usr/bin/env python3
"""One-off check: the self-update test for real phones (selfupdate/), first on a virtual one. --steps: any"""
import os, subprocess
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "nextbeta.py"), encoding="utf-8").read().split("\nap = argparse")[0], "nextbeta.py", "exec"))


class SelfUp(NextBeta):
    def run(self):
        self.prepare()
        test = "/tmp/selfupdate.apk"
        subprocess.run(["bash", os.path.join(HERE, "selfupdate", "build.sh"), test], check=True)
        self.adb("install", "-r", test, timeout=120)
        if self.a.apk2:
            self.adb("push", self.a.apk2, "/data/local/tmp/next.apk", timeout=600)
        else:
            self.sh("rm -f /data/local/tmp/next.apk", check=False)
        self.adb("unroot", check=False); time.sleep(4); self.adb("wait-for-device", timeout=60)   # a real phone gives no root
        said = self.sh("am instrument -w -r com.rimverse.selfupdate/.Run", timeout=900, check=False)
        self.fact(said)
        self.adb("pull", "/sdcard/Android/data/com.rimverse.selfupdate/files/selfupdate", os.path.join(self.a.out, "phone"), check=False)
        with open(os.path.join(self.a.out, "logcat-self.txt"), "w", encoding="utf-8") as f:
            f.write(self.sh("logcat -d -v time", check=False))
        if "OK (1 test)" not in said:
            self.problem("self", "the test did not pass")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
ap.add_argument("--apk2")
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = SelfUp(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
