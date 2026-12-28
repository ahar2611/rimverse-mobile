#!/usr/bin/env python3
"""One-off check of PR 349: Settings, Performance, Sharpness. Made-up mods and a stand-in game (words/Words.cs) for the starts.
steps: "do" on a phone with 6 GB, "none" on one with 4, where the row must not be there."""
import json, os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "history.py"), encoding="utf-8").read().split("\nap = argparse")[0], "history.py", "exec"))
from check import logcat, PREFS

KEY, BOX = "inst:RimWorld:render_scale_pct", "inst:RimWorld:fixed_res"
NAMES = ("Automatic", "Sharper", "Full")


class Sharp(History):
    def want(self, ok, what):
        self.fact(("ok   " if ok else "FAIL ") + what)

    def put(self, **v):
        """Settings by hand while the app is stopped; numbers as the app itself stores them."""
        self.prefs(**v)
        xml = self.app("cat " + PREFS, check=False)
        self.app("cat > " + PREFS, stdin=re.sub(r'<long (name="(?:inst:|pd_perf_auto_step))', r"<int \1", xml).encode("utf-8"))

    def stored(self):
        m = re.search(r'name="%s" value="(\d+)"' % re.escape(KEY), self.app("cat " + PREFS, check=False))
        return m and int(m.group(1))

    def row(self, tag):
        """What the row says, None without a row. Leaves it on the screen."""
        self.start(wait=7)
        self.audit(tag, ["--es", "page", "settings"], "PremiumActivity", "settings")
        time.sleep(1)
        for n in range(8):
            if n:
                self.sh("input swipe 500 1500 500 1000 500"); time.sleep(1.2)
            t = self.texts()
            if "Sharpness" in t and "Ease off when low or hot" in t:
                rest = t[t.index("Sharpness") + 1:]
                self.fact("%s: the row says %s" % (tag, rest[:3]))
                return next((x for x in rest[:4] if x in NAMES), "?")
            if "Ease off when low or hot" in t:   # the row would be right above it
                return None
        self.problem(tag, "the Performance section never came: %s" % self.texts())
        return None

    def pick(self, tag, name):
        before = self.row(tag)
        self.shot(tag + "-row")
        self.press(tag, "Sharpness")
        self.shot(tag + "-sheet")
        self.fact("%s: the sheet says %s" % (tag, self.texts()))
        self.press(tag, name)
        t = self.texts()
        self.want("Sharpness" in t and name in t[t.index("Sharpness"):], "%s: from %s to %s, and the row says so" % (tag, before, name))
        self.shot(tag + "-picked")
        time.sleep(1)
        self.stop()

    def play(self, tag, size):
        self.stop()
        self.start(wait=7)
        self.app("cat > %s/words.txt" % GAME, stdin=b"leave\n")
        self.sh("logcat -c", check=False)
        self.press(tag, "Play")
        said = ""
        for _ in range(40):
            time.sleep(1)
            said = self.sh("logcat -d -v brief", check=False)
            if "drawn at" in said and "last game ended" in said:
                break
        m = re.search(r"drawn at (\d+x\d+) of (\d+x\d+)", said)
        self.fact("%s: %s" % (tag, [x[-90:] for x in said.splitlines() if "phone class " in x or "class high" in x or "class low" in x]))
        self.want(bool(m) and m.group(1) == size, "%s: drawn at %s, wanted %s" % (tag, m and m.group(0), size))
        time.sleep(3)
        self.stop()

    def ran(self, tag, source="auto", **v):
        """The record of a finished game by hand, and Home reads it."""
        o = {"session": int(time.time() * 1000), "sessionMin": 10, "preset": "Balanced", "presetSource": source, "fpsAvg": 40.0, "fps1Low": 20.0,
             "ownMin": 10, "playedMin": 10, "hotPercent": 0, "workMs": 9.0}
        o.update(v)
        self.stop()
        self.app("mkdir -p files/device-results; cat > files/device-results/session.json", stdin=json.dumps(o).encode())
        self.sh("logcat -c", check=False)
        self.start(wait=9)
        said = [x.split("): ", 1)[-1] for x in self.sh("logcat -d -v brief", check=False).splitlines() if "RimDroid/AutoPreset" in x]
        xml = self.app("cat " + PREFS, check=False)
        kept = re.findall(r'name="(pd_perf_auto_step|pd_sharp_auto_back|pd_perf_preset)"[^>]*>?([^<]*)', xml)
        self.fact("%s: %s | %s" % (tag, said, [k for k, _ in kept]))
        self.shot(tag + "-home")
        self.stop()
        return " ".join(said), [k for k, _ in kept]

    def slow(self):
        chip = self.sh("getprop ro.soc.model", check=False).strip() or "unknown"
        self.app("cat > files/phone-classes.json", stdin=json.dumps({"version": 99, "ram": {"lowMaxGb": 4, "highMinGb": 4},
                 "chips": [{"soc": [chip], "class": "high"}]}).encode())
        BACK, STEP = "pd_sharp_auto_back", "pd_perf_auto_step"
        self.put(pd_perf_preset=None)
        self.play("l1", "1989x918")
        said, kept = self.ran("l1", fpsAvg=58.0, fps1Low=40.0, workMs=6.0)
        self.want(BACK not in kept and STEP not in kept, "l1: a game that ran well changes nothing")
        self.play("l2", "1989x918")
        said, kept = self.ran("l2")
        self.want(BACK in kept and STEP not in kept, "l2: 40 fps: the finer size goes, the preset stays")
        self.want(self.row("l2") == "Automatic" and self.stored() is None, "l2: the row still says Automatic")
        self.shot("l2-row")
        self.stop()
        self.play("l3", "1685x778")
        said, kept = self.ran("l3", fpsAvg=25.0, fps1Low=9.0)
        self.want(STEP in kept, "l3: slow with the smaller size too: Battery now")
        self.play("l4", "1685x778")
        self.fact("== 31 days later, on Balanced")
        self.put(**{STEP: None, BACK: int(time.time() * 1000) - 31 * 24 * 3600 * 1000})
        self.play("l5", "1989x918")
        self.fact("== the player picked Smooth")
        self.put(**{BACK: None, "pd_perf_preset": "smooth"})
        self.play("l6", "1989x918")
        said, kept = self.ran("l6", source="player", preset="Smooth")
        self.want(BACK in kept and "pd_perf_preset" in kept, "l6: the finer size goes, Smooth stays")
        self.play("l7", "1685x778")
        self.fact("== the player picked Full")
        self.put(**{BACK: None, "pd_perf_preset": None, KEY: 100})
        self.play("l8", "2340x1080")
        said, kept = self.ran("l8")
        self.want(BACK not in kept and STEP not in kept and self.stored() == 100, "l8: Full stays Full")
        self.crashes("all")

    def run(self):
        self.prepare()
        self.look("s", "en", "up", "1.0")
        self.stand_in()
        self.adb("push", os.path.join(HERE, "words", "RimWorld.dll"), "/data/local/tmp/w.dll")
        self.sh("chmod 644 /data/local/tmp/w.dll")
        self.app("cat /data/local/tmp/w.dll > %s/RimWorld.dll" % GAME)
        self.put(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True,
                 pd_perf_preset="balanced")
        self.fact("memory: " + self.sh("grep MemTotal /proc/meminfo", check=False).strip())
        if a.steps == "slow":
            self.slow()
            return
        if a.steps == "back":
            chip = self.sh("getprop ro.soc.model", check=False).strip() or "unknown"
            self.app("cat > files/phone-classes.json", stdin=json.dumps({"version": 99, "ram": {"lowMaxGb": 4, "highMinGb": 4},
                     "chips": [{"soc": [chip], "class": "high"}]}).encode())
            for tag, days, size in (("b1", 29, "1685x778"), ("b2", 31, "1989x918")):
                self.put(pd_perf_preset=None, pd_sharp_auto_back=int(time.time() * 1000) - days * 24 * 3600 * 1000)
                self.play(tag, size)
            self.crashes("all")
            return
        if a.steps == "none":
            self.want(self.row("none") is None, "no row on a phone with 4 GB")
            self.shot("none")
            self.play("none", "1685x778")
            self.crashes("all")
            return
        if a.steps == "strong":
            # The phone list calls this chip a strong one, and 4 GB enough for it.
            chip = self.sh("getprop ro.soc.model", check=False).strip() or "unknown"
            self.app("cat > files/phone-classes.json", stdin=json.dumps({"version": 99, "ram": {"lowMaxGb": 4, "highMinGb": 4},
                     "chips": [{"soc": [chip], "class": "high"}]}).encode())
            self.put(pd_perf_preset=None)
            self.want(self.row("s1") == "Automatic" and self.stored() is None, "s1: Automatic, and nothing stored")
            self.press("s1", "Sharpness")
            t = self.texts()
            self.want("Full" in t and "Sharper" not in t, "s1: Automatic or Full, no Sharper: %s" % t)
            self.shot("s1-sheet")
            self.stop()
            self.play("s1", "1989x918")
            self.pick("s2", "Full")
            self.play("s2", "2340x1080")
            self.put(**{KEY: None, "pd_perf_auto_step": -1})
            self.fact("== Automatic's preset has gone down to Battery")
            self.play("s3", "1685x778")
            self.put(pd_perf_auto_step=None, pd_perf_preset="battery")
            self.play("s4", "1685x778")
            self.put(pd_perf_preset="smooth")
            self.play("s5", "1989x918")
            self.crashes("all")
            return
        self.want(self.row("1") == "Automatic" and self.stored() is None, "1: Automatic, and nothing stored")
        self.play("1", "1685x778")
        self.pick("2", "Full")
        self.want(self.stored() == 100, "2: stored 100")
        self.play("2", "2340x1080")
        self.pick("3", "Sharper")
        self.want(self.stored() == 85, "3: stored 85")
        self.play("3", "1989x918")
        self.pick("4", "Automatic")
        self.want(self.stored() is None, "4: nothing stored any more")
        self.play("4", "1685x778")
        self.fact("== on the Battery preset")
        self.put(**{KEY: 100, "pd_perf_preset": "battery"})
        self.play("5", "1989x918")
        self.fact("== numbers from the old screens")
        self.put(**{KEY: 86, "pd_perf_preset": "balanced"})
        self.want(self.row("6") == "Sharper" and self.stored() == 86, "6: 86 shows as Sharper and stays 86")
        self.stop()
        self.put(**{KEY: 54})
        self.want(self.row("7") == "Automatic" and self.stored() == 54, "7: 54 shows as Automatic and stays 54")
        self.stop()
        self.play("7", "1685x778")
        self.fact("== an old black-margin size")
        self.put(**{KEY: None, BOX: 1})
        self.want(self.row("8") is None, "8: no row")
        self.shot("8")
        self.stop()
        self.play("8", "1366x768")
        self.put(**{BOX: None})
        self.want(self.row("9") == "Automatic", "9: the row is back")
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "s", False, 40, "1080x2340", 420
c = Sharp(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "logcat-%s.txt" % a.part), "wb") as f:
    f.write(logcat() or b"")
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else ["done"])) + "\n")
