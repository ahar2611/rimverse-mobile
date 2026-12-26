#!/usr/bin/env python3
"""One-off check of "Continue with GOG": from the sign-in to the installed game, with a made-up GOG (fakegog.py)."""
import argparse, html, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG, PREFS, RES
import fakegog

WELCOME, PAGE = "com.rimdroid.premium.WelcomeActivity", "com.rimdroid.premium.GogActivity"
GAME = "files/instances/RimWorld"
MB = 1 << 20


def words(lang):
    out = {}
    for d in ("values", {"en": "values", "id": "values-in"}.get(lang, "values-" + lang.replace("-", "-r"))):
        for f in sorted(os.listdir(os.path.join(RES, d))):
            if f.startswith("strings"):
                for m in re.finditer(r'<string name="(\w+)"[^>]*>(.*?)</string>', open(os.path.join(RES, d, f), encoding="utf-8").read(), re.S):
                    out[m[1]] = html.unescape(m[2]).replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n")
    return out


class Gog(Check):
    facts = []
    lang = "en"

    def fact(self, ok, what):
        self.facts.append(("ok   " if ok else "FAIL ") + what)
        self.say(self.facts[-1])

    # ---- the screen ----

    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return [(n.get("text") or n.get("content-desc") or "", n.get("bounds"), n.get("class") or "")
                    for n in ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node")]
        except ET.ParseError:
            return []

    def w(self, name):
        return words(self.lang).get(name, name)

    def sees(self, *texts):
        there = [t for t, _, _ in self.nodes()]
        return [t for t in texts if t in there]

    def wait_for(self, look, seconds, every=1.0):
        end = time.time() + seconds
        while time.time() < end:
            got = look()
            if got:
                return got
            time.sleep(every)
        return None

    def press(self, bounds):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", bounds))
        self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))

    def tap(self, text, wait=2.0, seconds=20):
        hit = self.wait_for(lambda: [b for t, b, _ in self.nodes() if t.strip() == text], seconds)
        if not hit:
            self.fact(False, "not on the screen: " + text)
            self.shot("missing-" + re.sub(r"\W+", "-", text)[:30].strip("-"))
            return False
        self.press(hit[-1])
        time.sleep(wait)
        return True

    def text(self, tag):
        self.facts.append("     %s: %s" % (tag, [t for t, _, _ in self.nodes() if t]))
        self.say(self.facts[-1])

    def shot_text(self, tag):
        self.shot(tag)
        self.text(tag)

    # ---- the way ----

    def fresh(self, page=True):
        self.new_phone()
        self.app("mkdir -p files; printf http://10.0.2.2:%d > files/gog-test.txt" % fakegog.PORT)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_data_ask=False, pd_played_mods_told=True, pd_low_memory_try=True)
        self.sh("logcat -c", check=False)
        self.start(wait=6)
        if page:
            self.tap(self.w("pd_w_gog"))
            self.fact(bool(self.form()), "GOG's page is there")

    def form(self, seconds=40):
        look = lambda: (lambda f: f if len(f) >= 2 else None)([b for _, b, c in self.nodes() if c.endswith("EditText")])
        f = self.wait_for(look, seconds)
        if not f and self.front().endswith("GogActivity"):
            # Now and then the looker gets no list of what a web page shows, though it is there: a fresh look helps.
            self.facts.append("     (the page's list was empty: looked once more)")
            self.empties = getattr(self, "empties", 0) + 1
            self.shot("empty-list-%d" % self.empties)
            self.sh("input keyevent KEYCODE_HOME"); time.sleep(1.5)
            self.start(wait=3)
            f = self.wait_for(look, 20)
        return f

    def keyboards(self, on):
        """Korean, Japanese and Chinese keyboards turn typed letters into their own signs: off for those."""
        if on == getattr(self, "keys_on", True):
            return
        if not on:
            self.keys = self.sh("ime list -s", check=False).split()
        for k in self.keys:
            self.sh("ime %s %s" % ("enable" if on else "disable", k), check=False)
        if on and self.keys:
            self.sh("ime set " + self.keys[0], check=False)
        self.keys_on = on

    def sign_in(self, who, tag=None):
        """Types on GOG's page like a player."""
        for i in (0, 1):
            f = self.form()
            if not f or not getattr(self, "keys_on", True):
                # No list of what the page shows, or a keyboard that turns letters into signs: the page types by itself.
                self.facts.append("     (the page signed in by itself)")
                self.gog.auto = who
                self.wait_for(lambda: not self.gog.auto, 10)
                time.sleep(3)
                return
            self.press(f[i])
            time.sleep(1.5)
            self.sh("input text " + (who + "@example.com" if i == 0 else "made-up"))
            if tag and i == 0:
                self.shot(tag + "-typing")
        self.sh("input keyevent KEYCODE_ENTER")
        time.sleep(3)
        if self.sees("Log in now"):   # a slow machine lost the key
            self.sh("input keyevent KEYCODE_ENTER")
            time.sleep(3)

    def installed(self):
        """The game's own folders in the instance, once it is there."""
        return self.app("ls %s/Data 2>/dev/null" % GAME, check=False).split()

    def at_home(self):
        return self.front().endswith("PremiumActivity")

    def wait_done(self, tag, want, seconds=240):
        ok = self.wait_for(self.at_home, seconds, 2)
        time.sleep(3)
        self.fact(bool(ok), "%s: Home opens by itself" % tag)
        got = self.installed()
        self.fact(sorted(got) == sorted(["Core"] + want), "%s: in the game: %s" % (tag, got))
        there = {l.split()[-1].split("/")[0]: int(l.split()[4]) for l in self.app("cd %s/Data; ls -l */filler.bin" % GAME, check=False).split("\n") if l.startswith("-")}
        self.fact(sorted(there) == sorted(got) and all(n == self.size(name) for name, n in there.items()), "%s: whole files: %s" % (tag, there))
        left = self.app("find files -path '*gog_download*' 2>/dev/null; ls -a %s | grep gog" % GAME, check=False)
        self.fact(not left.strip(), "%s: no installer or mark stays behind: %r" % (tag, left[:200]))
        self.crashes(tag)

    def size(self, line):
        return (self.game_mb if line.startswith("Core") else self.dlc_mb) * MB

    def asked(self, tag, since=0):
        log = self.gog.log[since:]
        self.facts.append("     %s, what the app asked: %s" % (tag, "; ".join("%s %s = %s" % l for l in log)))
        self.fact(not any("WITH A TOKEN" in w for _, w, _ in log), tag + ": the file server never gets the token")

    def secrets(self, tag):
        """The sign-in must be neither in the log nor readable on the disk."""
        log = self.sh("logcat -d -v brief", check=False)
        bad = [l[:160] for l in log.split("\n") if "made-up-" in l or "sig=made-up" in l or "code=code" in l]
        self.fact(not bad, "%s: no token, code or signed address in the log %s" % (tag, bad[:3]))
        disk = self.app("grep -rl 'made-up-refresh\\|made-up-access' . 2>/dev/null", check=False)
        self.fact(not disk.strip(), "%s: no readable token on the phone %r" % (tag, disk[:200]))

    def gog_log(self, tag):
        lines = [l[-200:] for l in self.sh("logcat -d -v brief -s RimDroid/GOG:V RimDroid/Gog:V RimDroid/Setup:V PremiumSetup:V", check=False).split("\n") if "/" in l]
        self.facts.append("     %s, log: %s" % (tag, lines[-25:]))

    # ---- what is checked ----

    def whole(self):
        self.fresh(page=False)
        self.shot_text("whole-1-welcome")
        self.gog.rate = 7 * MB
        self.tap(self.w("pd_w_gog"))
        self.form()
        self.shot_text("whole-2-page")
        self.sign_in("wrong")
        time.sleep(2)
        self.fact(self.front().endswith("GogActivity"), "a wrong e-mail stays on GOG's page")
        self.sign_in("all", "whole-3")
        for n in range(4):
            time.sleep(4)
            self.shot("whole-4-getting-%d" % n)
        self.sh("cmd statusbar expand-notifications"); time.sleep(2)
        self.shot("whole-5-notification")
        self.sh("cmd statusbar collapse"); time.sleep(1)
        self.wait_done("whole", list(fakegog.DLC.values()))
        self.gog.rate = 0
        self.shot_text("whole-6-home")
        self.asked("whole")
        self.secrets("whole")
        self.gog_log("whole")
        time.sleep(3)
        self.page("store")
        self.shot_text("whole-7-store")
        self.page("settings")
        for n in range(12):
            if self.sees(self.w("pd_set_gog")):
                break
            self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --ei scroll %d" % (PKG, n + 1)); time.sleep(1.8)
        self.shot("whole-8-settings")
        self.tap(self.w("pd_set_gog"))
        self.shot_text("whole-9-sign-out")
        self.app("cat shared_prefs/gog_account.xml", check=False)
        hit = [b for t, b, _ in self.nodes() if t in (self.w("pd_set_sign_out"), self.w("pd_w_sign_out"), "Sign out")]
        self.fact(bool(hit), "the sheet has its button")
        if hit:
            self.press(hit[-1]); time.sleep(3)
        self.shot("whole-10-signed-out")
        said = self.app("cat shared_prefs/gog_account.xml 2>/dev/null", check=False)
        self.fact("<string" not in said, "signed out: nothing of the sign-in stays: %r" % said[-200:])
        self.fact(len(self.installed()) == 6, "signed out: the game stays")
        self.start(PAGE, wait=1)
        self.fact(bool(self.form()), "signed out: GOG's page asks again")
        self.crashes("whole-end")

    def page(self, name):
        self.start(wait=3)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es page %s" % (PKG, name)); time.sleep(4)

    def cut(self):
        self.fresh()
        self.gog.rate = 3 * MB
        self.gog.cuts = [9 * MB, 4 * MB]
        since = len(self.gog.log)
        self.sign_in("all")
        self.wait_for(lambda: sum("cut after" in str(l[2]) for l in self.gog.log[since:]) >= 2, 60)
        self.fact(any(re.search(r"from [1-9]", l[1]) for l in self.gog.log[since:]) or bool(
            self.wait_for(lambda: any(re.search(r"from [1-9]\d+$", w) for w in self.gate()), 40)), "after a cut it goes on where it was")
        time.sleep(3)
        self.shot("cut-1-goes-on")
        self.online(False)
        time.sleep(12)
        self.shot_text("cut-2-no-network")
        self.fact(self.front().endswith("WelcomeActivity"), "without a network it waits")
        self.online(True)
        time.sleep(14)
        self.shot("cut-3-network-back")
        time.sleep(4)
        before = len(self.gog.log)
        have = self.app("find files -path '*gog_download*' -name '*.part' -exec stat -c '%n %s' {} ';'", check=False)
        self.fact(True, "closed by force with: " + have)
        self.stop()
        time.sleep(2)
        self.start(wait=8)
        self.shot("cut-4-opened-again")
        self.fact(bool(self.wait_for(lambda: len(self.gog.log) > before + 1, 30)), "opened again, it goes on by itself")
        self.gog.rate = 12 * MB
        self.wait_done("cut", list(fakegog.DLC.values()))
        self.asked("cut", since)
        self.secrets("cut")
        self.gog_log("cut")

    def gate(self):
        """What is being sent right now isn't in the log yet: the .part file's growth tells as much."""
        size = lambda: int((self.app("cat files/gog_download/*.part files/*/gog_download/*.part 2>/dev/null | wc -c", check=False) or "0").split()[-1])
        a = size(); time.sleep(2); b = size()
        return ["from %d" % b] if b > a > 0 else []

    def none(self):
        self.fresh()
        self.sign_in("none")
        self.wait_for(lambda: self.sees(self.w("pd_gog_none_title")), 60)
        self.shot_text("none-1")
        self.fact(bool(self.sees(self.w("pd_gog_none_title"), self.w("pd_gog_none_meta"))), "an account without RimWorld is told so")
        self.tap(self.w("pd_gog_other_account"))
        self.fact(bool(self.form()), "another account: GOG's page is there again")
        self.sign_in("game")
        self.wait_done("none", ["Royalty"])
        self.asked("none")

        # ---- bought later: the Store brings it ----
        self.page("store")
        self.shot_text("none-2-store")
        self.gog.accounts["game"].add(1865538500)
        self.stop()
        # A look at the shop, as a player does it; what was bought there is here when they come back.
        self.page("store")
        self.gog.rate = 3 * MB
        self.tap(self.w("pd_s_get_gog"), wait=22)
        self.shot_text("none-3-shop")
        self.start(wait=4)
        if not self.sees("Biotech"):
            self.tap(self.w("pd_s_title"), wait=4)
        self.shot_text("none-3b-bought-biotech")
        self.tap(self.w("pd_s_download"), wait=3)
        self.shot_text("none-4-downloading")
        self.fact(bool(self.wait_for(lambda: "Biotech" in self.installed(), 90)), "the Store brings Biotech from GOG: %s" % self.installed())
        time.sleep(3)
        self.shot_text("none-5-there")
        left = self.app("find files -path '*gog_download*' 2>/dev/null", check=False)
        self.fact(not left.strip(), "nothing of it stays behind: %r" % left[:200])
        self.gog.rate = 0
        self.crashes("none")

    def room(self):
        self.fresh()
        self.gog.claim = 2000
        self.sign_in("all")
        self.wait_for(lambda: self.sees(self.w("pd_s_no_room_title")), 60)
        self.shot_text("room-1")
        self.fact(bool(self.sees(self.w("pd_s_no_room_title"))), "too little room is said before anything is downloaded")
        self.fact(not any(w.startswith("/cdn") for _, w, _ in self.gog.log), "and nothing was downloaded")
        self.gog.claim = 1
        self.tap(self.w("pd_s_retry"))
        self.wait_done("room", list(fakegog.DLC.values()))
        self.crashes("room")

    def expired(self):
        self.fresh()
        self.gog.rate = 5 * MB
        since = len(self.gog.log)
        self.sign_in("all")
        self.wait_for(lambda: any(w.startswith("/cdn/1094900565") for _, w, _ in self.gog.log[since:]), 60)
        self.gog.sign_everybody_out()
        self.wait_for(lambda: self.sees(self.w("pd_gog_expired")), 60)
        self.shot_text("expired-1")
        self.fact(bool(self.sees(self.w("pd_gog_expired"))), "a sign-in GOG no longer takes: it says to sign in again")
        self.tap(self.w("pd_w_sign_in"))
        self.fact(bool(self.form()), "GOG's page is there again")
        self.sign_in("all")
        self.gog.rate = 0
        self.wait_done("expired", list(fakegog.DLC.values()))
        games = [w for _, w, _ in self.gog.log[since:] if w.startswith("/cdn/1094900565")]
        self.fact(len(games) == 1, "the game itself was downloaded once: %s" % games)
        self.gog_log("expired")

        # ---- GOG out of order while the page opens, and while it downloads ----
        self.fresh(page=False)
        self.gog.down = True
        self.online(False)
        self.tap(self.w("pd_w_gog"))
        time.sleep(4)
        self.shot_text("expired-2-page-offline")
        self.gog.down = False
        self.online(True)
        self.fact(bool(self.form()), "the connection comes back while the page is open: GOG's page loads by itself")
        self.shot("expired-3-page-back")
        self.crashes("expired")

    def browser(self):
        chrome = self.sh("pm path com.android.chrome", check=False)
        self.fact("package:" in chrome, "this phone has Chrome: " + chrome[:80])
        self.sh("echo '_ --disable-fre --no-first-run --no-default-browser-check' > /data/local/tmp/chrome-command-line; chmod 644 /data/local/tmp/chrome-command-line; "
                "am set-debug-app --persistent com.android.chrome", check=False)
        self.fresh()
        self.shot("browser-0-page")
        self.tap("Google")
        self.shot_text("browser-1-sheet")
        self.fact(self.front().endswith("GogActivity"), "Google does not open inside the app")
        # GOG's page waits two minutes for that window with everything switched off: after a no it must take a password.
        self.tap("Cancel")
        f = self.form()
        if f:
            self.press(f[0]); time.sleep(1.5)
            self.sh("input text still"); time.sleep(1)
        self.shot("browser-1b-after-a-no")
        self.fact(bool(self.sees("still")), "after a no, the form can be used")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(1.5)
        self.tap("Google")
        self.tap(self.w("pd_gog_open_browser"), wait=8)
        self.shot_text("browser-2-tab")
        self.fact("chrome" in self.front(), "the browser's tab is open: " + self.front())
        self.tap(self.w("pd_gog_tab_back"), wait=3)
        self.shot_text("browser-3-too-early")
        self.fact(bool(self.sees(self.w("pd_gog_early_title"))), "back too early: it says so")
        self.tap(self.w("pd_gog_open_browser"), wait=8)
        self.tap("Google", wait=5)
        self.shot_text("browser-4-linked")
        self.tap("Continue as Somebody", wait=5)
        self.shot_text("browser-5-empty-page")
        self.back_to_us()
        self.shot("browser-6-back")
        self.wait_done("browser", list(fakegog.DLC.values()))
        self.asked("browser")
        self.secrets("browser")

        # ---- the button at the bottom, and Android closing the app while the browser is open ----
        self.fresh()
        self.tap(self.w("pd_gog_other"))
        self.tap(self.w("pd_gog_open_browser"), wait=8)
        self.shot_text("browser-7-known")
        self.fact(not self.sees("Log in now"), "the browser still knows the account: nothing to type")
        pid = self.sh("pidof " + PKG, check=False)
        self.sh("kill -9 " + pid, check=False)
        time.sleep(2)
        self.tap(self.w("pd_gog_tab_back"), wait=6)
        self.shot_text("browser-8-app-was-closed")
        self.wait_done("closed", list(fakegog.DLC.values()))
        self.crashes("browser")

    def back_to_us(self):
        """"Back to Rimverse"; once more when the other company's window had stayed in front of GOG's page."""
        self.tap(self.w("pd_gog_tab_back"), wait=6)
        if "chrome" in self.front():
            self.shot_text("browser-5b-once-more")
            self.fact(True, "the other window had stayed open: the tab came again, one more tap")
            self.tap(self.w("pd_gog_tab_back"), wait=5)

    def looks(self):
        """The new screens in many languages, sizes and both ways; a finding of TextFitAudit is a fact."""
        self.gog.accounts["empty"] = {5}
        for one in self.a.looks.split(","):
            self.lang, way, font = one.split(":")
            tag = "%s-%s-%s" % (self.lang, way, font)
            self.new_phone()
            self.app("mkdir -p files; printf http://10.0.2.2:%d > files/gog-test.txt" % fakegog.PORT)
            self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_data_ask=False, pd_played_mods_told=True, pd_low_memory_try=True)
            self.look("g", self.lang, way, font)
            self.keyboards(self.lang[:2] not in ("ko", "ja", "zh"))
            self.one_screen(tag, "welcome", expect="WelcomeActivity")
            self.start(PAGE, wait=1)
            self.form()
            time.sleep(2)
            self.seen(tag, "page", "GogActivity")
            self.tap(self.w("pd_gog_other"))
            self.seen(tag, "browser", "GogActivity")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(1.5)
            self.start(PAGE, "-f 0x24000000", wait=2)
            self.seen(tag, "early", "GogActivity")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(1.5)
            self.stop()
            if way == "up":
                self.start(wait=5)
                self.tap(self.w("pd_w_gog"))
                self.sign_in("empty")
                self.wait_for(lambda: self.sees(self.w("pd_gog_none_title")), 40)
                self.seen(tag, "none", "WelcomeActivity")
                self.tap(self.w("pd_gog_other_account"))
                self.gog.rate = 4 * MB
                self.sign_in("all")
                time.sleep(5)
                self.online(False)
                time.sleep(9)
                self.seen(tag, "waiting", "WelcomeActivity")
                self.gog.sign_everybody_out()
                self.online(True)
                self.wait_for(lambda: self.sees(self.w("pd_gog_expired")), 60, 2)
                self.seen(tag, "expired", "WelcomeActivity")
                self.stop()
                self.gog.rate = 0
            self.stand_in()
            self.start(wait=4)
            self.audit(tag + "-store", ["--es", "page", "store"], "PremiumActivity", "store")
            time.sleep(2)
            self.shot(tag + "-store")
            self.crashes(tag)

    def seen(self, tag, page, expect):
        if self.audit("%s-%s" % (tag, page), [], expect, page):
            self.shot("%s-%s" % (tag, page))

    def findings(self):
        d = os.path.join(self.a.out, "text")
        for f in sorted(os.listdir(d)):
            for line in open(os.path.join(d, f), encoding="utf-8").read().split("\n")[1:]:
                if line.strip() and not line.startswith(("ROW", "OK", "#")):
                    self.facts.append("text %s: %s" % (f, line[:200]))

    def run(self):
        self.game_mb, self.dlc_mb = 60, 12
        self.gog = fakegog.Gog(self.game_mb, self.dlc_mb)
        fakegog.serve(self.gog)
        self.prepare()
        self.look("g", "en", "up", "1.0")
        for step in self.a.steps.split(";"):
            name, _, self.a.looks = step.partition("=")
            self.facts.append("== " + name)
            self.gog.rate, self.gog.cuts, self.gog.claim, self.gog.down = 0, [], 1, False
            try:
                getattr(self, name)()
            except Exception as e:
                self.fact(False, "%s broke: %s: %s" % (name, type(e).__name__, str(e)[:300]))
                try:
                    self.online(True)
                    self.shot(name + "-broke")
                except Exception:
                    pass
            with open(os.path.join(self.a.out, "logcat-%s.txt" % name), "w", encoding="utf-8") as f:
                f.write(self.sh("logcat -d -v time", check=False))
        self.findings()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density, a.looks = "g", False, 40, "1080x2340", 420, ""
c = Gog(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
