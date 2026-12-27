#!/usr/bin/env python3
"""One-off check: the card after a start that could not finish loading names the mod that another one needs (PR "crash-names-need").

--steps: do | looks=rest           each case once, with its button
         looks=<lang:way:font,..>  the card with one and with several needed mods
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "history.py"), encoding="utf-8").read().split("\nap = argparse")[0], "history.py", "exec"))

from check import PREFS
LONG = "Spell Classes Expansion Pack for Arcane Arts"


def needs(*deps):
    return "<modDependencies>" + "".join(
        "<li><packageId>%s</packageId><displayName>%s</displayName>%s%s</li>" % (
            i, n, "<steamWorkshopUrl>steam://url/CommunityFilePage/%s</steamWorkshopUrl>" % ws if ws else "",
            "<alternativePackageIds>%s</alternativePackageIds>" % "".join("<li>%s</li>" % x for x in alt) if alt else "")
        for i, n, ws, alt in deps) + "</modDependencies>\n"


class Need(History):
    def case(self, on, **mods):
        """These made-up mods (folder: name, needs) and this list."""
        self.stop()
        self.app("cd %s/Mods && rm -rf Case* 8* 2*" % GAME, check=False)
        self.files({"Mods/Case%s/About/About.xml" % k: about(n, "check." + k, extra=needs(*d) if d else "") for k, (n, d) in mods.items()})
        self.on(BASE + ["check." + k for k in on])

    def card(self, tag, cause="LOADING"):
        self.prefs(pd_crash_open_instance="RimWorld", pd_crash_open_at=int(self.sh("date +%s")) * 1000, pd_crash_open_cause=cause)
        self.start(wait=8)
        self.audit(tag, [], "PremiumActivity", "crash card")
        self.shot(tag)

    def says(self, tag):
        self.fact("%s: on screen: %s" % (tag, [t for t in self.texts()][-9:]))

    def close(self):
        self.prefs(pd_crash_open_instance=None, pd_crash_open_at=None, pd_crash_open_cause=None)

    def list(self, tag):
        self.fact("%s: mods on: %s" % (tag, self.order()))

    def do(self):
        hugs = ("unlimitedhugs.hugslib", "HugsLib", "818773962", ())
        self.fact("== one missing mod with a Workshop number, after a real start of the game")
        self.case(["pack", "extra"], pack=(LONG, [hugs]), extra=("Arcane Extras", [hugs]))
        self.start(wait=8)
        self.app('echo "LOAD_FAILED 60" > files/pretend-crash')
        self.press("1", "Play"); time.sleep(12)
        self.start(wait=6); self.shot("1-card"); self.says("1")
        self.fact("1: cause %s" % self.sh("logcat -d -v brief -s RimDroid/CrashWatch:V", check=False).split("\n")[-2][-160:])
        self.press("1", "Find it on the Workshop"); time.sleep(8)
        self.queued("1 report"); self.fact("1 diagnosis: %s" % self.diag)
        self.shot("1-workshop"); self.fact("1: in front %s, %s" % (self.front(), self.texts()[:12]))
        self.press("1", "Add to my mods"); time.sleep(4); self.shot("1-adding")
        for _ in range(4):
            if any(t in self.texts() for t in ("Allow", "Add anyway", "Add both")):
                for t in ("Allow", "Add anyway", "Add both"):
                    if t in self.texts():
                        self.press("1", t)
            time.sleep(5)
        time.sleep(20); self.shot("1-added"); self.list("1 afterwards"); self.says("1 afterwards")
        self.card("1-later"); self.says("1 with it on")   # nothing is needed now: the usual card
        self.close()

        self.crashes("do")

    def rest(self):
        hugs = ("unlimitedhugs.hugslib", "HugsLib", "818773962", ())
        self.fact("== on the phone, but off")
        self.case(["pack"], pack=(LONG, [("check.arts", "x", "", ())]), arts=("Arcane Arts", [("check.lib", "y", "", ())]), lib=("Arcane Library", []))
        self.card("2-card"); self.says("2")
        self.app('echo "FINE 60" > files/pretend-crash')
        self.sh("logcat -c", check=False)
        self.press("2", "Turn on and play"); time.sleep(6)
        self.list("2 afterwards"); time.sleep(5)
        self.fact("2: the game got %s" % (self.pref("pd_run_mods") or "").split("&#10;"))
        self.start(wait=6); self.shot("2-after")

        self.fact("== several: two to download, one off, one that says nothing")
        self.case(["a", "b"], a=("Garden Gate", [hugs, ("brrainz.nonesuch", "Moss Lamps", "2009463077", ()), ("check.off", "z", "", ())]),
                  b=("Colony Songs", [("check.silent", "Quiet Nights", "", ())]), off=("Garden Fences", []))
        self.card("3-card"); self.says("3")
        self.audit("3-pressed", ["--es", "press", "pd_mm_download"], "", "workshop"); time.sleep(3)
        self.press("3", "Download 2 mods"); time.sleep(8)
        self.shot("3-downloading"); self.fact("3: in front %s, %s" % (self.front(), self.texts()[:14]))
        time.sleep(25); self.shot("3-done"); self.list("3 afterwards")
        self.close()

        self.fact("== nobody says where to get it")
        self.case(["a"], a=("Colony Songs", [("check.silent", "Quiet Nights", "", ())]))
        self.card("4-card"); self.says("4")
        self.press("4", "Find it on the Workshop"); time.sleep(8); self.shot("4-search"); self.fact("4: in front %s" % self.front())
        self.close()

        self.fact("== an expansion that isn't there, and one that is off")
        self.case(["a"], a=("Colony Songs", [("Ludeon.RimWorld.Anomaly", "Anomaly", "1", ())]))
        self.card("5-card"); self.says("5")
        self.press("5", "Store"); time.sleep(4); self.shot("5-store")
        self.close()
        self.case(["a"], a=("Colony Songs", [("Ludeon.RimWorld.Royalty", "Royalty", "", ())]))
        self.on([m for m in BASE if "royalty" not in m] + ["check.a"])
        self.card("6-card"); self.says("6")
        self.app('echo "FINE 60" > files/pretend-crash')
        self.press("6", "Turn on and play"); time.sleep(9)
        self.fact("6: the whole list %s" % re.findall(r"<li>(.*?)</li>", self.app("cat %s/ModsConfig.xml" % CONF, check=False).split("<knownExpansions>")[0]))
        self.start(wait=6); self.close()

        self.fact("== a stand-in is on: the usual card, and no line in the report")
        self.case(["a", "kept"], a=("Colony Songs", [("check.old", "Old Songs", "818773962", ("check.kept",))]), kept=("Kept Songs", []))
        self.card("7-card"); self.says("7")
        self.press("7", "Not now"); self.queued("7 report"); self.fact("7 diagnosis: %s" % self.diag)
        self.close()
        self.crashes("do")

    def looks(self, what):
        self.rest() if what == "rest" else self.pictures(what)

    def pref(self, name):
        m = re.search(r'name="%s"(?: value="([^"]*)"|>([^<]*)<)' % re.escape(name), self.app("cat " + PREFS, check=False))
        return (m[1] or m[2]) if m else None

    def queued(self, label):
        self.diag = None
        for _ in range(20):
            time.sleep(2)
            d = self.app("ls -t files/report-queue 2>/dev/null", check=False).split()
            if d and "logs.zip" in self.app("ls files/report-queue/" + d[0], check=False):
                break
        else:
            self.problem(label, "no report in the queue"); return
        time.sleep(3)
        self.app("cp files/report-queue/%s/logs.zip cache/l.zip; cd cache && unzip -o -q l.zip report.txt" % d[0], check=False)
        t = self.app("cat cache/report.txt 2>/dev/null; rm -f cache/report.txt cache/l.zip", check=False)
        self.diag = t.split("Device   :")[0][-900:]
        self.app("rm -rf files/report-queue/*", check=False)

    def pictures(self, what):
        for spec in what.split(","):
            lang, way, font = spec.split(":")
            t = "%s-%s-%s" % (lang, way, font)
            self.look("h", lang, way, font)
            self.case(["pack"], pack=(LONG, [("check.arts", "Arcane Arts", "818773962", ())]))
            self.card(t + "-one")
            self.case(["pack", "gate"], pack=(LONG, [("check.arts", "x", "", ())]), arts=("Arcane Arts", []),
                      gate=("Garden Gate", [("check.fence", "x", "", ()), ("check.moss", "x", "", ()), ("check.walk", "x", "", ())]),
                      fence=("Garden Fences", []), moss=("Moss Lamps", []), walk=("Wooden Walkways", []))
            self.card(t + "-many")
            self.close()
            self.crashes(t)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "h", False, 40, "1080x2340", 420
c = Need(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
