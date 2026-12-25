#!/usr/bin/env python3
"""One-off check: the launcher on Android 11 and 12, every screen, the language picker and the way to the game's start."""
import argparse, os, re, sys, time
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check
from check import Check, PKG

CONFIG = "files/instances/RimWorld/unity3d/Ludeon\\ Studios/RimWorld\\ by\\ Ludeon\\ Studios/Config"
NOT_NOW = ("Not now", "Nanti saja", "Nicht jetzt")


class Old(Check):
    facts = []

    def fact(self, what):
        self.facts.append(what)
        self.say(what)

    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        said = self.sh("cat /sdcard/u.xml", check=False)
        try:
            return [(n.get("text") or "", n.get("bounds")) for n in ET.fromstring(said).iter("node")]
        except ET.ParseError:
            return []

    def tap(self, *texts):
        for t, b in self.nodes():
            if t in texts:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", b))
                self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
                return t
        return None

    def look(self, tag, lang, way, font):      # no "cmd locale" before Android 13
        self.stop()
        self.sh("settings put system font_scale %s" % font)
        self.turn(way)

    def turn(self, way):
        self.wide = way == "wide"
        w, h = self.a.size.split("x")
        self.sh("wm size " + (h + "x" + w if self.wide else w + "x" + h))
        self.sh("wm user-rotation lock 0 || wm set-user-rotation lock 0", check=False)
        self.sh("am start -W -a android.settings.SETTINGS", timeout=60, check=False)
        time.sleep(2)
        self.sh("input keyevent KEYCODE_HOME")

    def pick(self, name, row, tag):
        self.stop()
        self.start(wait=5)
        if self.tap(*NOT_NOW):
            time.sleep(2)
        self.audit(tag, ["--es", "page", "settings"], "PremiumActivity", "settings")
        hit = got = None
        for _ in range(14):
            hit = self.tap(*row)
            if hit:
                break
            self.sh("input swipe 540 1700 540 1100 300")
            time.sleep(1.2)
        time.sleep(2)
        for _ in range(10):
            got = self.tap(name)
            if got:
                break
            self.sh("input swipe 540 1900 540 1100 300")
            time.sleep(1.2)
        time.sleep(5)
        self.shot(tag + "-after")
        self.fact("%s: row %s, picked %s, now reads %s" % (tag, hit, got, [t for t, _ in self.nodes() if t][:14]))
        self.crashes(tag)

    def play(self, word, tag):
        self.stop()
        self.start(wait=6)
        if self.tap(*NOT_NOW):
            time.sleep(2)
        self.shot(tag + "-home")
        self.fact("%s: Home reads %s" % (tag, [t for t, _ in self.nodes() if t][:12]))
        self.sh("logcat -c", check=False)
        hit = self.tap(word)
        log = ""
        for _ in range(25):
            time.sleep(1)
            log = self.sh("logcat -d -v brief", check=False)
            if "runtime starts" in log:
                time.sleep(4)
                log = self.sh("logcat -d -v brief", check=False)
                break
        with open(os.path.join(self.a.out, tag + ".log"), "w", encoding="utf-8") as f:
            f.write(log)
        self.fact("%s: Play %s, reached the .NET start: %s" % (tag, hit, "runtime starts" in log))
        for l in log.split("\n"):
            if re.search(r"GameLanguage|RimDroid/clr|RimDroid/glfw|ClrActivity|coreclr|FATAL|NoSuch|NoClassDef|UnsatisfiedLink|VerifyError|dlopen", l):
                self.fact("        " + l.strip()[:230])
        self.stop()
        self.sh("logcat -b crash -c", check=False)
        self.fact("        Prefs.xml: " + self.app("grep -o langFolderName.* %s/Prefs.xml" % CONFIG, check=False))

    def run(self):
        self.fact("Android " + self.sh("getprop ro.build.version.release") + ", API " + self.sh("getprop ro.build.version.sdk"))
        self.sh("logcat -G 8M", check=False)
        if self.a.passes == "play":
            self.prepare()
        else:
            Check.run(self)                  # every screen, upright and wide, and the buttons
        self.look("x", "", "up", "1.0")
        self.new_phone()
        self.start(wait=8)
        self.stop()
        self.stand_in()
        for l in ("English", "German (Deutsch)", "Japanese (日本語)"):
            self.app('mkdir -p "files/instances/RimWorld/Data/Core/Languages/%s"' % l)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        p = self.a.part
        self.play("Play", p + "-play-1")
        self.pick("Deutsch", ("Language",), p + "-german")
        self.play("Spielen", p + "-play-2-german")
        self.pick("Bahasa Indonesia", ("Sprache",), p + "-indonesian")
        self.play("Main", p + "-play-3-indonesian")
        warn = self.sh("logcat -d -v brief | grep -E 'NoSuchMethodError|NoSuchFieldError|NoClassDefFoundError|VerifyError' | sort | uniq -c | head -40", check=False)
        self.fact("missing things in the log: " + (warn or "none"))


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = a.part, False, 40, "1080x2340", 420
a.passes, a.add_copy = a.steps.replace(";", ","), "add_copy"
c = Old(a)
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
    f.write(check.logcat())
