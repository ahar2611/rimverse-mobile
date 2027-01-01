"""Presses buttons on the emulator and looks at what they did. Part of check.py (a pass called "actions").

Each step says ok or what was wrong; it never makes the check red, because a missed tap says little
about the launcher. A step that opens a screen also photographs it.
"""
import base64, html, json, re, time, zlib
import xml.etree.ElementTree as ET

GAME = "files/instances/RimWorld/"
USER = GAME + "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/"
LIST = ["2009463077", "818773962", "~A mod that is only on this phone", "1874644848"]   # two on the Workshop for sure

PHONE_MOD = "ahar2611.rimworldmobileui"


def _result(end, parts, **more):
    return {"session": 1767250000000, "appVersion": "0.4.0-beta.9 (409)", "modVersion": "0.4.27", "gameVersion": "1.7.5041", "preset": "balanced",
            "phoneTest": dict(kind="quick", end=end, loadSec=74, seconds=210, memMaxMb=1410, freeMinMb=820, heatMax=1, pictures={"ok": 11},
                              graphicsErrors=dict(submit=0, present=0, pipeline=0, memory=0, first=0),
                              parts=[dict(part=p, sec=40, fps=f, low=f - 4, stutters=2, workUs=11800) for p, f in parts], **more)}


# Made up, like everything here.
PHONE_RESULTS = {
    "crashed": _result("crash", [("1x", 30)], where="3x"),
    "done": _result("done", [("1x", 58.4), ("3x", 47.1), ("3x far", 31.6)], before=dict(loadSec=92, parts=[
        dict(part=p, sec=40, fps=f) for p, f in (("1x", 55), ("3x", 41), ("3x far", 26))])),
}


class Wrong(Exception):
    pass


class Actions:
    def __init__(self, check, tag):
        self.c, self.tag = check, tag
        self.done = check.presses

    # ---- seeing and touching ----

    def nodes(self):
        for _ in range(4):
            xml = self.c.sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml; rm -f /sdcard/ui.xml", check=False, timeout=60)
            if "<hierarchy" in xml:
                return [n.attrib for n in ET.fromstring(xml[xml.index("<?xml"):]).iter("node")]
            time.sleep(1)
        raise Wrong("the screen's texts could not be read")

    def find(self, text, nodes=None, last=False, whole=True):
        hits = [n for n in (nodes or self.nodes())
                if any((t == text if whole else text in t) for t in (n.get("text", ""), n.get("content-desc", "")))]
        return (hits[-1] if last else hits[0]) if hits else None

    def need(self, text, **kw):
        for _ in range(4):
            n = self.find(text, **kw)
            if n:
                return n
            time.sleep(1.5)
        raise Wrong('"%s" is not on the screen' % text)

    def press(self, node, long=False):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
        x, y = (x1 + x2) // 2, (y1 + y2) // 2
        self.c.sh("input swipe %d %d %d %d 900" % (x, y, x, y) if long else "input tap %d %d" % (x, y))
        time.sleep(2)

    def tap(self, text, **kw):
        self.press(self.need(text, **kw))

    def shot(self, what):
        self.c.shot("%s-do-%s" % (self.tag, what))

    def page(self, name):
        self.c.stop()   # nothing left open from the step before
        self.c.start()
        self.c.sh("am broadcast -a com.rimverse.TEXTFIT -p com.rimverse.mobile --es label go --es page " + name)
        time.sleep(3)

    def want(self, ok, wrong):
        if not ok:
            raise Wrong(wrong)

    # ---- the steps ----

    def presets(self):
        self.page("settings")
        for name, says in (("Balanced", "60 fps and 60 Hz while playing"), ("Smooth", "Up to 120 fps"), ("Battery", "30 fps, 60 Hz screen")):
            self.tap(name)
            self.need(says, whole=False)
            self.shot("preset-" + name.lower())

    def suggests_balanced(self):
        fresh = dict(pd_perf_preset=None, pd_perf_auto_step=None, pd_perf_auto_back=None, pd_perf_auto_offer=True)
        asks = "Your phone can do more"
        self.c.prefs(**fresh)
        self.page("home")
        self.need(asks)
        self.shot("balanced-asks")
        self.tap("Not now")
        self.page("home")
        self.want(not self.find(asks), "it asks again right after Not now")
        self.page("settings")
        self.need("30 fps, 60 Hz screen", whole=False)
        self.c.prefs(**fresh)
        self.page("home")
        self.tap("Switch to Balanced")
        self.shot("balanced-says-so")
        self.page("settings")
        self.need("60 fps and 60 Hz while playing", whole=False)
        self.shot("balanced-on")

    def storage(self):
        app = self.c.app
        app("mkdir -p cache/check; head -c 3000000 /dev/zero > cache/check/filler")
        app('mkdir -p "%sRimDroid/Backups"; cd "%sRimDroid/Backups"; for i in 1 2 3 4 5 6 7 8 9; do '
            'head -c 400000 /dev/zero > "New Tidewater · 2026-01-0$i 10.00.rws"; touch -d "2026-01-0$i 10:00:00" "New Tidewater · 2026-01-0$i 10.00.rws"; done' % (USER, USER))
        count = lambda: int(app('ls "%sRimDroid/Backups" | wc -l' % USER))
        self.page("storage")
        self.shot("storage-before")
        self.tap("Clear")
        self.shot("storage-clear-asks")
        self.tap("Clear", last=True)
        time.sleep(3)
        self.want("filler" not in app("ls -R cache", check=False), "the caches are still there after Clear")
        self.page("storage")
        before = count()
        self.tap("Review")
        self.shot("storage-backups-ask")
        self.tap("Delete", last=True)
        time.sleep(3)
        self.shot("storage-after")
        self.want(0 < count() < before, "backups before Delete: %d, after: %d" % (before, count()))

    def whats_new(self):
        self.c.prefs(pd_wn_version="0.4.0-beta.5", pd_wn_lines="First line of the notes&#10;A second one that is long enough to need more than one row on a phone&#10;A third")
        self.page("home")
        self.need("Got it")
        self.shot("whats-new")
        self.tap("Got it")
        self.want(not self.find("Got it"), "the card is still there after Got it")
        self.page("home")
        self.want(not self.find("Got it"), "the card came back after a restart")

    def shortcuts(self):
        self.page("home")
        said = self.c.sh("dumpsys shortcut com.rimverse.mobile", check=False)
        got = set(re.findall(r"ShortcutInfo \{id=(\w+)", said))
        self.want({"continue", "colonies", "mods"} <= got, "the icon offers only: " + ", ".join(sorted(got)))
        self.c.stop()
        self.c.start(extras="-a com.rimdroid.premium.OPEN_PAGE --es page mods")
        self.need("Paste link")

    def shared_list(self, font):
        code = zlib.compressobj(9, zlib.DEFLATED, -15)
        data = base64.urlsafe_b64encode(code.compress("\n".join(LIST).encode()) + code.flush()).decode().rstrip("=")
        self.c.stop()
        self.c.sh("settings put system font_scale " + font)
        try:
            self.c.sh("am start -W -n com.rimverse.mobile/com.rimdroid.premium.ModListLinkActivity -a android.intent.action.VIEW "
                      "-d 'https://rimverse.app/m#1.%s'" % data, timeout=60)
            # The names come from Steam, whose server answers in one second or in seven: the picture waits for them.
            until = time.time() + 25
            while time.time() < until and not self.find("HugsLib", whole=False):
                time.sleep(1)
            time.sleep(1)
            self.shot("shared-list" + ("" if font == "1.0" else "-largest"))
            self.need("Get these mods")
            if font == "1.0":
                opens = [n for n in self.nodes() if n.get("content-desc", "").startswith("Open ")]
                self.want(opens, "no open button on the rows")
                self.press(opens[0])
                time.sleep(6)
                self.want("WorkshopBrowser" in self.c.front(), "the row's button opened " + (self.c.front() or "nothing"))
                self.shot("shared-list-workshop")
        finally:
            self.c.sh("settings put system font_scale 1.0")

    def largest_text(self):
        self.c.stop()
        self.c.sh("settings put system font_scale 2.0")
        try:
            for p in ("mods", "colonies", "settings"):
                self.page(p)
                self.shot("largest-" + p)
        finally:
            self.c.sh("settings put system font_scale 1.0")

    def save_mods(self):
        self.page("colonies")
        self.tap("extra mods", whole=False)
        time.sleep(1)
        self.want(self.c.sheets(), "no sheet came up")
        self.shot("save-mods")

    def website(self):
        self.page("settings")
        for n in range(1, 8):
            if self.find("Website"):
                break
            self.c.sh("am broadcast -a com.rimverse.TEXTFIT -p com.rimverse.mobile --ei scroll %d" % n)
            time.sleep(2)
        self.c.sh("logcat -c", check=False)
        self.tap("Website")
        said = self.c.sh("logcat -d -s ActivityTaskManager:I", check=False)
        self.want("https://rimverse.app" in said, "Website did not open rimverse.app")

    def widget(self):
        c = self.c
        c.stop()
        w, h = map(int, c.a.size.split("x"))
        for name in ("Colony, wide", "Colony"):
            c.sh("input keyevent KEYCODE_HOME")
            time.sleep(3)
            c.sh("input swipe %d %d %d %d 1200" % (w // 2, h * 6 // 10, w // 2, h * 6 // 10))
            time.sleep(2)
            self.tap("Widgets")
            time.sleep(3)
            for _ in range(12):
                if self.find("Rimverse", whole=False):
                    break
                c.sh("input swipe %d %d %d %d 400" % (w // 2, h * 8 // 10, w // 2, h * 4 // 10))
                time.sleep(1.5)
            self.press(self.need("Rimverse", whole=False))
            for _ in range(4):   # how far one swipe goes differs from run to run
                c.sh("input swipe %d %d %d %d 900" % (w // 2, h * 8 // 10, w // 2, h * 4 // 10))
                time.sleep(2)
                if self.find(name):
                    break
            self.tap(name)
            self.tap("Add", whole=False)
            time.sleep(5)   # the home screen stays on the page where it put the widget
            self.shot("widget-" + ("wide" if "wide" in name else "small"))
            self.need("New Tidewater")
            self.need("Day 61", whole=False)

    def crash_card(self):
        c = self.c
        c.prefs(pd_crash_open_instance="RimWorld", pd_crash_open_at=int(c.sh("date +%s")) * 1000)
        c.start(wait=8)
        self.shot("crash-card-plain")
        self.need("Core mods only")
        self.tap("Not now")
        self.want(not self.find("Core mods only"), "the card stays after Not now")

    def phone_test(self):
        c = self.c
        # As after a first start: our mod is in the game's folder and on.
        mod, mods = GAME + "Mods/RimWorldMobileUI/About", USER + "Config/ModsConfig.xml"
        about = base64.b64encode(b"<ModMetaData><name>Mobile UI</name><packageId>%s</packageId><modVersion>9.9.9</modVersion></ModMetaData>" % PHONE_MOD.encode()).decode()
        c.app('mkdir -p "%s"; echo %s | base64 -d > "%s/About.xml"; sed -i "s#</activeMods>#<li>%s</li></activeMods>#" "%s"' % (mod, about, mod, PHONE_MOD, mods))
        try:
            self.page("settings")
            c.sh("am broadcast -a com.rimverse.TEXTFIT -p com.rimverse.mobile --es label go --es press pd_pt_title")
            time.sleep(3)
            self.need("Quick test", whole=False)
            self.shot("phone-test-asks")
            for name, r in PHONE_RESULTS.items():
                c.prefs(pd_pt_result=html.escape(json.dumps(r)), pd_pt_due=True)
                c.start(wait=8)
                self.need("See what is sent")
                self.shot("phone-test-" + name)
            self.tap("See what is sent")
            self.need("This is everything that is sent", whole=False)
            self.shot("phone-test-sends")
            self.tap("Close")
            n = self.need("Send")
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n["bounds"]))
            c.online(True)
            for i in range(60):
                if "unknown host" not in c.sh("ping -c 1 -W 1 rimverse-bot.vercel.app 2>&1", check=False).lower():
                    break
                time.sleep(2)
            print("PING", i, flush=True)
            time.sleep(3)
            c.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
            for i in range(60):
                said = c.sh("logcat -d -s RimDroid/PhoneTest:I", check=False)
                if "sending:" in said:
                    break
                time.sleep(.5)
            time.sleep(.7)
            self.shot("phone-test-sent")
            print("SAID", i, said[-1500:], flush=True)
            c.online(False)
            self.want("pd_pt_result" not in c.app("cat shared_prefs/*.xml", check=False), "the result is still there after Delete")
        finally:
            c.app('rm -r "%sMods/RimWorldMobileUI"; sed -i "s#<li>%s</li></activeMods>#</activeMods>#" "%s"' % (GAME, PHONE_MOD, mods), check=False)

    def run(self):
        for name, step in (("Test my phone", self.phone_test), ("Battery, Balanced, Smooth", self.presets), ("Home suggests Balanced", self.suggests_balanced),
                           ("Storage clears caches and old backups", self.storage),
                           ("What's new shows once", self.whats_new), ("Icon shortcuts", self.shortcuts),
                           ("Shared mod list", lambda: self.shared_list("1.0")), ("Shared mod list, largest text", lambda: self.shared_list("2.0")),
                           ("Pages at the largest text", self.largest_text), ("A save's missing mods", self.save_mods),
                           ("Website link", self.website), ("Card after a crash", self.crash_card), ("Home screen widget", self.widget)):
            try:
                step()
                said = None
            except Wrong as e:
                said = str(e)
                try:
                    self.shot("wrong-" + re.sub(r"[^a-z]+", "-", name.lower()).strip("-"))
                except Exception:
                    pass
            self.done.append([name, said])
            self.c.say("DO", name, said or "ok")
            self.c.crashes("%s-%s" % (self.tag, re.sub(r"[^a-z]+", "-", name.lower())))
