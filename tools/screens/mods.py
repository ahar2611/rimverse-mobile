#!/usr/bin/env python3
"""One-off check of Workshop downloads: real public mods into the made-up game folder.

--steps, comma separated:  add:<workshop id>   opens it in the Workshop and adds it
                           old:<folder part>   makes that mod look like an earlier version
                           rm:<folder part>    takes that mod out of the game folder
                           mods                pictures of the Mods page
"""
import argparse, base64, os, re, subprocess, sys, time, html, zlib
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG

GAME = "files/instances/RimWorld"
DONE = ("Added", "added", "Couldn't get", "Stopped", "Nothing", "nothing", "up to date")


class Mods(Check):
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

    def tap(self, text, last=False):
        hits = [b for t, b in self.nodes() if t == text]
        if not hits:
            return False
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", hits[-1 if last else 0]))
        self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
        return True

    def installed(self):
        out = self.app("cd %s/Mods && for d in *; do echo \"$d|$(du -sk \"$d\" | cut -f1)|$(grep -h -e ^id -e ^manifest \"$d/.rimdroid_workshop\" 2>/dev/null | sort | tr \"\\n\" \" \")\"; done" % GAME, check=False)
        return out.split("\n")

    def log(self):
        return self.sh("logcat -d -v epoch -s RimDroid/AnonMod:V RimDroid/Workshop:V RimDroid/ModImporter:V RimDroid/ModUpdates:V", check=False)

    def add(self, wid, tag):
        self.stop()
        self.sh("logcat -c", check=False)
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item %s" % wid, wait=8)
        for _ in range(8):
            if self.tap("Add the whole collection") or self.tap("Add to my mods"):
                break
            self.tap("Try again")
            time.sleep(4)
        else:
            self.shot(tag + "-noadd")
            self.problem(tag, "no button to add it")
            return
        time.sleep(3)
        self.shot(tag + "-ask")
        self.tap("Add the whole collection", last=True)
        began = time.time()
        time.sleep(4)
        self.shot(tag + "-1")
        n, seen = 1, []
        while time.time() - began < 420:
            texts = [t for t, _ in self.nodes() if t]
            bar = [t for t in texts if t.startswith("Downloading ") or t.startswith("Adding to")]
            if bar and (not seen or seen[-1] != bar[0]):
                seen.append(bar[0])
                n += 1
                if n < 5:
                    self.shot("%s-%d" % (tag, n))
            if not bar and "DONE:" in self.log() and not [t for t in texts if t.startswith("Adding")]:
                break
            time.sleep(0.5)
        else:
            self.problem(tag, "not finished after 7 minutes")
        self.shot(tag + "-end")
        self.fact("%s: bar said %s" % (tag, seen))
        self.fact("%s: the end said %s" % (tag, [t for t, _ in self.nodes() if t.startswith(DONE)]))
        log = self.log()
        with open(os.path.join(self.a.out, tag + ".log"), "w", encoding="utf-8") as f:
            f.write(log)
        times = [(float(m[1]), m[2]) for m in re.finditer(r"^\s*(\d+\.\d+).*?RimDroid/AnonMod\s*: (.*)$", log, re.M)]
        if times:
            t0 = times[0][0]
            for t, what in times:
                if re.search("=== |✓|✗|DONE|up to date|MB\\)|Collection|Connected", what):
                    self.fact("%s: %6.1fs %s" % (tag, t - t0, re.sub(r"/data/\S*/", "", what)[:140]))
        for line in self.installed():
            self.fact("%s: has %s" % (tag, line))
        self.fact("%s: left over: %s" % (tag, self.app("cd %s && ls -A | grep ^.rd; ls -A ../../../cache/workshop_zips ../../../cache/anon_mod_work 2>/dev/null" % GAME, check=False).replace("\n", " ")))
        self.crashes(tag)

    def rws(self):
        return self.app('find files -name "*.rws" -exec ls -l {} + ; find files -name copy.part', check=False)

    def play(self, tag):
        self.sh("logcat -c", check=False)
        self.start(wait=6)
        if self.tap("Not now"):      # the made-up game dies at once, and the launcher asks about it
            time.sleep(3)
        tapped = self.tap("Play")
        time.sleep(7)
        self.fact("%s: Play %s, in front %s" % (tag, "tapped" if tapped else "NOT FOUND", self.front()))
        self.fact("%s: log %s" % (tag, self.sh("logcat -d -v brief -s RimDroid/SaveBeforeMods:V", check=False).split("\n")[1:]))
        self.stop()
        for line in sorted(self.rws().split("\n")):
            self.fact("%s: %s" % (tag, line.strip()[-120:]))

    def saves(self, tag):
        self.play(tag + " first start, the save has Lamps and the game Lamps and Furniture")
        self.play(tag + " again, nothing changed")
        self.app('f=$(find files -name ModsConfig.xml | head -1); sed -i /check.furniture/d "$f"; grep -c check. "$f"', check=False)
        self.fact("%s: mods on now: %s" % (tag, self.app('find files -name ModsConfig.xml -exec grep -h check. {} +', check=False)))
        self.play(tag + " Furniture off, the same save")
        self.app('for f in $(find files -name New\\ Tidewater.rws | tr " " "?" | head -1); do echo "<!-- played on -->" >> "$f"; done', check=False)
        self.app('f=$(find files -name ModsConfig.xml | head -1); sed -i /check.lamps/d "$f"; grep -c check. "$f"', check=False)
        self.fact("%s: mods on now: %s" % (tag, self.app('find files -name ModsConfig.xml -exec grep -h check. {} +', check=False)))
        self.play(tag + " played on, then Lamps off")
        self.play(tag + " and once more, nothing changed")
        self.start(wait=6)
        if self.tap("Not now"):
            time.sleep(3)
        self.tap("Colonies")
        time.sleep(3)
        self.shot(tag + "-colonies")
        self.fact("%s: Backups %s" % (tag, self.tap("Backups")))
        time.sleep(3)
        self.shot(tag + "-backups")
        self.fact("%s: list %s" % (tag, [t for t, _ in self.nodes() if t]))
        self.crashes(tag)

    def run(self):
        self.prepare()
        self.look("m", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.sh("settings put global captive_portal_mode 0", check=False)   # the network counts as fine whatever Google says
        self.start(wait=8)
        for _ in range(10):
            said = self.sh("ping -c 1 -W 3 steamcommunity.com 2>&1 | head -2", check=False)
            if "bytes" in said.lower() and "unknown" not in said.lower():
                break
            self.sh("cmd wifi set-wifi-enabled disabled; sleep 2; cmd wifi set-wifi-enabled enabled; sleep 6", check=False)
        self.fact("network: %s | %s" % (said.replace("\n", " ")[:160], self.sh("dumpsys connectivity | grep -i 'active default network'", check=False)))
        for i, step in enumerate(self.a.steps.split(",")):
            what, _, arg = step.partition(":")
            tag = "%s-%d-%s" % (self.a.part, i + 1, what)
            self.fact("== " + step)
            if what == "add":
                self.add(arg, tag)
            elif what == "old":
                self.stop()
                self.app("cd %s/Mods && for d in *%s*; do sed -i s/^manifest=.*/manifest=1/ \"$d/.rimdroid_workshop\"; echo old > \"$d/old.txt\"; done" % (GAME, arg))
            elif what == "rm":
                self.stop()
                self.app("cd %s/Mods && rm -r *%s*" % (GAME, arg))
            elif what == "ask":      # only the question, nothing is downloaded
                self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item %s" % arg, wait=8)
                for _ in range(8):
                    if self.tap("Add the whole collection"):
                        break
                    self.tap("Try again")
                    time.sleep(4)
                time.sleep(3)
                self.shot(tag)
                self.stop()
            elif what == "offline":  # the Workshop without a connection, at this text size
                self.sh("settings put system font_scale %s; cmd connectivity airplane-mode enable" % arg, check=False)
                time.sleep(5)
                self.stop()
                self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld", wait=12)
                self.shot(tag)
                self.fact("%s: %s" % (tag, [n for n in self.nodes() if n[0]]))
                self.sh("settings put system font_scale 1.0; cmd connectivity airplane-mode disable", check=False)
                self.stop()
            elif what in ("list", "colonies"):   # a shared mod list, or Colonies, at this text size
                self.stop()
                self.sh("settings put system font_scale %s" % arg)
                if what == "list":
                    z = zlib.compressobj(9, zlib.DEFLATED, -15)
                    code = base64.urlsafe_b64encode(z.compress(b"1874644848\n735106432\n818773962\n~Lamps\n~A mod with a rather long name\n") + z.flush()).decode().rstrip("=")
                    self.sh('am start -W -a android.intent.action.VIEW -n %s/com.rimdroid.premium.ModListLinkActivity -d "https://rimverse.app/m#1.%s"' % (PKG, code), timeout=120, check=False)
                    time.sleep(12)
                else:
                    self.start(wait=5)
                    self.audit(tag, ["--es", "page", "colonies"], "PremiumActivity", "colonies")
                self.shot(tag)
                self.fact("%s: %s" % (tag, [n for n in self.nodes() if n[0]]))
                self.sh("settings put system font_scale 1.0", check=False)
                self.stop()
            elif what == "saves":
                self.saves(tag)
            elif what == "swap":     # the security provider change by itself, under load (swap/Swap.java)
                apk = self.sh("pm path " + PKG).replace("package:", "").split()[0]
                self.adb("push", os.path.join(os.environ["RUNNER_TEMP"], "swap", "classes.dex"), "/data/local/tmp/swap.dex")
                for way in ("old", "new", "new"):
                    for line in self.sh("CLASSPATH=%s:/data/local/tmp/swap.dex app_process /system/bin com.rimdroid.Swap %s 2>&1" % (apk, way), check=False, timeout=300).split("\n"):
                        self.fact("%s %s: %s" % (tag, way, line[:300]))
            elif what == "mods":
                self.stop()
                self.start(wait=5)
                self.audit(tag, ["--es", "page", "mods"], "PremiumActivity", "mods")
                self.shot(tag)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "m", False, 22, "1080x2340", 420
c = Mods(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
