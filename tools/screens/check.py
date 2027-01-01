#!/usr/bin/env python3
"""Walks the launcher's screens on an Android emulator, with the made-up game folder (standin.py).

    python3 tools/screens/check.py --apk app-debug.apk --out out --name big --size 1080x2340 --density 420 \
        --passes en:up:1.0,en:wide:1.0,de:up:1.3

Made for GitHub's servers (.github/workflows/launcher-screens.yml): it changes the emulator's settings
and never puts them back, so only point it at an emulator nobody needs. Needs a debuggable build and an
emulator that allows "adb root" (a google_apis image).

Writes <out>/shots/<name>-<pass>-<page>[-n].jpg, <out>/text/<label>.txt (TextFitAudit's findings) and
<out>/result-<part>.json: {"problems": [...], "shots": [...]}. A problem is a crash, a screen that
doesn't open or an empty picture. Always exits 0 unless the check itself broke.
"""
import argparse, glob, io, json, os, re, subprocess, sys, tempfile, time

from PIL import Image, ImageChops, ImageStat

from actions import Actions

PKG = "com.rimverse.mobile"
PREFS = "shared_prefs/com.rimdroid.PREFS.xml"
ACTION = "com.rimverse.TEXTFIT"
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/res")
HOME = "com.rimdroid.premium.PremiumActivity"
WELCOME = "com.rimdroid.premium.WelcomeActivity"
# Never reached from here: the bot takes reports and results, the site counts phones that open the app.
MUST_NOT_RESOLVE = ["rimverse.app", "rimverse-bot.vercel.app"]
GAME = ["--es", "instance", "RimWorld"]
MOD = "1718190143"   # Vanilla Furniture Expanded: in the Workshop for years, needs other mods
FROM_STEAM = ("workshop", "workshop-mod", "steam-page")   # these load from Steam first
# page, how it opens, the screen that must then be in front, screenfuls to photograph
PAGES = [
    ("home", ["--es", "page", "home"], "PremiumActivity", 1),
    # The question after a sign-in, which nobody does here.
    ("sync-steam", ["--es", "ask", "STEAM"], "PremiumActivity", 1),
    ("sync-gog", ["--es", "ask", "GOG"], "PremiumActivity", 1),
    ("colonies", ["--es", "page", "colonies"], "PremiumActivity", 3),
    ("mods", ["--es", "page", "mods"], "PremiumActivity", 4),
    ("store", ["--es", "page", "store"], "PremiumActivity", 4),
    ("settings", ["--es", "page", "settings"], "PremiumActivity", 12),
    ("sharpness", ["--es", "press", "pd_sharp_title"], "PremiumActivity", 1),   # its row on that page
    ("storage", ["--es", "page", "storage"], "PremiumActivity", 4),
    ("thrumbo", ["--es", "open", "ThrumboActivity"], "ThrumboActivity", 1),
    ("report", ["--es", "open", "ReportActivity"], "ReportActivity", 1),
    ("plain", ["--es", "open", "PlainActivity"], "PlainActivity", 1),   # after two failed openings
    # Our own Workshop, then what its buttons open: a page with "press" stays on the screen before it.
    ("workshop", ["--es", "open", "WorkshopBrowser", *GAME], "WorkshopBrowser", 1),
    ("workshop-filters", ["--es", "press", "pd_wb_filters"], "WorkshopBrowser", 5),
    ("workshop-mod", ["--es", "open", "WorkshopBrowser", *GAME, "--el", "item", MOD], "WorkshopBrowser", 2),
    ("workshop-add", ["--es", "press", "pd_wb_add"], "WorkshopBrowser", 1),
    ("steam-page", ["--es", "open", "WorkshopActivity", *GAME], "WorkshopActivity", 1),   # "Open on Steam"
    # The picture while the game starts, with each of its steps and what it says about the time. Always sideways.
    *(("start-" + w, ["--es", "start", w], "PremiumActivity", 1) for w in ("very-first", "first", "minutes", "minute", "saves")),
]


class Check:
    def __init__(self, a):
        self.a = a
        self.problems, self.shots, self.covered, self.quiet = [], [], [], []
        self.wide = False
        self.presses = []
        self.began = time.time()
        self.until = self.began + a.minutes * 60
        for d in ("shots", "text"):
            os.makedirs(os.path.join(a.out, d), exist_ok=True)

    def say(self, *what):
        print("%5.0fs" % (time.time() - self.began), *what, flush=True)

    # ---- adb ----

    def adb(self, *args, check=True, timeout=120, binary=False, stdin=None):
        if time.time() > self.until:
            raise RuntimeError("out of time (%d minutes)" % self.a.minutes)
        r = subprocess.run(["adb", *args], capture_output=True, timeout=timeout, input=stdin or b"")
        if check and r.returncode:
            raise RuntimeError("adb %s: %s" % (" ".join(args)[:200], (r.stderr or r.stdout).decode("utf-8", "replace")[-400:]))
        return r.stdout if binary else r.stdout.decode("utf-8", "replace").strip()

    def sh(self, cmd, **kw):
        return self.adb("shell", cmd, **kw)

    def app(self, cmd, **kw):
        """A command as the app itself, in its data folder."""
        return self.sh("run-as %s sh -c '%s'" % (PKG, cmd), **kw)

    # ---- the emulator ----

    def prepare(self):
        self.adb("wait-for-device", timeout=240)
        for _ in range(150):
            if self.sh("getprop sys.boot_completed", check=False) == "1":
                break
            time.sleep(2)
        else:
            raise RuntimeError("the emulator did not start")
        self.say("started")
        self.adb("root", check=False)
        time.sleep(3)
        self.adb("wait-for-device", timeout=60)
        for c in ("settings put global private_dns_mode off",
                  "settings put secure immersive_mode_confirmations confirmed",
                  "settings put system accelerometer_rotation 0",
                  "settings put system screen_off_timeout 86400000",
                  "settings put global hide_error_dialogs 1",
                  "wm size " + self.a.size, "wm density " + str(self.a.density),
                  "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
            self.sh(c, check=False)
        # The same time of day in every run: Thrumbo sleeps at night, and the clock is in the pictures.
        self.sh("settings put global auto_time 0; setprop persist.sys.timezone UTC", check=False)
        now = int(self.sh("date +%s"))
        self.sh("cmd alarm set-time %d000" % (now - now % 86400 + 12 * 3600), check=False)
        self.sh("settings put global sysui_demo_allowed 1", check=False)
        for c in ("enter", "clock -e hhmm 1200", "notifications -e visible false", "battery -e level 100 -e plugged false"):
            self.sh("am broadcast -a com.android.systemui.demo -e command " + c, check=False)
        # Motion off: pictures of the same screen are the same picture, so they can be compared.
        for k in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            self.sh("settings put global %s %s" % (k, "1" if self.a.motion else "0"))
        self.wait_for_steam()   # before the next line, which is also true without any network
        for host in MUST_NOT_RESOLVE:
            said = self.sh("ping -c 1 -W 2 %s 2>&1" % host, check=False)
            if "unknown host" not in said.lower():
                raise RuntimeError("%s can be reached from here (%s): stopping before the app is installed" % (host, said[:120]))
        self.say("installing")
        self.adb("install", "-r", "-g", self.a.apk, timeout=600)
        self.say("installed")
        self.sh("logcat -G 8M; logcat -b all -c", check=False)

    def new_phone(self):
        """Takes out everything the app has kept, so a walk doesn't depend on the one before it."""
        self.stop()
        self.app("find . -mindepth 1 -maxdepth 1 ! -name lib ! -name code_cache -exec rm -rf {} +", check=False)
        if self.app("ls files shared_prefs 2>/dev/null", check=False).strip():
            raise RuntimeError("the app's own files could not be taken out")
        self.pick()

    def stand_in(self):
        with tempfile.TemporaryDirectory() as tmp:
            tar = os.path.join(tmp, "standin.tar")
            subprocess.run([sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), "standin.py"), tar,
                            self.sh("date +%s")], check=True)
            self.adb("push", tar, "/data/local/tmp/standin.tar")
        self.sh("chmod 644 /data/local/tmp/standin.tar")
        self.app("tar xf /data/local/tmp/standin.tar")

    def prefs(self, **values):
        """Sets the app's own settings while it is stopped; None takes one out."""
        self.stop()
        xml = self.app("cat " + PREFS, check=False)
        if "<map" not in xml or "<map />" in xml:
            xml = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
        for k, v in values.items():
            xml = re.sub(r"\s*<(\w+) name=\"%s\"(?:[^>]*/>|[^>]*>.*?</\1>)" % re.escape(k), "", xml, flags=re.S)
            if v is None:
                continue
            if isinstance(v, bool):
                line = '<boolean name="%s" value="%s" />' % (k, str(v).lower())
            elif isinstance(v, int):
                line = '<long name="%s" value="%d" />' % (k, v)
            else:
                line = '<string name="%s">%s</string>' % (k, v)
            xml = xml.replace("</map>", "    " + line + "\n</map>")
        self.app("mkdir -p shared_prefs; cat > " + PREFS, stdin=xml.encode("utf-8"))

    # ---- the app ----

    def stop(self):
        self.sh("am force-stop " + PKG)

    def front(self):
        m = re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)[=:].*? (\S+)/(\S+?)[ }]",
                      self.sh("dumpsys activity activities", check=False))
        return "%s/%s" % m.groups() if m else ""

    def start(self, activity=HOME, extras="", wait=6):
        self.sh("am start -W -n %s/%s %s" % (PKG, activity, extras), timeout=180, check=False)
        time.sleep(wait)

    def shot(self, label, after=None):
        """Takes the picture; with after (the picture before a scroll) only if the page still moved."""
        png = self.adb("exec-out", "screencap", "-p", binary=True, timeout=60)
        im = Image.open(io.BytesIO(png)).convert("RGB")
        if (im.width > im.height) != self.wide:
            raise RuntimeError("%s should be %s but is %dx%d" % (label, "wide" if self.wide else "upright", *im.size))
        if after and max(ImageStat.Stat(ImageChops.difference(im, after)).mean) < 0.2:
            return None
        im.save(os.path.join(self.a.out, "shots", label + ".jpg"), quality=88)
        self.shots.append(label)
        self.say(label)
        if max(ImageStat.Stat(im).stddev) < 3:
            self.problem(label, "an empty picture")
        return im

    def problem(self, where, what):
        line = "%s: %s" % (where, what)
        if line not in self.problems:
            self.problems.append(line)
            self.say("PROBLEM", line)

    def crashes(self, where):
        """New lines in Android's crash log and new "not responding" ones, once each."""
        said = self.sh("logcat -b crash -d -v brief; logcat -b events -d -v brief -s am_anr", check=False)
        self.sh("logcat -b crash -c; logcat -b events -c", check=False)
        if PKG not in said:
            return
        with open(os.path.join(self.a.out, "crash-%s.txt" % where), "w", encoding="utf-8") as f:
            f.write(said)
        what = "the app stopped responding" if "am_anr" in said else "the app crashed"
        cause = re.findall(r"(?:Caused by: |AndroidRuntime.*?: )((?:[a-z]+\.)+[A-Z]\w*(?:Exception|Error)[^\n]*)", said)
        self.problem(where, what + (": " + cause[-1].strip()[:160] if cause else ""))

    def audit(self, label, extras, expect, page):
        """Opens a page and waits for TextFitAudit's report on it; true when the right screen came."""
        remote = "/sdcard/Android/data/%s/files/textfit/%s.txt" % (PKG, label)
        got = ""
        for attempt in range(2):
            self.sh("rm -f " + remote, check=False)
            self.sh("am broadcast -a %s -p %s --es label %s %s" % (ACTION, PKG, label, " ".join(extras)))
            for _ in range(20):
                time.sleep(1)
                got = self.sh("cat %s 2>/dev/null" % remote, check=False)
                if got:
                    break
            if expect in got.split("\n")[0]:
                with open(os.path.join(self.a.out, "text", label + ".txt"), "w", encoding="utf-8") as f:
                    f.write(got + "\n")
                return True
            if attempt == 0:   # something is in the way: once more from the launcher's own Home
                self.start()
        self.crashes(label)
        self.problem(label, "%s did not open (%s in front)" % (page, self.front() or "nothing"))
        return False

    def sheets(self):
        """How many sheets and dialogs of the app lie over its screen."""
        n = 0
        for block in re.split(r"\n  Window #\d+ ", self.sh("dumpsys window windows", check=False)):
            if re.match(r"Window\{\S+ \S+ %s/" % re.escape(PKG), block) and "isOnScreen=true" in block and "isVisible=true" in block:
                n += 1
        return max(0, n - 1)

    def uncover(self, label):
        """A sheet nobody expected hides the page: it gets its own picture, then Back closes it."""
        if not self.sheets():
            return
        self.shot(label + "-sheet")
        self.sh("input keyevent KEYCODE_BACK")
        time.sleep(1.5)
        if self.sheets():
            self.covered.append(label)
            self.say("COVERED", label)

    def turn(self, way):
        """Makes the screen wide or upright, and makes sure of it on Android's own Settings. A wide phone is
        one with its size swapped: a turned one goes back upright by itself when the app opens."""
        self.wide = way == "wide"
        w, h = self.a.size.split("x")
        self.sh("wm size " + (h + "x" + w if self.wide else w + "x" + h))
        self.sh("wm user-rotation lock 0 || wm set-user-rotation lock 0")   # the second: Android 11's name for it
        self.sh("am start -W -a android.settings.SETTINGS", timeout=60, check=False)
        time.sleep(2)
        im = Image.open(io.BytesIO(self.adb("exec-out", "screencap", "-p", binary=True, timeout=60)))
        self.sh("input keyevent KEYCODE_HOME")
        if (im.width > im.height) != self.wide:
            raise RuntimeError("the screen does not turn " + way)

    def online(self, on):
        self.sh("cmd connectivity airplane-mode " + ("disable" if on else "enable"))
        for _ in range(20):
            time.sleep(1)
            if ("default network: none" in self.sh("dumpsys connectivity | grep -i 'active default network'", check=False).lower()) != on:
                return
        raise RuntimeError("the emulator does not go " + ("online" if on else "offline"))

    def wait_for_steam(self):
        """A fresh emulator sometimes has no network for its first minutes."""
        for n in range(30):
            if "unknown host" not in self.sh("ping -c 1 -W 1 store.steampowered.com 2>&1", check=False).lower():
                return True
            if n == 14:
                self.online(False)
                self.online(True)
            time.sleep(2)
        self.say("Steam is out of reach")
        return False

    def wait_for_sheet(self, lang, seconds=20):
        """Gives a pressed button's sheet time to open. True when the launcher says instead that Steam can't be reached."""
        end = time.time() + seconds
        while not self.sheets():
            if self.says_offline(lang):
                return True
            if time.time() > end:
                return False
            time.sleep(1)
        time.sleep(1)   # it counts from its first moment: let it finish opening before the picture
        return False

    def says_offline(self, lang):
        """Whether the launcher says that Steam can't be reached. Then a page without mods is no fault of its own."""
        folder = {"en": "values", "id": "values-in"}.get(lang, "values-" + lang.replace("-", "-r"))
        said = ""
        for f in sorted(glob.glob(os.path.join(RES, folder, "strings*.xml"))):   # some languages keep it in a second file
            with open(f, encoding="utf-8") as h:
                said += h.read()
        text = re.search(r'name="pd_ws_offline">(.*?)</string>', said).group(1).replace("\\'", "'")
        return bool(Actions(self, "").find(text, whole=False))

    def right_side(self, label):
        """The second column of a wide page, which scrolls by itself."""
        last = None
        for n in range(1, 9):
            self.sh("am broadcast -a %s -p %s --ei scroll %d --ez side true" % (ACTION, PKG, n))
            time.sleep(1.8)
            last = self.shot("%s-right-%d" % (label, n), last)
            if not last:
                break

    def look(self, tag, lang, way, font):
        self.stop()
        self.sh("settings put system font_scale %s" % font)
        self.turn(way)
        self.lang = lang
        self.pick()
        time.sleep(1)

    def pick(self):
        """The language picked for the app. Before Android 13 the app keeps it itself (game/AppLanguage.java)."""
        if int(self.sh("getprop ro.build.version.sdk")) >= 33:
            self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, self.lang))
            return
        self.app("mkdir -p shared_prefs; cat > shared_prefs/app-language.xml",
                 stdin=("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"pd_app_language\">%s</string>\n</map>\n" % self.lang).encode())

    # ---- the walk ----

    def back_home(self):
        """Closes sheets and screens until the launcher's own pages are in front again."""
        for _ in range(4):
            if self.front().endswith("PremiumActivity") and not self.sheets():
                return
            self.sh("input keyevent KEYCODE_BACK")
            time.sleep(1.5)

    def one_screen(self, tag, page, activity=HOME, extras="", expect="PremiumActivity", wait=6):
        """A screen or sheet that comes up by itself when the app opens."""
        label = "%s-%s" % (tag, page)
        # Offline where Steam's sign-in is offered: its code must not end up in a public picture.
        offline = expect == "WelcomeActivity"
        if offline:
            self.online(False)
        self.start(activity, extras, wait)
        if self.audit(label, [], expect, page):
            self.shot(label)
        self.crashes(label)
        if offline:
            self.stop()
            self.online(True)

    def steam_sign_in(self, tag):
        """The Steam form, "Is this safe?" and the QR code's page. Offline: no code to scan in a public picture."""
        self.online(False)
        self.start(WELCOME, "--ez sign_in true")   # WelcomeActivity.EXTRA_SIGN_IN
        for page, extras in (("sign-in", []), ("sign-in-safe", ["--es", "press", "pd_safe_title"]), ("sign-in-qr", ["--es", "press", "pd_menu_qr"])):
            label = "%s-%s" % (tag, page)
            if self.audit(label, extras, "WelcomeActivity", page):
                time.sleep(3 if extras else 0.5)
                self.shot(label)
            if self.sheets():
                self.sh("input keyevent KEYCODE_BACK")
                time.sleep(1.5)
            self.crashes(label)
        self.stop()
        self.online(True)

    def walk(self, tag, lang):
        self.wait_for_steam()
        self.start()
        for i, (page, extras, expect, screens) in enumerate(PAGES):
            label = "%s-%s" % (tag, page)
            if "start" in extras and not self.wide:
                continue
            if page == "sharpness" and self.a.name == "small":   # no row: the game fills that screen anyway
                continue
            sheet = "press" in extras or "ask" in extras
            if self.audit(label, extras, expect, page):
                offline = False
                if page in FROM_STEAM or sheet or "start" in extras:   # the texts once more when all of it is there
                    time.sleep(8 if page in FROM_STEAM else 3)
                    if sheet:   # some open only once Steam has answered
                        offline = self.wait_for_sheet(lang)
                    self.audit(label, [], expect, page)
                else:
                    time.sleep(3 if page == "store" else 0.5)
                if not sheet:
                    self.uncover(label)
                elif not self.sheets():
                    if offline or self.says_offline(lang):
                        self.quiet.append(label)
                    else:
                        self.problem(label, "nothing opened")
                last = None
                for n in range(screens):
                    if n:
                        self.sh("am broadcast -a %s -p %s --ei scroll %d" % (ACTION, PKG, n))
                        time.sleep(1.8)
                    last = self.shot(label + ("-%d" % (n + 1) if n else ""), last)
                    if not last:   # the end of the page
                        break
                if self.wide and page == "settings":
                    self.right_side(label)
            if sheet and expect == "PremiumActivity" or expect != "PremiumActivity" and (i + 1 == len(PAGES) or "press" not in PAGES[i + 1][1]):
                self.back_home()
            self.crashes(label)

    def run(self):
        self.prepare()
        passes = [p.split(":") for p in self.a.passes.split(",") if p != "actions"]
        for lang, way, font in passes:
            tag = "%s-%s-%s%s" % (self.a.name, lang, way, "" if float(font) == 1 else "-bigtext" if float(font) > 1 else "-smalltext")
            self.say("== " + tag)
            self.look(tag, lang, way, font)
            self.new_phone()
            if lang == "en":
                self.one_screen(tag, "first-start", expect="WelcomeActivity", wait=8)
            else:
                self.start(wait=8)
            self.stop()
            self.stand_in()
            # The switch for hours in Steam shows only with a sign-in, or while it is on.
            self.app("mkdir -p shared_prefs; cat > shared_prefs/steam_play.xml",
                     stdin=b"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <boolean name=\"on\" value=\"true\" />\n</map>\n")
            self.prefs(pd_beta_welcome_shown=None)
            self.one_screen(tag, "beta-welcome", wait=8)
            self.prefs(pd_beta_welcome_shown=True)   # the next one-time sheet comes by itself
            self.one_screen(tag, "results-sheet", wait=8)
            self.prefs(pd_played_mods_told=True)
            self.walk(tag, lang)
            self.steam_sign_in(tag)
            self.one_screen(tag, "add-copy", WELCOME, "--ez %s true" % self.a.add_copy, "WelcomeActivity")
            self.prefs(pd_crash_open_instance="RimWorld", pd_crash_open_at=int(self.sh("date +%s")) * 1000, pd_crash_open_cause="MEMORY")
            self.one_screen(tag, "crash-card", wait=8)
            self.prefs(pd_crash_open_instance=None, pd_crash_open_at=None, pd_crash_open_cause=None)
        if "actions" in self.a.passes.split(","):   # last: it leaves the app changed
            self.film()

    def film(self):
        """Pictures for the install video, in full quality."""
        act = Actions(self, "film")
        def shot(n):
            png = self.adb("exec-out", "screencap", "-p", binary=True, timeout=60)
            open(os.path.join(self.a.out, "shots", "film-%s.png" % n), "wb").write(png)
            self.say(n)
            try:
                json.dump(act.nodes(), open(os.path.join(self.a.out, "text", "film-%s.json" % n), "w"))
            except Exception as e:
                self.say("no texts", e)
        def go(page):
            self.stop(); self.start()
            self.sh("am broadcast -a %s -p %s --es label go --es page %s" % (ACTION, PKG, page))
            time.sleep(4)
        self.look("film", "en", "up", "1.0")
        for film in ("before", "after"):
            self.new_phone()
            self.wait_for_steam()
            self.online(False); self.start(wait=8); shot(film + "-welcome"); self.stop(); self.online(True)
            os.environ["FILM"] = film
            self.stand_in()
            self.prefs(pd_beta_welcome_shown=True, pd_played_mods_told=True)
            self.start(wait=8); shot(film + "-open"); self.back_home()
            go("home"); shot(film + "-home")
            go("mods"); shot(film + "-mods")
            if film == "after":
                break
            self.wait_for_steam()
            try:
                act.tap("Browse"); time.sleep(14); shot("workshop")
                act.tap("Search mods", whole=False); time.sleep(1)
                self.sh("input text 'vanilla%sfurniture'"); time.sleep(1); shot("typed")
                self.sh("input keyevent KEYCODE_ENTER"); time.sleep(10); shot("found")
                n = act.find("Add", whole=False)
                if n:
                    act.press(n); self.wait_for_sheet("en"); time.sleep(3); shot("plus")
            except Exception as e:
                self.say("FILM", e)
            self.back_home()
            self.sh("am broadcast -a %s -p %s --es label m --es open WorkshopBrowser --es instance RimWorld --el item %s" % (ACTION, PKG, MOD))
            time.sleep(12); shot("mod")
            self.sh("am broadcast -a %s -p %s --es label n --es press pd_wb_add" % (ACTION, PKG))
            time.sleep(2); self.wait_for_sheet("en"); time.sleep(3); shot("add")

    def write(self, broke=None):
        with open(os.path.join(self.a.out, "result-%s.json" % self.a.part), "w", encoding="utf-8") as f:
            json.dump({"name": self.a.part, "broke": broke, "covered": self.covered, "presses": self.presses, "problems": self.problems, "quiet": self.quiet, "shots": self.shots}, f, indent=1)


def logcat():
    try:   # without a device adb would wait for one for good
        return subprocess.run(["adb", "logcat", "-d", "-t", "6000"], capture_output=True, timeout=60).stdout
    except subprocess.TimeoutExpired:
        return b"no emulator to read from\n"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--name", required=True)
    ap.add_argument("--part", required=True, help="names this run's result file")
    ap.add_argument("--minutes", type=int, default=20, help="stop after this long, keeping what is done")
    ap.add_argument("--size", required=True)
    ap.add_argument("--density", type=int, required=True)
    ap.add_argument("--passes", required=True, help="language:up|wide:text size, comma separated; actions presses buttons")
    ap.add_argument("--motion", action="store_true", help="leave animations on")
    ap.add_argument("--add-copy", default="add_copy", help="WelcomeActivity.EXTRA_ADD_COPY")
    c = Check(ap.parse_args())
    try:
        c.run()
        c.write()
    except Exception as e:   # the check broke, which says nothing about the launcher
        c.write(broke="%s: %s" % (type(e).__name__, str(e)[:300]))
        raise
    finally:
        with open(os.path.join(c.a.out, "logcat-%s.txt" % c.a.part), "wb") as f:
            f.write(logcat())


if __name__ == "__main__":
    main()
