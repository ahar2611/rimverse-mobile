#!/usr/bin/env python3
"""One-off check: the app on a phone with the smallest system font, a fresh one and one that closed there before.
--steps, ";" between: fresh | around | again"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "nextbeta.py"), encoding="utf-8").read().split("\nap = argparse")[0], "nextbeta.py", "exec"))


class Small(NextBeta):
    def crashes(self, step):
        """They are what this looks for."""

    def a07(self, font):
        """A fresh phone with the display of a Galaxy A07."""
        self.new_phone()
        self.sh("wm size 720x1600; wm density 300")
        self.look("l", "en", "up", font)
        self.sh("logcat -c", check=False)

    def open(self, tag):
        self.start(wait=8)
        log = self.sh("logcat -d", check=False).split("\n")
        why = [l.strip()[l.strip().find("Caused by"):][:170] for l in log if "Caused by" in l and "auto-size" in l]
        pid = self.sh("pidof " + PKG, check=False).strip()
        self.picture(tag)
        self.fact("%s: process %s, in front %s, %s%s" % (tag, pid or "NONE", self.front(), self.texts()[:9] if PKG in self.front() else "", ("; " + why[-1]) if why else ""))
        self.sh("logcat -c", check=False)
        return bool(why)

    def fresh(self):
        for font in ("1.0", "0.9", "0.85", "0.8", "0.7"):
            self.a07(font)
            self.open("fresh-" + font)
            self.sh("input keyevent KEYCODE_HOME"); time.sleep(1)

    def around(self):
        """Closes at the smallest font; then the font goes up, and the app is opened once more."""
        self.a07("0.8")
        for k in range(3):
            self.open("around-%d" % (k + 1)); self.sh("input keyevent KEYCODE_HOME"); time.sleep(2)
        self.sh("settings put system font_scale 1.0"); time.sleep(3)
        self.open("around-4-normal-font")
        if self.any("Open again"):
            time.sleep(8); self.picture("around-5-open-again"); self.fact("after Open again: %s %s" % (self.front(), self.texts()[:9]))

    def again(self):
        """Home and its pages at the smallest font, with a game set up."""
        self.a07("0.8")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True)
        self.open("again-home")
        for page in ("mods", "settings", "store"):
            self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es page %s" % (PKG, page)); time.sleep(4)
            self.picture("again-" + page); self.fact("%s: %s" % (page, self.texts()[:12]))


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Small(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
