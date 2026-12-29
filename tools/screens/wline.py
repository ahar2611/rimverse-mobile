#!/usr/bin/env python3
"""One-off check: the Workshop pages share one connection to Steam (PR 389).
--steps:  open:<n>      n first openings of the Workshop, each in a new process: how many connections, how long
          slow:<n>      the same while the names of Steam's servers take two seconds
          lost          a mod's page while the phone is offline, "Try again" once it is back, then more pages"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "mods.py"), encoding="utf-8").read().split("\nap = argparse")[0], "mods.py", "exec"))
WS = "com.rimdroid.premium.WorkshopBrowser"


class Line(Mods):
    def connections(self):
        said = self.sh("logcat -d -v epoch", check=False).split("\n")
        def at(what):
            return [float(m[1]) for m in (re.match(r"\s*(\d+\.\d+)", l) for l in said if what in l) if m]
        return at("CMClient - Connecting to"), at("WebSocketConnection - Connected to"), at("Disconnect called: true"), \
            [re.sub(r"^.*?: ", "", l)[:160] for l in said if "RimDroid/WorkshopApi" in l or "RimDroid/Workshop:" in l or "RimDroid/Workshop(" in l]

    def told(self, tag):
        a, b, c, d = self.connections()
        self.fact("%s: connections begun %d, made %d, hung up %d; %s" % (tag, len(a), len(b), len(c), d[:6]))
        return len(a), len(b)

    def mods_there(self, seconds=60):
        """Until the list has mods: the count line, or a mod's download count."""
        began = time.time()
        while time.time() - began < seconds:
            t = [t for t, _ in self.nodes() if t]
            if any(re.search(r"\d[\d,.]* (mods|results)", x) or x == "Vanilla Expanded Framework" or x == "Harmony" for x in t):
                return time.time() - began
            if "Try again" in t:
                return -1
            time.sleep(0.2)
        return None

    def opens(self, n, tag, slow):
        for i in range(int(n)):
            self.stop()
            if slow:
                with open("/tmp/slow", "w") as f: f.write("0")
                time.sleep(62)
                with open("/tmp/slow", "w") as f: f.write("2")
            self.sh("logcat -c", check=False)
            self.start(WS, "--es instance RimWorld", wait=0)
            took = self.mods_there()
            time.sleep(6)
            self.fact("%s-%d: list there after %s s: %s" % (tag, i + 1, took and round(took, 1), [t for t, _ in self.nodes() if t][:12]))
            begun, made = self.told("%s-%d" % (tag, i + 1))
            if i == 0:
                self.shot(tag)
            if self.a.part.startswith("new") and begun > made:
                self.problem(tag, "a connection was thrown away: %d begun, %d made" % (begun, made))
        if slow:
            with open("/tmp/slow", "w") as f: f.write("0")

    def lost(self, tag):
        self.stop()
        self.sh("logcat -c", check=False)
        self.start(WS, "--es instance RimWorld", wait=0)
        self.fact("%s: list there after %s s" % (tag, self.mods_there()))
        time.sleep(4)
        self.told(tag + " online")
        self.online(False)
        self.start(WS, "--es instance RimWorld --el item 1718190143", wait=14)
        self.shot(tag + "-offline")
        t = [t for t, _ in self.nodes() if t]
        self.fact("%s: offline: %s" % (tag, t[:10]))
        self.told(tag + " offline")
        if "Try again" not in t:
            self.problem(tag, "no Try again while offline")
        self.online(True)
        self.wait_for_steam()
        self.sh("logcat -c", check=False)
        for _ in range(10):
            self.tap("Try again")
            time.sleep(5)
            t = [t for t, _ in self.nodes() if t]
            if "Add to my mods" in t:
                break
        else:
            self.problem(tag, "the page never came back: %s" % t)
        self.shot(tag + "-back")
        self.fact("%s: back: %s" % (tag, t[:8]))
        self.told(tag + " back")
        self.sh("logcat -c", check=False)
        for wid in ("818773962", "2009463077", "1874644848"):
            self.start(WS, "--es instance RimWorld --el item %s" % wid, wait=6)
            t = [t for t, _ in self.nodes() if t]
            self.fact("%s: %s: %s" % (tag, wid, t[:5]))
            if "Add to my mods" not in t:
                self.problem(tag, "no page for %s" % wid)
        if self.told(tag + " more pages")[0]:
            self.fact("%s: a page made a connection of its own" % tag)
        # Ninety seconds without a word: the connection ends by itself, and the next page makes a new one.
        self.sh("logcat -c", check=False)
        time.sleep(100)
        self.told(tag + " after 100 quiet seconds")
        if not self.connections()[2]:
            self.problem(tag, "the quiet connection never ended")
        self.start(WS, "--es instance RimWorld --el item 1718190143", wait=8)
        t = [t for t, _ in self.nodes() if t]
        if "Add to my mods" not in t:
            self.problem(tag, "no page after the pause: %s" % t)
        self.told(tag + " again")

    def run(self):
        self.prepare()
        self.look("m", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.sh("settings put global captive_portal_mode 0", check=False)
        self.start(wait=8)
        self.fact("Steam can be reached: %s" % self.wait_for_steam())
        for step in self.a.steps.split(","):
            what, _, arg = step.partition(":")
            tag = "%s-%s" % (self.a.part, what)
            self.fact("== " + step)
            if what == "lost":
                self.lost(tag)
            else:
                self.opens(arg or 3, tag, what == "slow")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "m", False, 30, "1080x2340", 420
c = Line(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM %s" % (p,) for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
