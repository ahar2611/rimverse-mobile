#!/usr/bin/env python3
"""One-off check: a picked copy of the game with empty or cut-off files is refused, one that is damaged later says so on Play,
and an install that is closed halfway leaves nothing. With a small made-up game and the phone's own file picker.
--steps, ";" between them: before | refused | whole | played | killed | langs"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "kinds.py"), encoding="utf-8").read().split("\nap = argparse")[0], "kinds.py", "exec"))

MADE = {n: open(os.path.join(HERE, "madeup", n), "rb").read() for n in ("RimWorld.dll", "Assembly-CSharp.dll")}
import random
random.seed(7)
NOISE = bytes(random.randrange(1, 256) for _ in range(400000))
HOMEDIR = "files/instances"
EMPTY = ("RimWorld/RimWorld.dll", "RimWorld/Data/Core/About/About.xml", "RimWorld/Data/Royalty/About/About.xml")
TITLE, META, GET = "Parts of RimWorld are missing", "it can't start", "Get RimWorld 1.7"


def game(change=None, many=0):
    inner = io.BytesIO()
    with zipfile.ZipFile(inner, "w", zipfile.ZIP_STORED) as z:
        z.writestr("Resources/a.png", NOISE)
    f = {"RimWorld/RimWorld.runtimeconfig.json": "{}", "RimWorld/Version.txt": "1.7.5041 rev1065", "RimWorld/Assets.zip": inner.getvalue(),
         "RimWorld/RimWorld.dll": MADE["RimWorld.dll"], "RimWorld/Assembly-CSharp.dll": MADE["Assembly-CSharp.dll"],
         "RimWorld/Data/Core/About/About.xml": ab("Ludeon.RimWorld"), "RimWorld/Data/Royalty/About/About.xml": ab("Ludeon.RimWorld.Royalty"),
         "RimWorld/Data/Core/Sounds/a.ogg": NOISE}
    for i in range(many):
        f["RimWorld/Data/Core/Defs/%d/%d.xml" % (i % 50, i)] = NOISE[i % 1000:i % 1000 + 9000]
    f.update(change or {})
    return zipped(f)


def wrong_sum(data):
    """The checksum of the last file in the zip's list, changed."""
    d = bytearray(data)
    d[d.rfind(b"PK\x01\x02") + 16] ^= 1
    return bytes(d)


FILES.clear()
FILES.update({
    "a-empty.zip": (game({n: b"" for n in EMPTY}), "cut_off", None),
    "b-wrong-sum.zip": (wrong_sum(game()), "cut_off", None),
    "c-cut-program.zip": (game({"RimWorld/RimWorld.dll": MADE["RimWorld.dll"][:5000]}), "cut_off", None),
    "d-half.zip": (game()[:500000], "cut_off", None),
    "e-whole.zip": (game(), "", None),
    "f-many.zip": (game(many=12000), "", None),
})


class Damaged(Kinds):
    def sh(self, cmd, **kw):
        if cmd.startswith("cmd locale"):   # not there before Android 13
            kw["check"] = False
        return super().sh(cmd, **kw)

    def left(self):
        """What lies in the app's storage: copies of the game, a half one, the copied zip."""
        return self.app("ls %s 2>/dev/null; ls -d files/game_unpack* cache/instance.zip 2>/dev/null" % HOMEDIR, check=False).split()

    def signed(self, yes):
        """Only the look of a sign-in: a token that nobody can read."""
        self.stop()
        if yes:
            self.app("mkdir -p shared_prefs; cat > shared_prefs/steam_account.xml", stdin=b"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
                     b"<map>\n    <string name=\"account\">lanney-test</string>\n    <string name=\"token\">bWFkZS11cA==</string>\n    <string name=\"iv\">bWFkZS11cA==</string>\n</map>\n")
        else:
            self.app("rm -f shared_prefs/steam_account.xml", check=False)

    def installed(self, name, first):
        """Picks it and waits for Home with a game to play."""
        if not self.pick(name, first):
            self.problem(name, "can't be picked"); self.picture("no-" + name); return False
        t0 = time.time()
        said = self.until_says(300, "That didn't work", "Play")
        self.fact("%s: after %d s: %s" % (name, time.time() - t0, self.texts()[:20]))
        self.picture("after-" + name.split(".")[0])
        return said == "Play"

    def play(self, tag):
        for _ in range(5):   # questions that come first
            if not self.any_quiet("Not now", "Not Now", "No thanks", "Maybe later", "Got it", "OK", "Keep it on"):
                break
            time.sleep(2)
        if not self.any("Play"):
            self.picture(tag + "-no-play"); self.problem(tag, "no Play"); return
        time.sleep(4)
        self.picture(tag)
        self.fact("%s: in front %s: %s" % (tag, self.front(), self.texts()[:20]))

    def any_quiet(self, *words):
        on = self.texts()
        for w in words:
            if w in on:
                self.fact("first came: %s" % on[:8]); return self.any(w)
        return False

    def before(self):
        """Today's version: takes the file with the empty ones."""
        self.fact("installed: %s" % self.installed("a-empty.zip", True))
        self.fact("left: %s" % self.left())
        self.play("before-play")
        time.sleep(8); self.picture("before-later"); self.fact("later: in front %s: %s" % (self.front(), self.texts()[:20]))

    def refused(self):
        first = True
        for name in ("a-empty.zip", "b-wrong-sum.zip", "c-cut-program.zip", "d-half.zip"):
            self.failed(name, first); first = False
            time.sleep(3)
            left = self.left()
            self.fact("%s left: %s" % (name, left))
            if left:
                self.problem(name, "something stayed: %s" % left)
        log = [l for l in self.sh("logcat -d", check=False).split("\n") if "setup failed" in l]
        self.fact("log: " + " | ".join(l[l.index("setup failed"):][:200] for l in log))

    def whole(self):
        """After a refused one the whole one goes in, and can be played."""
        self.failed("a-empty.zip", True)
        if not self.installed("e-whole.zip", False):
            self.problem("whole", "not installed"); return
        self.fact("left: %s" % self.left())
        self.fact("files: %s" % self.app("cd %s/RimWorld && ls && find Data -type f | head -5" % HOMEDIR, check=False).split("\n"))
        if self.left() != ["RimWorld"]:
            self.problem("whole", "left: %s" % self.left())
        self.play("whole-play")
        if META in " ".join(self.texts()):
            self.problem("whole", "a whole copy is called damaged")
        time.sleep(10); self.picture("whole-later"); self.fact("later: in front %s" % self.front())
        self.stop()

    def played(self):
        """A copy from before: RimWorld.dll is empty."""
        for tag, signed, way, font in (("out", False, "up", "1.0"), ("in", True, "up", "1.0"), ("out-wide", False, "wide", "1.3")):
            self.new_phone(); self.look("l", "en", "up", "1.0"); self.stand_in(); self.signed(signed)
            self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
            self.app("for f in RimWorld.dll Data/Royalty/About/About.xml; do : > %s/RimWorld/$f; done" % HOMEDIR)
            self.look("l", "en", way, font)
            self.start(wait=12); self.picture("played-%s-home" % tag); self.fact("played-%s: Home: %s" % (tag, self.texts()[:25]))
            self.play("played-" + tag)
            got = " ".join(self.texts())
            if TITLE not in got or META not in got or "PremiumActivity" not in self.front():
                self.problem("played-" + tag, "not said")
            want = "Reinstall" if signed else GET
            if want not in self.texts():
                self.problem("played-" + tag, "no " + want)
            elif tag != "out-wide":
                self.any(want); time.sleep(5); self.picture("played-%s-tapped" % tag); self.fact("after %s: in front %s: %s" % (want, self.front(), self.texts()[:20]))
            self.stop()
        self.look("l", "en", "up", "1.0")

    def killed(self):
        if not self.pick("f-many.zip", True):
            self.problem("killed", "can't be picked"); return
        seen = []
        for _ in range(200):
            seen = self.left()
            if "files/game_unpack" in seen:
                break
            time.sleep(0.3)
        time.sleep(1)
        n = self.app("find files/game_unpack -type f | wc -l", check=False)
        self.stop()
        self.fact("closed while it unpacked, %s files were out; left: %s" % (n.strip(), self.left()))
        if "RimWorld" in self.left() or not any("game_unpack" in x for x in self.left()):
            self.problem("killed", "wrong moment, or half a game in its place")
        self.start(wait=8)
        self.fact("opened again: %s: %s" % (self.left(), self.texts()[:12])); self.picture("killed-again")
        if self.left():
            self.problem("killed", "left: %s" % self.left())
        if "Play" in self.texts():
            self.problem("killed", "half a game can be played")
        if not self.installed("f-many.zip", True):
            self.problem("killed", "the second try didn't work")
        self.fact("left: %s" % self.left())
        self.stop()

    def langs(self):
        """Both new texts in every language, with large letters, upright and on its side."""
        shown = None
        for way in ("up", "wide"):
            w, h = self.a.size.split("x")
            self.sh("cmd locale set-app-locales %s --locales en" % PKG); self.sh("settings put system font_scale 1.0"); self.sh("wm size %sx%s" % (w, h)); self.wide = False; time.sleep(4)
            self.failed("a-empty.zip", shown is None); shown = True
            self.wide = way == "wide"
            self.sh("wm size " + (h + "x" + w if self.wide else w + "x" + h)); self.sh("settings put system font_scale 1.3"); time.sleep(5)
            for lang in ["en"] + LANGS:
                self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, {"in": "id"}.get(lang, lang))); time.sleep(3)
                self.audit("file-%s-%s" % (lang, way), [], "WelcomeActivity", "the first setup"); self.shot("file-%s-%s" % (lang, way))
        self.sh("wm size " + self.a.size); self.wide = False
        self.new_phone(); self.look("l", "en", "up", "1.3"); self.stand_in(); self.signed(False)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
        self.app(": > %s/RimWorld/RimWorld.dll" % HOMEDIR)
        for lang in ["en"] + LANGS:
            self.look("l", lang, "up", "1.3"); self.start(wait=7)
            word = self.word("pd_play", lang)
            self.any(word); time.sleep(3)
            self.shot("sheet-%s" % lang)
            if self.word("pd_gap_title", lang) not in self.texts():
                self.problem("sheet-" + lang, "not there: %s" % self.texts()[:12])
        self.look("l", "en", "up", "1.0")

    def word(self, name, lang):
        d = "values" if lang == "en" else "values-" + {"zh-CN": "zh-rCN", "zh-TW": "zh-rTW"}.get(lang, lang)
        for f in sorted(os.listdir(os.path.join(RES, d))):
            if f.startswith("strings"):
                m = re.search(r'name="%s"[^>]*>(.*?)</string>' % name, open(os.path.join(RES, d, f), encoding="utf-8").read(), re.S)
                if m:
                    return html.unescape(m.group(1).replace("\\'", "'").replace('\\"', '"'))
        return english(name)

    def expected(self, name):
        return english("pd_s_file_cut_off")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Damaged(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
