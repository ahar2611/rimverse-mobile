#!/usr/bin/env python3
"""One-off check of "Fix and play": a save whose mods are not all on the phone, with real public Workshop mods.

--steps: names separated by ";" (looks=lang:way:font,...)"""
import argparse, io, os, re, sys, tarfile, tempfile, time
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG, RES
from gog_words import words
import fakecloud, fakegog

GAME = "files/instances/RimWorld"
USER = GAME + "/unity3d/Ludeon Studios/RimWorld by Ludeon Studios"
# key: package, name, Workshop id as the save has it
MODS = {
    "harmony": ("brrainz.harmony", "Harmony", 2009463077), "core": ("ludeon.rimworld", "Core", 0),
    "royalty": ("ludeon.rimworld.royalty", "Royalty", 0), "lamps": ("check.lamps", "Lamps", 0),
    "hud": ("jaxe.rimhud", "RimHUD", 1508850027), "editor": ("void.charactereditor", "Character Editor", 1874644848),
    "dubs": ("dubwise.dubsbadhygiene", "Dubs Bad Hygiene", 836308268),
    "hugs": ("unlimitedhugs.hugslib", "HugsLib", 0),   # the save doesn't know its Workshop id
    "gone": ("check.gone", "Taken Down Furniture and Decorations", 1207658691),
    "odyssey": ("ludeon.rimworld.odyssey", "Odyssey", 0),
}
COLONY = "Lantern Reach"
STEAM = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"account\">somebody</string>\n    <string name=\"token\">made-up</string>\n</map>\n"


class Fix(Check):
    facts = []
    lang = "en"
    bare = False   # a phone that never started the game: no Harmony yet

    def fact(self, ok, what):
        self.facts.append(("ok   " if ok else "FAIL ") + what)
        self.say(self.facts[-1])

    def note(self, what):
        self.facts.append("     " + what)
        self.say(self.facts[-1])

    # ---- the screen ----

    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return [(n.get("text") or n.get("content-desc") or "", n.get("bounds")) for n in ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node")]
        except ET.ParseError:
            return []

    def texts(self):
        return [t for t, _ in self.nodes() if t]

    def w(self, name):
        return words(RES, self.lang).get(name, name)

    def sees(self, *names):
        there = self.texts()
        return [n for n in names if any(t == self.w(n) or ("%" in self.w(n) and t.startswith(self.w(n).split("%")[0]) and self.w(n).split("%")[0]) for t in there)]

    def wait_for(self, look, seconds, every=1.0):
        end = time.time() + seconds
        while time.time() < end:
            got = look()
            if got:
                return got
            time.sleep(every)
        return None

    def tap(self, text, wait=2.0, seconds=15):
        hit = self.wait_for(lambda: [b for t, b in self.nodes() if t.strip() == text], seconds)
        if not hit:
            self.fact(False, "not on the screen: %s, but %s" % (text, self.texts()))
            return False
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", hit[-1]))
        self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
        time.sleep(wait)
        return True

    def push(self, name, wait=2.0):
        """Presses our button with that text, in any language."""
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es press %s" % (PKG, name))
        time.sleep(wait)

    # ---- the phone ----

    def save_xml(self, mods, day=33, name=COLONY):
        li = lambda i: "".join("<li>%s</li>" % (MODS[m][i],) for m in mods)
        return ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<savegame>\n<meta>\n<gameVersion>1.7.5041 rev1</gameVersion>\n<modIds>%s</modIds>\n"
               "<modSteamIds>%s</modSteamIds>\n<modNames>%s</modNames>\n</meta>\n<game>\n<tickManager>\n<ticksGame>%d</ticksGame>\n</tickManager>\n"
               "<storyteller>\n<def>PhoebeChillax</def>\n</storyteller>\n<allFactions>\n<li>\n<def>PlayerColony</def>\n<name>%s</name>\n</li>\n</allFactions>\n</game>\n</savegame>\n"
               % (li(0), li(2), li(1), day * 60000, name)).encode()

    def put(self, mods):
        """Our save with these mods, in place of whatever was there; the phone has Harmony, Core, Royalty, Biotech, Lamps, Furniture."""
        self.stop()
        self.app("rm -rf %s/Mods/1* %s/Mods/8*" % (GAME, GAME), check=False)
        self.stand_in()
        xml = self.save_xml(mods, name=self.colony)
        now = int(self.sh("date +%s"))
        put = [(USER + "/Saves/Check Save.rws", xml), (USER + "/RimDroid/SaveInfo/Check Save.properties", b"colonists=4\n")]
        if self.bare:
            self.app("rm -rf %s/Mods/Harmony" % GAME, check=False)
        else:
            put.append((GAME + "/Mods/Harmony/About/About.xml", b"<ModMetaData><packageId>brrainz.harmony</packageId><name>Harmony</name><modVersion>1.0.0.0</modVersion></ModMetaData>\n"))
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "s.tar")
            with tarfile.open(p, "w", format=tarfile.USTAR_FORMAT) as tar:
                for n, data in put:
                    t = tarfile.TarInfo(n)
                    t.size, t.mode, t.mtime = len(data), 0o600, now - 86400
                    tar.addfile(t, io.BytesIO(data))
            self.adb("push", p, "/data/local/tmp/s.tar")
        self.sh("chmod 644 /data/local/tmp/s.tar")
        self.app("tar xf /data/local/tmp/s.tar")
        if self.never:
            self.app("rm -f '%s/Config/ModsConfig.xml' %s/.rd_modsconfig_good.xml" % (USER, GAME), check=False)

    never = False
    colony = COLONY

    def phone(self, mods, **more):
        self.new_phone()
        self.start(wait=6)
        self.put(mods)
        self.prefs(**{**dict(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_low_memory_try=True), **more})
        self.sh("logcat -c", check=False)
        self.missing = len([m for m in mods if m not in ("harmony", "core", "royalty", "lamps")])

    def chip(self):
        x = open(os.path.join(RES, "values", "strings.xml"), encoding="utf-8").read()
        d = {"en": "values", "id": "values-in"}.get(self.lang, "values-" + self.lang.replace("-", "-r"))
        for f in sorted(os.listdir(os.path.join(RES, d))):
            if f.startswith("strings"):
                x += open(os.path.join(RES, d, f), encoding="utf-8").read()
        out = []
        for block in re.findall(r'<plurals name="pd_mf_missing">(.*?)</plurals>', x, re.S):
            out += [t.replace("%1$d", str(self.missing)).replace("\\'", "'") for t in re.findall(r"<item[^>]*>(.*?)</item>", block)]
        return out

    def sheet(self, wait=5):
        self.start(wait=wait)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label go --es page colonies" % PKG)
        time.sleep(4)
        want = self.chip()
        hit = self.wait_for(lambda: [t for t in self.texts() if t in want], 20)
        if not hit:
            self.fact(False, "no warning on the save: %s, wanted %s" % (self.texts(), want))
            self.shot("nochip-%d" % len(self.shots))
            return False
        return self.tap(hit[0], 3)

    def speed(self, kbit):
        self.adb("emu", "network", "speed", kbit and "%d:%d" % (kbit, kbit) or "full", check=False)

    # ---- what came of it ----

    def film(self, tag):
        self.filming = tag
        self.sh("rm -f /sdcard/f.mp4; nohup screenrecord --bit-rate 3000000 --time-limit 100 /sdcard/f.mp4 > /dev/null 2>&1 &", check=False)

    def cut_film(self):
        self.sh("pkill -INT screenrecord", check=False)
        time.sleep(3)
        self.adb("pull", "/sdcard/f.mp4", os.path.join(self.a.out, self.filming + ".mp4"), check=False)

    def started(self, seconds):
        """Waits for the game's own start; the line it wrote, or None."""
        return self.wait_for(lambda: re.findall(r"opens a save by itself.*", self.sh("logcat -d -v brief", check=False)), seconds)

    def on(self):
        x = self.app("cat '%s/Config/ModsConfig.xml'" % USER, check=False)
        return re.findall(r"<li>(.*?)</li>", x.split("<knownExpansions>")[0])

    def there(self):
        return self.app("grep -h ^id %s/Mods/*/.rimdroid_workshop" % GAME, check=False).split()

    def opened(self, tag, mods, seconds=120):
        got = self.started(seconds)
        self.fact(bool(got) and "sorted out" in got[0], "%s: the game starts by itself with that save, and knows its mods are settled: %s" % (tag, got))
        want = [MODS[m][0] for m in mods]
        on = self.on()
        self.fact([m for m in on if m in want] == want, "%s: on, in the save's order: %s" % (tag, on))
        self.fact("check.furniture" not in on, "%s: what the save didn't use is off" % tag)

    def stays(self, tag, seconds=12):
        got = self.started(seconds)
        self.fact(not got, "%s: the game does not start by itself: %s" % (tag, got))

    # ---- the steps ----

    def fix(self):
        """The whole way: one with its id, one only by name, one big."""
        mods = ["harmony", "core", "royalty", "hugs", "hud", "editor", "lamps"]
        self.phone(mods)
        if not self.sheet():
            return
        self.shot("fix-1-sheet")
        self.note("sheet: %s" % self.texts())
        self.film("fix")
        self.speed(6000)
        self.push("pd_mf_fix", 1)
        self.shot("fix-2-tapped")
        got = self.wait_for(lambda: self.sees("pd_mf_getting"), 40, 0.5)
        self.shot("fix-3-getting")
        self.note("getting: %s" % self.texts())
        self.fact(bool(got), "it says that the mods are coming")
        time.sleep(2)
        if not self.started(0.1):
            try:
                self.shot("fix-4-getting")
            except RuntimeError as e:
                self.note("the game was quicker: %s" % e)
        self.speed(0)
        self.opened("fix", mods)
        self.fact(sorted(self.there()) == sorted(["id=818773962", "id=1508850027", "id=1874644848"]), "the three are there: %s" % self.there())
        time.sleep(2)
        self.cut_film()
        self.crashes("fix")
        # Nothing missing any more: the same save has no warning, and a tap on it names the right colony.
        self.sh("logcat -c", check=False)

    def first(self):
        """The same on a phone that never started the game, with saves from the PC."""
        self.bare = True
        try:
            self.fix()
        finally:
            self.bare = False

    # ---- the Mobile UI mod's own updates (PR 384) ----

    def modpref(self, key):
        m = re.search(r'name="%s"(?: value="([^"]*)"|>(.*?)</set>)' % key, self.app("cat shared_prefs/rd_mobileui.xml", check=False), re.S)
        return m and (m[1] or " ".join(re.findall(r"<string>(.*?)</string>", m[2] or "")))

    def channel(self):
        """No connection when the app opens: the job looks for a newer mod once there is one."""
        self.online(False)
        self.new_phone()
        self.start(wait=8)
        self.fact(self.modpref("checkedAt") is None, "no connection: not looked yet")
        job = lambda: self.sh("cmd jobscheduler get-job-state %s 1380974593 2>&1" % PKG, check=False).strip()
        said = job()
        self.fact("waiting" in said, "a job waits for the network: %s" % said)
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(2)
        self.online(True)
        t0 = time.time()
        got = self.wait_for(lambda: self.modpref("checkedAt"), 120, 3)
        if not got:
            self.note("not by itself in 120 s, so by hand: %s" % self.sh("cmd jobscheduler run -f %s 1380974593" % PKG, check=False))
            got = self.wait_for(lambda: self.modpref("checkedAt"), 40, 2)
        self.fact(bool(got), "looked at the channel with the app in the background, after %d s: %s" % (time.time() - t0, got))
        time.sleep(3)
        said = job()
        self.fact("unknown" in said.lower() or "not found" in said.lower() or not said, "the job is done: %s" % said)
        self.note("the log: %s" % [l[-160:] for l in self.sh("logcat -d -v brief", check=False).split("\n") if "Mobile UI" in l][:4])
        self.crashes("channel")

    def newer(self):
        """A downloaded mod that never started, newer than the APK's."""
        d = "files/mobileui/cur"
        self.app("mkdir -p %s/RimWorldMobileUI/About %s/RimWorldMobileUI/Assemblies" % (d, d))
        self.app("echo mod-0.4.99@abcdef1 > %s/stamp.txt" % d)
        self.app("echo '<ModMetaData><packageId>ahar2611.rimworldmobileui</packageId><name>Mobile UI</name></ModMetaData>' > %s/RimWorldMobileUI/About/About.xml" % d)
        self.app("echo x > %s/RimWorldMobileUI/Assemblies/RimWorldMobileUI.dll" % d)

    def play(self, tag, log):
        """One start of the made-up game, which ends at once. log: what the start before it left in the game's log."""
        self.stop()
        if log is not None:
            self.app("mkdir -p '%s/Logs'; printf '=== Waylith log ===\\nVersion:   1.7.5028.893\\n%s\\n' > '%s/Logs/Player.log'" % (USER, log, USER))
        self.sh("logcat -c", check=False)
        self.start(wait=6)
        if self.sees("pd_crash_not_now"):
            self.tap(self.w("pd_crash_not_now"), 2)
        self.tap("Play", 1)
        ran = self.wait_for(lambda: "runtime starts" in self.sh("logcat -d -v brief", check=False), 40)
        time.sleep(5)
        self.fact(bool(ran), "%s: the game was started" % tag)
        return self.app("cat files/mobileui/cur/tries.txt", check=False).strip()

    def tries(self):
        line = "2026-12-28 19:46:20.342  INFO [Verse] RimWorld 1.7.5028 rev893"
        self.online(False)
        self.phone(["harmony", "core", "lamps"])
        self.stop(); self.newer()
        got = self.play("first", None)
        self.fact(got == "1", "first start counts: %s" % got)
        got = self.play("sound", "ERROR miniaudio failed to initialize")
        self.fact(got == "1", "the one before ended before the game: taken back, this one counted: %s" % got)
        got = self.play("ran", line)
        self.fact(got == "2", "the one before got to the mods: %s" % got)
        got = self.play("ran twice", line)
        self.fact("No such file" in got or got == "", "dropped after two: %s" % got)
        self.fact(self.modpref("bad") == "0.4.99" and self.modpref("badIn") == "407", "kept as not starting with this launcher: %s in %s" % (self.modpref("bad"), self.modpref("badIn")))
        self.stop(); self.newer()
        got = self.play("again", line)
        self.fact("No such file" in got or got == "", "this launcher doesn't take it again: %s" % got)
        self.stop()
        self.app("sed -i 's/name=\"badIn\" value=\"407\"/name=\"badIn\" value=\"406\"/' shared_prefs/rd_mobileui.xml")
        got = self.play("new launcher", line)
        self.fact(got == "1", "a new launcher does: %s, noted by %s" % (got, self.modpref("badIn")))
        self.online(True)

    def neverstarted(self):
        """A game copy without a mod list of its own: the warning is there, and the repair makes the list."""
        self.bare = self.never = True
        try:
            mods = ["harmony", "core", "royalty", "hud", "lamps"]
            self.phone(mods)
            self.missing = 2   # Lamps is there but off
            self.fact("activeMods" not in self.app("cat '%s/Config/ModsConfig.xml'" % USER, check=False), "never started: no mod list yet")
            if not self.sheet():
                return
            self.shot("never-1-sheet")
            self.note("sheet: %s" % self.texts())
            self.push("pd_mf_fix", 1)
            self.opened("never started", mods)
            self.crashes("never")
        finally:
            self.bare = self.never = False

    def usemobile(self):
        """Waits for Wi-Fi, says so, "Not now" calls it off, and "Use mobile data" goes on."""
        mods = ["harmony", "core", "royalty", "dubs", "editor", "lamps"]
        self.phone(mods)
        self.sh("svc wifi disable; svc data enable"); time.sleep(8)
        try:
            self.sheet()
            for way in ("pd_mf_not_now", "pd_dg_use_mobile"):
                self.tap(self.w("pd_mf_fix"), 1)
                self.fact(bool(self.wait_for(lambda: self.sees("pd_dg_title"), 40)), "it asks first")
                self.tap(self.w("pd_dg_wait"), 2)
                self.fact(self.sees("pd_dg_waiting", "pd_mf_not_now", "pd_dg_use_mobile") == ["pd_dg_waiting", "pd_mf_not_now", "pd_dg_use_mobile"], "the sheet says that it waits: %s" % self.texts())
                self.shot("waits-" + way)
                self.tap(self.w(way), 1)
                if way == "pd_mf_not_now":
                    self.sh("svc wifi enable")
                    self.stays("called off, Wi-Fi is back", 25)
                    self.fact(not self.there(), "called off: nothing came")
                    self.sh("svc wifi disable"); time.sleep(8)
                    self.sheet()
            self.opened("on mobile data", mods, 180)
            self.crashes("usemobile")
        finally:
            self.sh("svc wifi enable", check=False)

    def nodownload(self):
        """Nothing to get: straight into the game."""
        mods = ["harmony", "core", "royalty", "lamps"]
        self.phone(mods)
        self.missing = 0
        self.start(wait=5)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label go --es page colonies" % PKG)
        time.sleep(4)
        self.shot("none-1-page")
        chips = [t for t in self.texts() if "not in this save" in t or "in this save" in t or "extra" in t.lower() or "mods" in t]
        self.note("chips: %s" % chips)

    def turned(self):
        mods = ["harmony", "core", "royalty", "dubs", "lamps"]
        self.phone(mods, pd_data_ask=False)
        self.sheet()
        self.speed(12000)
        self.push("pd_mf_fix", 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_mf_getting"), 30, 0.5)), "turned: it is getting them")
        self.sh("wm size 2340x1080"); time.sleep(9)
        self.wide = True
        self.shot("turned-1-wide")
        self.fact(bool(self.sees("pd_mf_getting")), "turned: the sheet is back and goes on: %s" % self.texts())
        self.sh("wm size 1080x2340"); time.sleep(9)
        self.wide = False
        self.shot("turned-2-up")
        self.fact(bool(self.sees("pd_mf_getting")), "turned back: still there")
        self.speed(0)
        self.opened("turned", mods)
        self.crashes("turned")

    def round(self, wide):
        self.sh("wm size " + ("2340x1080" if wide else "1080x2340")); time.sleep(9)
        self.wide = wide

    def left(self):
        """Turned while it says that some are still missing."""
        self.phone(["harmony", "core", "royalty", "gone", "odyssey", "lamps"])
        self.sheet()
        self.push("pd_mf_fix", 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_mf_left_title"), 60)), "left: some are still missing")
        for n, wide in enumerate((True, False)):
            self.round(wide)
            self.shot("left-%d" % n)
            self.fact(self.sees("pd_mf_left_title", "pd_mf_play_without") == ["pd_mf_left_title", "pd_mf_play_without"], "left, turned %d: the sheet still says so: %s" % (n + 1, self.texts()[:12]))
            self.fact(self.sheets() == 1, "left, turned %d: one sheet: %d" % (n + 1, self.sheets()))
        self.tap(self.w("pd_mf_not_now"), 2)
        self.fact(self.sheets() == 0, "left: Not now closes it")
        self.round(True)
        self.fact(self.sheets() == 0, "left: closed, and turned: it stays closed")
        self.round(False)
        self.fact(self.sheets() == 0, "left: and turned back")
        self.sheet()
        self.push("pd_mf_fix", 1)
        self.wait_for(lambda: self.sees("pd_mf_left_title"), 60)
        self.round(True); self.round(False)
        self.tap(self.w("pd_mf_play_without"), 1)
        self.opened("left, turned twice", ["harmony", "core", "royalty", "lamps"], 30)
        self.crashes("left")

    def leftoffline(self):
        """Turned without a network, then tried again."""
        mods = ["harmony", "core", "royalty", "hud", "lamps"]
        self.phone(mods)
        self.online(False)
        self.sheet()
        self.push("pd_mf_fix", 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_ws_offline"), 40)), "offline: it says so")
        self.round(True)
        self.shot("leftoffline-1")
        self.fact(self.sees("pd_ws_offline", "pd_mf_play_without", "pd_ws_retry") == ["pd_ws_offline", "pd_mf_play_without", "pd_ws_retry"], "offline, turned: still there: %s" % self.texts()[:12])
        self.round(False)
        self.online(True); self.wait_for_steam()
        self.tap(self.w("pd_ws_retry"), 1)
        self.opened("offline, turned, then tried again", mods)
        self.crashes("leftoffline")

    def waitturned(self):
        """Turned with the question about mobile data open, and while it waits for Wi-Fi."""
        mods = ["harmony", "core", "royalty", "dubs", "editor", "lamps"]
        self.phone(mods)
        self.sh("svc wifi disable; svc data enable"); time.sleep(8)
        try:
            self.sheet()
            self.push("pd_mf_fix", 1)
            self.fact(bool(self.wait_for(lambda: self.sees("pd_dg_title"), 40)), "wait: it asks first")
            self.round(True)
            self.fact(bool(self.wait_for(lambda: self.sees("pd_dg_title"), 40)), "wait, turned: it asks again: %s" % self.texts()[:12])
            self.shot("wait-1-asks")
            self.tap(self.w("pd_dg_wait"), 2)
            self.fact(bool(self.sees("pd_dg_waiting")), "wait: the sheet says that it waits: %s" % self.texts()[:12])
            self.round(False)
            self.shot("wait-2-up")
            self.fact(self.sees("pd_dg_waiting", "pd_mf_not_now", "pd_dg_use_mobile") == ["pd_dg_waiting", "pd_mf_not_now", "pd_dg_use_mobile"], "wait, turned: it still says so: %s" % self.texts()[:12])
            self.fact(self.sheets() == 1, "wait: one sheet: %d" % self.sheets())
            self.sh("svc wifi enable")
            self.opened("wait, turned, Wi-Fi is back", mods, 180)
            self.crashes("waitturned")
        finally:
            self.sh("svc wifi enable", check=False)

    # ---- cloud saves ----

    def game_that_stays(self):
        """The made-up game runs on, so the pull beside it isn't cut short by the game's end."""
        here = os.path.dirname(os.path.abspath(__file__))
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(here, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)

    def after_the_pull(self, tag, settled):
        """The game starts beside the pull; what the launcher says to it once the saves are in."""
        got = self.started(40)
        self.fact(bool(got) and "looked at again" in got[0], "%s: the game starts and is told to look again: %s" % (tag, got))
        gone = self.wait_for(lambda: "no" in self.app("[ -e files/shared/saves-gate ] && echo yes || echo no", check=False), 100)
        there = "yes" in self.app("[ -e files/shared/load-mods-ok ] && echo yes || echo no", check=False)
        self.fact(bool(gone), "%s: the way to the saves is open" % tag)
        self.fact(there == settled, "%s: the game is told that the mods are settled: %s" % (tag, there))
        for l in self.sh("logcat -d -v time | grep -i 'CloudSync\\|GogCloud'", check=False).split("\n")[-6:]:
            self.note("log " + l[:200])

    def cloudsteam(self):
        """Signed in to Steam with a made-up token: the pull brings nothing, the answer is still the right one."""
        self.phone(["harmony", "core", "royalty", "gone", "odyssey", "lamps"], pd_cloud_sync=True)
        self.app("mkdir -p shared_prefs; cat > shared_prefs/steam_account.xml", stdin=STEAM.encode())
        self.game_that_stays()
        self.sheet()
        self.push("pd_mf_fix", 1)
        self.wait_for(lambda: self.sees("pd_mf_left_title"), 60)
        self.push("pd_mf_play_without", 0)
        self.after_the_pull("cloud, nothing newer", True)
        self.fact("check.lamps" in self.on() and "check.furniture" not in self.on(), "cloud: the save's mods are on: %s" % self.on())
        self.crashes("cloudsteam")

    def cloudgog(self):
        """A made-up GOG that has a newer version of the same colony: the same mods, then one more that isn't here."""
        self.gog = fakecloud.Cloud(60, 12)
        fakecloud.serve(self.gog)
        first = ["harmony", "core", "royalty", "gone", "odyssey", "lamps"]
        for n, (tag, mods, settled) in enumerate((("cloud, newer, same mods", first, True), ("cloud, newer, one mod more", first + ["hud"], False), ("cloud, newer, one mod less", first[:-1], False))):
            self.phone(first, pd_cloud_sync_gog=True, pd_data_ask=False, pd_sync_first=None)
            self.app("mkdir -p files; printf http://10.0.2.2:%d > files/gog-test.txt" % fakegog.PORT)
            self.gog.saves.clear()
            self.start("com.rimdroid.premium.GogActivity", wait=3)
            self.gog.auto = "all"
            self.fact(bool(self.wait_for(lambda: "<string" in self.app("cat shared_prefs/gog_account.xml 2>/dev/null", check=False), 60)), tag + ": signed in")
            time.sleep(4)
            self.stop()
            self.prefs(pd_cloud_sync_gog=True)
            self.game_that_stays()
            self.sh("logcat -c", check=False)
            self.sheet()
            # Played on at the PC while this phone looks at the sheet.
            self.gog.keep("all", "Check Save.rws", self.save_xml(mods, 41), time.time())
            self.push("pd_mf_fix", 1)
            self.fact(bool(self.wait_for(lambda: self.sees("pd_mf_left_title"), 60)), tag + ": some are still missing")
            self.push("pd_mf_play_without", 0)
            self.after_the_pull(tag, settled)
            day = re.search(r"<ticksGame>(\d+)", self.app("cat '%s/Saves/Check Save.rws'" % USER, check=False))
            self.fact(bool(day) and int(day[1]) == 41 * 60000, "%s: the PC's version came: %s" % (tag, day and int(day[1]) // 60000))
            self.crashes("cloudgog-%d" % n)

    def unnamed(self):
        """A colony without a name yet: the start cover says so in the phone's language."""
        self.lang = "de"
        self.look("f", "de", "up", "1.0")
        self.colony = ""
        self.phone(["harmony", "core", "royalty", "lamps"])
        self.colony = COLONY
        self.app("cd '%s/Saves' && for f in *.rws; do [ \"$f\" = 'Check Save.rws' ] || rm -f \"$f\"; done; rm -f ../RimDroid/last-session.properties; ls . ../RimDroid" % USER)   # Home shows the one played last
        self.game_that_stays()
        self.start(wait=8)
        self.shot("unnamed-1-home")
        self.note("home: %s" % self.texts())
        hit = [n for n in ("pd_continue", "pd_play") if self.sees(n)]
        self.tap(self.w(hit[0] if hit else "pd_play"), 0)
        for s in (4, 6):
            time.sleep(s)
            self.sh("screencap -p /sdcard/s.png")
            self.adb("pull", "/sdcard/s.png", os.path.join(self.a.out, "shots", "unnamed-start-%d.png" % s))
        said = self.texts()
        self.fact(self.w("pd_your_colony") in said and "Your colony" not in said, "unnamed: the start says %s: %s" % (self.w("pd_your_colony"), said))
        self.stop()
        time.sleep(3)
        self.look("f", "en", "up", "1.0")

    def visit(self):
        """To the Workshop and to the phone's home screen while they come in."""
        mods = ["harmony", "core", "royalty", "dubs", "lamps"]
        self.phone(mods, pd_data_ask=False)
        self.sheet()
        self.speed(12000)
        self.push("pd_mf_fix", 1)
        self.wait_for(lambda: self.sees("pd_mf_getting"), 30, 0.5)
        self.push("pd_mf_open_desc", 1)
        x = [b for t, b in self.nodes() if t == "Open Dubs Bad Hygiene on the Workshop" or "Workshop" in t and "Dubs" in t]
        if x:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", x[-1]))
            self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
        time.sleep(5)
        self.shot("visit-1-workshop")
        self.fact("PremiumActivity" not in self.front(), "visit: the Workshop is in front: " + self.front())
        self.speed(0)
        self.wait_for(lambda: "id=836308268" in self.there(), 90)
        self.stays("visit, while the Workshop is in front", 10)
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(1)
        self.opened("visit, back again", mods, 30)
        self.crashes("visit")

    def closed(self):
        mods = ["harmony", "core", "royalty", "dubs", "lamps"]
        self.phone(mods, pd_data_ask=False)
        self.sheet()
        self.speed(12000)
        self.push("pd_mf_fix", 1)
        self.wait_for(lambda: self.sees("pd_mf_getting"), 30, 0.5)
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        self.fact(self.sheets() == 0, "closed: the sheet is gone")
        self.shot("closed-1")
        self.speed(0)
        self.fact(bool(self.wait_for(lambda: "id=836308268" in self.there(), 90)), "closed: the mod still comes in")
        self.stays("closed", 12)
        # Opened again: nothing to get now.
        self.start(wait=4)
        self.shot("closed-2-after")
        self.note("closed, after: %s" % self.texts())
        self.crashes("closed")

    def gone(self):
        mods = ["harmony", "core", "royalty", "gone", "hud", "odyssey", "lamps"]
        self.phone(mods)
        self.sheet()
        self.shot("gone-1-sheet")
        self.push("pd_mf_fix", 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_mf_left_title"), 90)), "gone: it says that some are still missing")
        self.shot("gone-2-left")
        t = self.texts()
        self.note("gone: %s" % t)
        self.fact(any(MODS["gone"][1] in x and "Odyssey" in x and "RimHUD" not in x for x in t if x.startswith("Couldn't get")), "gone: it names the two that can't be had")
        self.fact(self.sees("pd_mf_not_now", "pd_mf_play_without") == ["pd_mf_not_now", "pd_mf_play_without"] and not self.sees("pd_ws_retry"), "gone: Not now, Play without them")
        self.stays("gone, before an answer", 6)
        self.push("pd_mf_play_without", 1)
        self.opened("gone", ["harmony", "core", "royalty", "hud", "lamps"], 30)
        self.crashes("gone")

    def dlc(self):
        mods = ["harmony", "core", "royalty", "odyssey", "lamps"]
        self.phone(mods)
        self.sheet()
        self.push("pd_mf_fix", 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_mf_left_title"), 30)), "expansion: it says that it is missing")
        self.shot("dlc-1")
        self.note("expansion: %s" % self.texts())
        self.push("pd_mf_not_now", 2)
        self.fact(self.sheets() == 0, "expansion: Not now closes it")
        self.stays("expansion", 6)
        self.crashes("dlc")

    def offline(self):
        mods = ["harmony", "core", "royalty", "hud", "lamps"]
        self.phone(mods)
        self.online(False)
        self.sheet()
        self.push("pd_mf_fix", 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_ws_offline"), 40)), "offline: it says so")
        self.shot("offline-1")
        self.fact(self.sees("pd_mf_play_without", "pd_ws_retry") == ["pd_mf_play_without", "pd_ws_retry"], "offline: Play without them, Try again")
        self.stays("offline", 6)
        self.online(True); self.wait_for_steam()
        self.push("pd_ws_retry", 1)
        self.opened("offline, then tried again", mods)
        self.crashes("offline")

    def broken(self):
        """The network goes away halfway."""
        mods = ["harmony", "core", "royalty", "dubs", "hud", "lamps"]
        self.phone(mods, pd_data_ask=False)
        self.sheet()
        self.speed(8000)
        self.push("pd_mf_fix", 1)
        self.wait_for(lambda: self.sees("pd_mf_getting"), 30, 0.5)
        time.sleep(6)
        self.online(False)
        began = time.time()
        got = self.wait_for(lambda: self.sees("pd_mf_left_title", "pd_ws_offline"), 240)
        self.fact(bool(got), "broken: after %d s it says that some are missing" % (time.time() - began))
        self.shot("broken-1")
        self.note("broken: %s" % self.texts())
        self.fact(self.sees("pd_mf_play_without", "pd_ws_retry") == ["pd_mf_play_without", "pd_ws_retry"], "broken: Play without them, Try again")
        self.stays("broken", 5)
        self.speed(0)
        self.online(True); self.wait_for_steam()
        self.push("pd_ws_retry", 1)
        self.opened("broken, then tried again", mods, 180)
        self.crashes("broken")

    def mobile(self):
        """More than 50 MB on mobile data: the usual question first."""
        mods = ["harmony", "core", "royalty", "dubs", "editor", "lamps"]
        self.phone(mods)
        self.sh("svc wifi disable; svc data enable"); time.sleep(8)
        self.sheet()
        self.push("pd_mf_fix", 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_dg_title"), 40)), "mobile: it asks first")
        self.shot("mobile-1-asks")
        self.fact(not self.there(), "mobile: nothing came yet")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        self.fact(bool(self.sees("pd_mf_fix")), "mobile: closed without an answer, the sheet is as before: %s" % self.texts())
        self.stays("mobile, no answer", 5)
        # By its place: "press" only knows the sheet that opened last, and that one is closed.
        self.tap(self.w("pd_mf_fix"), 1)
        self.fact(bool(self.wait_for(lambda: self.sees("pd_dg_title"), 40)), "mobile: it asks again")
        self.tap(self.w("pd_dg_wait"), 1)
        self.shot("mobile-2-waits")
        self.note("mobile, waits: %s" % self.texts())
        self.stays("mobile, waiting for Wi-Fi", 5)
        self.fact(not self.there(), "mobile: nothing came while it waits")
        self.sh("svc wifi enable")
        self.opened("mobile, Wi-Fi is back", mods, 180)
        self.crashes("mobile")

    def looks(self):
        for one in self.a.looks.split(","):
            self.lang, way, font = one.split(":")
            tag = "%s-%s-%s" % (self.lang, way, font)
            self.look("f", self.lang, way, font)
            self.put(["harmony", "core", "royalty", "hud", "gone", "odyssey", "lamps"])
            self.missing = 3
            self.online(False)
            if not self.sheet():
                self.online(True)
                continue
            if self.audit(tag + "-1-sheet", [], "PremiumActivity", "sheet"):
                self.shot(tag + "-1-sheet")
            self.push("pd_mf_fix", 1)
            if not self.wait_for(lambda: self.sees("pd_mf_play_without"), 30):
                self.fact(False, tag + ": offline, no answer")
            if self.audit(tag + "-2-offline", [], "PremiumActivity", "sheet"):
                self.shot(tag + "-2-offline")
            self.online(True); self.wait_for_steam()
            self.speed(250)
            self.push("pd_ws_retry", 1)
            if not self.wait_for(lambda: self.sees("pd_mf_getting"), 60):
                self.fact(False, tag + ": not getting them: %s" % self.texts())
            if self.audit(tag + "-3-getting", [], "PremiumActivity", "sheet"):
                self.shot(tag + "-3-getting")
            self.speed(0)
            if not self.wait_for(lambda: self.sees("pd_mf_left_title"), 90):
                self.fact(False, tag + ": it doesn't say what is missing: %s" % self.texts())
            if self.audit(tag + "-4-left", [], "PremiumActivity", "sheet"):
                self.shot(tag + "-4-left")
            self.crashes(tag)

    def findings(self):
        d = os.path.join(self.a.out, "text")
        for f in sorted(os.listdir(d)):
            for line in open(os.path.join(d, f), encoding="utf-8").read().split("\n")[1:]:
                if line.strip() and not line.startswith(("ROW", "OK", "#")):
                    self.facts.append("text %s: %s" % (f, line[:200]))

    def run(self):
        self.prepare()
        self.look("f", "en", "up", "1.0")
        for step in self.a.steps.split(";"):
            name, _, self.a.looks = step.partition("=")
            self.facts.append("== " + name)
            self.lang = "en"
            if name == "looks":
                self.phone(["harmony", "core", "lamps"])
            try:
                getattr(self, name)()
            except Exception as e:
                self.fact(False, "%s broke: %s: %s" % (name, type(e).__name__, str(e)[:300]))
                try:
                    self.online(True)
                    self.shot(name + "-broke")
                except Exception:
                    pass
            self.speed(0)
            self.sh("svc wifi enable; wm size 1080x2340", check=False)
            self.wide = False
            with open(os.path.join(self.a.out, "logcat-%s.txt" % name), "w", encoding="utf-8") as f:
                f.write(self.sh("logcat -d -v time", check=False))
        self.findings()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density, a.looks = "f", False, 42, "1080x2340", 420, ""
c = Fix(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
