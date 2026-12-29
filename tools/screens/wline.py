#!/usr/bin/env python3
"""One-off check: the Workshop pages share one connection to Steam (PR 389).
--steps:  open:<n>      n first openings of the Workshop, each in a new process: how many connections, how long
          slow:<n>      the same while the names of Steam's servers take two seconds
          again         "Try again" brings the mod that was tapped, stays when the phone turns; a filter without mods
          lost          a mod's page while the phone is offline, "Try again" once it is back, then more pages"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "mods.py"), encoding="utf-8").read().split("\nap = argparse")[0], "mods.py", "exec"))
WS = "com.rimdroid.premium.WorkshopBrowser"


class Line(Mods):
    def told(self, tag):
        """How often the app connected since the log was emptied (the build of PR 389 and newer says so)."""
        d = re.findall(r"RimDroid/(Workshop(?:Api)?)\s*(?:\(\s*\d+\))?: (.*)", self.sh("logcat -d -v epoch", check=False))
        made = sum(1 for _, x in d if x.startswith("connected in"))
        self.fact("%s: connected %d times; %s" % (tag, made, [x[:150] for _, x in d][:8]))
        return made

    def page(self, wid, wait):
        """A mod's page in an app that goes on running: a page that is in front already would only come to the front."""
        self.sh("input keyevent 4; sleep 1; input keyevent 4; sleep 1", check=False)
        self.start(WS, "--es instance RimWorld --el item %s" % wid, wait=wait)
        return [t for t, _ in self.nodes() if t]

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
            made = self.told("%s-%d" % (tag, i + 1))
            if i == 0:
                self.shot(tag)
            if made != 1:
                self.problem(tag, "connected %d times instead of once" % made)
        if slow:
            with open("/tmp/slow", "w") as f: f.write("0")

    def cold(self, n, tag):
        """n first openings; the whole log of every one that took longer than eight seconds to connect."""
        times, servers = [], []
        subprocess.run("which tcpdump || (sudo apt-get update -qq; sudo apt-get install -y -qq tcpdump)", shell=True, timeout=300)
        for i in range(int(n)):
            self.stop()
            wire = "/tmp/wire-%d.pcap" % i
            dump = subprocess.Popen(["sudo", "tcpdump", "-i", "any", "-s", "140", "-U", "-w", wire, "tcp port 443"],
                                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            time.sleep(0.5)
            self.sh("logcat -c", check=False)
            self.start(WS, "--es instance RimWorld", wait=0)
            said, ms = "", None
            for _ in range(70):
                time.sleep(1)
                said = self.sh("logcat -d -v epoch -s RimDroid/WorkshopApi:V RimDroid:V System.out:V System.err:V", check=False)
                m = re.search(r"connected in (\d+) ms", said)
                if m:
                    ms = int(m[1])
                    break
            done = re.search(r"Steam: (\S*) (answered|did not answer) after (\d+) ms", said)
            asked = re.findall(r"Steam: no answer from (\S+) yet, asking (\S+) too", said)
            whole = round(int(done[3]) / 1000, 1) if done else None
            times.append(whole)
            short = lambda h: h.split(".")[0]
            servers.append("%s %s%s" % (short(done[1]) if done else "?", whole,
                                        " (silent: %s)" % ", ".join(short(x) for x, _ in asked) if asked else ""))
            subprocess.run(["sudo", "pkill", "-f", wire])
            dump.wait(timeout=20)
            if whole is None or whole > 6 or i < 2:
                text = subprocess.run(["sudo", "tcpdump", "-tt", "-n", "-r", wire], capture_output=True, text=True).stdout
                with open(os.path.join(self.a.out, "wire-%s-%d.txt" % (tag, i + 1)), "w", encoding="utf-8") as f:
                    f.write(text)
            subprocess.run(["sudo", "rm", "-f", wire])
            if whole is None or whole > 6 or i < 2:
                with open(os.path.join(self.a.out, "slow-%s-%d.txt" % (tag, i + 1)), "w", encoding="utf-8") as f:
                    f.write(said + "\n\n" + self.sh("logcat -d -v epoch", check=False))
        self.fact("%s: seconds until connected: %s" % (tag, times))
        self.fact("%s: which server: %s" % (tag, ", ".join(servers)))

    def lost(self, tag):
        self.stop()
        self.sh("logcat -c", check=False)
        self.start(WS, "--es instance RimWorld", wait=0)
        self.fact("%s: list there after %s s" % (tag, self.mods_there()))
        time.sleep(4)
        pid = self.sh("pidof " + PKG, check=False).strip()
        self.told(tag + " online")
        self.online(False)
        t = self.page("1718190143", 14)
        self.shot(tag + "-offline")
        self.fact("%s: offline: %s" % (tag, t[:10]))
        self.told(tag + " offline")
        if "Try again" not in t:
            self.problem(tag, "no Try again while offline")
        self.online(True)
        self.wait_for_steam()
        self.sh("logcat -c", check=False)
        # A mod's page that opens without a network leads back to the list.
        self.comes_back(tag, "results")
        if self.told(tag + " back") != 1:
            self.problem(tag, "not one new connection")
        self.sh("logcat -c", check=False)
        for wid in ("818773962", "1508850027", "1874644848"):   # not Harmony: it is built in, its page has no "Add"
            t = self.page(wid, 6)
            self.fact("%s: %s: %s" % (tag, wid, t[:5]))
            if "Add to my mods" not in t:
                self.problem(tag, "no page for %s" % wid)
        if self.told(tag + " more pages"):
            self.problem(tag, "a page made a connection of its own")
        # Ninety seconds without a word: the connection ends by itself, and the next page makes a new one.
        time.sleep(100)
        self.sh("logcat -c", check=False)
        t = self.page("1718190143", 8)
        if "Add to my mods" not in t:
            self.problem(tag, "no page after the pause: %s" % t)
        if self.told(tag + " after 100 quiet seconds") != 1:
            self.problem(tag, "not one new connection after the pause")
        self.fact("%s: same process: %s" % (tag, pid == self.sh("pidof " + PKG, check=False).strip()))
        # Opened without a network: list and shelf fail at the same moment, then both have to come.
        self.stop()
        self.online(False)
        self.sh("logcat -c", check=False)
        self.start(WS, "--es instance RimWorld", wait=14)
        self.shot(tag + "-opened-offline")
        self.fact("%s: opened offline: %s" % (tag, [t for t, _ in self.nodes() if t][:8]))
        self.told(tag + " opened offline")
        self.online(True)
        self.wait_for_steam()
        self.sh("logcat -c", check=False)
        self.comes_back(tag + "-list", "results")
        if self.told(tag + " list back") != 1:
            self.problem(tag, "not one new connection for the list")

    def seen(self):
        return [t for t, _ in self.nodes() if t]

    def turn_to(self, wide):
        self.wide = wide
        self.sh("wm size " + ("2340x1080" if wide else "1080x2340"))
        time.sleep(5)

    def want(self, tag, ok, wrong, t):
        self.fact("%s  %s: %s" % ("ok " if ok else "BAD", tag, t[:12]))
        if not ok:
            self.problem(tag, wrong)

    def again(self, tag):
        """What stands where the list would be: offline, turned while offline, back with the mod, nothing found."""
        self.stop()
        self.online(False)
        self.start(WS, "--es instance RimWorld --el item 1874644848", wait=14)
        t = self.seen()
        self.want(tag + " offline", "Try again" in t, "no Try again while offline", t)
        for way in (True, False):
            self.turn_to(way)
            t = self.seen()
            self.want(tag + (" turned" if way else " turned back"), "Try again" in t and t.count("Can't reach Steam") > 0,
                      "the turned page lost the message", t)
            self.shot(tag + ("-turned" if way else "-turned-back"))
        self.online(True)
        self.wait_for_steam()
        self.tap("Try again")
        for _ in range(12):
            time.sleep(3)
            t = self.seen()
            if "Add to my mods" in t:
                break
        self.want(tag + " the mod came", "Add to my mods" in t and "Character Editor" in t, "Try again didn't bring the mod", t)
        self.shot(tag + "-mod")
        # A search with many results, none of them tested on phones.
        self.stop()
        self.start(WS, "--es instance RimWorld --es search translation", wait=12)
        t = self.seen()
        self.want(tag + " search", any("results" in x for x in t), "no results for the search", t)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es press pd_wb_filters" % PKG)
        time.sleep(3)
        for _ in range(8):
            if "Works on phones" in self.seen():
                break
            self.sh("input swipe 540 1700 540 900 400")
            time.sleep(1.5)
        self.shot(tag + "-filters")
        self.tap("Works on phones")
        time.sleep(1.5)
        self.tap("Show results")
        for _ in range(20):
            time.sleep(3)
            t = self.seen()
            if "Nothing matches" in t:
                break
        self.want(tag + " nothing matches", "Nothing matches" in t, "the placeholders stay", t)
        self.shot(tag + "-nothing")
        # The phone turned while the first mods load.
        self.stop()
        self.start(WS, "--es instance RimWorld", wait=2)
        self.turn_to(True)
        self.fact("%s: list there after %s s in the turned page" % (tag, self.mods_there()))
        self.shot(tag + "-turned-while-loading")
        self.turn_to(False)

    def comes_back(self, tag, sign):
        for _ in range(10):
            self.tap("Try again")
            time.sleep(5)
            t = [t for t, _ in self.nodes() if t]
            if any(sign in x for x in t):
                break
        else:
            self.problem(tag, "it never came back: %s" % t[:12])
        self.shot(tag + "-back")
        self.fact("%s: back: %s" % (tag, t[:8]))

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
            elif what == "again":
                self.again(tag)
            elif what == "cold":
                self.cold(arg, tag)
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
