#!/usr/bin/env python3
"""One-off: every launcher screen on a small phone (360 x 760 dp), with the passes given in --steps (";" between them)."""
import argparse, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check
from check import Check

ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "small", False, 42, "720x1520", 320
a.passes, a.add_copy = a.steps.replace(";", ","), "add_copy"
c, broke = Check(a), None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(["PROBLEM %s" % (p,) for p in c.problems] + ["QUIET %s" % (q,) for q in c.quiet] + (["BROKE " + broke] if broke else ["done"])) + "\n")
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    f.write(check.logcat())
