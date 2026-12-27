#!/usr/bin/env python3
"""One-off check of the process that tells Steam about play time, with a sign-in that nobody has. The launcher's own
screen stands in for the game's (branch claude/check-steam-play, files/play-test.txt)."""
import argparse, os, re, sys, time
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG

SVC = "SteamPlayService"


class Play(Check):
    facts = []

    def fact(self, ok, what):
        self.facts.append(("     " if ok is None else "ok   " if ok else "FAIL ") + what)
        self.say(self.facts[-1])

    def pids(self):
        out = {}
        for line in self.sh("ps -A -o PID,NAME", check=False).split("\n"):
            p = line.split()
            if len(p) == 2 and p[1].startswith(PKG):
                out[p[1][len(PKG):] or "main"] = p[0]
        return out

    def held(self):
        return SVC in self.sh("dumpsys activity services " + PKG, check=False)

    def log(self):
        return [l for l in self.sh("logcat -d -v time -s RimDroid/SteamPlay:V AndroidRuntime:E ActivityManager:W", check=False).split("\n")
                if "SteamPlay" in l or "FATAL" in l or "Rimverse" in l]

    def until_true(self, look, seconds, every=1.0):
        t = time.time()
        while time.time() - t < seconds:
            if look():
                return time.time() - t
            time.sleep(every)
        return None

    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        try:
            return [(n.get("text") or n.get("content-desc") or "", n.get("bounds")) for n in ET.fromstring(self.sh("cat /sdcard/u.xml", check=False)).iter("node")]
        except ET.ParseError:
            return []

    def find(self, text):
        for _ in range(12):
            hit = [b for t, b in self.nodes() if t.strip() == text]
            if hit:
                return list(map(int, re.findall(r"\d+", hit[-1])))
            self.sh("input swipe 540 1700 540 900 500")
            time.sleep(1.5)
        return None

    def fresh(self):
        self.new_phone()
        self.stand_in()
        self.app("mkdir -p files; echo 1 > files/play-test.txt")
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_data_ask=False, pd_played_mods_told=True, pd_low_memory_try=True)
        self.sh("logcat -c", check=False)

    def memory(self, tag):
        out = self.sh("dumpsys meminfo %s" % self.pids().get(":steam", "0"), check=False)
        m = re.search(r"TOTAL PSS:\s+(\d+).*?TOTAL RSS:\s+(\d+)", out, re.S)
        self.fact(None, "%s: the process takes %s MB (%s MB with what it shares)" % (tag, int(m[1]) // 1024, int(m[2]) // 1024) if m else tag + ": no memory reading")

    def run(self):
        self.prepare()
        self.look("p", "en", "up", "1.0")
        for step in (self.whole, self.offline, self.shot_dead):
            self.facts.append("== " + step.__name__)
            try:
                step()
            except Exception as e:
                self.fact(False, "%s broke: %s: %s" % (step.__name__, type(e).__name__, str(e)[:300]))
                self.online(True)
            for l in self.log():
                self.facts.append("     log " + l[:220])
            with open(os.path.join(self.a.out, "logcat-%s.txt" % step.__name__), "w", encoding="utf-8") as f:
                f.write(self.sh("logcat -d -v time", check=False))
            self.crashes(step.__name__)

    def whole(self):
        self.wait_for_steam()
        self.fresh()
        self.start(wait=0)
        t = self.until_true(lambda: ":steam" in self.pids(), 60)
        self.fact(t is not None, "its process started after %s s" % (t and round(t)))
        time.sleep(3)
        self.memory("early")
        t = self.until_true(lambda: any("Steam said" in l for l in self.log()), 90)
        self.fact(t is not None, "Steam answered the made-up sign-in after %s s" % (t and round(t)))
        time.sleep(2)
        self.memory("after the answer")
        self.fact("refused" in self.app("cat shared_prefs/steam_play.xml", check=False), "the refused sign-in is kept in mind")
        self.fact(self.held(), "the screen still holds on to it")
        self.audit("p-settings", ["--es", "page", "settings"], "PremiumActivity", "settings")
        b = self.find("Count play time in Steam")
        self.fact(b is not None, "the row is in Settings")
        there = [t for t, _ in self.nodes()]
        self.fact("Sign in to Steam to count it" in there, "it asks for a new sign-in")
        self.fact("Not signed in" in there and "Signed in" not in there, "the account's row says so too")
        self.shot("row-on")
        if b:
            self.sh("input tap 900 %d" % ((b[1] + b[3]) // 2))
            time.sleep(2)
            there = [t for t, _ in self.nodes()]
            self.fact("Friends may see that you're playing" in there, "switched off it says who may see it")
            self.shot("row-off")
        self.sh("input keyevent KEYCODE_HOME")
        t = self.until_true(lambda: not self.held(), 15)
        self.fact(t is not None, "let go of %s s after the app was left" % (t is not None and round(t)))
        self.sh("am start -n %s/com.rimdroid.premium.PremiumActivity" % PKG)
        time.sleep(15)
        self.fact(not self.held(), "coming back doesn't ask Steam again with the refused sign-in")

    def offline(self):
        self.fresh()
        self.online(False)
        self.start(wait=0)
        t = self.until_true(lambda: ":steam" in self.pids(), 60)
        self.fact(t is not None, "without a network the process starts all the same (%s s)" % (t and round(t)))
        time.sleep(20)
        self.fact(not any("will try again" in l or "Steam said" in l for l in self.log()), "and waits quietly")
        self.online(True)
        t = self.until_true(lambda: any("Steam said" in l for l in self.log()), 120)
        self.fact(t is not None, "with the network back Steam answered after %s s" % (t and round(t)))

    def shot_dead(self):
        self.fresh()
        self.online(False)
        self.start(wait=0)
        self.until_true(lambda: ":steam" in self.pids(), 60)
        time.sleep(3)
        before = self.pids()
        self.app("kill -9 " + before.get(":steam", "0"), check=False)
        time.sleep(8)
        after = self.pids()
        self.fact(before.get("main") == after.get("main") and "main" in after, "its process killed: the app stays (%s, %s)" % (before, after))
        self.shot("after-kill")
        self.online(True)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "p", False, 30, "1080x2340", 420
c = Play(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
