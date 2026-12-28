#!/usr/bin/env python3
"""The exact release file on an emulator: update over the last beta, and a fresh install. Launcher only."""
import argparse, os, re, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check
from check import PKG, PREFS
sys.argv, keep = ["x"], sys.argv
import importlib
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "one_switch.py"), encoding="utf-8").read()
ns = {"__file__": os.path.join(os.path.dirname(os.path.abspath(__file__)), "one_switch.py"), "__name__": "one"}
exec(src.split("\nap = argparse.ArgumentParser()")[0], ns)
One, strings = ns["One"], ns["strings"]
sys.argv = keep


class Release(One):
    """A release build is not debuggable, so its data is reached as root."""
    def app(self, cmd, **kw):
        d = "/data/data/" + PKG
        out = self.sh("cd %s && sh -c '%s'" % (d, cmd), **kw)
        if "cat >" in cmd or "tar xf" in cmd or "mkdir" in cmd:
            self.sh("U=$(stat -c %%u %s); chown -R $U:$U %s/files %s/shared_prefs; restorecon -R %s/files %s/shared_prefs" % ((d,) * 5), check=False)
        return out

    def version(self):
        said = self.sh("dumpsys package " + PKG, check=False)
        return " ".join(re.findall(r"versionName=(\S+)", said)[:1] + re.findall(r"versionCode=(\d+)", said)[:1])

    def pic(self, label):
        self.shot(label)
        self.crashes(label)

    def close_all(self, *texts):
        for t in texts:
            if self.sees(t):
                self.tap(t)

    def gog(self):
        """Only GOG's real sign-in page in the release file, looked at three times; nothing is typed there."""
        self.prepare(); self.look("r", "en", "up", "1.0")
        self.start(wait=10)
        self.tap("Continue with GOG")
        if self.sees("Try anyway"):
            self.tap("Try anyway")
        for i in (1, 2, 3):
            time.sleep(12)
            self.pic("gog-%d" % i)
        self.facts.append("     words: %s" % [w for w, _ in self.nodes() if w][:30])
        self.sh("dumpsys package com.google.android.webview | grep -m1 versionName > /sdcard/v.txt", check=False)
        self.facts.append("     web view " + self.sh("cat /sdcard/v.txt", check=False).strip())

    def run(self):
        if os.environ.get("ONLY") == "gog":
            return self.gog()
        s = strings("en")
        new, self.a.apk = self.a.apk, self.a.old
        self.prepare()   # installs the last beta
        abi = self.sh("getprop ro.product.cpu.abilist")
        self.fact("arm64" in abi, "the emulator runs phone code: " + abi)
        self.look("r", "en", "up", "1.0")
        self.start(wait=10)
        self.fact("WelcomeActivity" in self.front(), "last beta (%s), new phone: Welcome page (%s)" % (self.version(), self.front()))
        self.pic("old-1-welcome")
        self.stop()
        self.stand_in()
        self.start(wait=12)
        self.pic("old-2-beta-welcome")
        if self.sees(s["pd_bw_yes"]):
            self.tap(s["pd_bw_yes"])
        self.pic("old-3-home")
        self.stop()
        had = self.sh("cd /data/data/%s/files/instances && find . -type f -print0 | sort -z | xargs -0 md5sum" % PKG)
        self.adb("install", "-r", new, timeout=600)
        self.fact(True, "updated in place to " + self.version())
        now = self.sh("cd /data/data/%s/files/instances && find . -type f -print0 | sort -z | xargs -0 md5sum" % PKG)
        self.fact(had == now, "the game folder and the colonies are the same (%d files)" % len(now.splitlines()))
        before = self.asked()
        self.start(wait=12)
        self.fact(not self.sees(s["pd_dm_title"]) and not self.sees(s["pd_bw_yes"]), "after the update: nothing asks about sharing again")
        self.pic("new-1-after-update")
        self.facts.append("     the answer was yes before the update; asked our bot %d times since (Discord news)" % (self.asked() - before))
        self.pic("new-2-home")
        for page in ("Mods", "Store", "Settings", "Colonies"):
            if self.tap(page):
                self.pic("new-2-" + page.lower())
        self.crashes("update")
        # a fresh phone
        self.adb("uninstall", PKG, timeout=120)
        self.adb("install", new, timeout=600)
        self.start(wait=10)
        self.fact("WelcomeActivity" in self.front(), "fresh install of %s: Welcome page" % self.version())
        self.fact(not any("setup and loading" in t.lower() for t, _ in self.nodes()), "no sharing row on it")
        self.pic("new-3-welcome")
        # The Steam sign-in: the form, "Is this safe?", the page with the code (no network to Steam here, so no code)
        if self.tap("Continue with Steam"):
            if self.sees("Try anyway"):
                self.tap("Try anyway")
            time.sleep(3)
            self.fact(self.sees("Sign in with a QR code"), "Steam's form, upright, offers the QR code")
            self.pic("new-3-steam-form")
            self.fact(bool(self.tap("Is this safe?")), "Is this safe? can be tapped"); time.sleep(2)
            self.fact(self.sees("Your password is never saved") and self.sees("Virus scan of this version"), "its sheet says what is kept and links the scan")
            self.pic("new-3-steam-safe")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
            self.tap("Sign in with a QR code"); time.sleep(8)
            self.pic("new-3-steam-code")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
            self.fact(self.sees("Sign in with a QR code"), "Back: from the code to the form")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        # GOG's real sign-in page, only looked at: nothing is typed there
        if self.tap("Continue with GOG"):
            if self.sees("Try anyway"):   # this phone has 4 GB
                self.tap("Try anyway")
            time.sleep(20)
            self.fact("GogActivity" in self.front(), "Continue with GOG opens its page (%s)" % self.front())
            words = [w for w, _ in self.nodes() if w]
            fields = self.sh("cat /sdcard/u.xml", check=False).count("android.widget.EditText")
            self.facts.append("     fields: %d, words: %s" % (fields, words[:25]))
            self.pic("new-3-gog")
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(3)
            self.fact("WelcomeActivity" in self.front(), "Back: the Welcome page again (%s)" % self.front())
        self.turn("wide")
        self.start(wait=5)
        self.pic("new-4-welcome-wide")
        self.turn("up")
        self.stop()
        self.stand_in()
        before = self.asked()
        self.start(wait=12)
        self.fact(self.sees(s["pd_bw_game_meta"]), "with a game: the beta welcome names everything that is shared")
        self.fact(self.asked() == before, "nothing goes while it is open")
        self.pic("new-5-beta-welcome")
        self.tap(s["pd_bw_no"])
        self.fact(self.pref("pd_share_device_results") == "false" and self.waiting() is None, "Turn off: the switch is off, nothing waits")
        self.fact(self.asked() == before, "and nothing went to our bot")
        self.pic("new-6-home")
        for page in ("Mods", "Store", "Settings", "Colonies"):
            if self.tap(page):
                self.pic("new-7-" + page.lower())


ap = argparse.ArgumentParser()
for k in ("apk", "old", "out", "part"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.size, a.density, a.motion, a.minutes = "p", "1080x2340", 420, False, 12
c = Release(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
