#!/usr/bin/env python3
"""One-off: does the Mods page open? Real taps on the bottom bar, motion on, on fresh and used phones.

--steps, ";" between them: <kind>:<lang>:<up|wide>:<font>:<size>:<density>
kinds: bare   a game copy with no Mods folder and no ModsConfig.xml (nothing started yet)
       played the same after a first game: ModsConfig.xml as the game writes it, no mods
       mods   the made-up mods
       lists  bare, with today's public lists already on the phone (votes, load-order rules, mod notes)
       core   no expansions at all
       pc     saves and a mod list from a PC: 260 mods that aren't here
       clean  nothing set beforehand, so every first-time sheet comes
       fresh  the game just downloaded: only Core, no saves, no settings, no mods, and nothing set beforehand
       store  a Mods folder with only a text file in it, as a shop's copy has it
       behind a tiny game of our own runs behind the launcher
       odd    bold and high-contrast text, no animations, battery saver, light colours
       away   Android throws the screen away whenever the app is left
       tour   bare, then everything the page's buttons open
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
        odd = kind == "odd"
        for cmd in ("settings put secure font_weight_adjustment %s" % ("300" if odd else "0"),
                    "settings put secure high_text_contrast_enabled %s" % ("1" if odd else "0"),
                    "settings put global animator_duration_scale %s" % ("0" if odd else "1"),
                    "cmd uimode night %s" % ("no" if odd else "yes"),
                    "cmd battery unplug; settings put global low_power %s" % ("1" if odd else "0"),
                    "settings put global always_finish_activities %s" % ("1" if kind == "away" else "0")):
            self.sh(cmd, check=False)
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
        if kind == "fresh":
            self.app("rm -rf %s/unity3d" % GAME)
        if kind in ("core", "pc", "fresh"):
            self.app("rm -rf %s/Data/Royalty %s/Data/Biotech" % (GAME, GAME))
        if kind == "store":
            self.app("mkdir -p %s/Mods" % GAME)
            self.app("cat > %s/Mods/readme.txt" % GAME, stdin=b"Mods go here.\n")
        if kind == "pc":
            import standin
            far = [("someone.mod%d" % i, "A mod from the PC, number %d (Continued)" % i) for i in range(260)]
            core = [("ludeon.rimworld", "Core"), ("ludeon.rimworld.royalty", "Royalty"), ("ludeon.rimworld.odyssey", "Odyssey")]
            saves = CONFIG.replace("/Config", "/Saves")
            for i in range(12):
                self.app("cat > %s/PC%d.rws" % (saves, i), stdin=standin.save("Colony & <b> %d" % i, 90 + i, "RandyRandom", core + far).replace("& <b>", "&amp; &lt;b&gt;").encode())
            self.app("cat > %s/ModsConfig.xml" % CONFIG, stdin=(
                '\ufeff<?xml version="1.0" encoding="utf-8"?>\r\n<ModsConfigData>\r\n  <version>1.6.4633 rev1261</version>\r\n  <activeMods>\r\n'
                + "".join("    <li>%s</li>\r\n" % m for m, _ in core + far)
                + "  </activeMods>\r\n  <knownExpansions>\r\n    <li>ludeon.rimworld.royalty</li>\r\n    <li>ludeon.rimworld.odyssey</li>\r\n"
                  "  </knownExpansions>\r\n</ModsConfigData>").encode())
        if kind not in ("clean", "fresh"):
            self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        if kind == "behind":   # our own tiny game, which really runs and stays open
            here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "madeup")
            for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
                self.adb("push", os.path.join(here, f), "/data/local/tmp/" + f)
                self.sh("chmod 644 /data/local/tmp/" + f)
                self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
            self.app("cat > %s/madeup.txt" % GAME, stdin=b"stays\n")
            self.start(wait=6)
            self.back_home()
            play = [w for w in self.words() if w[0] in ("Play", "Continue", "Spielen", "Weiterspielen")]
            self.sh("input tap %d %d" % play[0][1:])
            for _ in range(40):
                time.sleep(1)
                if self.sh("pidof %s:clr" % PKG, check=False):
                    break
            time.sleep(12)
            self.fact("%s: the game's process is %s, in front %s" % (tag, self.sh("pidof %s:clr" % PKG, check=False) or "NOT there", self.front()))
        # Opening the app over a running game only brings the game back: there the launcher gets a task of its own.
        self.start(extras="-f 0x18000000" if kind == "behind" else "", wait=9)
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
                if kind == "away" and page == "mods" and i == 2:
                    self.sh("input keyevent KEYCODE_HOME")
                    time.sleep(2)
                    self.start(wait=3)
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
            if kind == "tour":
                self.tour(tag)
        self.crashes(tag)
        if kind == "behind":
            self.shot(tag + "-end")
            self.fact("%s: on the page: %s" % (tag, [w[0][:50] for w in self.words()][:20]))
            self.fact("%s: at the end the game's process is %s" % (tag, self.sh("pidof %s:clr" % PKG, check=False) or "gone"))
            self.stop()

    def words(self):
        """What can be tapped now: its words (or its spoken name) and its middle."""
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        out = []
        for node in re.findall(r"<node [^>]*>", self.sh("cat /sdcard/u.xml", check=False)):
            got = dict(re.findall(r'([\w-]+)="([^"]*)"', node))
            m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", got.get("bounds", ""))
            name = got.get("text") or got.get("content-desc")
            if m and name:
                x1, y1, x2, y2 = map(int, m.groups())
                out.append((name, (x1 + x2) // 2, (y1 + y2) // 2))
        return out

    def tour(self, tag):
        for n, what in enumerate(("Browse", "Paste link", "Built in", "More")):
            self.back_home()
            self.tap("pd_nav_mods")
            time.sleep(2)
            before = self.pid()
            there = [w for w in self.words() if w[0].lower().startswith(what.lower())]
            if not there:
                self.fact("%s: nothing called %s, only %s" % (tag, what, [w[0][:30] for w in self.words()][:30]))
                continue
            self.sh("input tap %d %d" % there[0][1:])
            time.sleep(14 if what == "Browse" else 4)
            self.shot("%s-tour%d" % (tag, n))
            if what == "Browse":   # a mod's own page, then back
                self.sh("input tap 540 1100")
                time.sleep(8)
                self.shot("%s-tour%db" % (tag, n))
            after = self.pid()
            self.fact("%s: %s %s, in front %s" % (tag, what, "CRASHED %s" % self.ended() if before != after else "fine", self.front()))
            self.crashes("%s-%d" % (tag, n))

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


def main(kind):
    ap = argparse.ArgumentParser()
    for k in ("apk", "out", "part", "steps"):
        ap.add_argument("--" + k, required=True)
    a = ap.parse_args()
    a.name, a.motion, a.minutes, a.size, a.density = "p", True, 42, "1440x3120", 560
    c, broke = kind(a), None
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


if __name__ == "__main__":
    main(Page)
