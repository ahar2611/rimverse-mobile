#!/usr/bin/env python3
"""One-off check: Home notices a copy of the game with missing pieces (class GameGaps) and offers to put RimWorld back.
--steps, ";" between: whole | signedout | gap | reinstall"""
import os, zipfile
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "nextbeta.py"), encoding="utf-8").read().split("\nap = argparse")[0], "nextbeta.py", "exec"))

TITLE = "Parts of RimWorld are missing"


class Gaps(NextBeta):
    def files(self, gap, stamp):
        """A small game of real bytes: a zip with pictures and some sounds, one of them with an empty stretch."""
        noise = bytes(1 + (i * 7919 + i // 251) % 255 for i in range(400000))
        z = io.BytesIO()
        with zipfile.ZipFile(z, "w", zipfile.ZIP_STORED) as f:
            f.writestr("Resources/a.png", noise); f.writestr("Resources/b.png", noise[:90000] + bytes(150000) + noise[:90000])
        files = {"Assets.zip": z.getvalue(), "Data/Core/Sounds/a.ogg": noise, "Data/Core/Sounds/b.ogg": noise[:100000] + bytes(200000 if gap else 0) + noise[:50000]}
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "gaps.tar")
            with tarfile.open(p, "w", format=tarfile.USTAR_FORMAT) as tar:
                for name, data in files.items():
                    t = tarfile.TarInfo(GAME + "/" + name)
                    t.size, t.mode, t.mtime = len(data), 0o600, 1760000000 + stamp
                    tar.addfile(t, io.BytesIO(data))
            self.adb("push", p, "/data/local/tmp/gaps.tar")
        self.sh("chmod 644 /data/local/tmp/gaps.tar")
        self.app("tar xf /data/local/tmp/gaps.tar")

    def signed(self, yes):
        """Only the look of a sign-in: a token that nobody can read."""
        self.stop()
        if yes:
            self.app("mkdir -p shared_prefs; cat > shared_prefs/steam_account.xml", stdin=b"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
                     b"<map>\n    <string name=\"account\">lanney-test</string>\n    <string name=\"token\">bWFkZS11cA==</string>\n    <string name=\"iv\">bWFkZS11cA==</string>\n</map>\n")
        else:
            self.app("rm -f shared_prefs/steam_account.xml", check=False)

    def begin(self, gap, signed, stamp=0):
        self.new_phone()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.files(gap, stamp)
        self.signed(signed)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
        self.sh("logcat -c", check=False)

    def log(self):
        got = [l[l.index("GameGaps"):] for l in self.sh("logcat -d", check=False).split("\n") if "GameGaps" in l]
        self.fact("log: " + (" | ".join(got) or "nothing"))
        return got

    def opens(self, tag, want):
        self.sh("logcat -c", check=False)
        self.start(wait=9)
        for _ in range(4):   # other questions come first
            if self.says(1, TITLE) or not self.says(1, "Not now"):
                break
            self.fact("first came: %s" % self.texts()[:6]); self.any("Not now"); time.sleep(3)
        got = bool(self.says(8 if want else 2, TITLE))
        self.picture(tag)
        self.fact("%s: the question %s" % (tag, "came" if got else "did not come"))
        if got != want:
            self.problem(tag, "the question should %scome" % ("" if want else "not "))
        return self.log()

    def whole(self):
        self.begin(False, True)
        if not any("0 files with gaps" in l for l in self.opens("whole-1", False)):
            self.problem("whole-1", "not looked through")
        self.stop()
        if self.opens("whole-2", False):
            self.problem("whole-2", "looked through twice")
        self.stop()

    def signedout(self):
        self.begin(True, False)
        if not any("1 files with gaps" in l for l in self.opens("signedout-1", False)):
            self.problem("signedout-1", "the gap was not found")
        self.signed(True)
        if self.opens("signedout-2", True):
            self.problem("signedout-2", "looked through twice")
        self.stop()

    def gap(self):
        self.begin(True, True)
        self.opens("gap-1", True)
        for lang, way, font in (("en", "wide", "1.0"), ("de", "up", "1.3"), ("el", "wide", "1.3"), ("ru", "up", "1.3"), ("ja", "up", "1.0"), ("fr", "wide", "1.3")):
            self.stop(); self.look("l", lang, way, font)
            self.start(wait=11); self.picture("gap-%s-%s" % (lang, way))
        self.stop(); self.look("l", "en", "up", "1.0")
        self.opens("gap-2", True)
        self.any("Not now"); time.sleep(2); self.stop()
        if self.opens("gap-3-after-not-now", False):
            self.problem("gap-3", "looked through again after Not now")
        self.stop()
        self.files(True, 500)
        self.opens("gap-4-other-copy", True)
        self.stop()

    def reinstall(self):
        self.begin(True, True)
        self.opens("reinstall-1", True)
        self.any("Reinstall"); time.sleep(2); self.picture("reinstall-2"); self.fact("after the tap: %s" % self.texts()[:14])
        time.sleep(6); self.picture("reinstall-3"); self.fact("later: %s" % self.texts()[:14])
        self.stop()
        self.opens("reinstall-4-opened-again", True)
        self.stop()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Gaps(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
