#!/usr/bin/env python3
"""One-off: does the Mods page open? Real taps on the bottom bar, motion on, on fresh and used phones.

--steps, ";" between them: <kind>:<lang>:<up|wide>:<font>:<size>:<density>
kinds: bare   a game copy with no Mods folder and no ModsConfig.xml (nothing started yet)
       played the same after a first game: ModsConfig.xml as the game writes it, no mods
       mods   the made-up mods
       lists  bare, with today's public lists already on the phone (votes, load-order rules, mod notes)
"""
import argparse, os, re, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check
from check import Check, PKG, RES

GAME = "files/instances/RimWorld"
CONFIG = GAME + "/unity3d/Ludeon\\ Studios/RimWorld\\ by\\ Ludeon\\ Studios/Config"


class Page(Check):
    facts = []

    def fact(self, what):
        self.facts.append(what)
        self.say(what)

    def app(self, cmd, **kw):
        """As root, so a release build works too."""
        d = "/data/data/" + PKG
        out = self.sh("cd %s && sh -c '%s'" % (d, cmd), **kw)
        if "cat >" in cmd or "tar xf" in cmd or "mkdir" in cmd:
            self.sh("U=$(stat -c %%u %s); chown -R $U:$U %s/files %s/shared_prefs; restorecon -R %s/files %s/shared_prefs" % ((d,) * 5), check=False)
        return out

    spots = {}

    def tap(self, button):
        """A button of the bottom bar, by its id."""
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        said = self.sh("cat /sdcard/u.xml", check=False)
        m = re.search(r'resource-id="[^"]*:id/%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % button, said)
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            self.spots[button] = ((x1 + x2) // 2, (y1 + y2) // 2)
        if button not in self.spots:
            return False
        self.sh("input tap %d %d" % self.spots[button])
        return True

    def pid(self):
        return self.sh("pidof " + PKG, check=False).split(" ")[0]

    def ended(self):
        said = self.sh("dumpsys activity exit-info " + PKG, check=False)
        return re.findall(r"reason=(\S+ \([^)]*\)).*?(?:status=(\S+))", said)[:3]

    def one(self, n, step):
        kind, lang, way, font, size, density = step.split(":")
        tag = "%d-%s-%s-%s-%s" % (n, kind, lang, way, font)
        self.sh("wm density " + density)
        self.a.size = size
        self.spots = {}
        self.look(tag, lang, way, font)
        self.new_phone()
        self.stand_in()
        if kind != "mods":
            self.app("rm -rf %s/Mods %s/ModsConfig.xml" % (GAME, CONFIG))
        if kind == "played":
            self.app("cat > %s/ModsConfig.xml" % CONFIG, stdin=(
                '<?xml version="1.0" encoding="utf-8"?>\n<ModsConfigData>\n  <version>1.7.5041 rev1</version>\n  <activeMods>\n'
                '    <li>brrainz.harmony</li>\n    <li>ludeon.rimworld</li>\n    <li>ludeon.rimworld.royalty</li>\n    <li>ludeon.rimworld.biotech</li>\n'
                '    <li>ahar2611.rimworldmobileui</li>\n  </activeMods>\n  <knownExpansions>\n    <li>ludeon.rimworld.royalty</li>\n    <li>ludeon.rimworld.biotech</li>\n'
                '  </knownExpansions>\n</ModsConfigData>').encode())
        if kind == "lists":
            here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "lists")
            self.app("mkdir -p files/mods")
            for name, to in (("phone-votes.json", "files/phone-votes.json"), ("communityRules.json", "files/mods/communityRules.json"), ("mod-notes.json", "files/mods/mod-notes.json")):
                with open(os.path.join(here, name), "rb") as f:
                    data = f.read()
                if name == "phone-votes.json":
                    data = data.replace(b'"NOW"', str(int(self.sh("date +%s")) * 1000).encode())
                self.app("cat > " + to, stdin=data)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.start(wait=9)
        for _ in range(3):
            if not self.sheets():
                break
            self.sh("input keyevent KEYCODE_BACK")
            time.sleep(1.5)
        self.shot(tag + "-0home")
        for page in ("mods", "home", "mods", "settings", "mods"):
            before = self.pid()
            if not self.tap("pd_nav_" + page):
                self.fact("%s: no button for %s" % (tag, page))
                self.shot(tag + "-nobutton")
                break
            for i in range(4 if page == "mods" else 1):
                time.sleep(1.5)
                if page == "mods":
                    try:
                        self.shot("%s-%s%d" % (tag, page, i))
                    except RuntimeError as e:
                        self.fact("%s: %s" % (tag, e))
            after = self.pid()
            if before != after or not self.front().endswith("PremiumActivity"):
                self.fact("%s: CRASHED on %s (%s, then %s; in front %s) %s" % (tag, page, before, after, self.front(), self.ended()))
                self.crashes(tag + "-" + page)
                break
        else:
            self.fact("%s: opened three times" % tag)
        self.crashes(tag)

    def run(self):
        self.prepare()
        self.fact("Android %s, api %s, %s, app %s" % (self.sh("getprop ro.build.version.release"), self.sh("getprop ro.build.version.sdk"),
                  self.sh("getprop ro.product.cpu.abilist"), self.sh("dumpsys package %s | grep -m1 versionName" % PKG)))
        for n, step in enumerate(self.a.steps.split(";")):
            try:
                self.one(n, step)
            except Exception as e:
                self.fact("%s: BROKE %s" % (step, str(e)[:200]))
                self.crashes("broke-%d" % n)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "p", True, 42, "1440x3120", 560
c, broke = Page(a), None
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
