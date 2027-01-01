#!/usr/bin/env python3
"""One-off check: the Workshop's list while a mod downloads. Do the pictures stay, and how busy is the screen's thread?
--steps:  list:<workshop id>   its page, Add, back to the list: pictures until the download is over
          page:<workshop id>   Add and stay on its page
          scroll:<workshop id> like list, and the list moves meanwhile"""
import io, json, os
from PIL import Image
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "mods.py"), encoding="utf-8").read().split("\nap = argparse")[0], "mods.py", "exec"))

VOTES = "1561769193,730936602,1446523594,1508850027,2800857642,1508341791,3526354009,3416243474,3486264784,3513846773,3520130671,3609897594,3685058533,3506573327,2877392159,3769804600,2854310627,3396308787,1678847247,1662119905,1516158345,2006605356,1504723424,2202185773,798158924,2773943594,836308268,1718190143,1814383360,3014915404,2478833213,2038874626,3526273433,1874644848,818773962,839005762,867467808,761421485,735106432,1235181370,2023507013,826366050,1541721856,1635901197"


def empty(im):
    """How much of the picture is the bare color of a picture box, in percent."""
    small = im.resize((im.width // 4, im.height // 4), 0)
    px = list(small.getdata())
    return 100.0 * sum(1 for r, g, b in px if abs(r - 0x22) < 3 and abs(g - 0x25) < 3 and abs(b - 0x2a) < 3) / len(px)


class Draw(Mods):
    def main_ms(self):
        """What the screen's thread has used so far, in milliseconds."""
        pid = self.sh("pidof " + PKG, check=False).split()[0]
        f = self.sh("cat /proc/%s/task/%s/stat" % (pid, pid)).rsplit(")", 1)[1].split()
        return (int(f[11]) + int(f[12])) * 10

    def got(self):
        """Bytes received by the phone so far."""
        return sum(int(l.split(":")[1].split()[0]) for l in self.sh("cat /proc/net/dev").split("\n") if ":" in l and "lo:" not in l)

    def plus(self, tag):
        """The + on a card: a spinner while the mod comes, then a tick, also on a card that was away from the screen."""
        self.stop()
        self.start(wait=8)
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld", wait=35)
        self.shot(tag + "-0")
        self.sh("input tap 410 432")
        time.sleep(1)
        self.shot(tag + "-1")
        for _ in range(6):
            time.sleep(1)
            there = [b for t, b in self.nodes() if t in ("Add both", "Allow")]
            if there:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", there[-1]))
                self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
        self.shot(tag + "-2")
        self.sh("input tap 953 965; sleep 0.6; input swipe 540 1700 540 500 200; sleep 0.2; input swipe 540 1700 540 500 200")
        self.shot(tag + "-3")
        for _ in range(60):
            there = [(t, b) for t, b in self.nodes() if t]
            ask = [b for t, b in there if t == "Add both"]
            if ask:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", ask[-1]))
                self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
            elif not [t for t, _ in there if t.startswith(("Downloading ", "Adding"))]:
                break
            time.sleep(1)
        self.sh("input swipe 540 700 540 1700 200; sleep 0.5; input swipe 540 700 540 1700 200; sleep 0.5; input swipe 540 700 540 1700 200")
        time.sleep(3)
        self.shot(tag + "-4")
        self.fact("%s: has %s" % (tag, self.installed()))
        self.crashes(tag)

    def one(self, what, wid, tag):
        self.stop()
        self.sh("logcat -c", check=False)
        self.start(wait=8)              # under them, so that Back from the mod's page leads to the list
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld", wait=35)
        self.shot(tag + "-front")
        self.start("com.rimdroid.premium.WorkshopBrowser", "--es instance RimWorld --el item %s" % wid, wait=25)
        for _ in range(8):
            there = [b for t, b in self.nodes() if t in ("Add to my mods", "Add the whole collection")]
            if there:
                break
            self.tap("Try again")
            time.sleep(5)
        else:
            self.shot(tag + "-noadd")
            self.problem(tag, "no button to add it: %s" % [t for t, _ in self.nodes() if t][:12])
            return
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", there[-1]))
        self.sh("dumpsys gfxinfo %s reset > /dev/null" % PKG, check=False)
        m0, g0, t0 = self.main_ms(), self.got(), time.time()
        self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
        for _ in range(12):             # what it asks before it starts
            time.sleep(1)
            there = [(t, b) for t, b in self.nodes() if t]
            if [t for t, _ in there if t.startswith(("Adding", "Downloading "))]:
                break
            ask = [b for t, b in there if t in ("Add both", "Allow", "Get this one anyway") or re.match(r"Add all \d|Add \d", t)]
            if ask or [t for t, _ in there if t.startswith("Add this")]:
                ask = ask or [b for t, b in there if t == "Add the whole collection"]
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", ask[-1]))
                self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
        else:
            self.shot(tag + "-nostart")
            self.problem(tag, "it didn't start: %s" % [t[:60] for t, _ in self.nodes() if t][:12])
            return
        if what != "page":
            self.sh("input keyevent 4")
        shots, e = [], []
        while time.time() - t0 < 200:
            if what == "scroll":
                self.sh("input swipe 540 1700 540 700 250")
                time.sleep(0.5)
            png = self.adb("exec-out", "screencap", "-p", binary=True, timeout=60)
            im = Image.open(io.BytesIO(png)).convert("RGB")
            shots.append(im)
            e.append(empty(im))
            if "DONE:" in self.log():
                break
            time.sleep(0.4)
        t1, m1, g1 = time.time(), self.main_ms(), self.got()
        time.sleep(6)
        last = self.shot(tag + "-after")
        self.fact("%s: bare picture boxes, percent of the screen: %s | after: %.1f" % (tag, " ".join("%.1f" % v for v in e), empty(last)))
        order = sorted(range(len(e)), key=lambda i: -e[i])[:4]
        for i in sorted(order):
            shots[i].save(os.path.join(self.a.out, "shots", "%s-during%02d.jpg" % (tag, i)), quality=88)
        self.fact("%s: %.1f s, the screen's thread worked %d ms (%.0f %%), the phone received %.1f MB"
                  % (tag, t1 - t0, m1 - m0, (m1 - m0) / 10.0 / (t1 - t0), (g1 - g0) / 1e6))
        g = self.sh("dumpsys gfxinfo " + PKG, check=False)
        self.fact("%s: %s" % (tag, " | ".join(re.findall(r"(?:Total frames rendered|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile|Number Slow UI thread): .*", g)[:7])))
        log = self.sh("logcat -d -b main,system,events -v epoch", check=False)
        self.fact("%s: stood still, frames: %s" % (tag, re.findall(r"Skipped (\d+) frames", log)))
        self.fact("%s: end: %s" % (tag, [t[:60] for t, _ in self.nodes() if t][:6]))
        with open(os.path.join(self.a.out, tag + ".log"), "w", encoding="utf-8") as f:
            f.write(self.log())
        self.crashes(tag)

    def run(self):
        self.prepare()
        self.look("m", "en", "up", "1.0")
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        # Players' votes, as a phone has them: with them the row at the top is full.
        votes = {"fetchedAt": int(self.sh("date +%s")) * 1000, "mods": {i: {"tag": "works"} for i in VOTES.split(",")}}
        self.app("cat > files/phone-votes.json", stdin=json.dumps(votes).encode())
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
            self.app("cd %s/Mods && for d in *; do grep -q -e %s \"$d/.rimdroid_workshop\" 2>/dev/null && rm -r \"$d\"; done; true" % (GAME, arg), check=False)
            self.plus(tag) if what == "plus" else self.one(what, arg, tag)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "m", False, 30, "1080x2340", 420
c = Draw(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM %s" % (p,) for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
