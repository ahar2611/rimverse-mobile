#!/usr/bin/env python3
"""One-off check of L17, "Find the broken mod", with the made-up game: this script says which test games break."""
import html, io, json, os, sys, tarfile, tempfile
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "light.py"), encoding="utf-8").read().split("ap = argparse")[0], "light.py", "exec"))
from standin import about

USERDIR = "unity3d/Ludeon Studios/RimWorld by Ludeon Studios"
UI = "ahar2611.rimworldmobileui"
OWN = ["brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty", "ludeon.rimworld.biotech", UI,
       "check.lamps", "check.a", "check.b", "check.furniture", "check.c", "check.d", "check.e", "check.f", "check.g"]
NAMES = {"a": "Animals Tab Plus", "b": "Better Benches", "c": "Colony Songs", "d": "Glowing Wall Lamps", "e": "Glowing Wall Lamps: More Colors",
         "f": "Fast Haulers", "g": "Garden Fences"}


class Find(Light):
    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return [(n.get("text") or n.get("content-desc") or "", n.get("bounds")) for n in ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node")]
        except ET.ParseError:
            return []

    def more_mods(self):
        files = {"Mods/RimWorldMobileUI/About/About.xml": about("Rimverse Mobile", UI, extra="<modVersion>9.9.9</modVersion>\n")}
        for k, n in NAMES.items():
            need = "<modDependencies><li><packageId>check.d</packageId><displayName>x</displayName></li></modDependencies>\n" if k == "e" else ""
            files["Mods/Mod%s/About/About.xml" % k] = about(n, "check." + k, extra=need)
        files["Mods/Modd/About/PublishedFileId.txt"] = "2009463077"
        files["Mods/Modd/1.7/Assemblies/GlowingLamps.dll"] = "x"
        files["Mods/Moda/Assemblies/AnimalsTab.dll"] = "x"
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "more.tar")
            with tarfile.open(p, "w", format=tarfile.USTAR_FORMAT) as tar:
                for name, data in files.items():
                    t = tarfile.TarInfo(GAME + "/" + name)
                    t.size, t.mode = len(data.encode()), 0o600
                    t.mtime = 1760000000
                    tar.addfile(t, io.BytesIO(data.encode()))
            self.adb("push", p, "/data/local/tmp/more.tar")
        self.sh("chmod 644 /data/local/tmp/more.tar")
        self.app("tar xf /data/local/tmp/more.tar")

    def write_own(self):
        self.stop()
        x = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModsConfigData>\n<version>1.7.5041 rev1</version>\n<activeMods>\n"
             + "".join("<li>%s</li>\n" % m for m in OWN) + "</activeMods>\n<knownExpansions>\n<li>ludeon.rimworld.royalty</li>\n"
             "<li>ludeon.rimworld.biotech</li>\n</knownExpansions>\n</ModsConfigData>\n")
        self.app("f=$(ls %s/ModsConfig.xml); cat > \"$f\"" % CONF, stdin=x.encode())

    def saves(self):
        return self.app("cd %s/..; find Saves RimDroid -type f -exec md5sum {} + | sort | md5sum; find Saves RimDroid -type f | wc -l" % CONF, check=False).split()

    def search(self):
        s = self.pref("pd_find")
        return json.loads(html.unescape(s)) if s else None

    def on(self):
        return [t for t, _ in self.nodes() if t]

    def show(self, tag):
        self.shot(tag)
        self.fact("%s: on screen: %s" % (tag, self.on()))

    def looks(self, tag):
        for lang, way, font in (("de", "up", "1.3"), ("ru", "up", "1.0"), ("ja", "up", "1.0"), ("en", "wide", "1.3"), ("fr", "wide", "1.0")):
            self.prefs(pd_find_due=True)
            self.look("l", lang, way, font)
            self.start(wait=6)
            self.shot("%s-%s-%s" % (tag, lang, way))
        self.prefs(pd_find_due=True)
        self.look("l", "en", "up", "1.0")
        self.start(wait=6)

    def mods_page(self):
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es page mods" % PKG)
        time.sleep(4)

    def open(self, tag):
        """The Mods page's "..." menu, then the search."""
        self.mods_page()
        self.tap("More"); time.sleep(2)
        if tag:
            self.show(tag + "-menu")
        self.tap("Find the broken mod"); time.sleep(3)
        if tag:
            self.show(tag + "-intro")

    def games(self, tag, broken, most=14, look_at=()):
        """Plays until the search has its answer. broken(on) says how a game ends."""
        for n in range(1, most + 1):
            s = self.search()
            if not s:
                self.problem(tag, "no search kept"); return
            if s["step"] in ("ASK_TOGETHER", "ASK_SECOND"):
                self.show("%s-%s" % (tag, s["step"].lower()))
                if "ask" in look_at:
                    self.looks("%s-%s" % (tag, s["step"].lower()))
                self.tap("Go on"); time.sleep(2)
                s = self.search()
            if s["step"] in ("FOUND", "NOT_HERE", "NOT_MODS"):
                self.fact("%s: %s after %d games: %s, off with it %s" % (tag, s["step"], s["games"], s["one"], s["out"]))
                self.show(tag + "-end")
                return
            bad = broken(s["on"])
            self.show("%s-game%d" % (tag, n))
            if "step" in look_at and s["step"] == "HALF" and not hasattr(self, "seen_step"):
                self.seen_step = True
                self.looks("%s-game%d" % (tag, n))
            self.end_as("CRASH_NATIVE 20" if bad else "FINE")
            self.sh("logcat -c", check=False)
            self.tap("Play")
            time.sleep(10)
            self.back()
            ran, disk = (self.pref("pd_run_mods") or "").split("\n"), self.mods()
            want = [m for m in OWN if m in s["on"] or m == UI or m.startswith(("ludeon", "brrainz"))]
            self.fact("%s game %d, %s: %d mods, %s; the game had the right ones %s; own list back %s" % (
                tag, n, s["step"], len(s["on"]), "breaks" if bad else "works", ran == want, disk == OWN))
            if ran != want:
                self.fact("  had %s, wanted %s" % (ran, want))
            if disk != OWN:
                self.fact("  on disk %s" % disk)
            if not bad:
                if n < 4:
                    self.show("%s-game%d-ask" % (tag, n))
                if "ask-game" in look_at and not hasattr(self, "seen_ask"):
                    self.seen_ask = True
                    self.looks("%s-game%d-ask" % (tag, n))
                self.tap("It works"); time.sleep(2)
        self.problem(tag, "no end after %d games" % most)

    def ready(self):
        self.prepare()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.more_mods()
        self.write_own()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.start(wait=8)
        self.before = self.saves()
        self.fact("saves before: %s" % self.before)

    def fresh(self):
        self.write_own()
        self.prefs(pd_find=None, pd_find_of=None, pd_find_end=None, pd_find_due=None, pd_no_menu=None)
        self.app("rm -f files/pretend-crash", check=False)
        self.start(wait=6)

    def one(self):
        self.open("1")
        self.fact("search kept before Go on: %s" % bool(self.search()))
        self.tap("Go on"); time.sleep(2)
        self.games("1", lambda on: "check.d" in on, look_at=("step", "ask-game"))
        self.looks("1-end")
        self.tap("Leave it off"); time.sleep(3)
        self.show("1-left-off")
        self.fact("list afterwards: %s; as it was without the two: %s" % (self.mods(), self.mods() == [m for m in OWN if m not in ("check.d", "check.e")]))
        self.fact("search kept: %s" % bool(self.search()))

        self.fact("== a log that names the mod")
        self.fresh()
        self.app("f=$(ls -d %s/..); cat > \"$f/Player.log\"" % CONF, stdin=(
            "2026-12-20 15:37:23.021 ERROR [Verse] Exception ticking: System.NullReferenceException: Object reference not set\n"
            "    at GlowingLamps.CompGlow.Tick() [0x10]\n    at Verse.Thing.Tick() [0x0]\n").encode())
        self.open("2")
        self.tap("Go on"); time.sleep(2)
        self.games("2", lambda on: "check.d" in on)
        self.tap("Keep it on"); time.sleep(2)
        self.fact("kept on: list as before %s, search kept %s" % (self.mods() == OWN, bool(self.search())))

    def two(self):
        self.fact("== from the crash card, then waiting on the Mods page")
        self.end_as("CRASH_NATIVE 20")
        self.after("Play", "3-crash-card")
        self.tap("Find the broken mod"); time.sleep(3)
        self.show("3-intro")
        self.tap("Go on"); time.sleep(2)
        self.tap("Not now"); time.sleep(2)
        self.mods_page()
        self.show("3-waiting")
        self.tap("Go on"); time.sleep(3)
        self.fact("== a memory kill is no answer")
        self.end_as("LOW_MEMORY 20")
        self.tap("Play"); time.sleep(10)
        self.back()
        self.show("3-memory")
        self.fact("games answered: %s" % self.search()["games"])
        self.tap("Stop the search"); time.sleep(3)
        self.show("3-stopped")
        self.fact("search kept: %s, own list %s" % (bool(self.search()), self.mods() == OWN))

        for tag, broken, what in (
                ("4", lambda on: "check.a" in on and "check.g" in on, "two that only break it together"),
                ("5", lambda on: "check.c" in on or "check.f" in on, "two that both break it"),
                ("6", lambda on: False, "none in a test colony"),
                ("7", lambda on: True, "not the mods")):
            self.fact("== " + what)
            self.fresh()
            self.open(None)
            self.tap("Go on"); time.sleep(2)
            self.games(tag, broken, look_at=("ask",) if tag == "5" else ())

        self.fact("== the list changes in the middle")
        self.fresh()
        self.open(None)
        self.tap("Go on"); time.sleep(2)
        self.stop()
        self.app("f=$(ls %s/ModsConfig.xml); sed -i /check.b/d \"$f\"" % CONF, check=False)
        self.start(wait=6)
        self.mods_page()
        self.tap("Go on"); time.sleep(3)
        self.show("8-changed")

    def run(self):
        self.ready()
        self.one() if self.a.part == "find1" else self.two()
        now = self.saves()
        self.fact("saves afterwards: %s, the same: %s" % (now, now == self.before))
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 23, "1080x2340", 420
c = Find(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
