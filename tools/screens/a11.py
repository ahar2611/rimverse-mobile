#!/usr/bin/env python3
"""One-off check on Android 11 and 12: the language is picked in the app's own Settings and stays everywhere. --steps: lang"""
import os, re, shlex, time
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "plain.py"), encoding="utf-8").read().split("\nap = argparse")[0], "plain.py", "exec"))


class Eleven(Plain):
    BAR = {"Home": 163, "Colonies": 351, "Mods": 539, "Store": 727, "Settings": 916}
    BAR.update({"Start": 163, "Kolonien": 351, "Einstellungen": 916})

    def nodes(self):
        """On Android 11 the phone's own bar is taken off the screen for this tool even while it is hidden: our
        bar lies there, so its buttons come back as 0,0. Upright they are always in the same place."""
        out = []
        for t, b in super().nodes():
            if b == "[0,0][0,0]" and t in self.BAR and not self.wide:
                x = self.BAR[t]; b = "[%d,2180][%d,2260]" % (x - 60, x + 60)
            out.append((t, b))
        return out

    def turn(self, way):
        self.wide = way == "wide"
        w, h = self.a.size.split("x")
        self.sh("wm size " + (h + "x" + w if self.wide else w + "x" + h))
        self.sh("wm user-rotation lock 0 || wm set-user-rotation lock 0", check=False)

    def look(self, tag, lang, way, font):
        self.stop(); self.sh("settings put system font_scale %s" % font); self.turn(way); time.sleep(1)

    def find(self, *words):
        """Scrolls down a page until one of the words stands there."""
        for _ in range(9):
            got = self.texts()
            for w in words:
                if w in got:
                    return w
            self.sh("input swipe 540 1700 540 900 400"); time.sleep(1.5)
        return None

    def kept(self):
        return re.findall(r">([^<]*)</string>", self.app("cat shared_prefs/app-language.xml 2>/dev/null", check=False))

    def lang(self):
        self.new_phone()
        self.look("l", "en", "up", "1.0")
        self.start(wait=9); self.picture("1-welcome"); self.fact("new phone: %s %s" % (self.front(), self.texts()[:12])); self.stop()
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
        self.sh("logcat -b all -c", check=False)
        self.start(wait=9); self.picture("2-home"); self.fact("home: %s" % self.texts()[:12])
        self.any("Settings"); time.sleep(3); self.picture("3-settings")
        w = self.find("Language"); self.fact("the row: %s" % w)
        self.any("Language"); time.sleep(3); self.picture("4-list"); self.fact("list: %s" % self.texts()[:30])
        w = self.find("Deutsch"); self.any("Deutsch"); time.sleep(6)
        self.picture("5-picked"); self.fact("picked: %s, kept %s, %s" % (self.front(), self.kept(), self.texts()[:20]))
        self.fact("crash lines: %s" % self.sh("logcat -d -b crash", check=False).strip()[-600:])
        self.any("Start"); time.sleep(4); self.picture("6-home-german"); self.fact("home: %s" % self.texts()[:12])
        if "Spielen" not in self.texts() and "Start" not in self.texts():
            self.problem("lang", "Home isn't German after picking")
        self.stop(); self.start(wait=9); self.picture("7-opened-again"); self.fact("opened again: %s" % self.texts()[:12])
        if "Einstellungen" not in self.texts():
            self.problem("lang", "not German after opening again")
        self.sh("wm size 2340x1080"); time.sleep(5); self.picture("8-wide"); self.fact("wide: %s" % self.texts()[:12])
        if "Einstellungen" not in self.texts():
            self.problem("lang", "not German after turning")
        self.turn("up"); time.sleep(4)
        # A tiny game of our own that only waits (madeup/), so it really runs.
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        self.sh("logcat -b all -c", check=False)
        self.stop(); self.start(wait=7)
        self.any("Spielen", "Play", "Starten")
        for k in range(6):
            time.sleep(3); self.picture("9-game-%d" % k)
            self.fact("game %d: %s, process %s, %s" % (k, self.front(), self.sh("pidof %s:clr" % PKG, check=False).strip() or "none", self.texts()[:8]))
        self.fact("notifications: %s" % self.notes())
        log = self.sh("logcat -d", check=False)
        with open(os.path.join(self.a.out, "logcat-game.txt"), "w", encoding="utf-8") as f:
            f.write(log)
        self.fact("fatal: %s" % [l[-220:] for l in log.split("\n") if "FATAL" in l or "UnsatisfiedLink" in l or "NoSuchMethodError" in l or "NoClassDef" in l][:8])
        self.stop(); self.sh("input keyevent KEYCODE_HOME"); time.sleep(2)
        # The plain page, in the picked language.
        self.closes("native"); self.closes("native")
        self.start(wait=8); self.picture("a-plain"); self.fact("plain page: %s %s" % (self.front(), self.texts()[:12]))
        self.any("Noch einmal öffnen", "Open again"); time.sleep(8)
        self.picture("b-after-plain"); self.fact("after it: %s %s" % (self.front(), self.texts()[:12]))
        self.any("Schließen", "Close"); time.sleep(3)
        # Back to the phone's language.
        self.any("Einstellungen"); time.sleep(3); self.find("Sprache"); self.any("Sprache"); time.sleep(3)
        self.picture("c-list-german"); self.fact("list: %s" % self.texts()[:10])
        self.any("Sprache des Handys", "Handysprache", "Sprache des Telefons", "Systemsprache"); time.sleep(6)
        self.picture("d-phone"); self.fact("phone's language: kept %s, %s" % (self.kept(), self.texts()[:12]))
        self.stop(); self.start(wait=8); self.picture("e-last"); self.fact("last opening: %s" % self.texts()[:12])
        if "Settings" not in self.texts():
            self.problem("lang", "not the phone's language at the end")

    def sync(self):
        """A language picked in the game while the launcher waits behind it: Home is in it when the player comes back."""
        cfg = "files/instances/RimWorld/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config"
        self.new_phone()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
        self.app("mkdir -p '%s'" % cfg)
        def game(folder):
            self.app("echo '<PrefsData><langFolderName>%s</langFolderName></PrefsData>' > '%s/Prefs.xml'" % (folder, cfg))
        game("English")
        self.app("echo 'game=English' > '%s/rimverse-language.properties'; echo 'launcher=sys:en-US' >> '%s/rimverse-language.properties'" % (cfg, cfg))
        self.start(wait=9); self.picture("s1-home"); self.fact("home: %s" % self.texts()[:12])
        for folder, word in (("French", "Jouer"), ("German", "Spielen"), ("Japanese", "プレイ")):
            self.sh("logcat -b all -c", check=False)
            pid = self.sh("pidof " + PKG, check=False).strip()
            self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
            game(folder)
            self.fact("Prefs.xml: %s" % self.app("cat '%s/Prefs.xml'" % cfg, check=False).strip()[-200:])
            self.start(wait=9); self.picture("s2-%s" % folder)
            got = self.texts()
            self.fact("%s: process %s -> %s, kept %s, %s" % (folder, pid, self.sh("pidof " + PKG, check=False).strip(), self.kept(), got[:14]))
            self.fact("   state: %s" % self.app("cat '%s/rimverse-language.properties'" % cfg, check=False).replace("\n", " | ")[-200:])
            log = self.sh("logcat -d", check=False)
            self.fact("   said: %s" % [l[-200:] for l in log.split("\n") if "GameLanguage" in l or "CalledFromWrongThread" in l or "FATAL" in l][:6])
            if word not in got:
                self.problem("sync", "%s picked in the game, Home doesn't say %s" % (folder, word))

    def taps(self):
        """Is a tap on Home ever lost? Every button of the bar once, then the app is opened again, three rounds."""
        self.new_phone()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
        for r in range(3):
            self.sh("logcat -b all -c", check=False)
            self.start(wait=9)
            spots = {}
            for t, b in self.nodes():
                if t in ("Home", "Colonies", "Mods", "Store", "Settings"):
                    x1, y1, x2, y2 = map(int, re.findall(r"\d+", b)); spots[t] = ((x1 + x2) // 2, (y1 + y2) // 2, b)
            self.fact("round %d: %s" % (r, spots))
            self.fact("   bars: %s" % [l.strip()[:200] for l in self.sh("dumpsys window", check=False).split("\n") if "ITYPE_NAVIGATION_BAR" in l or "mSystemUiVisibility" in l or "mLastSystemUiFlags" in l or "mShowingTransientTypes" in l or "sysui=" in l][:8])
            for t, sign in (("Settings", "PERFORMANCE"), ("Mods", "YOUR MODS"), ("Store", "EXPANSIONS"), ("Colonies", "Import"), ("Home", "LAST PLAYED"), ("Settings", "PERFORMANCE")):
                for k in range(3):
                    self.sh("input tap %d %d" % spots[t][:2]); time.sleep(0.5)
                    self.picture("t%d-%s-%d" % (r, t, k)); time.sleep(2)
                    ok = sign in self.texts()
                    self.fact("   %s, tap %d: %s" % (t, k + 1, "opened" if ok else "NOTHING"))
                    if ok:
                        break
                    self.problem("taps", "round %d: tap %d on %s did nothing" % (r, k + 1, t))
            with open(os.path.join(self.a.out, "logcat-taps-%d.txt" % r), "w", encoding="utf-8") as f:
                f.write(self.sh("logcat -d", check=False))
            self.stop(); time.sleep(1)

    def typing(self):
        """The Workshop's search with the keyboard up: the field stands above the keys, and the page is whole again after it."""
        self.new_phone()
        self.sh("settings put secure show_ime_with_hard_keyboard 1")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True, pd_play_time_told=True)
        for way, spot in (("up", (460, 2214)), ("wide", None)):
            self.look("l", "en", way, "1.0")
            self.sh("logcat -b all -c", check=False)
            self.start(wait=8)
            self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label k --es open WorkshopBrowser --es instance RimWorld" % PKG, check=False); time.sleep(14)
            self.fact("%s: %s" % (way, self.front()))
            self.picture("k-%s-1" % way)
            there = [b for t, b in self.nodes() if t == "Search mods"]
            self.fact("%s: field %s" % (way, there))
            if there and there[-1] != "[0,0][0,0]":
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", there[-1])); spot = ((x1 + x2) // 2, (y1 + y2) // 2)
            if not spot:
                self.problem("typing", "no search field " + way); continue
            self.sh("input tap %d %d" % spot); time.sleep(4); self.picture("k-%s-2-keys" % way)
            self.fact("   keyboard: %s" % [l.strip() for l in self.sh("dumpsys input_method", check=False).split("\n") if "mInputShown" in l][:1])
            self.fact("   field now: %s" % [b for t, b in self.nodes() if t == "Search mods"])
            self.sh("input text lamp"); time.sleep(5); self.picture("k-%s-3-typed" % way)
            self.fact("   typed: %s" % [(t, b) for t, b in self.nodes() if t][:10])
            self.sh("input keyevent KEYCODE_ENTER"); time.sleep(5); self.picture("k-%s-4-found" % way)
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(3); self.picture("k-%s-5-back" % way)
            self.fact("   after: %s %s" % (self.front(), [(t, b) for t, b in self.nodes() if t][:8]))
            self.fact("   fatal: %s" % [l[-200:] for l in self.sh("logcat -d", check=False).split("\n") if "FATAL" in l][:3])


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = Eleven(a)
broke = None
try:
    c.prepare()
    c.fact("Android " + c.sh("getprop ro.build.version.release") + ", " + c.sh("getprop ro.product.cpu.abilist"))
    for step in a.steps.split(";"):
        c.fact("---- " + step); getattr(c, step)()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
