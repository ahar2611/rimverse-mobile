#!/usr/bin/env python3
"""One-off check: a wrong game file is picked in the first setup, with real taps in the phone's own file picker, and the
launcher says what it is. --steps, ";" between them: tour | langs"""
import io, os, zipfile
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "picker.py"), encoding="utf-8").read().split("\nap = argparse")[0], "picker.py", "exec"))

WELCOME = "com.rimdroid.premium.WelcomeActivity"
LANGS = "ca cs da de el es et fi fr hu in it ja ko nb nl pl pt ro ru sk sv tr uk zh-CN zh-TW".split()


def zipped(files):
    b = io.BytesIO()
    with zipfile.ZipFile(b, "w", zipfile.ZIP_DEFLATED) as z:
        for k, v in files.items():
            z.writestr(k, v)
    return b.getvalue()


def locked(data):
    d = bytearray(data)
    d[6] |= 1
    i = d.find(b"PK\x01\x02")
    while i >= 0:
        d[i + 8] |= 1
        i = d.find(b"PK\x01\x02", i + 1)
    return bytes(d)


def ab(i):
    return "<?xml version=\"1.0\"?>\n<ModMetaData>\n<packageId>%s</packageId>\n</ModMetaData>" % i


WIN = {"RimWorld/RimWorldWin64.exe": "MZ", "RimWorld/Data/Core/About/About.xml": ab("Ludeon.RimWorld")}
SH = b"#!/bin/sh\n# This script was generated using Makeself 2.2.0\n" + bytes(6000)
FILES = {   # name: (what is in it, the text's name, what goes into it)
    "a-setup.exe": (b"MZ" + bytes(3000), "other_system", "Windows"),
    "b-windows.zip": (zipped(WIN), "other_system", "Windows"),
    "c-mac.zip": (zipped({"RimWorldMac.app/Contents/Info.plist": "x"}), "other_system", "Mac"),
    "d-royalty.zip": (zipped({"Royalty/About/About.xml": ab("Ludeon.RimWorld.Royalty")}), "expansion", None),
    "e-royalty.sh": (SH + zipped({"data/noarch/game/Data/Royalty/About/About.xml": ab("Ludeon.RimWorld.Royalty")}), "expansion", None),
    "f-mod.zip": (zipped({"Harmony/About/About.xml": ab("brrainz.harmony")}), "mod", None),
    "g-game.rar": (b"Rar!\x1a\x07\x01\x00" + bytes(3000), "packed", None),
    "h-game.7z": (b"7z\xbc\xaf\x27\x1c" + bytes(3000), "packed", None),
    "i-inside.zip": (zipped({"rimworld-1.7.zip": "PK"}), "inside", None),
    "j-page.zip": (b"<!DOCTYPE html><html><head><title>Download</title></head></html>", "page", None),
    "k-password.zip": (locked(zipped({"RimWorld/RimWorld.runtimeconfig.json": "{}"})), "password", None),
    "l-old-windows.zip": (zipped(dict(WIN, **{"RimWorld/Version.txt": "1.6.4633 rev1261"})), "OLD", None),
    "m-cut-off.zip": (zipped({"RimWorld/RimWorld.runtimeconfig.json": os.urandom(4000).hex()})[:2000], "DAMAGED", None),
    "n-photos.zip": (zipped({"holiday/1.jpg": "x"}), "NO_GAME", None),
}


def english(name):
    for f in sorted(os.listdir(os.path.join(RES, "values"))):
        if f.startswith("strings"):
            m = re.search(r'name="%s"[^>]*>(.*?)</string>' % name, open(os.path.join(RES, "values", f), encoding="utf-8").read(), re.S)
            if m:
                return html.unescape(m.group(1).replace("\\'", "'").replace('\\"', '"'))
from check import RES


class Kinds(Picker):
    def texts(self):
        return [t for t, _ in self.nodes() if t]

    def until_says(self, seconds, *words):
        end = time.time() + seconds
        while time.time() < end:
            got = self.texts()
            for w in words:
                if any(w in t for t in got):
                    return w
            time.sleep(1)
        return None

    def choose(self, name):
        """The file in the picker: its first time in there it has to be shown the Download folder."""
        for n in range(3):
            if any(t == name for t in self.texts()):
                break
            if self.any("Show roots"):
                time.sleep(2)
                got = [b for t, b in self.nodes() if t == "Downloads"]
                if got:
                    x1, y1, x2, y2 = map(int, re.findall(r"\d+", got[-1]))
                    self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2)); time.sleep(3)
            for _ in range(4):
                if any(t == name for t in self.texts()):
                    break
                self.sh("input swipe 540 1800 540 900 600"); time.sleep(1)
        return self.any(name)

    def pick(self, name, first):
        if first:
            self.any("Use a game copy"); time.sleep(2)
            self.until_says(10, "Pick the file", "Use it anyway", "Try anyway")
            if "Pick the file" not in self.texts():
                self.fact("before the picker: %s" % self.texts()); self.picture("before-picker")
                self.any("Try anyway", "Use it anyway"); time.sleep(2)
        self.any("Pick the file"); time.sleep(4)
        if first:
            self.picture("picker")
        ok = self.choose(name)
        time.sleep(2)
        return ok

    def expected(self, name):
        _, what, into = FILES[name]
        if what == "OLD":
            return english("pd_old_game_meta")
        if what in ("DAMAGED", "NO_GAME"):
            return english("pd_s_failed_file").replace("%1$s", english("pd_s_file_" + what.lower()))
        t = english("pd_s_file_" + what)
        return t.replace("%1$s", into) if into else t

    def put(self):
        self.sh("rm -rf /sdcard/Download/*", check=False)
        with tempfile.TemporaryDirectory() as tmp:
            for name, (data, _, _) in FILES.items():
                p = os.path.join(tmp, name)
                open(p, "wb").write(data)
                self.adb("push", p, "/sdcard/Download/" + name)
        self.sh("content call --uri content://media --method scan_volume --arg external_primary", check=False)
        time.sleep(5)

    def failed(self, name, first):
        if not self.pick(name, first):
            self.problem(name, "can't be picked"); self.picture("no-" + name); return False
        t0 = time.time()
        said = self.until_says(240, "That didn't work", "can't run here")
        # The notifications' question lies over it the first time.
        got = self.texts()
        self.fact("%s: after %d s: %s" % (name, time.time() - t0, got))
        want = self.expected(name)
        if not said or want not in got:
            self.problem(name, "wanted: %s" % want)
        self.shot("en-" + name.split(".")[0])
        return bool(said)

    def tour(self):
        first = True
        for name in FILES:
            self.failed(name, first)
            first = False

    def langs(self):
        """The longest text and two more, in every language, upright and on its side, with normal and large letters."""
        shown = None
        for name in ("b-windows.zip", "f-mod.zip", "h-game.7z"):
            self.sh("cmd locale set-app-locales %s --locales en" % PKG); self.sh("settings put system font_scale 1.0"); self.wide = False
            self.sh("wm size " + self.a.size); time.sleep(4)
            self.failed(name, shown is None); shown = name
            ways = [("up", "1.0"), ("up", "1.3"), ("wide", "1.0"), ("wide", "1.3")] if name.startswith("b") else [("up", "1.3"), ("wide", "1.3")]
            for way, font in ways:
                w, h = self.a.size.split("x")
                self.wide = way == "wide"
                self.sh("wm size " + (h + "x" + w if self.wide else w + "x" + h)); self.sh("settings put system font_scale " + font); time.sleep(5)
                for lang in ["en"] + LANGS:
                    self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, {"in": "id"}.get(lang, lang))); time.sleep(3)
                    label = "%s-%s-%s-%s" % (name[0], lang, way, font.replace(".", ""))
                    if "WelcomeActivity" not in self.front():
                        self.problem(label, "in front: " + self.front()); self.sh("am start -n %s/%s" % (PKG, WELCOME)); time.sleep(3)
                    self.audit(label, [], "WelcomeActivity", "the first setup")
                    self.shot(label)
        self.sh("cmd locale set-app-locales %s --locales en" % PKG); self.sh("settings put system font_scale 1.0"); self.sh("wm size " + self.a.size)
        self.wide = False

    def run(self):
        self.prepare()
        self.put()
        for step in self.a.steps.split(";"):
            self.fact("== " + step)
            self.new_phone()
            self.look("l", "en", "up", "1.0")
            self.online(False)   # no sign-in code in a public picture, and nothing here needs the network
            self.start(wait=10)
            self.fact("first screen: %s" % self.texts())
            self.shot(step + "-first")
            getattr(self, step)()
            self.crashes(step)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Kinds(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
