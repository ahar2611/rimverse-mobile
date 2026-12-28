#!/usr/bin/env python3
"""One-off check of PR 347: mods never stay in the game's Data folder. Made-up mods, the app's own Harmony, Android's own file
picker, and a stand-in game (words/Words.cs) for the start."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "history.py"), encoding="utf-8").read().split("\nap = argparse")[0], "history.py", "exec"))
import zipfile
from check import logcat

ID = "ludeon.rimworld"


class Stray(History):
    def want(self, ok, what):
        self.fact(("ok   " if ok else "FAIL ") + what)

    def tree(self, tag):
        t = {d: self.app("ls -A %s/%s 2>/dev/null" % (GAME, d), check=False).split("\n") for d in ("Data", "Mods", ".rd_from_data", ".rd_data_old")}
        self.fact("%s: %s" % (tag, t))
        return t

    def all(self):
        x = self.app("cat %s/ModsConfig.xml" % CONF, check=False)
        return re.findall(r"<li>(.*?)</li>", x.split("<knownExpansions>")[0])

    def said(self, tag):
        self.fact("%s: log %s" % (tag, [l[-130:] for l in self.sh("logcat -d -v brief -s RimDroid/strays:V", check=False).split("\n") if "Data" in l]))

    def zip(self, name, mods, extra=None):
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, name)
            with zipfile.ZipFile(p, "w") as z:
                for folder, (n, i) in mods.items():
                    z.writestr(folder + "/About/About.xml", about(n, i))
                for k, v in (extra or {}).items():
                    z.writestr(k, v)
            self.adb("push", p, "/sdcard/Download/" + name)
        self.sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/" + name, check=False)

    def add(self, tag, name):
        """The Store's "Add an expansion from a ZIP", by hand, through Android's picker."""
        self.start()
        self.audit(tag + "-store", ["--es", "page", "store"], "PremiumActivity", "store")
        self.sh("am broadcast -a %s -p %s --es label %s --es press pd_s_add_file" % (check.ACTION, PKG, tag + "-tap"))
        time.sleep(6)
        for _ in range(3):
            if name in self.texts():
                break
            hits = [n for n in self.full() if n.get("content-desc") == "Show roots"]
            if hits:
                self.at(hits[0])
            self.press(tag, "Downloads"); time.sleep(3)
        self.shot(tag + "-picker")
        hits = [n for n in self.full() if n.get("text") == name]
        if not hits:
            self.problem(tag, "the file isn't in the picker: %s" % self.texts()); return
        self.at(hits[0])
        time.sleep(6)
        self.shot(tag + "-sheet")
        self.fact("%s: the sheet says %s" % (tag, self.texts()))
        self.press(tag, "Done")

    def play(self, tag):
        self.start(wait=7)
        self.app("cat > %s/words.txt" % GAME, stdin=b"leave\n")
        self.sh("logcat -c", check=False)
        self.press(tag, "Play")
        log = ""
        for _ in range(40):
            time.sleep(1)
            log = self.app("cat %s/dotnet.log 2>/dev/null" % GAME, check=False)
            if "words: up" in log and not self.sh("pidof %s:clr" % PKG, check=False).strip():
                break
        self.want("words: up" in log, tag + ": the game started")
        self.app("rm -f %s/dotnet.log" % GAME, check=False)

    def run(self):
        self.prepare()
        self.look("s", "en", "up", "1.0")
        self.stand_in()
        self.adb("push", os.path.join(HERE, "words", "RimWorld.dll"), "/data/local/tmp/w.dll")
        self.sh("chmod 644 /data/local/tmp/w.dll")
        self.app("cat /data/local/tmp/w.dll > %s/RimWorld.dll" % GAME)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True)

        self.fact("== 1 a start with mods in Data, as that player's phone had them")
        self.files({"Data/Setsongs/About/About.xml": about("Colony Songs", "check.songs"),
                    "Data/Setgate/About/About.xml": about("Garden Gate", "check.gate"), "Data/Setgate/Textures/a.png": "same",
                    "Mods/Setgate/About/About.xml": about("Garden Gate", "check.gate"), "Mods/Setgate/Textures/a.png": "same",
                    "Data/Setmoss/About/About.xml": about("Moss Lamps", "check.moss"), "Data/Setmoss/Textures/only.png": "only here",
                    "Mods/moss/About/About.xml": about("Moss Lamps", "check.moss")})
        self.start(wait=8); self.stop()      # the app's own Harmony comes in with its first look at the mods
        self.page("1-before")
        self.stop()
        self.tree("1 after the Mods page")
        self.app("cd %s && mkdir -p Data && cp -r Mods/Harmony Data/2009463077 && rm -rf Mods/Harmony && rm -f Data/2009463077/.rimdroid* Data/2009463077/rimdroid-bundle.txt" % GAME, check=False)
        self.files({"Data/Setfence/About/About.xml": about("Garden Fences", "check.fence", extra="<loadBefore><li>ludeon.rimworld</li></loadBefore>\n")})
        self.on([ID, "check.songs", "brrainz.harmony", ID + ".royalty", ID + ".biotech", "check.gate", "check.gate", "check.moss", "check.fence", "check.lamps"])
        before = self.tree("1 before Play")
        self.want("2009463077" in before["Data"] and "Setfence" in before["Data"], "1: Harmony and a mod lie in Data")
        self.play("1")
        t = self.tree("1 after Play"); self.said("1")
        self.want(not [d for d in t["Data"] if d.startswith("Set") or d == "2009463077"], "1: no mod left in Data")
        self.want({"Core", "Royalty", "Biotech"} <= set(t["Data"]), "1: the game's own content is there")
        self.want({"Setsongs", "Setgate", "Setfence", "moss", "Harmony"} <= set(t["Mods"]), "1: they are in Mods")
        self.want("only here" in self.app("cat %s/.rd_from_data/Setmoss/Textures/only.png" % GAME, check=False), "1: the one that differs is set aside")
        o = self.all()
        self.fact("1: list %s" % o)
        at = lambda i: o.index(i) if i in o else -999
        self.want(-1 < at("check.fence") < at(ID) < at("check.songs") and o.count("check.gate") == 1, "1: all on, once, in a sensible order")
        self.want(-1 < at("brrainz.harmony") < at("check.songs"), "1: Harmony comes before the mods")
        self.page("1-mods"); self.shot("1-mods")
        self.fact("1: the page says %s" % self.texts())
        self.stop()

        self.fact("== 2 a ZIP with three mods, added as an expansion")
        self.zip("three.zip", {"Pack/One": ("Quiet Nights", "check.nights"), "Pack/Two": ("Better Barn Doors", "check.barn"), "Pack/Core": ("Wooden Walkways", "check.walk")})
        self.add("2", "three.zip")
        t = self.tree("2")
        self.want({"One", "Two", "Core"} <= set(t["Mods"]) and not {"One", "Two"} & set(t["Data"]), "2: all three in Mods")
        self.want(ID in self.app("cat %s/Data/Core/About/About.xml" % GAME, check=False), "2: the game's Core is untouched")

        self.fact("== 3 an expansion and a mod in one ZIP")
        self.zip("both.zip", {"Ideology": ("Ideology", ID + ".ideology"), "Rugs": ("Garden Rugs", "check.rugs")})
        self.add("3", "both.zip")
        t = self.tree("3")
        self.want("Ideology" in t["Data"] and "Rugs" in t["Mods"] and "Rugs" not in t["Data"] and "Ideology" not in t["Mods"], "3: each in its place")

        self.fact("== 4 the expansion alone")
        self.app("rm -rf %s/Data/Ideology" % GAME)
        self.zip("alone.zip", {"Ideology": ("Ideology", ID + ".ideology")})
        self.add("4", "alone.zip")
        t = self.tree("4")
        self.want("Ideology" in t["Data"] and "Ideology" not in t["Mods"], "4: in Data")
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "s", False, 40, "1080x2340", 420
c = Stray(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    f.write(logcat() or b"")
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
