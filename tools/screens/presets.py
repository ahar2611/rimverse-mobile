#!/usr/bin/env python3
"""One-off check: mod presets on the Mods page (PR "mod-presets"), with made-up mods.

--steps: do | looks=more           everything once with real taps, and what is on the disk afterwards
         looks=<lang:way:font,..>  the line, its sheets, a missing mod
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "history.py"), encoding="utf-8").read().split("\nap = argparse")[0], "history.py", "exec"))

SETS = GAME + "/.rd_mod_presets.json"
FOLDERS = GAME + "/.rd_mod_folders.json"
MODS = {"songs": "Colony Songs", "gate": "Garden Gate", "moss": "Moss Lamps", "fence": "Garden Fences"}
TWO = {"folders": [{"id": "f1", "name": "Garden", "color": 1, "open": True}, {"id": "f2", "name": "Looks", "color": 4, "open": True}],
       "mods": {"check.gate": "f1", "check.fence": "f1", "check.moss": "f2", "check.lamps": "f2"}, "next": 3}


class Presets(History):
    def fresh(self, on, folders=False):
        self.stop()
        self.app("rm -rf %s %s %s/Mods/Set*" % (SETS, FOLDERS, GAME), check=False)
        self.files({"Mods/Set%s/About/About.xml" % k: about(n, "check." + k) for k, n in MODS.items()})
        self.files({"Mods/Setsongs/About/PublishedFileId.txt": "1718190143"})
        if folders:
            self.files({".rd_mod_folders.json": json.dumps(TWO)})
        self.on(BASE + ["check." + k for k in on])

    def all(self):
        x = self.app("cat %s/ModsConfig.xml" % CONF, check=False)
        return [m.replace("ludeon.rimworld", "L").replace("check.", "") for m in re.findall(r"<li>(.*?)</li>", x.split("<knownExpansions>")[0])]

    def sets(self):
        try:
            b = json.loads(self.app("cat %s 2>/dev/null" % SETS, check=False))
        except ValueError:
            return None
        return {"on": b.get("current"), **{p["id"] + " " + p["name"]: " ".join(p["order"]).replace("ludeon.rimworld", "L").replace("check.", "")
                                           + (" OFF " + " ".join(p["off"]) if p["off"] else "") for p in b["presets"]},
                "known": {k: (v.get("name"), v.get("workshop")) for k, v in b["mods"].items()}}

    def line(self):
        """What the line at the top says, and whether it has a Save button."""
        ns = self.full()
        said = [n.get("content-desc") for n in ns if "Mod preset ·" in (n.get("content-desc") or "")]
        return "%s%s" % (said or "no line", " [Save]" if any(n.get("text") == "Save" for n in ns) else "")

    def now(self, tag):
        self.fact("%s: line %s" % (tag, self.line()))
        self.fact("%s: list %s" % (tag, " ".join(self.all())))

    def flip(self, tag, name):
        n = self.seek(lambda n: n.get("content-desc") == name and n.get("checkable") == "true")
        if n is None:
            self.problem(tag, "no switch for " + name)
        else:
            self.at(n)
        time.sleep(1.5)

    def top(self):
        for _ in range(3):
            self.sh("input swipe 500 900 500 1900 200")
        time.sleep(1.5)

    def open(self, tag):
        self.top()
        hits = [n for n in self.full() if "Mod preset ·" in (n.get("content-desc") or "")]
        if not hits:
            self.problem(tag, "no line to tap"); return
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", hits[0].get("bounds")))
        self.sh("input tap %d %d" % (x1 + (x2 - x1) // 3, (y1 + y2) // 2)); time.sleep(2.5)

    def more(self, tag, name):
        """The "…" of a preset in the open sheet."""
        hits = [n for n in self.full() if (n.get("content-desc") or "").endswith(": " + name)]
        if hits:
            self.at(hits[-1])
        else:
            self.problem(tag, "no menu for " + name)

    def typing(self, text):
        time.sleep(1.5)
        self.sh("input text '%s'" % text.replace(" ", "%s")); time.sleep(1.5)

    def save_as(self, tag, name):
        self.top()
        self.audit(tag + "-menu", ["--es", "press", "pd_more"], "PremiumActivity", "menu"); self.shot(tag + "-menu")
        self.press(tag, "Save as new mod preset"); time.sleep(1); self.shot(tag + "-name")
        self.fact("%s: the name sheet says %s" % (tag, self.texts()[-6:]))
        self.typing(name); self.shot(tag + "-typed")
        self.press(tag, "Save"); time.sleep(2)

    def do(self):
        self.fact("== nothing saved yet")
        self.fresh(["songs", "gate"])
        self.page("1-page"); self.shot("1-page"); self.now("1")

        self.fact("== the first one, from the menu")
        self.save_as("2", "Main"); self.shot("2-line"); self.now("2")
        self.fact("2: file %s" % self.sets())

        self.fact("== a switch off, and on again")
        self.flip("3", "Garden Gate"); self.top(); self.shot("3-changed"); self.now("3 off")
        self.flip("3", "Garden Gate"); self.top(); self.now("3 on again")

        self.fact("== more changes, saved as another")
        self.flip("4", "Garden Gate"); self.flip("4", "Moss Lamps"); self.flip("4", "Garden Fences"); self.now("4")
        self.open("4"); self.shot("4-sheet")
        self.press("4", "Save as new mod preset"); self.typing("Medieval run"); self.press("4", "Save"); time.sleep(2)
        self.top(); self.shot("4-line"); self.now("4 saved"); self.fact("4: file %s" % self.sets())

        self.fact("== to Main without a question, and Undo")
        self.open("5"); self.shot("5-sheet"); self.press("5", "Main"); self.shot("5-switched"); self.now("5 Main")
        self.press("5", "Undo"); time.sleep(2); self.now("5 undone")

        self.fact("== with changes: Don't save, then Save")
        self.flip("6", "Moss Lamps"); self.open("6"); self.press("6", "Main"); time.sleep(1); self.shot("6-asks")
        self.press("6", "Don't save"); time.sleep(2); self.now("6 not saved"); self.fact("6: file %s" % self.sets())
        self.open("6"); self.press("6", "Medieval run"); time.sleep(2); self.now("6 back")
        self.flip("6", "Moss Lamps"); self.open("6"); self.press("6", "Main"); self.press("6", "Save"); time.sleep(2)
        self.now("6 saved"); self.fact("6: file %s" % self.sets())
        self.open("6"); self.press("6", "Medieval run"); time.sleep(2); self.now("6 Medieval as saved")

        self.fact("== a tap on the one that is on, changed: back to how it was")
        self.flip("7", "Colony Songs"); self.now("7 changed"); self.open("7"); self.press("7", "Medieval run"); time.sleep(1); self.shot("7-asks")
        self.press("7", "Don't save"); time.sleep(2); self.now("7")
        self.crashes("do")

    def looks(self, what):
        self.rest() if what == "more" else self.pictures(what)

    def two(self, folders=False):
        """Main and Medieval run, without tapping through it again; Main is on."""
        self.fresh(["songs", "gate"], folders)
        full = BASE[:1] + BASE[1:] + ["check.songs", "check.gate"]
        other = BASE + ["check.fence", "check.moss"]
        # As the app would have them: its own mod is on by the time anything is saved.
        self.page("x"); self.stop()
        now = re.findall(r"<li>(.*?)</li>", self.app("cat %s/ModsConfig.xml" % CONF, check=False).split("<knownExpansions>")[0])
        ours = [m for m in now if m not in full]
        self.fact("two: %s" % " ".join(now))
        self.app("cat > " + SETS, stdin=json.dumps({
            "current": "p1", "presets": [{"id": "p1", "name": "Main", "order": now, "off": []}, {"id": "p2", "name": "Medieval run", "order": other + ours, "off": []}],
            "mods": {"check.songs": {"name": "Colony Songs", "workshop": 1718190143}, "check.gate": {"name": "Garden Gate", "workshop": 0}}, "next": 3}).encode())

    def rest(self):
        self.fact("== a preset with mods that are gone")
        self.two()
        self.app("rm -rf %s/Mods/Setsongs %s/Mods/Setgate" % (GAME, GAME))
        self.on(BASE + ["check.fence", "check.moss"])
        self.page("1-page"); self.shot("1-page"); self.now("1")
        self.open("1"); self.shot("1-sheet"); self.fact("1: sheet %s" % self.texts()); self.press("1", "Main"); time.sleep(3)
        self.shot("1-missing"); self.fact("1: %s" % self.texts()); self.now("1 Main")
        self.crashes("1")

        self.fact("== many quick switches, then Save at once")
        self.two(); self.page("2-page")
        spots = [n for n in self.full() if n.get("checkable") == "true" and n.get("content-desc") in ("Colony Songs", "Garden Fences", "Garden Gate")]
        at = []
        for n in spots:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds"))); at.append(((x1 + x2) // 2, (y1 + y2) // 2))
        self.fact("2: switches at %s" % at)
        self.sh("; ".join("input tap %d %d" % p for p in at)); time.sleep(0.3); self.shot("2-quick"); time.sleep(4); self.shot("2-later")
        self.now("2 all flipped"); self.top(); self.press("2", "Save"); time.sleep(2); self.now("2 saved"); self.fact("2: file %s" % self.sets())

        self.fact("== the game's own page changed the order")
        self.stop(); l = re.findall(r"<li>(.*?)</li>", self.app("cat %s/ModsConfig.xml" % CONF, check=False).split("<knownExpansions>")[0])
        own = [m for m in l if m.startswith("check.")]
        self.on([m for m in l if m not in own] + own[::-1])
        self.page("3-page"); self.shot("3-order"); self.now("3")

        self.fact("== an expansion off")
        self.two(); self.page("4-x"); self.stop()
        l = re.findall(r"<li>(.*?)</li>", self.app("cat %s/ModsConfig.xml" % CONF, check=False).split("<knownExpansions>")[0])
        self.on([m for m in l if "royalty" not in m]); self.page("4-page"); self.now("4")
        self.open("4"); self.press("4", "Medieval run"); self.press("4", "Don't save"); time.sleep(2); self.now("4 Medieval")

        self.fact("== rename, share, delete")
        self.open("5"); self.more("5", "Medieval run"); self.shot("5-menu"); self.press("5", "Rename"); time.sleep(1); self.shot("5-rename")
        self.sh("input keyevent KEYCODE_MOVE_END"); self.typing(" 2"); self.press("5", "Save"); time.sleep(2); self.now("5 renamed")
        self.open("5"); self.more("5", "Main"); self.press("5", "Share list"); time.sleep(3); self.shot("5-share"); self.fact("5: share %s" % self.texts()[:8])
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        self.open("5"); self.more("5", "Medieval run 2"); self.press("5", "Delete mod preset"); time.sleep(1); self.shot("5-delete")
        self.press("5", "Delete"); time.sleep(2); self.top(); self.shot("5-unsaved"); self.now("5 deleted"); self.fact("5: file %s" % self.sets())
        self.open("5"); self.shot("5-unsaved-sheet"); self.press("5", "Main"); time.sleep(2); self.now("5 Main")
        self.press("5", "Undo"); time.sleep(2); self.now("5 undone")
        self.crashes("5")

        self.fact("== folders stay as they are")
        self.two(folders=True)
        before = self.app("cat " + FOLDERS)
        self.page("6-page"); self.shot("6-folders"); self.open("6"); self.press("6", "Medieval run"); time.sleep(2); self.top(); self.shot("6-other"); self.now("6")
        self.fact("6: folder file the same: %s" % (before == self.app("cat " + FOLDERS)))
        self.search("6")
        self.crashes("more")

    def search(self, tag):
        """The line steps aside while something is typed (the field is there from a longer list on)."""
        self.stop()
        self.files({"Mods/Setmore%d/About/About.xml" % n: about("Extra number %d" % n, "check.more%d" % n) for n in range(9)})
        self.page(tag + "-long"); self.shot(tag + "-long")
        f = [n for n in self.full() if n.get("class") == "android.widget.EditText"]
        if not f:
            self.problem(tag, "no search field"); return
        self.at(f[0]); self.typing("moss"); self.shot(tag + "-search"); self.fact("%s: while searching %s" % (tag, self.line()))

    def pictures(self, what):
        for spec in what.split(","):
            lang, way, font = spec.split(":")
            t = "%s-%s-%s" % (lang, way, font)
            self.look("h", lang, way, font)
            self.two(folders=True)
            p = lambda s, name: (self.audit(t + "-" + s, ["--es", "press", name], "PremiumActivity", s), time.sleep(1.5), self.shot(t + "-" + s))
            self.page(t + "-page"); self.shot(t + "-page")
            p("menu", "pd_more"); p("new", "pd_mp_save_new")
            self.stop()
            l = re.findall(r"<li>(.*?)</li>", self.app("cat %s/ModsConfig.xml" % CONF, check=False).split("<knownExpansions>")[0])
            self.on([m for m in l if m != "check.gate"])
            self.page(t + "-changed"); self.shot(t + "-changed")
            self.press(t, "Main"); time.sleep(1)
            self.audit(t + "-sheet", [], "PremiumActivity", "sheet"); self.shot(t + "-sheet")
            self.press(t, "Medieval run"); time.sleep(1)
            self.audit(t + "-ask", [], "PremiumActivity", "sheet"); self.shot(t + "-ask")
            self.audit(t + "-switched", ["--es", "press", "pd_mp_dont_save"], "PremiumActivity", "page"); self.shot(t + "-switched")
            time.sleep(9)
            self.press(t, "Medieval run"); time.sleep(1)
            hits = [n for n in self.full() if (n.get("content-desc") or "").endswith(": Main")]
            if hits:
                self.at(hits[-1]); self.audit(t + "-one", [], "PremiumActivity", "sheet"); self.shot(t + "-one")
                p("delete", "pd_mp_delete")
            else:
                self.problem(t, "no menu for Main")
            self.stop()
            self.app("rm -rf %s/Mods/Setsongs %s/Mods/Setgate" % (GAME, GAME))
            self.page(t + "-gone")
            self.press(t, "Medieval run"); time.sleep(1); self.audit(t + "-gone-sheet", [], "PremiumActivity", "sheet"); self.shot(t + "-gone-sheet")
            self.press(t, "Main"); time.sleep(3)
            self.audit(t + "-missing", [], "PremiumActivity", "page"); self.shot(t + "-missing")
            self.crashes(t)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "h", False, 40, "1080x2340", 420
c = Presets(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
