#!/usr/bin/env python3
"""One-off check of the exact release file: over the last beta (--apk2), and on a new phone. --steps: update;small;new"""
import os, re, shlex, time
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "nextbeta.py"), encoding="utf-8").read().split("\nap = argparse")[0], "nextbeta.py", "exec"))

D = "/data/data/" + PKG
ALL = "cd %s/files && find . -type f ! -name '*.log' ! -path './logs/*' -print0 | sort -z | xargs -0 md5sum" % D


class Release8(NextBeta):
    BAR = {"Home": 163, "Colonies": 351, "Mods": 539, "Store": 727, "Settings": 916, "Start": 163, "Kolonien": 351, "Einstellungen": 916}
    wide = False

    def nodes(self):
        """On Android 11 and 12 this tool gets 0,0 for our bar's buttons (see a11.py): they stay in the same place."""
        out = []
        for t, b in super().nodes():
            if b == "[0,0][0,0]" and t in self.BAR and not self.wide:
                x = self.BAR[t]; b = "[%d,2180][%d,2260]" % (x - 60, x + 60)
            out.append((t, b))
        return out

    def turn(self, way):
        self.wide = way == "wide"
        if int(self.sh("getprop ro.build.version.sdk")) > 32:
            return super().turn(way)
        w, h = self.a.size.split("x")
        self.sh("wm size " + (h + "x" + w if self.wide else w + "x" + h))
        self.sh("wm user-rotation lock 0 || wm set-user-rotation lock 0", check=False)

    def look(self, tag, lang, way, font):
        if int(self.sh("getprop ro.build.version.sdk")) > 32:
            return super().look(tag, lang, way, font)
        self.stop(); self.sh("settings put system font_scale %s" % font); self.turn(way); time.sleep(1)
    def app(self, cmd, **kw):
        """A release file can't be entered with run-as: as root, and what was written belongs to the app again."""
        out = self.sh("cd %s && sh -c %s" % (D, shlex.quote(cmd)), **kw)
        if any(w in cmd for w in ("cat >", "tar xf", "mkdir", "cp ", "rm ")):
            self.sh("U=$(stat -c %%u %s); for d in files shared_prefs; do [ -d %s/$d ] && chown -R $U:$U %s/$d && restorecon -R %s/$d; done" % (D, D, D, D), check=False)
        return out

    def number(self):
        d = self.sh("dumpsys package " + PKG, check=False)
        return " ".join(re.findall(r"versionName=(\S+)", d)[:1] + re.findall(r"versionCode=(\d+)", d)[:1])

    def files(self):
        return dict((l[34:], l[:32]) for l in self.sh(ALL, timeout=300).split("\n") if len(l) > 34)

    def settings(self):
        xml = self.app("cat " + PREFS, check=False)
        return {m[2]: (m[3] or "") + (m[4] or "") for m in re.finditer(r'<(\w+) name="([^"]+)"(?: value="([^"]*)")?[^>]*?(?:/>|>(.*?)</\1>)', xml, re.S)}

    def pages(self, tag):
        for p, want in (("mods", "PremiumActivity"), ("store", ""), ("settings", ""), ("colonies", "")):
            word = {"mods": ("Mods",), "store": ("Store", "Shop"), "settings": ("Settings", "Einstellungen"), "colonies": ("Colonies", "Kolonien")}[p]
            got = self.any(*word)
            time.sleep(5)
            self.picture(tag + "-" + p)
            self.fact("%s %s: %s, in front %s, %s" % (tag, p, "tapped" if got else "NO SUCH BUTTON", self.front(), self.texts()[:14]))
            if PKG not in self.front():
                self.problem(tag, "%s is not open" % p)
        self.crashes(tag)

    def old_phone(self):
        new, self.a.apk = self.a.apk, self.a.apk2
        self.new_phone_once()
        self.a.apk = new
        self.fact("before: " + self.number())

    def new_phone_once(self):
        """The old version, as a player has it."""
        self.sh("pm uninstall " + PKG, check=False)
        self.adb("install", "-g", self.a.apk, timeout=600)

    def over(self):
        self.adb("install", "-r", self.a.apk, timeout=600)
        self.fact("updated in place to: " + self.number())

    def update(self):
        self.old_phone()
        self.look("l", "en", "up", "1.0")
        self.start(wait=8); self.picture("old-1-welcome"); self.stop()
        self.stand_in()
        self.start(wait=12); self.picture("old-2-first")
        self.any("Keep it on", "An lassen"); time.sleep(3)
        self.picture("old-3-home"); self.fact("old home: %s" % self.texts()[:14])
        self.sh("cmd locale set-app-locales %s --locales de" % PKG, check=False); time.sleep(4)
        self.start(wait=8)
        self.pages("old")
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.stop(); time.sleep(2)
        had, was = self.files(), self.settings()
        self.fact("old: %d files, %d settings" % (len(had), len(was)))
        self.over()
        now = self.files()
        self.fact("files right after the update: %s" % ("the same" if now == had else "DIFFERENT %s" % sorted(set(had.items()) ^ set(now.items()))[:8]))
        if now != had:
            self.problem("update", "files changed by the install")
        self.sh("logcat -b all -c", check=False)
        self.start(wait=12)
        self.picture("new-1-first"); self.fact("first opening: in front %s, %s" % (self.front(), self.texts()[:20]))
        if PKG not in self.front() or "Welcome" in self.front() or "Plain" in self.front():
            self.problem("update", "not Home after the update: " + self.front())
        self.fact("language kept: %s" % self.sh("cmd locale get-app-locales " + PKG, check=False).strip())
        self.any("Keep it on", "An lassen"); time.sleep(3)
        self.picture("new-2-home"); self.fact("home: %s" % self.texts()[:20])
        self.pages("new")
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3); self.stop(); time.sleep(1)
        now, is_ = self.files(), self.settings()
        self.fact("files gone: %s" % [f for f in had if f not in now])
        self.fact("files changed: %s" % [f for f in had if f in now and now[f] != had[f]])
        self.fact("files new: %s" % [f for f in now if f not in had][:30])
        self.fact("settings gone: %s" % [k for k in was if k not in is_])
        self.fact("settings changed: %s" % ["%s: %s > %s" % (k, was[k][:60], is_[k][:60]) for k in was if k in is_ and was[k] != is_[k]])
        self.fact("settings new: %s" % [k for k in is_ if k not in was])
        for f in had:
            if f not in now or (f.endswith((".rws", "ModsConfig.xml")) and now[f] != had[f]):
                self.problem("update", "lost or changed: " + f)
        self.start(wait=10); self.picture("new-3-second"); self.fact("second opening: %s, %s" % (self.front(), self.texts()[:12]))

    def small(self):
        """A player whose smallest font closes the last beta: after the update it opens."""
        self.old_phone()
        self.look("l", "en", "up", "0.8")
        real, self.crashes = self.crashes, lambda step: None
        for k in range(3):
            self.start(wait=7)
            self.fact("old at 0.8, opening %d: process %s, in front %s" % (k + 1, self.sh("pidof " + PKG, check=False).strip() or "NONE", self.front()))
        self.picture("small-old")
        self.over()
        self.sh("logcat -b all -c", check=False)
        self.crashes = real
        self.start(wait=9)
        self.picture("small-new-1"); self.fact("new at 0.8: %s, %s" % (self.front(), self.texts()[:12]))
        if "WelcomeActivity" not in self.front():
            self.problem("small", "not the first page: " + self.front())
        self.stop(); self.stand_in(); self.start(wait=10)
        self.any("Keep it on", "An lassen"); time.sleep(3)
        self.picture("small-new-2"); self.pages("small")

    def new(self):
        self.new_phone_once()
        self.look("l", "en", "up", "1.0")
        self.sh("logcat -b all -c", check=False)
        self.start(wait=9)
        mem = self.sh("grep MemTotal /proc/meminfo", check=False)
        self.picture("fresh-1"); self.fact("fresh %s (%s): %s, %s" % (self.number(), mem, self.front(), self.texts()[:14]))
        self.any("Continue with Steam"); time.sleep(5)
        self.picture("fresh-2-steam"); self.fact("Continue with Steam: %s, %s" % (self.front(), self.texts()[:16]))
        if any("Try anyway" in t for t in self.texts()):
            self.problem("new", "still warns a phone with 4 GB")
        self.any("Is this safe?"); time.sleep(3)
        self.picture("fresh-3-safe"); self.fact("Is this safe: %s" % self.texts()[:24])
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2); self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        self.stop(); self.stand_in(); self.start(wait=12)
        self.picture("fresh-4-beta-welcome"); self.fact("with a game: %s" % self.texts()[:24])
        self.any("Keep it on", "An lassen"); time.sleep(3)
        self.picture("fresh-5-home"); self.pages("fresh")

    def run(self):
        new = self.a.apk
        if self.a.apk2:
            self.a.apk = self.a.apk2
        self.prepare()
        self.a.apk = new
        self.fact("the emulator runs: " + self.sh("getprop ro.product.cpu.abilist") + ", Android " + self.sh("getprop ro.build.version.release"))
        for s in self.a.steps.split(";"):
            self.fact("---- " + s)
            try:
                getattr(self, s)()
            except Exception as e:
                self.problem(s, "broke: %s %s" % (type(e).__name__, str(e)[:300]))


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
ap.add_argument("--apk2")
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Release8(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
