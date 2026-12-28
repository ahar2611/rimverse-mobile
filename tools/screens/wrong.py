#!/usr/bin/env python3
"""One-off check: the "Works on phone" tag from shared games and "Looks wrong on my phone" (PR 373). Our server can't be reached here.

--steps: page     a mod's Workshop page: the tag, the button, a tap, taken back, what waits to be sent
         mods     the same on the Mods page: the tag and the menu
         looks=<phone:lang:way:font,..>  the Workshop page in more shapes and languages
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "history.py"), encoding="utf-8").read().split("\nap = argparse")[0], "history.py", "exec"))
import html
MOD = check.MOD
PLAYED = ["2023507013", "836308268", "1508850027", "761421485", "1874644848", "818773962"]
ITEM = ["--es", "open", "WorkshopBrowser", *check.GAME, "--el", "item", MOD]


class Wrong(History):
    lang = "en"

    def want(self, ok, what):
        self.fact(("ok   " if ok else "FAIL ") + what)

    def w(self, name):
        for d in ({"en": "values", "id": "values-in"}.get(self.lang, "values-" + self.lang.replace("-", "-r")), "values"):
            for f in sorted(os.listdir(os.path.join(check.RES, d))):
                if f.startswith("strings"):
                    m = re.search(r'<string name="%s"[^>]*>(.*?)</string>' % name, open(os.path.join(check.RES, d, f), encoding="utf-8").read(), re.S)
                    if m:
                        return html.unescape(m[1]).replace("\\'", "'").replace('\\"', '"')

    def put(self, here, tags, told=None, waiting=None):
        """Which mods this phone has run, and what the server's list says."""
        self.stop()
        self.prefs(pd_mods_run_here=None, pd_looks_wrong=None, pd_looks_wrong_waiting=None)
        xml = self.app("cat " + check.PREFS, check=False)
        for name, items in (("pd_mods_run_here", here), ("pd_looks_wrong", told), ("pd_looks_wrong_waiting", waiting)):
            if items:
                xml = xml.replace("</map>", '    <set name="%s">\n%s    </set>\n</map>' % (name, "".join("        <string>%s</string>\n" % i for i in items)))
        self.app("cat > " + check.PREFS, stdin=xml.encode("utf-8"))
        now = int(self.sh("date +%s").strip()) * 1000
        self.app("cat > files/phone-votes.json", stdin=json.dumps({"fetchedAt": now, "mods": {k: {"tag": v} for k, v in tags.items()}}).encode())

    def kept(self, name):
        time.sleep(1.5)
        m = re.search(r'<set name="%s">(.*?)</set>' % name, self.app("cat " + check.PREFS, check=False), re.S)
        return re.findall(r"<string>(.*?)</string>", m[1]) if m else []

    def item(self, tag):
        self.start()
        ok = self.audit(tag, ITEM, "WorkshopBrowser", "workshop-mod")
        time.sleep(9)
        return ok

    def of_page(self):
        """Only the mod's own page: the Workshop's list lies under it, with tags of its own."""
        t = self.texts()
        if "Vanilla Furniture Expanded" in t:
            t = t[len(t) - 1 - t[::-1].index("Vanilla Furniture Expanded"):]
        return t[:t.index("Workshop")] if "Workshop" in t else t

    def high(self, name):
        """How high the button with these words stands."""
        return [int(re.findall(r"-?\d+", n.get("bounds"))[1]) for n in self.full() if n.get("text") == name][-1:]

    def whole(self, tag, name):
        """The button stands on the page with both ends: as far in as the title above it, or further."""
        ns = [n for n in self.full() if n.get("text")]
        x = [int(re.findall(r"-?\d+", n.get("bounds"))[0]) for n in ns if n.get("text") == "Vanilla Furniture Expanded"][-1:]
        b = [int(re.findall(r"-?\d+", n.get("bounds"))[0]) for n in ns if n.get("text") == name][-1:]
        self.want(bool(x and b) and b[0] >= x[0], "%s: the title starts at %s, the button at %s" % (tag, x, b))

    def has(self, tag, *want, no=()):
        t = self.of_page()
        for x in want:
            self.want(x in t, "%s: %r is there%s" % (tag, x, "" if x in t else ", only %s" % t))
        for x in no:
            self.want(x not in t, "%s: %r is not there" % (tag, x))

    def first(self):
        self.new_phone(); self.start(wait=8); self.stop(); self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_played_mods_told=True, pd_low_memory_try=True, pd_share_device_results=False, pd_data_ask=False)

    def on_page(self):
        WORKS, TELL, BACK, NONE = self.w("pd_votes_works_checked"), self.w("pd_lw_tell"), self.w("pd_lw_back"), self.w("pd_wb_untested")
        self.first()
        self.fact("== a mod this phone never ran: the tag, no button")
        self.put([], {MOD: "works"}); self.item("1-other"); self.has("1", WORKS, no=(TELL, BACK)); self.shot("1-other")
        self.fact("== a mod this phone has run")
        self.put([MOD], {MOD: "works"}); self.item("2-page"); self.has("2", WORKS, TELL); self.whole("2", TELL); self.shot("2-page")
        at = self.high(TELL)
        self.press("2", TELL); self.shot("2-told"); self.has("2 told", BACK, no=(TELL, WORKS))
        self.want(at and self.high(BACK) == at, "2: the button stays where it was: %s, then %s" % (at, self.high(BACK)))
        told, waits = self.kept("pd_looks_wrong"), self.kept("pd_looks_wrong_waiting")
        self.want(len(told) == 1 and told[0].startswith(MOD + "@") and waits == told, "2: kept %s, waits %s" % (told, waits))
        self.item("2-again"); self.has("2 opened again", BACK, no=(WORKS,)); self.shot("2-again")
        self.want(self.high(BACK) == at, "2 opened again: the button is where it was: %s" % self.high(BACK))
        self.press("2", BACK); self.shot("2-back"); self.has("2 taken back", TELL, WORKS)
        self.want(self.high(TELL) == at, "2 taken back: the button is where it was: %s" % self.high(TELL))
        self.want(self.kept("pd_looks_wrong") == [] and len(self.kept("pd_looks_wrong_waiting")) == 1, "2: nothing kept, the taking back still waits: %s %s" % (self.kept("pd_looks_wrong"), self.kept("pd_looks_wrong_waiting")))
        self.item("2-last"); self.has("2 at the end", WORKS, TELL)
        self.fact("== many taps at once")
        hit = [n for n in self.full() if n.get("text") == TELL]
        if hit:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", hit[0].get("bounds")))
            self.want(y2 - y1 >= 44 * self.a.density // 160 - 1, "the button is %d px high" % (y2 - y1))
            self.sh("; ".join(["input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2)] * 5)); time.sleep(2)
            self.has("five taps", BACK)
        self.fact("== somebody's report is being checked, and one of long ago")
        self.put([MOD], {MOD: "hold"}); self.item("3-hold"); self.has("3", TELL, no=(WORKS, NONE)); self.shot("3-hold")
        at = self.high(TELL); self.press("3", TELL); self.has("3 told", BACK, no=(TELL, WORKS, NONE))
        self.want(at and self.high(BACK) == at, "3: the button stays where it was: %s, then %s" % (at, self.high(BACK)))
        day = int(self.sh("date +%s").strip()) // 86400
        self.put([MOD], {MOD: "works"}, told=["%s@%d" % (MOD, day - 14)], waiting=["%s@%d" % (MOD, day - 14)])
        self.item("4-old"); self.has("4 two weeks later", WORKS, TELL)
        self.fact("== nothing known about it")
        self.put([MOD], {}); self.item("5-none"); self.has("5", NONE, TELL, no=(WORKS,)); self.shot("5-none")
        self.fact("== the list")
        self.put([MOD], {k: "works" for k in [MOD] + PLAYED}); self.start()
        self.audit("6-list", ["--es", "open", "WorkshopBrowser", *check.GAME], "WorkshopBrowser", "workshop"); time.sleep(9); self.shot("6-list")
        self.fact("6: %s times %r" % (self.texts().count(WORKS), WORKS))
        self.audit("6-filters", ["--es", "press", "pd_wb_filters"], "WorkshopBrowser", "filters"); self.shot("6-filters")
        self.fact("6 filters: %s" % self.texts())
        said = [l for l in check.logcat().decode("utf-8", "replace").split("\n") if "RimDroid/LooksWrong" in l]
        self.want(not said, "no answer of a server in the log: %s" % said[-3:])
        self.crashes("page")

    def on_mods(self):
        WORKS, TELL, BACK = self.w("pd_votes_works_checked"), self.w("pd_lw_tell"), self.w("pd_lw_back")
        self.first()
        self.files({"Mods/Setsongs/About/About.xml": about("Colony Songs", "check.songs"), "Mods/Setsongs/About/PublishedFileId.txt": MOD,
                    "Mods/Setgate/About/About.xml": about("Garden Gate", "check.gate"), "Mods/Setgate/About/PublishedFileId.txt": PLAYED[0],
                    "Mods/Setmoss/About/About.xml": about("Moss Lamps", "check.moss")})
        self.on(BASE + ["check.songs", "check.gate", "check.moss"])
        self.put([MOD], {MOD: "works", PLAYED[0]: "works"})
        self.page("1-mods"); self.shot("1-mods"); self.fact("1: %s times %r" % (self.texts().count(WORKS), WORKS))
        self.press("1", "Colony Songs", hold=True); self.shot("1-menu"); self.has("1 menu", TELL)
        self.press("1", TELL); self.shot("1-told")
        self.want(len(self.kept("pd_looks_wrong_waiting")) == 1, "1: it waits to be sent")
        time.sleep(4); self.shot("1-after"); n = self.texts().count(WORKS); self.want(n == 1, "1 after: %s times %r" % (n, WORKS))
        self.press("1", "Colony Songs", hold=True); self.shot("1-menu-again"); self.has("1 menu again", BACK, no=(TELL,))
        self.press("1", BACK); time.sleep(3); n = self.texts().count(WORKS); self.want(n == 2, "1 taken back: %s times %r" % (n, WORKS))
        for other in ("Garden Gate", "Moss Lamps"):
            if other == "Moss Lamps":
                self.sh("input swipe 500 1350 500 850 600"); time.sleep(2)
            self.press("2", other, hold=True); self.has("2 " + other, no=(TELL, BACK)); self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        self.crashes("mods")

    def looks(self, what):
        self.first()
        for n, one in enumerate(what.split(",")):
            phone, self.lang, way, font = one.split(":")
            self.a.size, self.a.density = {"big": ("1080x2340", 420), "small": ("720x1520", 320)}[phone]
            tag = "%s-%s-%s-%s" % (phone, self.lang, way, font)
            self.look(tag, self.lang, way, font)
            self.put([MOD], {MOD: "works"})
            if self.item(tag):
                self.audit(tag, [], "WorkshopBrowser", "workshop-mod"); self.shot(tag)
                self.audit(tag + "-told", ["--es", "press", "pd_lw_tell"], "WorkshopBrowser", "workshop-mod"); self.shot(tag + "-told")
            self.crashes(tag)

    def run(self):
        self.prepare()
        for s in self.a.steps.split(";"):
            name, _, what = s.partition("=")
            self.say("== " + s)
            if name != "looks":
                self.look(name, "en", "up", "1.0")
            {"page": self.on_page, "mods": self.on_mods, "looks": lambda: self.looks(what)}[name]()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "h", False, 50, "1080x2340", 420
c = Wrong(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    f.write(check.logcat())
