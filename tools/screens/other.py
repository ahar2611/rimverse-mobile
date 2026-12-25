#!/usr/bin/env python3
"""One-off check: mods made for another RimWorld version (PR "mod-game-version"), with made-up old mods that carry real Workshop ids."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "mods.py"), encoding="utf-8").read().split("\nap = argparse")[0], "mods.py", "exec"))
import io, tarfile, tempfile
from standin import about

CONF = "files/instances/RimWorld/unity3d/Ludeon\\ Studios/RimWorld\\ by\\ Ludeon\\ Studios/Config"
# key: name, versions, Workshop id, needs
OLD = {
    "anc": ("Vanilla Factions Expanded - Ancients", "1.5", "2654846754", ""),
    "mech": ("Vanilla Factions Expanded - Mechanoids", "1.5", "2329011599", ""),
    "run": ("RunAndGun", "1.4", "1204108550", ""),
    "fence": ("Garden Fences", "1.4", "", ""),
    "gate": ("Garden Gate", "1.7", "", "check.fence"),
    "songs": ("Colony Songs", "1.7", "", ""),
    "edb": ("EdB Prepare Carefully", "1.6", "735106432", ""),
}
BASE = ["brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty", "ludeon.rimworld.biotech", "check.lamps", "check.furniture"]


class Other(Mods):
    def put(self, on):
        """The made-up mods as they were, with these switched on."""
        self.stop()
        self.app("cd %s && rm -rf Mods/Old* ModsSwitchedOff Mods/3* Mods/2* Mods/8*; rm -f shared_prefs/premium.xml" % GAME, check=False)
        self.app("rm -f shared_prefs/premium.xml", check=False)
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "more.tar")
            with tarfile.open(p, "w", format=tarfile.USTAR_FORMAT) as tar:
                for k, (name, ver, ws, need) in OLD.items():
                    extra = "<modDependencies><li><packageId>%s</packageId><displayName>x</displayName></li></modDependencies>\n" % need if need else ""
                    files = {"Mods/Old%s/About/About.xml" % k: about(name, "check." + k, extra=extra).replace("<li>1.7</li>", "<li>1.3</li><li>%s</li>" % ver)}
                    if ws:
                        files["Mods/Old%s/About/PublishedFileId.txt" % k] = ws
                    for n, data in files.items():
                        t = tarfile.TarInfo(GAME + "/" + n)
                        t.size, t.mode, t.mtime = len(data.encode()), 0o600, 1760000000
                        tar.addfile(t, io.BytesIO(data.encode()))
            self.adb("push", p, "/data/local/tmp/more.tar")
        self.sh("chmod 644 /data/local/tmp/more.tar")
        self.app("tar xf /data/local/tmp/more.tar")
        x = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModsConfigData>\n<version>1.7.5041 rev1</version>\n<activeMods>\n"
             + "".join("<li>%s</li>\n" % m for m in BASE + ["check." + k for k in on]) + "</activeMods>\n<knownExpansions>\n<li>ludeon.rimworld.royalty</li>\n"
             "<li>ludeon.rimworld.biotech</li>\n</knownExpansions>\n</ModsConfigData>\n")
        self.app("f=$(ls %s/ModsConfig.xml); cat > \"$f\"" % CONF, stdin=x.encode())

    def order(self):
        x = self.app("cat %s/ModsConfig.xml" % CONF, check=False)
        return [m for m in re.findall(r"<li>(.*?)</li>", x.split("<knownExpansions>")[0]) if m not in BASE]

    def full(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return list(ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node"))
        except ET.ParseError:
            return []

    def texts(self):
        return [n.get("text") for n in self.full() if n.get("text")]

    def at(self, n, hold=False):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        x, y = (x1 + x2) // 2, (y1 + y2) // 2
        self.sh("input swipe %d %d %d %d 900" % (x, y, x, y) if hold else "input tap %d %d" % (x, y))
        time.sleep(2.5)

    def press(self, tag, text, hold=False):
        for attempt in range(4):
            hits = [n for n in self.full() if n.get("text") == text]
            if hits:
                self.at(hits[-1], hold)
                return True
            time.sleep(2)
        self.problem(tag, "%r not on the screen: %s" % (text, self.texts()))
        return False

    def switch(self, tag, key):
        """Taps a mod's switch, scrolled to if need be."""
        name = OLD[key][0]
        n = self.seek(lambda n: n.get("content-desc") == name and n.get("checkable") == "true")
        if n is None:
            self.problem(tag, "no switch for " + name)
        else:
            self.at(n)

    def seek(self, want):
        """Scrolls the list of mods (it has its own box) down and up until a node fits, whole enough to tap."""
        last = None
        for go in range(16):
            hits = [n for n in self.full() if want(n)]
            if hits:
                y1, y2 = [int(v) for v in re.findall(r"\d+", hits[0].get("bounds"))][1::2]
                # The last row never comes up any further: take it where it stays.
                if y2 - y1 > 40 and (y2 < 1440 or y2 == last):
                    return hits[0]
                last = y2
            a, b = (1380, 1080) if go < 9 else (1000, 1400)
            self.sh("input swipe 300 %d 300 %d 500" % (a, b))
            time.sleep(1.2)
        return None

    def switched(self, key):
        n = self.seek(lambda n: n.get("content-desc") == OLD[key][0] and n.get("checkable") == "true")
        return n.get("checked") if n is not None else "?"

    def mods(self, wait=6):
        self.stop()
        self.start(wait=wait)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es page mods" % PKG)
        time.sleep(4)

    def show(self, tag):
        self.shot(tag)
        self.fact("%s: %s" % (tag, self.texts()))

    def turning_on(self, tag):
        self.fact("== turning one on")
        self.put(["songs"])
        self.mods()
        self.show(tag + "-list")
        self.switch(tag, "edb")
        self.fact("%s: EdB (checked by us) on without a question: %s" % (tag, self.order()))
        self.switch(tag, "mech")
        self.show(tag + "-mech-asks")
        self.press(tag, "Not now")
        self.fact("%s: Not now: %s, switch %s" % (tag, self.order(), self.switched("mech")))
        self.switch(tag, "mech")
        self.press(tag, "Turn on anyway")
        self.show(tag + "-mech-on")
        self.fact("%s: anyway: %s, switch %s" % (tag, self.order(), self.switched("mech")))
        self.switch(tag, "mech")
        self.fact("%s: off again: %s" % (tag, self.order()))
        self.switch(tag, "mech")
        self.show(tag + "-mech-second")
        self.fact("%s: on a second time, no question: %s" % (tag, self.order()))
        self.switch(tag, "gate")
        self.show(tag + "-gate-asks")
        self.press(tag, "Not now")
        self.switch(tag, "run")
        self.show(tag + "-run-asks")
        self.sh("logcat -c", check=False)
        self.press(tag, "Use the one for RimWorld 1.7")
        self.wait_down(tag)
        self.show(tag + "-run-after")
        self.fact("%s: RunAndGun: %s | %s" % (tag, self.order(), self.installed()))
        self.press(tag, "Undo")
        time.sleep(4)
        self.show(tag + "-run-undone")
        self.fact("%s: undone: %s | %s" % (tag, self.order(), self.installed()))
        self.crashes(tag)

    def wait_down(self, tag, limit=420):
        began = time.time()
        time.sleep(3)
        self.shot(tag + "-down")
        while time.time() - began < limit and "DONE:" not in self.log():
            time.sleep(2)
        if "DONE:" not in self.log():
            self.problem(tag, "not finished")
        time.sleep(5)
        self.fact("%s: took %.0fs" % (tag, time.time() - began))

    def already_on(self, tag):
        self.fact("== FelixFlux's two, already on")
        self.put(["anc", "mech", "songs"])
        self.mods()
        self.show(tag + "-card")
        self.press(tag, "Review")
        self.show(tag + "-sheet")
        self.sh("logcat -c", check=False)
        self.press(tag, "Use the one for RimWorld 1.7")
        self.wait_down(tag)
        self.show(tag + "-switched")
        self.fact("%s: %s | %s" % (tag, self.order(), self.installed()))
        # The Undo card is there for ten minutes; without it the other one's card comes up.
        self.app('sed -i "s/name=.rd_mod_switch_last_at. value=.[0-9]*/name=\\"rd_mod_switch_last_at\\" value=\\"1/" shared_prefs/premium.xml', check=False)
        self.mods()
        self.show(tag + "-one-left")
        if self.press(tag, "Review"):
            self.show(tag + "-one-sheet")
            self.press(tag, "Turn it off")
        time.sleep(2)
        self.show(tag + "-off")
        self.fact("%s: off: %s" % (tag, self.order()))
        self.put(["anc", "mech"])
        self.mods()
        self.press(tag, "Review")
        self.press(tag, "Keep them on")
        self.show(tag + "-kept")
        self.mods()
        self.show(tag + "-kept-next-start")
        self.fact("%s: kept: %s" % (tag, self.order()))
        self.crashes(tag)

    def many(self, tag):
        self.fact("== several at once")
        self.put([])
        self.mods()
        n = self.seek(lambda n: n.get("text") == OLD["songs"][0])
        self.at(n, hold=True)
        self.show(tag + "-menu")
        self.press(tag, "Select")
        for k in ("gate", "mech", "run"):
            n = self.seek(lambda n: n.get("text") == OLD[k][0])
            if n is None:
                self.problem(tag, "no row for " + k)
            else:
                self.at(n)
        self.show(tag + "-picked")
        self.press(tag, "Turn on")
        self.show(tag + "-asks")
        self.press(tag, "Turn on only the others")
        time.sleep(2)
        self.show(tag + "-others")
        self.fact("%s: only the others: %s" % (tag, self.order()))
        self.crashes(tag)

    def workshop(self, tag):
        self.fact("== the Workshop")
        self.put([])
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item 2654846754", wait=14)
        self.show(tag + "-ancients")
        self.stop()
        self.app("cd %s && rm -rf Mods/Oldmech" % GAME)
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item 2329011599", wait=14)
        self.show(tag + "-mech")
        self.press(tag, "Add to my mods")
        self.show(tag + "-mech-asks")
        self.press(tag, "Get this one anyway")
        time.sleep(4)
        self.show(tag + "-mech-needs")
        self.crashes(tag)

    def collection(self, tag):
        """An old small mod inside a list: added, on, and the end says which ones are old."""
        self.fact("== a real old mod added anyway: 1467764609 Search and Destroy")
        self.put([])
        self.sh("logcat -c", check=False)
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item 1467764609", wait=14)
        self.show(tag + "-page")
        self.press(tag, "Get this one anyway")
        time.sleep(3)
        self.show(tag + "-needs")
        for t in self.texts():
            if t.startswith("Add both") or t.startswith("Add all"):
                self.press(tag, t)
                break
        for i in range(3):
            self.shot("%s-adding%d" % (tag, i))
            time.sleep(1)
        self.wait_down(tag)
        self.show(tag + "-end")
        self.fact("%s: %s | %s" % (tag, self.order(), self.installed()))
        self.mods()
        self.show(tag + "-mods")
        self.crashes(tag)

    def newer(self, tag):
        """From the Workshop page of the old one straight to the newer one."""
        self.fact("== the newer one from the old one's page")
        self.put([])
        self.app("cd %s && rm -rf Mods/Oldanc" % GAME)
        self.sh("logcat -c", check=False)
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item 2654846754", wait=14)
        self.shot(tag + "-page")
        self.press(tag, "Use the one for RimWorld 1.7")
        time.sleep(4)
        self.show(tag + "-needs")
        for t in self.texts():
            if t.startswith("Add both") or t.startswith("Add all"):
                self.press(tag, t)
                break
        self.wait_down(tag)
        self.show(tag + "-end")
        self.fact("%s: %s | %s" % (tag, self.order(), self.installed()))
        self.sh("input keyevent KEYCODE_BACK")
        time.sleep(3)
        self.shot(tag + "-cards")
        self.crashes(tag)

    def lots(self, tag):
        """Fourteen old mods on at once, upright and wide."""
        keep = dict(OLD)
        for i in range(14):
            OLD["x%d" % i] = ("Old Mod Number %d" % (i + 1), "1.5", "", "")
        for lang, way, font in (("en", "up", "1.0"), ("en", "wide", "1.0"), ("fr", "wide", "1.3")):
            self.put(["x%d" % i for i in range(14)])
            self.look("l", lang, way, font)
            self.mods()
            self.press(tag, "Vérifier" if lang == "fr" else "Review")
            self.show("%s-%s-%s" % (tag, lang, way))
        self.look("l", "en", "up", "1.0")
        self.app("cd %s && rm -rf Mods/Oldx*" % GAME)
        OLD.clear()
        OLD.update(keep)

    def looks(self, tag):
        words = {"de": ("Ansehen",), "ru": ("Посмотреть",), "ja": ("確認",), "fr": ("Vérifier",), "en": ("Review",)}
        for lang, way, font in (("de", "up", "1.0"), ("ru", "up", "1.3"), ("ja", "up", "1.0"), ("en", "wide", "1.0"), ("fr", "wide", "1.3")):
            self.put(["anc", "mech", "songs"])
            self.look("l", lang, way, font)
            self.mods()
            t = "%s-%s-%s" % (tag, lang, way)
            self.show(t + "-card")
            self.press(t, words[lang][0])
            self.show(t + "-sheet")
        self.look("l", "en", "up", "1.0")

    def run(self):
        self.prepare()
        self.look("m", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.sh("settings put global captive_portal_mode 0", check=False)
        self.start(wait=8)
        for _ in range(10):
            said = self.sh("ping -c 1 -W 3 steamcommunity.com 2>&1 | head -2", check=False)
            if "bytes" in said.lower() and "unknown" not in said.lower():
                break
            self.sh("cmd wifi set-wifi-enabled disabled; sleep 2; cmd wifi set-wifi-enabled enabled; sleep 6", check=False)
        for i, step in enumerate(self.a.steps.split(",")):
            getattr(self, step)("%s-%d" % (self.a.part, i + 1))


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "m", False, 23, "1080x2340", 420
c = Other(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
