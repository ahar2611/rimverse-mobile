#!/usr/bin/env python3
"""One-off check: mod downloads while the names of Steam's servers answer slowly.
--steps:  add:<workshop id>   from the tap to the mod in the folder
          open:<workshop id>:<seconds>  until the mod's page is there, each name taking so long
          stop:<workshop id>  Stop three seconds after the start, then two more taps: does the app still answer?"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "mods.py"), encoding="utf-8").read().split("\nap = argparse")[0], "mods.py", "exec"))


class Slow(Mods):
    def slow(self, sec):
        with open("/tmp/slow", "w") as f:
            f.write(str(sec))

    def halt(self, wid, tag):
        self.stop()
        time.sleep(62)
        self.slow(0)
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item %s" % wid, wait=8)
        for _ in range(20):
            if [t for t, _ in self.nodes() if t == "Add to my mods"]:
                break
            self.tap("Try again")
            time.sleep(4)
        else:
            self.shot(tag + "-noadd")
            self.problem(tag, "no button to add it: %s" % [t for t, _ in self.nodes() if t])
            return
        time.sleep(62)                  # the names are forgotten, and now they come slowly
        self.slow(2)
        self.tap("Add to my mods")
        time.sleep(1)
        self.sh("input keyevent 4")     # Stop is on the list, under the mod's page
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld", wait=1)
        at = None
        for _ in range(12):
            at = [b for t, b in self.nodes() if t == "Stop"]
            if at:
                break
        self.shot(tag + "-1")
        if not at:
            self.problem(tag, "no Stop: %s" % [t for t, _ in self.nodes() if t])
            return
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", at[0]))
        pid = self.sh("pidof " + PKG, check=False).strip()
        self.sh("logcat -c", check=False)
        self.sh("input tap %d %d; sleep 1; input tap 540 900; sleep 1; input tap 540 900" % ((x1 + x2) // 2, (y1 + y2) // 2))
        time.sleep(1)
        self.shot(tag + "-2")
        time.sleep(22)
        self.shot(tag + "-3")
        said = self.sh("logcat -d -b main,system,events -v epoch", check=False)
        self.fact("%s: not responding: %s" % (tag, re.findall(r"am_anr.*|ANR in .*|Reason: Input.*", said)[:4]))
        self.fact("%s: stood still: %s" % (tag, [m for m in re.findall(r"Skipped (\d+) frames", said) if int(m) > 60]))
        self.fact("%s: same process: %s" % (tag, pid == self.sh("pidof " + PKG, check=False).strip()))
        self.fact("%s: log: %s" % (tag, re.findall(r"RimDroid/AnonMod\s*: (.*)", said)[-6:]))
        self.fact("%s: on the screen: %s | %s" % (tag, [t for t, _ in self.nodes() if t][:8], [m for m in self.installed() if wid in m]))
        if "am_anr" in said:
            self.fact("%s: ANR" % tag)

    def opens(self, arg, tag):
        wid, _, sec = arg.partition(":")
        tag += "-" + sec
        self.stop()
        time.sleep(62)
        self.slow(sec)
        began = time.time()
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item %s" % wid, wait=0)
        while time.time() - began < 150 and not [t for t, _ in self.nodes() if t in ("Add to my mods", "In your mods", "Try again")]:
            pass
        self.fact("%s: page there after %.0f s: %s" % (tag, time.time() - began, [t for t, _ in self.nodes() if t][:4]))
        self.shot(tag)

    def run(self):
        self.slow(0)
        self.prepare()
        self.look("m", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.sh("settings put global captive_portal_mode 0", check=False)
        self.start(wait=8)
        for _ in range(10):
            said = self.sh("ping -c 1 -W 3 steamcommunity.com 2>&1 | head -2", check=False)
            if "bytes" in said.lower() and "unknown" not in said.lower():
                break
            self.sh("cmd wifi set-wifi-enabled disabled; sleep 2; cmd wifi set-wifi-enabled enabled; sleep 6", check=False)
        self.fact("network: %s" % said.replace("\n", " ")[:160])
        for i, step in enumerate(self.a.steps.split(",")):
            what, _, arg = step.partition(":")
            tag = "%s-%d-%s" % (self.a.part, i + 1, what)
            self.fact("== " + step)
            {"stop": self.halt, "open": self.opens, "add": self.add}[what](arg, tag)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "m", False, 30, "1080x2340", 420
c = Slow(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM %s" % (p,) for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
