#!/usr/bin/env python3
"""One-off check: "Load order" with the reason beside each mod (PR "why-moved"), with made-up mods that carry real packageIds and rules."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "other.py"), encoding="utf-8").read().split("\nap = argparse")[0], "other.py", "exec"))


def li(tag, *ids):
    return "<%s>%s</%s>\n" % (tag, "".join("<li>%s</li>" % i for i in ids), tag)


def need(i, name):
    return "<modDependencies><li><packageId>%s</packageId><displayName>%s</displayName></li></modDependencies>\n" % (i, name)


# packageId: name, rules of its own
MADE = {
    "krkr.rocketman": ("RocketMan", ""),
    "check.songs": ("Colony Songs", ""),
    "check.gate": ("Garden Gate", need("check.fence", "Garden Fences")),
    "check.light": ("Soft Lights for Expanded Workshop Furniture and Decorations", li("loadAfter", "check.furniture", "check.moss")),
    "check.fence": ("Garden Fences", ""),
    "check.moss": ("Moss Lamps", li("loadBefore", "check.songs")),
    "edb.preparecarefully": ("EdB Prepare Carefully", need("brrainz.harmony", "Harmony")),
    "automatic.startupimpact": ("Startup Impact", ""),
    "armorguy1.fapatches": ("Face Patches", ""),
    "daemon976.facialanimationplus": ("Face Animations Plus", ""),
}
CORE = ["brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty", "ludeon.rimworld.biotech"]
WRONG = CORE + ["krkr.rocketman", "check.songs", "check.gate", "check.light", "check.lamps", "check.furniture", "check.fence", "check.moss",
                "edb.preparecarefully"]


class Order(Other):
    def lay(self, on):
        """The made-up mods, with exactly this list in ModsConfig.xml."""
        self.stop()
        self.app("cd %s && rm -rf Mods/Old* Mods/Made*; rm -f shared_prefs/premium.xml" % GAME, check=False)
        self.app("rm -f shared_prefs/premium.xml", check=False)
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "more.tar")
            with tarfile.open(p, "w", format=tarfile.USTAR_FORMAT) as tar:
                for n, (pid, (name, extra)) in enumerate(MADE.items()):
                    data = about(name, pid, extra=extra).encode()
                    t = tarfile.TarInfo("%s/Mods/Made%d/About/About.xml" % (GAME, n))
                    t.size, t.mode, t.mtime = len(data), 0o600, 1760000000
                    tar.addfile(t, io.BytesIO(data))
            self.adb("push", p, "/data/local/tmp/more.tar")
        self.sh("chmod 644 /data/local/tmp/more.tar")
        self.app("tar xf /data/local/tmp/more.tar")
        x = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModsConfigData>\n<version>1.7.5041 rev1</version>\n<activeMods>\n"
             + "".join("<li>%s</li>\n" % m for m in on) + "</activeMods>\n<knownExpansions>\n<li>ludeon.rimworld.royalty</li>\n"
             "<li>ludeon.rimworld.biotech</li>\n</knownExpansions>\n</ModsConfigData>\n")
        self.app("f=$(ls %s/ModsConfig.xml); cat > \"$f\"" % CONF, stdin=x.encode())

    def order(self):
        x = self.app("cat %s/ModsConfig.xml" % CONF, check=False)
        return re.findall(r"<li>(.*?)</li>", x.split("<knownExpansions>")[0])

    def line(self):
        """The line under the list, whatever it says."""
        hits = [n for n in self.full() if n.get("text") and re.search(r"load order sorted, |Load order:", n.get("text"))]
        return hits[-1] if hits else None

    def open_line(self, tag):
        n = self.line()
        if n is None:
            self.problem(tag, "no line about the load order: %s" % self.texts())
            return
        self.fact("%s: the line says %r at %s" % (tag, n.get("text"), n.get("bounds")))
        self.at(n)

    def through(self, tag, times=4):
        """The whole sheet, page by page."""
        seen = []
        for n in range(times):
            self.shot("%s-%d" % (tag, n + 1))
            now = self.texts()
            new = [t for t in now if t not in seen]
            if n and not new:
                break
            seen += new
            x, a, b = (540, 1700, 900) if self.up else (1170, 800, 400)
            self.sh("input swipe %d %d %d %d 700" % (x, a, x, b))
            time.sleep(1.5)
        self.fact("%s: %s" % (tag, seen))
        self.fact("%s read out: %s" % (tag, [n.get("content-desc") for n in self.full() if re.match(r"\d+\. ", n.get("content-desc") or "")][:4]))

    up = True

    def sorted_list(self, tag):
        self.fact("== as the stand-in has it")
        self.lay(BASE)
        self.mods()
        self.shot(tag + "-page")
        self.open_line(tag)
        self.through(tag + "-sheet")
        self.press(tag, "Done")
        self.shot(tag + "-closed")
        self.crashes(tag)

    def wrong(self, tag):
        self.fact("== a list that stands wrong")
        self.lay(WRONG)
        self.mods()
        self.shot(tag + "-page")
        # The launcher itself adds Harmony and Mobile UI, so the list to come back to is the one it wrote.
        before = self.order()
        self.fact("%s: before %s" % (tag, before))
        self.open_line(tag)
        self.through(tag + "-sheet")
        self.press(tag, "Sort now")
        # The way back is there for a few seconds only: no pictures in between.
        hits = [n for n in self.full() if "Undo" in (n.get("text") or "")]
        self.fact("%s: sorted %s" % (tag, self.order()))
        if hits:
            self.at(hits[-1])
        else:
            self.problem(tag, "no Undo")
        time.sleep(2)
        self.shot(tag + "-undone")
        self.fact("%s: undone, as before: %s" % (tag, self.order() == before))
        self.open_line(tag)
        self.press(tag, "Sort now")
        time.sleep(7)
        self.open_line(tag)
        self.through(tag + "-again")
        self.fact("%s: sorted for good %s" % (tag, self.order()))
        self.crashes(tag)

    def loops(self, tag):
        self.fact("== rules that contradict each other, a mod between Core and Royalty, from the menu")
        self.lay(BASE + ["armorguy1.fapatches", "automatic.startupimpact", "daemon976.facialanimationplus"])
        self.mods()
        n = [n for n in self.full() if n.get("content-desc") == "More"]
        if n:
            self.at(n[-1])
        self.shot(tag + "-menu")
        self.press(tag, "Load order")
        self.through(tag + "-sheet")
        if self.press(tag, "Sort now"):
            time.sleep(7)
        self.shot(tag + "-sorted")
        self.open_line(tag)
        self.through(tag + "-then")
        self.fact("%s: %s" % (tag, self.order()))
        self.crashes(tag)

    def switches(self, tag):
        self.fact("== switching one on puts it in its place")
        self.lay(BASE + ["check.songs"])
        self.mods()
        n = self.seek(lambda n: n.get("content-desc") == "Garden Gate" and n.get("checkable") == "true")
        if n is None:
            self.problem(tag, "no switch")
            return
        self.at(n)
        time.sleep(3)
        self.fact("%s: %s" % (tag, self.order()))
        self.open_line(tag)
        self.through(tag + "-sheet")
        self.crashes(tag)

    def looks(self, tag):
        for lang, way, font in (("en", "up", "1.0"), ("zh-CN", "up", "1.0"), ("tr", "up", "1.0"), ("en", "wide", "1.0"), ("fr", "wide", "1.3"), ("hu", "up", "2.0")):
            self.lay(WRONG)
            self.look("l", lang, way, font)
            self.up = way == "up"
            self.mods()
            t = "%s-%s-%s" % (tag, lang, way)
            self.shot(t + "-page")
            hits = [n for n in self.full() if re.search(r"(Ladereihenfolge|Порядок загрузки|読み込み順|Latausjärjestys|Load order|Ordre de chargement|Betöltési sorrend|加载顺序|Yükleme sırası) ?[:：]", n.get("text") or "")]
            if not hits:
                self.problem(t, "no line: %s" % self.texts())
                continue
            self.at(hits[-1])
            self.through(t + "-sheet", 3)
        self.up = True
        self.look("l", "en", "up", "1.0")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "m", False, 23, "1080x2340", 420
c = Order(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
