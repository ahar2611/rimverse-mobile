#!/usr/bin/env python3
"""One-off check: the filters on the Mods page keep the list where it is (PR "mods-stay"), with real taps.

--steps, ";" between them: up | wide | big | folders   upright, on its side, large text, with folders
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "presets.py"), encoding="utf-8").read().split("\nap = argparse")[0], "presets.py", "exec"))

CHIP = re.compile(r"^(All|On|Off)\s+\d+$")


def box(n):
    return [int(v) for v in re.findall(r"\d+", n.get("bounds"))]


class Stay(Presets):
    def chips(self):
        return {CHIP.match(n.get("text")).group(1): n for n in self.full() if CHIP.match(n.get("text") or "")}

    def where(self):
        got = self.chips()
        return box(got["On"])[1] if "On" in got else None

    def hit(self, name):
        got = self.chips()
        if name not in got:
            return False
        x1, y1, x2, y2 = box(got[name])
        self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2)); time.sleep(2)
        return True

    def swipe(self, by):
        """The list by that many pixels, slowly, so it doesn't run on."""
        x, m = (1000, 540) if self.wide else (500, 800)
        self.sh("input swipe %d %d %d %d 1200" % (x, m + by // 2, x, m - by // 2)); time.sleep(1.2)

    def walk_through(self, tag, folders=False):
        self.fresh(["songs", "gate", "moss", "fence"], folders)
        self.files({"Mods/Setmore%d/About/About.xml" % n: about("Extra number %d" % n, "check.more%d" % n) for n in range(14)})
        self.on(BASE + ["check." + k for k in MODS] + ["check.more%d" % n for n in range(13)])
        self.page(tag + "-page"); self.shot(tag + "-0-page")
        if not folders and "Bill and research tools" not in self.texts():
            self.press(tag, "Built in"); self.shot(tag + "-1-built-in-open")
        for _ in range(12):
            y = self.where()
            if y is not None and y < (560 if self.wide else 1000):
                break
            self.swipe(260)
        else:
            self.problem(tag, "the filters never came"); return
        self.shot(tag + "-2-filters")
        first = self.where()
        self.fact("%s: filters at %s, %s" % (tag, first, [n.get("text") for n in self.chips().values()]))
        for name in ("On", "Off", "All", "Off", "On", "All"):
            ok = self.hit(name)
            y = self.where()
            self.fact("%s: after %s the filters are at %s" % (tag, name, y))
            if not ok or y is None or abs(y - first) > 3:
                self.problem(tag, "the list moved on %s: %s to %s" % (name, first, y))
                self.shot("%s-moved-%s" % (tag, name))
                # As it was before the change: scroll down again and go on.
                for _ in range(12):
                    if (self.where() or 9999) < (560 if self.wide else 1000):
                        break
                    self.swipe(260)
                first = self.where()
            elif name in ("Off", "On"):
                self.shot("%s-3-%s" % (tag, name))

        self.fact("== quickly, one after the other")
        got = self.chips()
        spots = [((box(got[k])[0] + box(got[k])[2]) // 2, (box(got[k])[1] + box(got[k])[3]) // 2) for k in ("Off", "On", "Off", "All", "Off") if k in got]
        self.sh("; ".join("input tap %d %d" % p for p in spots)); time.sleep(2)
        self.fact("%s: quick taps, filters at %s" % (tag, self.where()))
        if self.where() is None or abs(self.where() - first) > 3:
            self.problem(tag, "quick taps moved the list")

        self.fact("== Off is on: up to the top, down to the end; nothing empty stays there")
        for _ in range(8):
            self.swipe(-500)
        self.shot(tag + "-4-top")
        for _ in range(8):
            self.swipe(500)
        self.shot(tag + "-5-end")
        ns = self.full()
        last = [box(n) for n in ns if n.get("checkable") == "true"]
        self.fact("%s: at the end the last switch is at %s, the filters at %s" % (tag, last[-1] if last else None, self.where()))
        if self.where() is not None:
            first = self.where()
            self.hit("All"); self.fact("%s: from the end, after All: %s (was %s)" % (tag, self.where(), first))
            if self.where() is None or abs(self.where() - first) > 3:
                self.problem(tag, "All moved the list from the end")
            self.shot(tag + "-6-all-again")
        self.crashes(tag)

    def run(self):
        self.prepare()
        self.new_phone(); self.start(wait=8); self.stop(); self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_played_mods_told=True)
        for step in self.a.steps.split(";"):
            way, font = {"up": ("up", "1.0"), "wide": ("wide", "1.0"), "big": ("up", "1.3"), "folders": ("up", "1.0")}[step]
            self.look("h", "en", way, font)
            self.walk_through(step, step == "folders")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "h", False, 40, "1080x2340", 420
c = Stay(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
