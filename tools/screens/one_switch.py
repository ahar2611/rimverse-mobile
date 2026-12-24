#!/usr/bin/env python3
"""One-off check of the single sharing switch (PR 207): pictures in every language, and when setup steps go."""
import argparse, json, os, re, subprocess, sys, time, html
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check import Check, PKG, PREFS, ACTION

RES = "app/src/main/res/values"
DIR = {"en": "", "pt-BR": "-pt", "zh-CN": "-zh-rCN", "zh-TW": "-zh-rTW"}


def strings(lang):
    out = {}
    for d in (RES, RES + DIR.get(lang, "-" + lang)):
        for f in sorted(os.listdir(d)):
            if f.endswith(".xml"):
                for m in re.finditer(r'<string name="(pd_\w+)"[^>]*>(.*?)</string>', open(os.path.join(d, f), encoding="utf-8").read(), re.S):
                    out[m[1]] = html.unescape(m[2]).replace("\\'", "'").replace('\\"', '"')
    return out


class One(Check):
    facts = []

    def fact(self, ok, what):
        self.facts.append(("ok   " if ok else "FAIL ") + what)
        self.say(self.facts[-1])

    def pref(self, key):
        xml = self.app("cat " + PREFS, check=False)
        m = re.search(r'<(\w+) name="%s"(?: value="([^"]*)")?[^>]*?(?:/>|>(.*?)</\1>)' % key, xml, re.S)
        return None if not m else html.unescape(m[2] if m[2] is not None else m[3])

    def waiting(self):
        w = self.pref("pd_share_setup_waiting")
        return None if w is None else [e["step"] + "/" + e["state"] for e in json.loads(w)]

    def asked(self):
        """How often the phone looked for our bot: every try to send starts with that."""
        r = subprocess.run("sudo grep -c 'query.*rimverse-bot' /tmp/dns.log", shell=True, capture_output=True, text=True, timeout=20)
        return int(r.stdout.strip() or 0)

    def nodes(self):
        self.sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml", check=False, timeout=60)
        said = self.sh("cat /sdcard/u.xml", check=False)
        try:
            return [(n.get("text") or "", n.get("bounds")) for n in ET.fromstring(said).iter("node")]
        except ET.ParseError:
            return []

    def sees(self, text):
        return any(t == text for t, _ in self.nodes())

    def tap(self, text):
        for t, b in self.nodes():
            if t == text:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", b))
                self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
                time.sleep(4)
                return True
        self.fact(False, "no button '%s' on the screen" % text)
        return False

    def clean(self, **more):
        keys = dict(pd_beta_welcome_shown=None, pd_share_device_results=None, pd_device_results_asked=None,
                    pd_played_mods_told=None, pd_played_mods_sheet_closed=None, pd_played_mods_sheet_game=None)
        keys.update(more)
        self.prefs(**keys)

    def screen(self, tag, page, need, expect="PremiumActivity", activity=None, extras="", wait=7):
        label = tag + "-" + page
        self.start(*( [activity] if activity else [] ), extras=extras, wait=wait)
        for _ in range(3):
            if self.sees(need):
                break
            time.sleep(2)
        else:
            self.problem(label, "'%s' isn't on the screen" % need)
        self.audit(label, [], expect, page)
        self.shot(label)
        self.crashes(label)

    def privacy(self, tag, s):
        label = tag + "-privacy"
        self.start(wait=4)
        if not self.audit(label, ["--es", "page", "settings"], "PremiumActivity", "settings"):
            return
        for n in range(0, 14):
            self.sh("am broadcast -a %s -p %s --ei scroll %d" % (ACTION, PKG, n))
            time.sleep(1.2)
            now = [t for t, _ in self.nodes()]
            if s["pd_set_share_results"] in now and s["pd_set_share_results_meta"] in now:
                self.sh("am broadcast -a %s -p %s --ei scroll %d" % (ACTION, PKG, n + 1))
                time.sleep(1.5)
                return self.shot(label)
        self.problem(label, "the switch wasn't found")

    def behaviour(self):
        s = strings("en")
        self.look("b", "en", "up", "1.0")
        self.clean(pd_share_setup_waiting=None, pd_share_setup_id=None)
        self.start(wait=9)
        self.fact("WelcomeActivity" in self.front(), "a new phone opens the Welcome page")
        w = self.waiting()
        self.fact(w == ["welcome/enter"], "the step is kept on the phone: %s" % w)
        self.stand_in_done()
        before = self.asked()
        self.start(wait=9)
        self.fact(self.sees(s["pd_bw_game_meta"]), "the beta welcome is open and names loading times and setup steps")
        self.fact(self.waiting() == ["welcome/enter"] and self.asked() == before, "while it is open the step waits, no try to send (%d)" % (self.asked() - before))
        waited = self.app("cat " + PREFS)
        self.tap(s["pd_bw_yes"])
        self.fact(self.asked() > before, "Keep it on: the phone tries to send it (%d)" % (self.asked() - before))
        self.fact(self.waiting() == ["welcome/enter"], "no network: it stays for the next try: %s" % self.waiting())
        # the same moment again, with Turn off
        self.stop()
        self.app("cat > " + PREFS, stdin=waited.encode())
        before = self.asked()
        self.start(wait=9)
        self.tap(s["pd_bw_no"])
        self.fact(self.waiting() is None and self.asked() == before, "Turn off: the step is gone, no try to send (%s, %d)" % (self.waiting(), self.asked() - before))
        self.fact(self.pref("pd_share_device_results") == "false", "and the switch is off")
        self.start(wait=9)
        self.fact(not self.sees(s["pd_bw_yes"]), "opened again: nothing asks")
        # someone who shared before beta 5, with a step waiting
        self.stop()
        self.app("cat > " + PREFS, stdin=waited.encode())
        self.clean(pd_beta_welcome_shown=True, pd_share_device_results=True)
        before = self.asked()
        self.start(wait=10)
        self.fact(self.sees(s["pd_dm_title"]) and self.sees(s["pd_dm_meta"]), "who shared before gets the sheet with the new text")
        self.fact(self.waiting() == ["welcome/enter"] and self.asked() == before, "until then nothing goes (%d)" % (self.asked() - before))
        self.tap(s["pd_bw_yes"])
        self.fact(self.asked() > before, "Keep it on: the phone tries to send it (%d)" % (self.asked() - before))
        # the switch in Settings drops what waits
        self.privacy("b-en-up", s)
        self.tap(s["pd_set_share_results"])
        self.fact(self.waiting() is None and self.pref("pd_share_device_results") == "false", "the switch in Settings turns it off and drops what waited")

    def stand_in_done(self):
        self.stop()
        self.stand_in()

    def run(self):
        self.prepare()
        passes = [p.split(":") for p in self.a.passes.split(",")]
        if passes[0][0] == "behaviour":
            self.behaviour()
            passes = passes[1:]
            self.sh("pm clear " + PKG)
        for lang, way, font in passes:
            if way == "wide": continue
            tag = "%s-%s%s" % (lang, way, "" if float(font) == 1 else "-big")
            self.look(tag, lang, way, font)
            self.clean()
            self.screen(tag, "1-welcome", strings(lang)["pd_w_meta"], "WelcomeActivity", wait=6)
        self.stand_in_done()
        for lang, way, font in passes:
            s = strings(lang)
            tag = "%s-%s%s" % (lang, way, "" if float(font) == 1 else "-big")
            self.look(tag, lang, way, font)
            self.clean()
            self.screen(tag, "2-beta-welcome", s["pd_bw_game_meta"])
            if way == "wide":
                w, h = [int(x) for x in self.a.size.split("x")]
                self.sh("input swipe %d %d %d %d 300" % (h * 6 // 10, w * 6 // 10, h * 6 // 10, w * 2 // 10))
                time.sleep(2)
                self.shot(tag + "-2b-scrolled")
                continue
            self.clean(pd_beta_welcome_shown=True, pd_share_device_results=True)
            self.screen(tag, "3-sheet", s["pd_dm_title"])
            self.clean(pd_beta_welcome_shown=True, pd_share_device_results=True, pd_played_mods_told=True)
            self.privacy(tag + "-4", s)


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "passes"):
    ap.add_argument("--" + k, required=True)
ap.add_argument("--size", default="1080x2340")
ap.add_argument("--density", type=int, default=420)
a = ap.parse_args()
a.name, a.motion, a.minutes = "p", False, 14
c = One(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
