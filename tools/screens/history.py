#!/usr/bin/env python3
"""One-off check: "Mod history" (PR "mod-history"), with made-up mods.

--steps: do                        real changes, one after another, and what the file, the sheet and the reports say
         looks=<lang:way:font,..>  the sheet, the empty sheet, the form's "What gets sent" and the crash card
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "other.py"), encoding="utf-8").read().split("\nap = argparse")[0], "other.py", "exec"))
import json
import check

FILE = GAME + "/.rd_mod_history.json"
DAY = 86400000
NAMES = ["Colony Songs", "Garden Gate", "Soft Lights for Expanded Workshop Furniture and Decorations", "Moss Lamps", "Garden Fences",
         "Wooden Walkways", "Quiet Nights", "Better Barn Doors"]


def line(day, name, before, after, ws="", n=0):
    return {"t": day, "i": "check." + re.sub(r"\W", "", name).lower(), "n": name, **({"w": ws} if ws else {}),
            **({"a": before} if before else {}), **({"b": after} if after else {})}


class History(Other):
    def book(self):
        t = self.app("cat %s 2>/dev/null" % FILE, check=False)
        try:
            return json.loads(t)
        except ValueError:
            return None

    def put_book(self, book):
        self.app("cat > " + FILE, stdin=json.dumps(book, ensure_ascii=False).encode("utf-8"))

    def says(self, tag):
        b = self.book()
        if b is None:
            self.problem(tag, "no history file"); return
        self.fact("%s: now %s" % (tag, {k: v["s"] for k, v in b["now"].items()}))
        self.fact("%s: log %s" % (tag, [(l["n"], l.get("a", "-"), l.get("b", "-"), l.get("w", "")) for l in b["log"]]))

    def files(self, files):
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "more.tar")
            with tarfile.open(p, "w", format=tarfile.USTAR_FORMAT) as tar:
                for n, data in files.items():
                    data = data.encode("utf-8")
                    t = tarfile.TarInfo(GAME + "/" + n)
                    t.size, t.mode, t.mtime = len(data), 0o600, 1760000000
                    tar.addfile(t, io.BytesIO(data))
            self.adb("push", p, "/data/local/tmp/more.tar")
        self.sh("chmod 644 /data/local/tmp/more.tar")
        self.app("tar xf /data/local/tmp/more.tar")

    def on(self, ids):
        x = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModsConfigData>\n<version>1.7.5041 rev1</version>\n<activeMods>\n"
             + "".join("<li>%s</li>\n" % m for m in ids) + "</activeMods>\n<knownExpansions>\n<li>ludeon.rimworld.royalty</li>\n"
             "<li>ludeon.rimworld.biotech</li>\n</knownExpansions>\n</ModsConfigData>\n")
        self.app("f=$(ls %s/ModsConfig.xml); cat > \"$f\"" % CONF, stdin=x.encode())

    def page(self, label):
        """The Mods page, and time for the look it takes."""
        self.start()
        ok = self.audit(label, ["--es", "page", "mods"], "PremiumActivity", "mods")
        time.sleep(4)
        return ok

    def sheet(self, label):
        self.audit(label + "-more", ["--es", "press", "pd_more"], "PremiumActivity", "menu")
        self.audit(label + "-tapped", ["--es", "press", "pd_mh_title"], "PremiumActivity", "sheet")
        time.sleep(2)
        if not self.sheets():
            self.problem(label, "no sheet came")
        self.audit(label, [], "PremiumActivity", "sheet")

    def through(self, label, times=4):
        last = None
        for n in range(times):
            self.sh("am broadcast -a %s -p %s --ei scroll %d" % (check.ACTION, PKG, n)); time.sleep(1.8)
            last = self.shot("%s-%d" % (label, n + 1), last)
            if not last:
                break

    def form(self, label):
        self.start()
        self.audit(label + "-form", ["--es", "open", "ReportActivity", *check.GAME, "--es", "what", "'A made-up report from a check'"], "ReportActivity", "form")
        time.sleep(1)
        self.audit(label + "-sent", ["--es", "press", "pd_rp_info"], "ReportActivity", "form")
        time.sleep(5)
        self.audit(label + "-names", ["--es", "press", "pd_rpi_mod_history"], "ReportActivity", "form")
        time.sleep(1)
        self.sh("am broadcast -a %s -p %s --ei scroll 3" % (check.ACTION, PKG)); time.sleep(2)
        self.audit(label + "-open", [], "ReportActivity", "form")
        self.shot(label + "-form")

    def queued(self, label):
        for _ in range(20):
            time.sleep(2)
            d = self.app("ls -t files/report-queue 2>/dev/null", check=False).split()
            if d and "report.json" in self.app("ls files/report-queue/" + d[0], check=False):
                break
        else:
            self.problem(label, "no report in the queue"); return
        time.sleep(4)
        r = json.loads(self.app("cat files/report-queue/%s/report.json" % d[0]))
        self.fact("%s kind %s modHistory %s" % (label, r.get("kind", "bug"), json.dumps(r.get("modHistory"), ensure_ascii=False)))
        self.app("cp files/report-queue/%s/logs.zip cache/l.zip 2>/dev/null; cd cache && unzip -o -q l.zip report.txt 2>/dev/null" % d[0], check=False)
        t = self.app("cat cache/report.txt 2>/dev/null; rm -f cache/report.txt cache/l.zip", check=False)
        self.fact("%s report.txt: %s" % (label, [l for l in t.split("\n") if l.startswith("Mod log")]))
        self.app("rm -rf files/report-queue/*", check=False)

    def do(self):
        self.fact("== first look")
        self.page("1-page")
        self.says("1")
        self.sheet("1-empty"); self.shot("1-empty")
        self.stop()
        self.page("1b-page"); self.says("1b nothing changed")
        self.stop()

        self.fact("== added (one from the Workshop), removed, new game build, new version, switched on and off")
        self.files({"Mods/Songs/About/About.xml": about("Colony Songs", "check.songs"),
                    "Mods/Gate/About/About.xml": about("Garden Gate", "check.gate"), "Mods/Gate/About/PublishedFileId.txt": "1718190143",
                    "Mods/Gate/.rimdroid_workshop": "id=1718190143\nmanifest=111\n",
                    "Mods/ShortName/About/About.xml": about("Lamps", "check.lamps", extra="<modVersion>1.2</modVersion>\n"),
                    "Version.txt": "1.7.5050 rev1"})
        self.app("rm -rf %s/Mods/Needs" % GAME)
        self.on([m for m in BASE if m != "check.furniture"] + ["check.songs"])
        self.page("2-page"); self.says("2")
        self.sheet("2-sheet"); self.through("2-sheet", 2)
        self.stop()

        self.fact("== back on, the version from none to 1.2 says nothing, 1.2 to 1.3 does; Workshop version 111 to 222")
        self.files({"Mods/ShortName/About/About.xml": about("Lamps", "check.lamps", extra="<modVersion>1.3</modVersion>\n"),
                    "Mods/Gate/.rimdroid_workshop": "id=1718190143\nmanifest=222\n"})
        self.on(BASE + ["check.songs"])
        self.page("3-page"); self.says("3 same day: one line per mod")
        self.stop()

        self.fact("== three days later: seven at once, Garden Gate updated and Colony Songs gone")
        b = self.book()
        for l in b["log"]:
            l["t"] -= 3 * DAY
        self.put_book(b)
        self.files({**{"Mods/Many%d/About/About.xml" % n: about(x, "check.many%d" % n) for n, x in enumerate(NAMES[2:])},
                    "Mods/Gate/.rimdroid_workshop": "id=1718190143\nmanifest=333\n"})
        self.app("rm -rf %s/Mods/Songs" % GAME)
        self.on(BASE)
        self.page("4-page"); self.says("4")
        self.sheet("4-sheet"); self.through("4-sheet", 3)
        self.sh("am broadcast -a %s -p %s --ei scroll 0" % (check.ACTION, PKG)); time.sleep(2)
        many = [n for n in self.full() if re.search(r"[ \u00a0]and[ \u00a0]\d+[ \u00a0]more\. ", n.get("content-desc") or "")]
        self.fact("many-row: %s" % [n.get("content-desc") for n in many])
        if many:
            self.at(many[0]); self.audit("4-opened", [], "PremiumActivity", "sheet"); self.through("4-opened", 2)
            self.fact("opened: %s" % [n.get("content-desc") for n in self.full() if n.get("content-desc")])
        else:
            self.problem("4", "no row for many")
        gate = [n for n in self.full() if (n.get("content-desc") or "").startswith("Garden Gate")]
        if gate:
            self.at(gate[0]); time.sleep(6); self.shot("4-workshop")
            self.fact("a tap on Garden Gate opens %s" % self.front())
        else:
            self.problem("4", "no Garden Gate in %s" % self.texts())
        self.stop()
        self.crashes("4")

        self.fact("== a game that is half there says nothing")
        self.app("mv %s/Data/Core %s/Data/CoreX" % (GAME, GAME))
        n = len(self.book()["log"])
        self.start(wait=10); self.stop()
        self.app("mv %s/Data/CoreX %s/Data/Core" % (GAME, GAME))
        self.fact("lines before and after: %d %d" % (n, len(self.book()["log"])))

        self.fact("== reports")
        self.form("5")
        self.audit("5-send", ["--es", "press", "pd_rp_send"], "", "form")
        self.queued("bug report")
        self.prefs(pd_crash_open_instance="RimWorld", pd_crash_open_at=int(self.sh("date +%s")) * 1000, pd_crash_open_cause="NATIVE")
        self.start(wait=9)
        self.shot("5-crash-card")
        self.audit("5-crash", ["--es", "press", "pd_crash_not_now"], "PremiumActivity", "crash card")
        self.queued("crash report")
        self.prefs(pd_crash_open_instance=None, pd_crash_open_at=None, pd_crash_open_cause=None)
        self.stop()
        self.app("echo broken > " + FILE)
        self.page("6-page"); self.says("6 an unreadable file starts anew")
        self.crashes("6")

    def filled(self, book):
        """Four days of everything, on top of what is really there."""
        now = int(self.sh("date +%s")) * 1000
        old = now - 9 * DAY
        book["log"] = (
            [line(old - n, x, "", "1s1", "17181901%02d" % n) for n, x in enumerate(NAMES)]
            + [line(now - 3 * DAY, "RimWorld", "1g1.7.5041", "1g1.7.5050"), line(now - 3 * DAY, "Lamps", "1", "0"),
               line(now - 3 * DAY, "Garden Gate", "1s1", "", "1718190143"),
               line(now - DAY, "Garden Gate", "", "1s2", "1718190143"), line(now - DAY, "Colony Songs", "0", "1")]
            + [line(now - DAY, x, "1s1", "1s2", "17181902%02d" % n) for n, x in enumerate(NAMES[2:])]
            + [line(now, NAMES[2], "", "1s1", "1718190143"), line(now, "Moss Lamps", "1", ""), line(now, "Quiet Nights", "1", "0")])
        self.put_book(book)

    def looks(self, what):
        book = None
        for spec in what.split(","):
            lang, way, font = spec.split(":")
            t = "%s-%s-%s" % (lang, way, font)
            self.look("h", lang, way, font)
            self.app("rm -f " + FILE, check=False)
            self.page(t + "-page")
            book = self.book()
            if book is None:
                self.problem(t, "no history file"); continue
            self.sheet(t + "-none"); self.shot(t + "-none")
            self.stop()
            self.filled(book)
            self.page(t + "-page2")
            self.audit(t + "-menu", ["--es", "press", "pd_more"], "PremiumActivity", "menu"); self.shot(t + "-menu")
            self.audit(t + "-tapped", ["--es", "press", "pd_mh_title"], "PremiumActivity", "sheet"); time.sleep(2)
            self.audit(t + "-sheet", [], "PremiumActivity", "sheet")
            self.through(t + "-sheet", 5 if way == "wide" else 3)
            self.stop()
            self.form(t)
            self.prefs(pd_crash_open_instance="RimWorld", pd_crash_open_at=int(self.sh("date +%s")) * 1000, pd_crash_open_cause="NATIVE")
            self.start(wait=9)
            self.audit(t + "-crash", [], "PremiumActivity", "crash card"); self.shot(t + "-crash")
            self.prefs(pd_crash_open_instance=None, pd_crash_open_at=None, pd_crash_open_cause=None)
            self.crashes(t)

    def run(self):
        self.prepare()
        self.new_phone(); self.start(wait=8); self.stop(); self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_played_mods_told=True)
        for s in self.a.steps.split(";"):
            if s == "do":
                self.do()
            else:
                self.looks(s.split("=")[1])
        d = os.path.join(self.a.out, "text")
        for f in sorted(os.listdir(d)):
            if "-page" in f:   # the Mods page itself is checked elsewhere
                continue
            for l in open(os.path.join(d, f), encoding="utf-8").read().split("\n")[1:]:
                if l.strip() and not l.startswith(("ROW", "OK", "#")):
                    self.facts.append("text %s: %s" % (f, l[:200]))


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "h", False, 40, "1080x2340", 420
c = History(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
