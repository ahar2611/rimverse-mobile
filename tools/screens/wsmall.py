#!/usr/bin/env python3
"""One-off: the Workshop on a small phone, with the passes given in --steps (";" between them)."""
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
check.PAGES = [p for p in check.PAGES if p[0] in ("workshop", "workshop-filters", "workshop-mod", "workshop-add", "steam-page")]


class Shop(Check):
    def run(self):
        self.prepare()
        for n, p in enumerate(self.a.passes.split(",")):
            lang, way, font = p.split(":")
            tag = "%s-%s-%s%s" % (self.a.name, lang, way, "" if float(font) == 1 else "-bigtext")
            self.say("== " + tag)
            self.look(tag, lang, way, font)
            if not n:
                self.new_phone()
                self.start(wait=8)
                self.stop()
                self.stand_in()
                self.prefs(pd_beta_welcome_shown=True, pd_played_mods_told=True)
            self.walk(tag, lang)


c = Shop(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(["PROBLEM %s" % (p,) for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    f.write(check.logcat())
