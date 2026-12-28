#!/usr/bin/env python3
"""One-off check of the Steam sign-in page: the form, "Is this safe?", the QR code (never in a picture: it is painted over)."""
import argparse, html, io, os, re, sys, time
from PIL import Image, ImageDraw
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG, RES, logcat
import xml.etree.ElementTree as ET
WELCOME = "com.rimdroid.premium.WelcomeActivity"


def words(lang):
    out = {}
    for d in ("values", {"en": "values", "id": "values-in"}.get(lang, "values-" + lang.replace("-", "-r"))):
        for f in sorted(os.listdir(os.path.join(RES, d))):
            if f.startswith("strings"):
                for m in re.finditer(r'<string name="(\w+)"[^>]*>(.*?)</string>', open(os.path.join(RES, d, f), encoding="utf-8").read(), re.S):
                    out[m[1]] = html.unescape(m[2]).replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n")
    return out


class SignIn(Check):
    facts = []
    lang = "en"
    last = []

    def fact(self, ok, what):
        self.facts.append(("ok   " if ok else "FAIL ") + what)
        self.say(self.facts[-1])

    def w(self, name):
        return words(self.lang).get(name, name)

    def full(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return list(ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node"))
        except ET.ParseError:
            return []

    def box(self, rid, nodes=None):
        for n in nodes if nodes is not None else self.full():
            if (n.get("resource-id") or "").endswith(":id/" + rid):
                return tuple(map(int, re.findall(r"\d+", n.get("bounds"))))
        return None

    def tap(self, rid, wait=2.0):
        b = self.box(rid)
        if not b:
            self.fact(False, "not there to tap: " + rid)
            return False
        self.sh("input tap %d %d" % ((b[0] + b[2]) // 2, (b[1] + b[3]) // 2))
        time.sleep(wait)
        return True

    def hidden_shot(self, tag):
        """A picture without the code to scan: its square is painted white, and without a square there is no picture."""
        b = self.box("w_qr")
        if not b:
            self.fact(False, tag + ": no square for the code, no picture taken")
            return
        real = Image.open(io.BytesIO(self.adb("exec-out", "screencap", "-p", binary=True, timeout=60))).convert("RGB")
        dark = sum(1 for p in real.crop(b).convert("L").resize((60, 60)).getdata() if p < 90)
        self.fact(500 < dark < 2700, "%s: a code is in the square (%d of 3600 points dark, %dx%d)" % (tag, dark, b[2] - b[0], b[3] - b[1]))
        ImageDraw.Draw(real).rectangle((b[0] - 2, b[1] - 2, b[2] + 2, b[3] + 2), fill=(255, 255, 255))
        real.save(os.path.join(self.a.out, "shots", tag + ".jpg"), quality=92)
        self.shots.append(tag)
        self.fact(True, "%s: the square %s" % (tag, b))

    def fresh(self, **more):
        self.new_phone()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_data_ask=False, pd_played_mods_told=True, pd_low_memory_try=True, **more)

    def shown(self):
        return [r for r in ("w_form", "w_safe", "w_scan", "w_qr_card", "w_primary", "w_gog", "w_secondary") if self.box(r, self.last)]

    def state(self, tag, want):
        self.last = self.full()
        got = self.shown()
        self.fact(got == want, "%s: on the screen %s%s" % (tag, got, "" if got == want else ", wanted %s" % want))

    # ---- what is checked ----

    def way(self):
        """In and out of each step, upright: a first setup, then the sign-in from Settings."""
        FORM = ["w_form", "w_safe", "w_scan", "w_primary", "w_secondary"]
        SCAN = ["w_qr_card", "w_secondary"]
        START = ["w_primary", "w_gog", "w_secondary"]
        self.look("x", "en", "up", "1.0")
        self.fresh()
        self.start(wait=8)
        self.state("start", START)
        self.shot("way-1-start")
        self.tap("w_primary"); self.state("form", FORM); self.shot("way-2-form")
        self.tap("w_safe", 3); self.shot("way-3-safe")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        self.state("the sheet is closed again", FORM)
        self.tap("w_scan", 12); self.state("code", SCAN); self.hidden_shot("way-4-code")
        time.sleep(40); self.hidden_shot("way-4-code-renewed")
        # A code that ran out behind the notifications, and the app left and opened again.
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.start(wait=12); self.state("code after leaving the app", SCAN); self.hidden_shot("way-5-code-again")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2); self.state("Back from the code", FORM)
        self.tap("w_scan", 3); self.tap("w_secondary"); self.state("the button back from the code", FORM)
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2); self.state("Back from the form", START)
        self.tap("w_primary")
        self.tap("w_pass", 3); self.last = self.full(); self.shot("way-6-typing")
        self.state("typing", ["w_form", "w_safe", "w_primary", "w_secondary"])
        self.tap("w_safe", 3); self.shot("way-7-safe-from-typing")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        # Offline: said, and by itself fine again.
        self.online(False)
        self.tap("w_scan", 8)
        said = [n.get("text") for n in self.full() if n.get("text")]
        self.fact(self.w("pd_w_no_connection") in said, "offline the code's page says so: %s" % said)
        self.shot("way-8-offline")
        self.online(True); time.sleep(20)
        said = [n.get("text") for n in self.full() if n.get("text")]
        self.fact(self.w("pd_w_scan_how") in said, "online again it goes on by itself: %s" % said)
        self.hidden_shot("way-9-online-again")
        self.crashes("way")
        # From Settings: only the sign-in, and Back goes back there.
        self.fresh()
        self.stand_in()
        self.start(wait=8)
        self.start(WELCOME, "--ez sign_in true", wait=4)
        self.state("from Settings", FORM)
        self.tap("w_scan", 3); self.sh("input keyevent KEYCODE_BACK"); time.sleep(2); self.state("from Settings, Back from the code", FORM)
        self.tap("w_secondary", 3)
        self.fact(self.front().endswith("PremiumActivity"), "from Settings, Back from the form: %s" % self.front())
        self.crashes("settings")
        # The links.
        self.start(WELCOME, "--ez sign_in true", wait=4)
        self.tap("w_safe", 3)
        self.sh("logcat -c", check=False)
        for name in ("pd_safe_scan", "pd_safe_source", "pd_set_privacy_policy"):
            hit = [n for n in self.full() if n.get("text") == self.w(name)]
            if not hit:
                self.fact(False, "no row " + name); continue
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", hit[0].get("bounds")))
            self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2)); time.sleep(4)
            gone = re.findall(r"act=android.intent.action.VIEW dat=(\S+)", self.sh("logcat -d -b system,main -v brief", check=False))
            self.fact(bool(gone), "%s opens %s" % (name, gone[-1:]))
            self.sh("logcat -c", check=False)
            if not self.front().endswith("WelcomeActivity"):
                self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
            if not self.front().endswith("WelcomeActivity"):
                self.start(WELCOME, "--ez sign_in true", wait=4); self.tap("w_safe", 3)
        self.crashes("links")

    def looks(self):
        """Each page in several shapes, sizes and languages; the code painted over."""
        for one in self.a.looks.split(","):
            phone, self.lang, way, font = one.split(":")
            self.a.size, self.a.density = {"big": ("1080x2340", 420), "small": ("720x1520", 320)}[phone]
            self.sh("wm density %d" % self.a.density)
            tag = "%s-%s-%s-%s" % (phone, self.lang, way, font)
            self.look("x", self.lang, way, font)
            self.fresh()
            self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, self.lang))
            self.start(WELCOME, "--ez sign_in true", wait=6)
            if self.audit(tag + "-form", [], "WelcomeActivity", "form"):
                self.shot(tag + "-form")
            self.tap("w_safe", 3)
            if self.audit(tag + "-safe", [], "WelcomeActivity", "safe"):
                self.shot(tag + "-safe")
                self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --ei scroll 1" % PKG); time.sleep(1.8)
                self.shot(tag + "-safe-2", None)
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
            self.tap("w_scan", 12)
            if self.audit(tag + "-code", [], "WelcomeActivity", "code"):
                self.hidden_shot(tag + "-code")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
            self.tap("w_user", 3)
            self.shot(tag + "-typing")
            if self.wide:
                self.over_keyboard(tag)
            else:
                self.sh("input text madeup"); time.sleep(1.5); self.shot(tag + "-typed")
                self.fact("madeup" in [n.get("text") for n in self.full()], tag + ": the name is typed as it is")
            # As if Steam had asked for its Guard code (test builds can show that step without an account).
            self.fresh()
            self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, self.lang))
            self.start(WELCOME, "--ez sign_in true", wait=6)
            if self.audit(tag + "-guard", ["--es", "ask", "CODE"], "WelcomeActivity", "guard"):
                self.shot(tag + "-guard")
                self.tap("w_code", 3)
                self.shot(tag + "-guard-typing")
                self.sh("input text AB12"); time.sleep(1.5); self.shot(tag + "-guard-typed")
            self.fresh()
            self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, self.lang))
            self.start(WELCOME, "--ez sign_in true", wait=6)
            if self.audit(tag + "-approve", ["--es", "ask", "APPROVE"], "WelcomeActivity", "approve"):
                self.shot(tag + "-approve")
            # The first page of a new phone, with every way in.
            self.fresh()
            self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, self.lang))
            self.start(wait=16 if self.wide else 8)
            if self.audit(tag + "-start", [], "WelcomeActivity", "start"):
                self.hidden_shot(tag + "-start") if self.wide else self.shot(tag + "-start")
                card, go = self.box("w_qr_card"), self.box("w_primary")
                if self.wide and card and go:
                    self.fact(go[1] - card[3] >= 8 * self.a.density // 160, "%s: %d px between the code and the button" % (tag, go[1] - card[3]))
            self.crashes(tag)

    def over_keyboard(self, tag):
        """On its side both fields and the button stand in one row above the keyboard, and what is typed stays there."""
        ns = self.full()
        got = {r: self.box(r, ns) for r in ("w_user", "w_pass", "w_go")}
        self.fact(all(b and b[3] - b[1] > 40 for b in got.values()), "%s: over the keyboard %s" % (tag, got))
        if not all(got.values()):
            return
        self.fact(max(b[1] for b in got.values()) - min(b[1] for b in got.values()) < 6, tag + ": all in one row")
        self.fact(got["w_user"][2] <= got["w_pass"][0] and got["w_pass"][2] <= got["w_go"][0], tag + ": one beside the other")
        self.sh("input text madeup"); time.sleep(1.5)
        self.shot(tag + "-typed")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2.5)   # closes the keyboard
        self.last = self.full()
        self.state(tag + ": the keyboard is gone", ["w_form", "w_safe", "w_scan", "w_primary", "w_secondary"])
        self.fact("madeup" in [n.get("text") for n in self.last], tag + ": the name is still there")
        self.shot(tag + "-typed-closed")

    def turning(self):
        """The phone is turned on each step: it stays there."""
        self.look("x", "en", "up", "1.0")
        self.fresh()
        self.sh("settings put system accelerometer_rotation 0")
        self.start(WELCOME, "--ez sign_in true", wait=5)
        self.tap("w_scan", 10)
        self.sh("wm size 2340x1080"); time.sleep(12)
        self.wide = True
        self.state("turned with the code", ["w_qr_card", "w_secondary"])
        self.hidden_shot("turned-code")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(3)
        self.state("turned, the form", ["w_form", "w_safe", "w_scan", "w_primary", "w_secondary"])
        self.shot("turned-form")
        self.sh("wm size 1080x2340"); time.sleep(5)
        self.wide = False
        self.state("and back upright", ["w_form", "w_safe", "w_scan", "w_primary", "w_secondary"])
        self.crashes("turning")

    def run(self):
        self.prepare()
        for s in self.a.steps.split(","):
            getattr(self, s)()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "g", False, 42, "1080x2340", 420
SIDE = "big:en:wide:1.0,small:en:wide:1.0,small:el:wide:1.3,small:ja:wide:1.0,small:fr:wide:2.0,big:ja:wide:1.0,small:ru:wide:1.0"
UP = "big:en:up:1.0,small:de:up:1.3,small:fr:up:2.0,big:ja:up:1.0,small:el:up:1.3"
a.looks = SIDE if a.steps == "side" else UP
a.steps = a.steps.replace("side", "looks")
c = SignIn(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    f.write(logcat())
