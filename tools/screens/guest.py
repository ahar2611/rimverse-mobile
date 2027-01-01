#!/usr/bin/env python3
"""One-off check: the first setup when Steam says no, falls silent, or the phone has no connection. The app under test signs
its made-up account in as Steam's guest (branches check-guest-*), who owns nothing. --steps, ";" between: refused | silent | cut"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "nextbeta.py"), encoding="utf-8").read().split("\nap = argparse")[0], "nextbeta.py", "exec"))

OTHER = "896660 896661 4030636686672900410"   # a free server program, 1.9 GB: pieces really come


class Guest(NextBeta):
    def turn_to(self, lang, way, font):
        """Like look(), but the app keeps running."""
        self.sh("settings put system font_scale %s" % font); self.turn(way)
        self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, lang))
        self.sh("monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG, check=False); time.sleep(5)   # turn() leaves Android's home screen

    def begin(self, other):
        self.new_phone()
        self.look("l", "en", "up", "1.0")
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_low_memory_try=True, pd_play_time_told=True)
        self.app("mkdir -p files" + ("; echo %s > files/check-other.txt" % other if other else ""))
        self.sh("pm grant %s android.permission.POST_NOTIFICATIONS" % PKG, check=False)
        self.sh("logcat -c", check=False)
        self.start(wait=7)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es ask SIGNED" % PKG)
        self.t0 = time.time()
        if self.says(25, "Not now"):   # Steam Cloud's question: the download only starts after the answer
            self.any("Not now"); time.sleep(2)

    def see(self, tag):
        self.fact("%4d s: %s" % (time.time() - self.t0, [t for t in self.texts() if t][:16]))
        self.picture(tag)

    def comes(self, seconds, *words):
        got = self.says(seconds, *words)
        self.fact("%4d s: %s" % (time.time() - self.t0, "came: " + got if got else "did NOT come: %s" % (words,)))
        return got

    def refused(self):
        self.begin(None)
        time.sleep(3)
        for i in range(10):
            self.see("refused-%02d" % i)
            if self.says(1, "No RimWorld here"):
                break
            time.sleep(12)
        if self.says(1, "No RimWorld here"):
            for lang, way, font in (("en", "up", "1.0"), ("en", "wide", "1.0"), ("de", "up", "1.3"), ("fr", "wide", "1.3"), ("ru", "up", "1.3"), ("el", "wide", "1.3")):
                self.turn_to(lang, way, font)
                self.see("refused-%s-%s" % (lang, way))
            self.turn_to("en", "up", "1.0")
            self.any("Other ways to sign in"); time.sleep(2); self.see("refused-others")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
            self.online(False)   # the form shows a code that signs in: never in a public picture
            self.any("Use another account"); time.sleep(4); self.see("refused-other-account")
            self.stop(); self.online(True)
        self.lines()

    def notes(self):
        return self.sh("cat $(find /data/user/0/%s /data/media/0/Android/data/%s -name depot.config 2>/dev/null | head -1) 2>/dev/null < /dev/null" % (PKG, PKG), check=False)

    def cut(self):
        """The app is ended when the library has written the first part down as installed, then opened again."""
        self.begin(OTHER + " 1006 4559160656493359681")
        self.sh("adb root", check=False)
        end = time.time() + 300
        while time.time() < end and "4030636686672900410" not in self.notes():
            time.sleep(1)
        self.see("cut-1-before"); self.fact("the library's notes: " + re.sub(r"\s+", " ", self.notes()))
        self.sh("kill -9 $(pidof %s)" % PKG, check=False); self.t0 = time.time(); time.sleep(3)
        self.lines(); self.sh("logcat -c", check=False)
        self.start(wait=7); self.see("cut-2-opened-again")
        for word in ("Resume", "Continue", "Try again", "Download", "Continue with Steam"):
            if self.says(1, word):
                self.fact("tapped " + word); self.any(word); time.sleep(5); self.see("cut-3-" + word.replace(" ", "-")); break
        end = time.time() + 420
        while time.time() < end and "pieces missing" not in self.sh("logcat -d -s RimDroid/SteamDL", check=False):
            time.sleep(5)
        self.see("cut-4-end"); self.lines()

    def lines(self):
        keep = re.compile(r"attempt|DONE|FAILED|Logged on|Connection lost|Disconnected|setup failed|stands still|goes on|Steam:")
        self.fact("log: " + "\n".join(l for l in self.sh("logcat -d", check=False).split("\n") if "RimDroid" in l and keep.search(l) and "%  (" not in l)[-5000:])

    def silent(self):
        """In the middle of the download Steam's servers fall silent, later the phone loses its connection."""
        self.begin(OTHER)
        uid = re.search(r"userId=(\d+)|uid=(\d+)", self.sh("dumpsys package " + PKG, check=False))
        uid = [g for g in uid.groups() if g][0]
        self.sh("adb root", check=False)
        def percent():
            m = [int(t) for t in self.texts() if re.fullmatch(r"\d{1,3}", t)]
            return m[0] if m else -1
        end = time.time() + 240
        while time.time() < end and percent() < 3:
            time.sleep(3)
        self.see("silent-1-moves")
        block = "%s -I OUTPUT -m owner --uid-owner " + uid + " -j DROP"
        for t in ("iptables", "ip6tables"):
            self.fact("blocked: %s" % (self.sh(block % t + " 2>&1", check=False).strip() or "ok"))
        self.t0 = time.time()
        self.comes(90, "No answer from Steam yet"); self.see("silent-2-steam-silent")
        for lang, way, font in (("en", "wide", "1.0"), ("de", "up", "1.3"), ("fr", "wide", "1.3"), ("ru", "up", "1.3"), ("ja", "up", "1.0")):
            self.turn_to(lang, way, font)
            self.see("silent-%s-%s" % (lang, way))
        self.turn_to("en", "up", "1.0")
        p = percent()
        for t in ("iptables", "ip6tables"):
            self.sh("%s -F OUTPUT" % t, check=False)
        self.t0 = time.time()
        for _ in range(60):
            if not self.says(1, "No answer from Steam yet") and percent() > p:
                break
            time.sleep(2)
        self.fact("%4d s after the servers answer again: %s %%, before %s %%" % (time.time() - self.t0, percent(), p))
        self.see("silent-3-goes-on")
        p = percent()
        self.sh("svc wifi disable; svc data disable"); self.t0 = time.time()
        self.comes(90, "Waiting for a connection"); self.see("silent-4-no-connection")
        self.sh("svc wifi enable; svc data enable"); self.t0 = time.time()
        for _ in range(60):
            if not self.says(1, "Waiting for a connection", "No answer from Steam yet") and percent() > p:
                break
            time.sleep(2)
        self.fact("%4d s after the connection is back: %s %%, before %s %%" % (time.time() - self.t0, percent(), p))
        self.see("silent-5-goes-on")
        self.lines()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Guest(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
