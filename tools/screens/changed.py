#!/usr/bin/env python3
"""One-off (D19): two changed settings and one extra switched off are what a report says, no more.
Reports are built for real and stay in the queue: the report service can't be reached from here."""
import argparse, io, json, os, re, sys, tarfile, tempfile, time, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check
from check import Check, GAME
from standin import GAME as FOLDER

FILE = "Mod_RimWorldMobileUI_MobileUiMod.xml"
HEAD = "\ufeff<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<SettingsBlock>\n\t<ModSettings Class=\"RimWorldMobileUI.MobileUiSettings\">\n"
FOOT = "\t</ModSettings>\n</SettingsBlock>"
PLAIN = "\t\t<placementAid>1</placementAid>\n\t\t<settingsVersion>5</settingsVersion>\n\t\t<shownHints />\n\t\t<pinnedBuilds>\n\t\t\t<li>Wall</li>\n\t\t</pinnedBuilds>\n"
MOVED = PLAIN + "\t\t<uiSize>2</uiSize>\n\t\t<shrinkOversizedWindows>True</shrinkOversizedWindows>\n"


class Changed(Check):
    facts = []

    def fact(self, *s):
        s = " ".join(str(x) for x in s)
        self.facts.append(s); print("FACT", s, flush=True)

    def settings(self, inner):
        self.stop()
        game = self.app("find files -type d -name \"RimWorld by Ludeon Studios\" | head -1").strip()
        if not game:
            raise RuntimeError("no game folder")
        self.app("mkdir -p \"%s/Config\"; cat > \"%s/Config/%s\"" % (game, game, FILE), stdin=(HEAD + inner + FOOT).encode("utf-8"))

    def words(self):
        """The mod's own names for its settings in every language, as the app would unpack them with the mod."""
        z = zipfile.ZipFile(self.a.apk)
        inside = "assets/builtinmods/"
        names = [n for n in z.namelist() if n.startswith(inside + "RimWorldMobileUI/Languages/") and n.endswith("/Keyed/RimverseMobileUI.xml")]
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "words.tar")
            with tarfile.open(path, "w") as tar:
                for n in names:
                    t = tarfile.TarInfo(FOLDER + "Mods/" + n[len(inside):])
                    data = z.read(n)
                    t.size, t.mode = len(data), 0o644
                    tar.addfile(t, io.BytesIO(data))
            self.adb("push", path, "/data/local/tmp/words.tar")
        self.sh("chmod 644 /data/local/tmp/words.tar")
        self.app("tar xf /data/local/tmp/words.tar")
        self.fact("languages the mod brings", len(names))

    def form(self, label, what=None):
        """The report form with 'What gets sent' open and the names under it."""
        self.start()
        extras = ["--es", "open", "ReportActivity", *GAME] + (["--es", "what", "'%s'" % what] if what else [])
        self.audit(label + "-form", extras, "ReportActivity", "form")
        time.sleep(1)
        self.audit(label + "-sent", ["--es", "press", "pd_rp_info"], "ReportActivity", "form")
        time.sleep(4)
        self.sh("am broadcast -a %s -p %s --ei scroll 3" % (check.ACTION, check.PKG)); time.sleep(2)
        self.audit(label + "-closed", [], "ReportActivity", "form")
        self.shot(label + "-1-number")
        self.audit(label + "-names", ["--es", "press", "pd_rpi_changed"], "ReportActivity", "form")
        time.sleep(1.5)
        self.sh("am broadcast -a %s -p %s --ei scroll 3" % (check.ACTION, check.PKG)); time.sleep(2)
        self.audit(label + "-open", [], "ReportActivity", "form")
        self.shot(label + "-2-names")

    def queued(self, label):
        """What the newest report in the queue says."""
        for _ in range(20):
            time.sleep(2)
            d = self.app("ls -t files/report-queue 2>/dev/null", check=False).split()
            if d and "report.json" in self.app("ls files/report-queue/" + d[0], check=False):
                break
        else:
            self.fact(label, "NO REPORT IN THE QUEUE"); return
        time.sleep(4)
        r = json.loads(self.app("cat files/report-queue/%s/report.json" % d[0]))
        self.fact(label, "kind", r.get("kind", "bug"), "changed", json.dumps(r.get("changed"), ensure_ascii=False))
        self.fact(label, "in info:", "changed" in r.get("info", {}), "files", self.app("ls files/report-queue/" + d[0]).split())
        self.app("cp files/report-queue/%s/logs.zip cache/l.zip 2>/dev/null; cd cache && unzip -o -q l.zip report.txt 2>/dev/null" % d[0], check=False)
        t = self.app("cat cache/report.txt 2>/dev/null; rm -f cache/report.txt cache/l.zip", check=False)
        self.fact(label, "report.txt:", [l for l in t.split("\n") if l.startswith("Changed")])
        self.app("rm -rf files/report-queue/*", check=False)

    def run(self):
        self.prepare()
        for n, lang in enumerate(self.a.steps.split(";")):
            self.look("c-" + lang, lang, "up", "1.0")
            if not n:
                self.new_phone(); self.start(wait=8); self.stop(); self.stand_in()
                self.prefs(pd_beta_welcome_shown=True, pd_played_mods_told=True)
                self.start(wait=8)
                self.stop()
                self.words()
                self.settings(PLAIN)
                self.form("c-%s-untouched" % lang, "Nothing is changed here")
                self.audit("c-send-untouched", ["--es", "press", "pd_rp_send"], "", "form")
                self.queued("untouched report")
            self.settings(MOVED)
            self.prefs(pd_extra_groups=False)
            self.form("c-" + lang, "The window is too small on my phone")
            if not n:
                self.audit("c-send", ["--es", "press", "pd_rp_send"], "", "form")
                self.queued("bug report")
                self.prefs(pd_crash_open_instance="RimWorld", pd_crash_open_at=int(self.sh("date +%s")) * 1000, pd_crash_open_cause="NATIVE")
                self.start(wait=9)
                self.audit("c-crash", ["--es", "press", "pd_crash_not_now"], "PremiumActivity", "crash card")
                self.queued("crash report")
                self.prefs(pd_crash_open_instance=None, pd_crash_open_at=None, pd_crash_open_cause=None)
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "c", False, 42, "1080x2340", 420
c = Changed(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM %s" % (p,) for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    f.write(check.logcat())
