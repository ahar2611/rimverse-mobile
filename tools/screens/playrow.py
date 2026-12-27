#!/usr/bin/env python3
"""One-off check: what the switch for hours in Steam says below its name, in every language (PR "steam-status").

--steps: looks=<lang:way:font,..>
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "history.py"), encoding="utf-8").read().split("\nap = argparse")[0], "history.py", "exec"))
WORDS = json.load(open(os.path.join(HERE, "playrow.json"), encoding="utf-8"))
ON = b"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <boolean name=\"on\" value=\"true\" />\n</map>\n"


class Row(History):
    def row(self, what):
        return next((n for n in self.full() if (n.get("text") or "").strip() == what), None)

    def looks(self, what):
        for spec in what.split(","):
            lang, way, font = spec.split(":")
            t = "%s-%s-%s" % (lang, way, font)
            name, meta = WORDS[lang]["pd_set_play_time"], WORDS[lang]["pd_set_play_time_meta"]
            self.stop()
            self.look("h", lang, way, font)
            self.app("mkdir -p shared_prefs; cat > shared_prefs/steam_play.xml", stdin=ON)   # the row is there while it is on
            self.start()
            self.audit(t + "-settings", ["--es", "page", "settings"], "PremiumActivity", "settings")
            self.audit(t + "-pressed", ["--es", "press", "pd_set_play_time"], "PremiumActivity", "settings"); time.sleep(1)
            n = None
            for at in range(9 if way == "wide" else 6):
                self.sh("am broadcast -a %s -p %s --ei scroll %d" % (check.ACTION, PKG, at)); time.sleep(1.8)
                n = self.row(meta)
                if n is not None:
                    break
            self.fact("%s: %s" % (t, "says it, at %s" % n.get("bounds") if n is not None else "FAIL not there; %s" % self.texts()[-14:]))
            self.shot(t + "-row")
            self.crashes(t)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "h", False, 40, "1080x2340", 420
c = Row(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
