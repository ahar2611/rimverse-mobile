#!/usr/bin/env python3
"""One-off check of L19: failed starts, the light start and its cards, with the made-up game, which dies at once."""
import argparse, os, re, sys, time
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG, PREFS

GAME = "files/instances/RimWorld"
CONF = GAME + "/unity3d/Ludeon?Studios/RimWorld?by?Ludeon?Studios/Config"
DATA = "/data/data/" + PKG


class Light(Check):
    facts = []

    def fact(self, what):
        self.facts.append(what)
        self.say(what)

    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return [(n.get("text") or "", n.get("bounds")) for n in ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node")]
        except ET.ParseError:
            return []

    def tap(self, text):
        hits = [b for t, b in self.nodes() if t == text]
        if not hits:
            self.problem(text, "not on the screen")
            return False
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", hits[-1]))
        self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
        return True

    def pref(self, name):
        m = re.search(r'name="%s"(?: value="([^"]*)"|>([^<]*)<)' % re.escape(name), self.app("cat " + PREFS, check=False))
        return (m[1] or m[2]) if m else None

    def mods(self):
        return re.findall(r"<li>([^<]*)</li>", self.app("cat %s/ModsConfig.xml" % CONF, check=False).split("</activeMods>")[0])

    def state(self, tag):
        self.fact("%s: mods on disk %s | pictures %s | starts %s | menu mark %s" % (
            tag, self.mods(), self.pref("inst:RimWorld:tex_tier"), (self.pref("pd_failed_starts") or "").replace("&quot;", ""),
            self.app("ls files/start-reached 2>&1", check=False)))

    def end_as(self, what):
        self.app('echo "%s" > files/pretend-crash' % what)

    def mark(self, on):
        """As if the game's process had left its mark: a file the app can't take away."""
        f = DATA + "/files/start-reached"
        if on:
            self.app("touch files/start-reached")
        self.fact("mark %s: %s" % (on, self.sh("chattr %si %s; lsattr %s" % ("+" if on else "-", f, f), check=False)))
        if not on:
            self.sh("rm -f " + f, check=False)

    def after(self, button, tag, wait=11):
        """Taps a button that starts the game, watches what the game got, and says what came afterwards."""
        self.sh("logcat -c; rm -f /data/local/tmp/seen", check=False)
        self.sh("cd %s; (for i in $(seq 1 90); do echo \"$(grep -o 'tex_tier\\\" value=\\\"[0-9]*' %s | grep -o '[0-9]*$') $(grep -c '<li>check' %s/ModsConfig.xml)\"; sleep 0.1; done > /data/local/tmp/seen) > /dev/null 2>&1 &" % (DATA, PREFS, CONF), check=False)
        ok = self.tap(button)
        time.sleep(wait)
        seen = []
        for line in self.sh("cat /data/local/tmp/seen", check=False).split("\n"):
            if not seen or seen[-1] != line:
                seen.append(line)
        self.fact("%s: %s %s; picture size and own mods while it ran: %s" % (tag, button, "tapped" if ok else "NOT FOUND", seen))
        self.fact("%s: the game's mods %s, light %s" % (tag, (self.pref("pd_run_mods") or "").split("\n"), self.pref("pd_run_light")))
        self.fact("%s: %s" % (tag, [l[-170:] for l in self.sh("logcat -d -v brief -s RimDroid/CrashWatch:V", check=False).split("\n") if "ended" in l]))
        self.state(tag)
        self.back()
        self.state(tag + ", launcher open")
        self.card(tag)

    def back(self):
        """The launcher closes itself at Play: after a crash the phone's own screen is there, and the player taps the icon."""
        self.start(wait=5)

    def card(self, tag):
        self.shot(tag)
        self.fact("%s: on screen: %s" % (tag, [t for t, _ in self.nodes() if t]))

    def looks(self, tag):
        """The card is still open: the same one in other languages, sizes and sideways."""
        for lang, way, font in (("de", "up", "1.3"), ("ru", "up", "1.0"), ("ja", "up", "1.0"), ("en", "wide", "1.3"), ("fr", "wide", "1.0")):
            self.look("l", lang, way, font)
            self.start(wait=6)
            self.shot("%s-%s-%s" % (tag, lang, way))
        self.look("l", "en", "up", "1.0")
        self.start(wait=6)

    def run(self):
        self.prepare()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.start(wait=8)
        self.shot("0-home")
        self.state("0 before")

        self.end_as("CRASH_NATIVE 20")
        self.after("Play", "1-first-crash")
        self.tap("Not now"); time.sleep(3)
        self.end_as("CRASH_NATIVE 150")
        self.after("Play", "2-second-after-150s")
        self.looks("2-card")
        self.end_as("CRASH_NATIVE 20")
        self.after("Start it light", "3-light-fails")
        self.looks("3-card")
        self.tap("Close"); time.sleep(3)
        self.end_as("LOW_MEMORY 20")
        self.after("Play", "4-again-memory")
        self.tap("Close"); time.sleep(3)
        self.app("touch %s/LastPlayedVersion.txt" % CONF, check=False)
        self.end_as("CRASH_NATIVE 20")
        self.after("Play", "5-played-before")
        self.looks("5-card")
        self.tap("Close"); time.sleep(3)

        self.fact("== another mod list: a fresh count")
        self.stop()
        self.app("f=$(ls %s/ModsConfig.xml); sed -i /check.furniture/d \"$f\"" % CONF, check=False)
        self.start(wait=6)
        self.end_as("LOW_MEMORY_LIKELY 20")
        self.after("Play", "6-new-list-first")
        self.tap("Not now"); time.sleep(3)
        self.end_as("LOW_MEMORY_LIKELY 20")
        self.after("Play", "7-new-list-second")
        self.mark(True)
        self.end_as("CRASH_NATIVE 200")
        self.after("Start it light", "8-light-gets-in")
        self.mark(False)
        self.tap("Not now"); time.sleep(3)
        self.start(wait=6)
        self.state("8 later")
        self.end_as("CRASH_NATIVE 20")
        self.after("Play", "9-own-mods-first")
        self.tap("Not now"); time.sleep(3)
        self.end_as("CRASH_NATIVE 20")
        self.after("Play", "10-own-mods-second")
        self.looks("10-card")
        self.tap("Not now"); time.sleep(3)

        self.fact("== it worked and ended well")
        self.stop()
        self.prefs(pd_light_tell=True)
        self.start(wait=6)
        self.app("rm -f files/pretend-crash", check=False)
        self.card("11-it-worked")
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 22, "1080x2340", 420
c = Light(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
