#!/usr/bin/env python3
"""One-off check: Indonesian in the launcher, and the launcher and a game that may or may not have it staying in step."""
import argparse, os, re, sys, time
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG

GAME = "files/instances/RimWorld"
CONFIG = GAME + "/unity3d/Ludeon\\ Studios/RimWorld\\ by\\ Ludeon\\ Studios/Config"
PLAY = {"id": "Main", "en": "Play", "de": "Spielen", "ja": "プレイ"}
NOT_NOW = ("Nanti saja", "Not now", "Nicht jetzt", "今はしない")


class Idn(Check):
    facts = []

    def fact(self, what):
        self.facts.append(what)
        self.say(what)

    def must(self, what, ok, said=""):
        self.fact("%s %s%s" % ("ok     " if ok else "WRONG  ", what, "" if ok else "   <- " + str(said)[:300]))
        if not ok:
            self.problem(self.a.part, what)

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

    # ---- the made-up game ----

    def prefs_xml(self):
        return self.app("cat %s/Prefs.xml 2>/dev/null" % CONFIG, check=False)

    def game(self):
        m = re.search("<langFolderName>([^<]*)<", self.prefs_xml())
        return m[1] if m else ""

    def state(self):
        said = self.app("cat %s/rimverse-language.properties 2>/dev/null" % CONFIG, check=False)
        return dict(l.split("=", 1) for l in said.replace("\\:", ":").split("\n") if "=" in l)

    def game_says(self, folder):
        """What the game does when it writes its own settings."""
        self.app("cat > %s/Prefs.xml" % CONFIG, stdin=(
            '\ufeff<?xml version="1.0" encoding="utf-8"?>\n<PrefsData>\n  <volumeMaster>0.8</volumeMaster>\n'
            "  <langFolderName>%s</langFolderName>\n  <uiScale>1</uiScale>\n</PrefsData>\n" % folder).encode("utf-8"))

    def mod(self, on):
        """A mod that brings Indonesian: on or off in ModsConfig.xml."""
        about = ("<?xml version=\"1.0\"?><ModMetaData><packageId>Check.Bahasa</packageId><name>Bahasa</name>"
                 "<author>x</author><supportedVersions><li>1.7</li></supportedVersions></ModMetaData>")
        self.app("mkdir -p %s/Mods/Bahasa/About %s/Mods/Bahasa/1.7/Languages/Indonesian/Keyed; cat > %s/Mods/Bahasa/About/About.xml" % (GAME, GAME, GAME), stdin=about.encode())
        self.app("sed -i s:.li.check.bahasa./li.:: %s/ModsConfig.xml" % CONFIG)
        if on:
            self.app("sed -i s:.li.check.lamps:\\<li\\>check.bahasa\\</li\\>\\&: %s/ModsConfig.xml" % CONFIG)
        said = self.app("grep -c check.bahasa %s/ModsConfig.xml" % CONFIG, check=False)
        self.must("made up: the mod is %s" % ("on" if on else "off"), said.strip() == ("1" if on else "0"), said)

    # ---- the launcher ----

    def shows(self, lang, tag, back=False):
        """Opens the launcher and reads its Play button. back: it was open all the time, behind the game."""
        if back:
            self.sh("input keyevent KEYCODE_HOME")
            time.sleep(2)
        else:
            self.stop()
        self.start(wait=5)
        texts = []
        for _ in range(6):
            texts = [t for t, _ in self.nodes() if t]
            if [t for t in texts if t in NOT_NOW]:
                self.tap(*NOT_NOW)
                time.sleep(2)
                continue
            if PLAY[lang] in texts:
                break
            time.sleep(2)
        self.must("%s: the launcher is in %s" % (tag, lang), PLAY[lang] in texts, texts)
        self.shot("%s-%s" % (self.a.part, tag))
        return texts

    def play(self, lang, tag):
        self.stop()
        self.start(wait=5)
        if self.tap(*NOT_NOW):
            time.sleep(2)
        self.sh("logcat -c", check=False)
        hit = self.tap(PLAY[lang])
        log = ""
        for _ in range(25):
            time.sleep(1)
            log = self.sh("logcat -d -v brief", check=False)
            if "runtime starts" in log or "FATAL" in log:
                break
        self.must("%s: the game's start came as far as the language" % tag, bool(hit) and "runtime starts" in log,
                  "tapped %s | %s" % (hit, [l for l in log.split("\n") if "RimDroid" in l or "FATAL" in l][-6:]))
        for l in log.split("\n"):
            if "GameLanguage" in l:
                self.fact("        log: " + l.strip()[:200])
        time.sleep(3)
        self.stop()
        self.sh("logcat -b crash -c", check=False)   # the made-up game can't start
        self.fact("        after %s: game %r, state %s" % (tag, self.game(), self.state()))

    def pick_in_settings(self, name, tag):
        """The launcher's own language picker, by hand."""
        self.stop()
        self.start(wait=5)
        if self.tap(*NOT_NOW):
            time.sleep(2)
        self.audit(tag, ["--es", "page", "settings"], "PremiumActivity", "settings")
        row = None
        for _ in range(14):
            row = self.tap("Language", "Bahasa")
            if row:
                break
            self.sh("input swipe 540 1700 540 1100 300")
            time.sleep(1.2)
        time.sleep(2)
        got = None
        for i in range(10):
            got = self.tap(name)
            if got:
                break
            self.shot("%s-%s-list%d" % (self.a.part, tag, i)) if i == 0 else None
            self.sh("input swipe 540 1900 540 1100 300")
            time.sleep(1.2)
        self.must("%s: picked %s in Settings" % (tag, name), bool(row and got), (row, got, [t for t, _ in self.nodes() if t]))
        time.sleep(4)
        self.shot("%s-%s-after" % (self.a.part, tag))

    def reset(self, langs="English,German (Deutsch),Japanese (日本語)"):
        self.new_phone()
        self.start(wait=8)
        self.stop()
        self.stand_in()
        for l in langs.split(","):
            self.app('mkdir -p "%s/Data/Core/Languages/%s"' % (GAME, l))
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)

    def locale(self, tags):
        self.stop()
        self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, tags or '""'))
        time.sleep(1)

    def phone(self, tag):
        """The phone's own language: Android reads it when it starts."""
        self.sh("settings put system system_locales %s; setprop persist.sys.locale %s" % (tag, tag))
        self.adb("reboot")
        time.sleep(15)
        self.adb("wait-for-device", timeout=240)
        for _ in range(120):
            if self.sh("getprop sys.boot_completed", check=False) == "1":
                break
            time.sleep(2)
        self.adb("root", check=False)
        time.sleep(4)
        self.adb("wait-for-device", timeout=60)
        time.sleep(10)
        self.sh("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard", check=False)
        self.fact("phone's language: " + self.sh("cmd activity get-config 2>/dev/null | head -1 | cut -c1-120; settings get system system_locales", check=False).replace("\n", " | "))

    def run(self):
        self.prepare()
        self.fact("Android " + self.sh("getprop ro.build.version.release"))
        self.look("m", '""', "up", "1.0")
        self.reset()

        self.fact("== the phone in English, a game without Indonesian")
        self.shows("en", "1-english")
        self.play("en", "first start")
        self.game_says("English")
        self.shows("en", "2-back-from-the-game")
        self.pick_in_settings("Bahasa Indonesia", "3-pick")
        self.shows("id", "4-indonesian")
        self.play("id", "start with Indonesian, the game lacks it")
        self.must("the game stays English", self.game() == "English", self.game())
        self.must("written down that the game lacks it", self.state().get("lacks") == "true", self.state())
        self.must("the game's other settings are still there", "<volumeMaster>0.8<" in self.prefs_xml(), self.prefs_xml())
        self.game_says("English")
        self.shows("id", "5-back-from-the-English-game")
        self.play("id", "again")
        self.must("the game still English", self.game() == "English", self.game())

        self.fact("== a mod that brings it")
        self.mod(on=False)
        self.play("id", "the mod is there but off")
        self.must("off: the game still English", self.game() == "English", self.game())
        self.mod(on=True)
        self.play("id", "the mod is on")
        self.must("on: the game is told Indonesian", self.game() == "Indonesian", self.game())
        self.shows("id", "6-with-the-mod")
        self.game_says("English")
        self.shows("en", "7-English-picked-in-the-game", back=True)
        self.game_says("Indonesian")
        self.shows("id", "8-Indonesian-picked-in-the-game", back=True)
        self.mod(on=False)
        self.game_says("English")          # the game does this by itself when the folder is gone
        self.shows("id", "9-mod-off-again", back=True)
        self.play("id", "mod off again")
        self.must("the game English", self.game() == "English", self.game())
        self.mod(on=True)
        self.play("id", "mod on again")
        self.must("the game Indonesian again", self.game() == "Indonesian", self.game())
        self.pick_in_settings("Deutsch", "10-pick-German")
        self.play("de", "German picked in the launcher")
        self.must("the game follows to German", self.game() == "German (Deutsch)", self.game())
        self.game_says("Japanese (日本語)")
        self.shows("ja", "11-Japanese-picked-in-the-game")

        self.fact("== a RimWorld that ships Indonesian")
        self.locale("id")
        self.reset("English,Indonesian (Bahasa Indonesia)")
        self.play("id", "first start")
        self.must("the game's own folder is taken", self.game() == "Indonesian (Bahasa Indonesia)", self.game())

        self.fact("== the phone in Indonesian, updated from beta 5")
        self.locale("")
        self.phone("id-ID")
        self.reset()
        self.app("cat > %s/rimverse-language.properties" % CONFIG, stdin=b"launcher=sys\\:id-ID\ngame=English\n")
        self.game_says("English")
        self.shows("id", "12-phone-in-Indonesian")
        self.play("id", "beta 5's state, the game lacks it")
        self.must("the game English", self.game() == "English", self.game())
        self.shows("id", "13-back")
        self.mod(on=True)
        self.play("id", "beta 5's state, with the mod")
        self.must("the game Indonesian", self.game() == "Indonesian", self.game())
        self.pick_in_settings("English", "14-pick-English")
        self.shows("en", "15-English")
        self.play("en", "English picked in the launcher")
        self.must("the game English", isenglish(self.game()), self.game())
        self.shows("en", "16-English-again")


def isenglish(folder):
    return folder in ("", "English")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "m", False, 42, "1080x2340", 420
c = Idn(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
