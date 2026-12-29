#!/usr/bin/env python3
"""One-off check (PR "message-over-sheet"): a short message shows over an open sheet, moves with it, and lies where it did on
the page. The test build says one of its own texts on demand (TextFitAudit, --es say). --steps, ";" between them: en | looks"""
import argparse, json, os, sys, time, xml.etree.ElementTree as ET, re
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG, ACTION, RES, HOME

SAY = "pd_s_dl_busy"


class Says(Check):
    facts = []

    def fact(self, what):
        self.facts.append(what)
        self.say(what)

    def word(self, name, lang):
        folder = {"en": "values", "zh-TW": "values-zh-rTW"}.get(lang, "values-" + lang)
        for f in sorted(os.listdir(os.path.join(RES, folder))):
            if f.startswith("strings"):
                for s in ET.parse(os.path.join(RES, folder, f)).getroot().iter("string"):
                    if s.get("name") == name:
                        return "".join(s.itertext()).replace("\\'", "'").strip('"')

    def boxes(self):
        """What the window in front holds: text to box."""
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            root = ET.fromstring(self.sh("cat /sdcard/u.xml", check=False))
        except ET.ParseError:
            return {}
        return {n.get("text"): [int(v) for v in re.findall(r"\d+", n.get("bounds"))] for n in root.iter("node") if n.get("text")}

    def cast(self, *extras):
        self.sh("am broadcast -a %s -p %s %s" % (ACTION, PKG, " ".join(extras)))

    def over(self, tag, lang, page, press, title):
        """The sheet that this button opens, and the message in the same moment; then once more while it is open."""
        self.back_home()
        self.cast("--es", "page", page); time.sleep(3)
        self.cast("--es", "press", press, "--es", "say", SAY); time.sleep(1.7)
        self.shot("%s-%s-1-with-it" % (tag, press))
        time.sleep(4)
        self.cast("--es", "say", SAY); time.sleep(1.7)
        self.shot("%s-%s-2-open" % (tag, press))
        time.sleep(3)
        self.cast("--es", "say", SAY); time.sleep(1.0)
        got = self.boxes()
        says, name = got.get(self.word(SAY, lang)), got.get(self.word(title, lang))
        self.fact("%s %s: message at %s, title at %s" % (tag, press, says, name))
        if not name:
            self.problem(tag, press + ": the sheet isn't open")
        elif not says:
            self.problem(tag, press + ": the message isn't in the window in front")
        time.sleep(3)
        # Put away while the message still shows: it goes on, on the page.
        self.cast("--es", "say", SAY); time.sleep(1.5)
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(0.6)
        self.shot("%s-%s-3-put-away" % (tag, press))
        time.sleep(3.5)
        self.shot("%s-%s-4-gone" % (tag, press))
        self.crashes(tag + press)

    def page_only(self, tag, press):
        self.back_home()
        self.cast("--es", "page", "settings"); time.sleep(3)
        self.cast("--es", "say", SAY); time.sleep(1.7)
        self.shot(tag + "-page-1"); time.sleep(3)
        # A sheet that opens while the message still shows takes it along.
        self.cast("--es", "say", SAY); time.sleep(0.6)
        self.cast("--es", "press", press); time.sleep(1.8)
        self.shot(tag + "-page-2-sheet-came")

    def run(self):
        self.prepare()
        self.new_phone(); self.start(wait=8); self.stop(); self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_played_mods_told=True)
        for step in self.a.steps.split(";"):
            for lang, way, font in {"en": [("en", "up", "1.0"), ("en", "wide", "1.0")],
                                    "looks": [("nl", "up", "1.3"), ("de", "wide", "1.3"), ("ja", "up", "1.0")]}[step]:
                tag = "%s-%s-%s" % (lang, way, font)
                self.look("s", lang, way, font)
                self.start(wait=8)
                self.page_only(tag, "pd_set_hud")
                for press in ("pd_set_hud", "pd_set_lang", "pd_set_icon", "pd_set_licenses"):
                    self.over(tag, lang, "settings", press, press)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "s", "anim" in a.part, 40, "1080x2340", 420
c = Says(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
