#!/usr/bin/env python3
"""One-off check: the first setup when Steam says no, falls silent, or the phone has no connection. The app under test signs
its made-up account in as Steam's guest (branches check-guest-*), who owns nothing. --steps, ";" between: refused | silent"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "nextbeta.py"), encoding="utf-8").read().split("\nap = argparse")[0], "nextbeta.py", "exec"))

OTHER = "896660 896661 4030636686672900410"   # a free server program, 1.9 GB: pieces really come


class Guest(NextBeta):
    def turn_to(self, lang, way, font):
        """Like look(), but the app keeps running."""
        self.sh("settings put system font_scale %s" % font); self.turn(way)
        self.sh("cmd locale set-app-locales %s --locales %s" % (PKG, lang)); time.sleep(5)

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
