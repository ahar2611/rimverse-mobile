#!/usr/bin/env python3
"""One-off check of what the app says about an attached mouse, keyboard and controller (branch claude/check-devices,
files/devices-test.txt). The devices are made with Android's own test tool "hid"."""
import argparse, json, os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check

MOUSE = "05010902A1010901A10005091901290315002501950375018102950175058103050109300931158125 7F750895028106C0C0"
KEYS = "05010906A101050719E029E71500250175019508810295017508810395057501050819012905910295017503910395067508150025650507190029658100C0"
PAD = "05010905A10105091901291015002501750195108102050109300931093209351500 26FF00750895048102C0"
HID = {
    "mouse": ("Check mouse", 0x046D, 0x1001, "usb", MOUSE),
    "keyboard": ("Check keyboard", 0x046D, 0x1002, "bluetooth", KEYS),
    "pad": ("Check controller", 0x1234, 0x1003, "bluetooth", PAD),
    "touchpad": ("Check controller Touchpad", 0x1234, 0x1003, "bluetooth", MOUSE),
}


class Devices(Check):
    facts = []

    def fact(self, ok, what):
        self.facts.append(("     " if ok is None else "ok   " if ok else "FAIL ") + what)
        self.say(self.facts[-1])

    def said(self):
        lines = self.sh("logcat -d -v raw -s RimDroid/Attached:V", check=False).split("\n")
        hits = [l for l in lines if l.startswith("= ")]
        return hits[-1] if hits else ""

    def plug(self, what):
        name, vid, pid, bus, desc = HID[what]
        body = [{"id": 1, "command": "register", "name": name, "vid": vid, "pid": pid, "bus": bus, "source": "KEYBOARD",
                 "descriptor": list(bytes.fromhex(desc.replace(" ", "")))},
                {"id": 1, "command": "delay", "duration": 900000}]
        path = os.path.join(self.a.out, what + ".json")
        with open(path, "w") as f:
            f.write("\n".join(json.dumps(b) for b in body) + "\n")
        self.adb("push", path, "/data/local/tmp/%s.json" % what)
        self.held[what] = subprocess.Popen(["adb", "shell", "hid /data/local/tmp/%s.json" % what],
                                           stdin=subprocess.DEVNULL, stdout=open(os.path.join(self.a.out, "hid-%s.txt" % what), "w"), stderr=subprocess.STDOUT)

    def pull(self, what):
        self.sh("pkill -f /data/local/tmp/%s.json" % what, check=False)
        self.held.pop(what).kill()

    def want(self, bits, what):
        t = time.time()
        while time.time() - t < 20 and not self.said().startswith("= %d bridge %d " % (bits, bits)):
            time.sleep(1)
        time.sleep(2)   # it must stay that way
        got = self.said()
        self.fact(got.startswith("= %d bridge %d " % (bits, bits)), "%s: %s (wanted %d)" % (what, got, bits))

    def run(self):
        self.held = {}
        self.prepare()
        self.look("d", "en", "up", "1.0")
        self.new_phone()
        self.stand_in()
        self.app("mkdir -p files; echo 1 > files/devices-test.txt")
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_data_ask=False, pd_played_mods_told=True, pd_low_memory_try=True)
        self.sh("logcat -c", check=False)
        self.start(wait=10)
        first = self.said()
        self.fact(first != "" and "no bridge" not in first, "as it is: " + first)
        self.fact("before -1" in first, "before the app has told it, the bridge says -1")
        base = int(re.match(r"= (\d)", first).group(1)) if first else 0
        self.fact(base in (0, 2), "an emulator has at most the computer's keyboard")
        for what, bits in (("mouse", base | 1), ("keyboard", base | 3), ("pad", base | 7), ("touchpad", base | 7)):
            self.plug(what)
            self.want(bits, "+ " + what)
        self.pull("mouse")
        self.want(base | 6, "- mouse (the controller's touchpad is no mouse)")
        self.pull("pad")
        self.want(base | 3, "- controller (its touchpad alone counts as a mouse)")
        self.pull("touchpad")
        self.pull("keyboard")
        self.want(base, "all gone")
        for l in dict.fromkeys(l for l in self.sh("logcat -d -v raw -s RimDroid/Attached:V", check=False).split("\n") if l.startswith("has ")):
            self.facts.append("     " + l[:220])
        self.crashes("devices")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "d", False, 30, "1080x2340", 420
c = Devices(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
