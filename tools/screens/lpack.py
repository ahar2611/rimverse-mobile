#!/usr/bin/env python3
"""One-off check: RimWorld's Indonesian translation offered and added in one tap."""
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

    PACK = GAME + "/Mods/RimWorld-Indonesian-Language-Pack"
    ID = "alkirhmdni.rimworld.indonesianlanguagepack"

    def read(self, f):
        return self.app("cat %s 2>/dev/null" % f, check=False)

    def texts(self):
        return [t for t, _ in self.nodes() if t]

    def wait_for(self, what, seconds=12):
        """The texts on the screen once one of them is `what` (a start of it is enough)."""
        end = time.time() + seconds
        t = []
        while time.time() < end:
            t = self.texts()
            if any(x.startswith(what) for x in t):
                return t
            time.sleep(1)
        return t

    def has(self, texts, what):
        return any(x.startswith(what) for x in texts)

    ASK = "RimWorld dalam Bahasa Indonesia"
    ROW = "Teks RimWorld"

    def open(self):
        self.stop()
        self.start(wait=3)

    def settings(self):
        self.stop()
        self.start(wait=5)
        self.audit("s", ["--es", "page", "settings"], "PremiumActivity", "settings")
        time.sleep(2)
        t = []
        for _ in range(8):
            t = self.texts()
            if "Bahasa" in t or "Sprache" in t:
                self.sh("input swipe 540 1700 540 1100 500")   # the rows under it, clear of the bottom bar
                break
            self.sh("input swipe 540 1700 540 1200 300")
            time.sleep(1.2)
        time.sleep(1)
        return self.texts()

    def fresh(self, lang="id"):
        self.locale(lang)
        self.reset()

    def ls(self):
        return self.app("ls -a %s %s/Languages/Indonesian; cat %s/.rd_release; echo; ls %s/../.rd_import %s/../../.rd_import" % ((self.PACK,) * 5), check=False).replace("\n", " ")

    def on(self):
        return self.read(CONFIG + "/ModsConfig.xml").count(self.ID)

    def run(self):
        self.prepare()
        self.fact("Android " + self.sh("getprop ro.build.version.release"))
        self.look("m", '""', "up", "1.0")

        self.fact("== asked once, 'Not now'")
        self.fresh()
        self.open()
        t = self.wait_for(self.ASK)
        self.must("the question comes up", self.has(t, self.ASK), t)
        self.shot("%s-1-question" % self.a.part)
        self.must("Not now", bool(self.tap("Nanti saja")))
        time.sleep(2)
        self.open()
        t = self.wait_for(self.ASK, 8)
        self.must("not asked again", not self.has(t, self.ASK), t)
        t = self.settings()
        self.must("Settings has the row", self.ROW in t, t)
        self.shot("%s-2-settings-row" % self.a.part)

        self.fact("== without a connection")
        self.sh("cmd connectivity airplane-mode enable; svc wifi disable; svc data disable", check=False)
        time.sleep(4)
        self.tap(self.ROW)
        self.wait_for(self.ASK, 6)
        time.sleep(1)
        self.must("Settings asks", bool(self.tap("Tambahkan")))
        t = self.wait_for("Bahasa Indonesia tidak bisa", 20)
        self.must("says that it didn't work", self.has(t, "Bahasa Indonesia tidak bisa"), t)
        self.shot("%s-3-no-connection" % self.a.part)
        self.must("nothing was put in", "No such file" in self.ls() or not self.read(self.PACK + "/About/About.xml"), self.ls())
        self.must("the mod list is as it was", self.on() == 0, self.on())
        self.sh("cmd connectivity airplane-mode disable; svc wifi enable; svc data enable", check=False)
        time.sleep(20)

        self.fact("== added from Settings")
        t = self.settings()
        self.tap(self.ROW)
        t = self.wait_for(self.ASK, 6)
        self.shot("%s-4-question-in-settings" % self.a.part)
        self.sh("logcat -c", check=False)
        begin = time.time()
        self.must("Tambahkan", bool(self.tap("Tambahkan")))
        shot = False
        for _ in range(60):
            t = self.texts()
            if self.has(t, "Menambahkan") and not shot:
                shot = True
                self.shot("%s-5-adding" % self.a.part)
            if self.has(t, "RimWorld memakai") or self.has(t, "Bahasa Indonesia tidak bisa"):
                break
            time.sleep(0.5)
        self.fact("        took %.0f s with looking" % (time.time() - begin))
        self.shot("%s-6-added" % self.a.part)
        self.must("says that it's in", self.has(t, "RimWorld memakai"), t)
        for l in self.sh("logcat -d -v brief", check=False).split("\n"):
            if "LanguagePack" in l:
                self.fact("        log: " + l.strip()[:300])
        self.must("the pack is whole", "LanguageInfo.xml" in self.ls() and ".rd_release" in self.ls(), self.ls())
        self.fact("        files: " + self.app("find %s -type f | wc -l; cat %s/.rd_release" % (self.PACK, self.PACK), check=False).replace("\n", " "))
        self.must("it is on, once", self.on() == 1, self.on())
        order = re.findall("<li>([^<]*)</li>", self.read(CONFIG + "/ModsConfig.xml").split("<knownExpansions>")[0])
        self.must("after the game itself", self.ID in order and "ludeon.rimworld" in order and order.index("ludeon.rimworld") < order.index(self.ID), order)
        time.sleep(1)
        t = self.texts()
        self.must("the row is gone", self.ROW not in t, t)
        self.shot("%s-7-row-gone" % self.a.part)
        self.play("id", "with the translation")
        self.must("the game is told Indonesian", self.game() == "Indonesian", self.game())
        # The made-up game ended by itself, so the launcher asks about a crash first.
        self.open()
        self.wait_for("Rimverse tertutup", 8)
        self.fact("        the crash question: %s" % bool(self.tap("Nanti saja")))
        time.sleep(1)
        self.audit("mods", ["--es", "page", "mods"], "PremiumActivity", "mods")
        time.sleep(3)
        self.shot("%s-8-mods" % self.a.part)
        t = self.texts()
        self.must("the list is in order", not [x for x in t if "Urutan muat" in x] and "RimWorld Indonesian Language Pack" in t, t)
        self.fact("        order: " + " ".join(re.findall("<li>([^<]*)</li>", self.read(CONFIG + "/ModsConfig.xml").split("<knownExpansions>")[0])))

        self.fact("== switched off by the player")
        self.stop()
        self.app("sed -i s:.li.%s./li.:: %s/ModsConfig.xml" % (self.ID, CONFIG))
        self.must("made up: off", self.on() == 0, self.on())
        t = self.settings()
        self.must("Settings has the row", self.ROW in t, t)
        self.tap(self.ROW)
        self.wait_for(self.ASK, 6)
        self.tap("Tambahkan")
        t = self.wait_for("RimWorld memakai", 15)
        self.must("on again without a download", self.on() == 1, self.on())

        self.fact("== an older release")
        self.stop()
        self.app("printf v0.1 > %s/.rd_release; rm -f %s/Languages/Indonesian/LanguageInfo.xml shared_prefs/rd_language_pack.xml" % (self.PACK, self.PACK))
        self.open()
        for _ in range(30):
            time.sleep(2)
            if "v0.1" not in self.read(self.PACK + "/.rd_release"):
                break
        self.must("replaced by the newest", re.match(r"v[1-9]", self.read(self.PACK + "/.rd_release").strip()) is not None
                  and "LanguageInfo.xml" in self.ls(), self.ls())
        self.must("still on, once", self.on() == 1, self.on())
        t = self.texts()
        self.must("no question for it", not self.has(t, self.ASK), t)

        self.fact("== added from the question, a large font, held wide")
        self.fresh()
        self.sh("settings put system font_scale 1.3")
        self.open()
        t = self.wait_for(self.ASK)
        self.shot("%s-9-large" % self.a.part)
        self.must("the question comes up", self.has(t, self.ASK), t)
        self.sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
        self.open()
        t = self.wait_for(self.ASK)
        self.wide = True
        self.shot("%s-10-wide-large" % self.a.part)
        self.wide = False
        self.must("the question comes up again, it had no answer", self.has(t, self.ASK), t)
        self.sh("settings put system font_scale 1.0; settings put system user_rotation 0")
        self.open()
        self.wait_for(self.ASK)
        self.tap("Tambahkan")
        t = self.wait_for("RimWorld memakai", 30)
        self.must("added", self.on() == 1 and self.has(t, "RimWorld memakai"), (self.on(), t))
        self.shot("%s-11-added-on-Home" % self.a.part)

        self.fact("== everybody else")
        self.fresh("de")
        self.open()
        time.sleep(6)
        t = self.texts()
        self.must("German: no question", "Spielen" in t and not [x for x in t if "RimWorld auf" in x or "RimWorld in " in x], t)
        t = self.settings()
        self.must("German: no row", "Sprache" in t and "RimWorld's text" not in t, t)
        self.locale("id")
        self.reset("English,Indonesian (Bahasa Indonesia)")
        self.open()
        t = self.wait_for(self.ASK, 8)
        self.must("a RimWorld that ships it: no question", not self.has(t, self.ASK) and "Main" in t, t)
        t = self.settings()
        self.must("and no row", self.ROW not in t and "Bahasa" in t, t)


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
