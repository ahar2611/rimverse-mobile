#!/usr/bin/env python3
"""One-off check: the phone's own file picker is open and the launcher's screen is built anew meanwhile, because the phone was
turned or because Android closed the app. A saved copy of a colony has to arrive, and a report keeps what was typed."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "find.py"), encoding="utf-8").read().split("\nap = argparse")[0], "find.py", "exec"))


class Picker(Find):
    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return [(n.get("text") or n.get("content-desc") or "", n.get("bounds"))
                    for n in ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node")]
        except ET.ParseError:
            return []

    def picture(self, tag):
        self.sh("screencap -p /sdcard/s.png")
        self.adb("pull", "/sdcard/s.png", os.path.join(self.a.out, "shots", tag + ".png"))

    def any(self, *words):
        for w in words:
            if any(t == w for t, _ in self.nodes()):
                return self.tap(w)
        self.fact("none of %s on the screen: %s" % (words, [t for t, _ in self.nodes() if t][:25]))
        return False

    def meanwhile(self, what):
        if what == "turned":
            self.sh("wm user-rotation lock 1"); time.sleep(3)
        if what == "closed":
            # As it happens: another app comes to the front, Android closes ours, the player comes back to the picker.
            pid = self.sh("pidof " + PKG, check=False)
            self.sh("input keyevent KEYCODE_HOME"); time.sleep(8)
            self.sh("am kill " + PKG); time.sleep(3)
            self.fact("closed: process %s before, %s after" % (pid, self.sh("pidof " + PKG, check=False) or "none"))
            for _ in range(2):   # through the recent apps, a tap on the icon would close the picker
                self.sh("input keyevent KEYCODE_APP_SWITCH"); time.sleep(3)
            time.sleep(4)
            self.fact("back in front: %s" % self.front())

    def export(self, what):
        self.sh("rm -f /sdcard/Download/*.rws; wm user-rotation lock 0", check=False)
        self.stop()
        self.sh("am force-stop com.google.android.documentsui; am force-stop com.android.documentsui; input keyevent KEYCODE_HOME", check=False)
        self.start(wait=6)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es page colonies" % PKG); time.sleep(4)
        if not self.any("New Tidewater"):
            return
        time.sleep(2)
        self.any("Save a copy to the phone"); time.sleep(5)
        self.picture("export-%s-picker" % what)
        self.meanwhile(what)
        self.any("SAVE", "Save"); time.sleep(6)
        self.picture("export-%s-after" % what)
        self.fact("export, %s: in Download: %s" % (what, self.sh("ls -l /sdcard/Download/*.rws 2>&1", check=False)))
        size = self.sh("stat -c %s /sdcard/Download/*.rws 2>/dev/null", check=False).split()
        if not size or int(size[0]) < 500:
            self.problem("export, " + what, "the copy is empty or not there")

    def report(self, what):
        self.sh("wm user-rotation lock 0", check=False)
        self.stop()
        self.sh("am force-stop com.google.android.documentsui; am force-stop com.android.documentsui; input keyevent KEYCODE_HOME", check=False)
        self.start(wait=6)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es open ReportActivity" % PKG); time.sleep(4)
        for hint, text in (("What happened?", "The%scolony%svanished"), ("Attach screenshot", None)):
            if text:
                box = [t for t, _ in self.nodes() if t.startswith(hint)]
                if not box:
                    self.fact("no field: %s" % [t for t, _ in self.nodes() if t]); return
                self.tap(box[0]); time.sleep(1)
                self.sh("input text " + text); time.sleep(1)
                self.sh("input keyevent KEYCODE_BACK"); time.sleep(1)   # the keyboard
            else:
                self.tap(hint); time.sleep(5)
        self.picture("report-%s-picker" % what)
        self.fact("report: in front %s" % self.front())
        self.meanwhile(what)
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(5)
        self.picture("report-%s-after" % what)
        kept = any("The colony vanished" in t for t, _ in self.nodes())
        self.fact("report, %s: in front %s, typed text still there: %s" % (what, self.front(), kept))
        if not kept:
            self.problem("report, " + what, "what was typed is gone")

    def run(self):
        self.ready()
        for what in ("left alone", "turned", "closed"):
            self.fact("== export, " + what)
            self.export(what)
        for what in ("left alone", "closed"):
            self.fact("== report, " + what)
            self.report(what)
        self.sh("wm user-rotation lock 0", check=False)
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 14, "1080x2340", 420
c = Picker(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
