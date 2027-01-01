#!/usr/bin/env python3
"""One-off check: Home closed twice while opening, so a plain page comes up instead (classes Openings, PlainActivity).
--steps, ";" between: native | java | fine | looks"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "nextbeta.py"), encoding="utf-8").read().split("\nap = argparse")[0], "nextbeta.py", "exec"))

TITLE, MAIN = "Rimverse closed twice while opening", ".premium.PremiumActivity"


class Plain(NextBeta):
    def crashes(self, step):
        """They are on purpose here."""

    def begin(self):
        self.new_phone()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
        self.sh("logcat -c", check=False)
        self.mark("at the start")

    def mark(self, when):
        self.fact("%s: the note says %s" % (when, self.app("cat files/opening 2>/dev/null", check=False).strip() or "nothing"))

    def closes(self, how, after=1.0):
        """Opens the app and has it crash before anything stood for three seconds."""
        self.sh("am start -n %s/%s" % (PKG, HOME), check=False)
        pid = ""
        for _ in range(60):
            pid = self.sh("pidof " + PKG, check=False).strip()
            if pid:
                break
            time.sleep(0.1)
        time.sleep(after)
        if how == "early":   # before the app's own first line
            self.fact("killed after %.1f s" % after)
        self.sh("kill -SEGV " + pid if how != "java" else "am crash " + PKG, check=False)
        time.sleep(4)
        now = self.sh("pidof " + PKG, check=False).strip()
        self.fact("crash (%s), process %s, now %s, in front %s" % (how, pid, now or "none", self.front()))
        self.sh("input keyevent KEYCODE_HOME", check=False); time.sleep(1)
        self.mark("after it")

    def ends(self):
        got = self.sh("dumpsys activity exit-info " + PKG, check=False)
        for l in got.split("\n")[:24]:
            if "reason=" in l:
                self.fact("   " + l.strip()[:200])
            elif "timestamp=" in l or "importance=" in l:
                self.fact("      " + l.strip()[:200])

    def log(self):
        got = [l[l.index("RimDroid/Openings"):] for l in self.sh("logcat -d", check=False).split("\n") if "RimDroid/Openings" in l]
        self.fact("log: " + (" | ".join(got) or "nothing"))

    def moving(self):
        return [l.strip() for l in self.app("cat " + PREFS, check=False).split("\n") if "planet" in l.lower() or "motion" in l.lower() or "moving" in l.lower()]

    def opens(self, tag, plain, wait=7):
        self.start(wait=wait)
        got = bool(self.says(6 if plain else 1, TITLE))
        self.picture(tag)
        self.fact("%s: %s, in front %s: %s" % (tag, "the plain page" if got else "not the plain page", self.front(), self.texts()[:12]))
        if got != plain:
            self.problem(tag, "the plain page should %scome" % ("" if plain else "not "))
        self.log()

    def native(self):
        self.begin()
        self.fact("the planet's setting before: %s" % self.moving())
        self.closes("native")
        self.closes("native")
        self.fact("the planet's setting after the first: %s" % self.moving())
        self.ends()
        self.opens("native-1", True)
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(2)
        self.opens("native-2-from-the-background", True)
        self.any("Open again"); time.sleep(8)
        self.picture("native-3-open-again"); self.fact("after Open again: %s: %s" % (self.front(), self.texts()[:10]))
        if self.says(1, TITLE): self.problem("native-3", "Open again leads back to the plain page")
        self.mark("Home stood")
        self.stop()
        self.opens("native-4-next", False)
        self.stop()
        self.closes("early", 0.3); self.closes("early", 0.3); self.ends()

    def java(self):
        self.begin()
        self.closes("java", 1.0); self.ends()
        self.closes("java", 1.0); self.ends()
        self.opens("java-1", True)
        self.any("Send what happened"); time.sleep(1); self.picture("java-2-sending")
        time.sleep(14); self.picture("java-3-sent"); self.fact("after the tap: %s" % self.texts())
        self.sh("wm user-rotation lock 1"); time.sleep(4); self.picture("java-4-turned"); self.fact("turned: %s" % self.texts())
        self.sh("wm user-rotation lock 0"); time.sleep(3)
        self.any("Get the newest version"); time.sleep(5)
        self.fact("the newest version: in front %s" % self.front()); self.picture("java-5-newest")
        self.stop()
        self.opens("java-6-again", True)
        self.stop()

    def fine(self):
        """What must not bring the plain page."""
        self.begin()
        for n in range(3):
            self.sh("am start -n %s/%s" % (PKG, HOME), check=False); time.sleep(1.5); self.stop()
        self.mark("closed by hand three times")
        self.opens("fine-1-by-hand", False)
        self.mark("Home stood"); self.stop()
        self.closes("java", 1.0); self.ends()
        self.opens("fine-2-one-crash", False)
        self.mark("Home stood"); self.stop()
        self.closes("java", 1.0)
        self.opens("fine-3-one-more-later", False)
        self.stop()
        # Crashes long after the opening are the usual card's.
        for n in range(2):
            self.start(wait=8); self.sh("am crash " + PKG, check=False); time.sleep(3)
        self.opens("fine-4-two-late-crashes", False)
        self.stop()

    def others(self):
        self.looks([(l, "up", "1.3") for l in "ca cs da es et fi it ko nb nl pl pt ro sk sv uk zh-CN".split()])

    def rest(self):
        self.looks([(l, "up", "1.3") for l in "uk zh-CN".split()])

    def looks(self, which=None):
        self.begin()
        self.closes("java", 1.0); self.closes("java", 1.0)
        for lang, way, font in which or (("en", "wide", "1.0"), ("de", "up", "1.3"), ("el", "up", "1.3"), ("ru", "wide", "1.3"), ("ja", "up", "1.0"), ("fr", "up", "1.0"), ("hu", "up", "2.0"), ("zh-TW", "up", "1.0"), ("tr", "up", "1.3")):
            self.look("l", lang, way, font)
            self.start(wait=5); self.picture("looks-%s-%s" % (lang, way)); self.fact("%s: %s" % (lang, self.texts()))
        self.look("l", "en", "up", "1.0")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Plain(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
