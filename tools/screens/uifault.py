#!/usr/bin/env python3
"""One-off check of D22 (PR 340): a screen the game could not draw, from the mod's call to the game's result. The game is a
stand-in of our own (words/Words.cs): it runs in the app's real .NET and tells the app what words.txt says."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "light.py"), encoding="utf-8").read().split("\nap = argparse")[0], "light.py", "exec"))
import json
from check import logcat

SESSION = "files/device-results/session.json"
WORD = "files/ui-fault"


class UiFault(Light):
    def want(self, ok, what):
        self.fact(("ok   " if ok else "FAIL ") + what)

    def read(self, f):
        return self.app("cat %s 2>/dev/null" % f, check=False).strip()

    def result(self):
        t = self.read(SESSION)
        return json.loads(t) if t else None

    def clr(self):
        return self.sh("pidof %s:clr" % PKG, check=False).strip()

    def play(self, tag, words, before=None):
        """A game from the Play button that says these words; before: what an older game left in the file."""
        self.start(wait=7)
        self.app("cat > %s/words.txt" % GAME, stdin=("\n".join(words) + "\n").encode())
        if before:
            self.app("printf %s > %s" % (before, WORD))
        self.sh("logcat -c", check=False)
        self.tap("Play")
        for _ in range(40):
            time.sleep(1)
            log = self.app("cat %s/dotnet.log 2>/dev/null" % GAME, check=False)
            if "words: done" in log or ("crash" in words or "quit" in words) and "words: up" in log and not self.clr():
                break
        time.sleep(2)
        self.fact("%s: the game said %s | process %s | the app's log %s" % (tag, [l for l in log.split("\n") if "words:" in l], self.clr() or "gone",
                  [l[-60:] for l in self.sh("logcat -d -v brief", check=False).split("\n") if "could not be drawn" in l or "Dialog_X" in l or "newcolony" in l]))
        self.app("rm -f %s/dotnet.log" % GAME, check=False)

    def swiped(self):
        """The player swipes it away: the whole app is gone at once."""
        self.stop()

    def home(self, tag):
        self.start(wait=9)
        self.shot(tag)
        seen = [t for t, _ in self.nodes() if t]
        self.fact("%s: on screen %s" % (tag, seen[:14]))
        return seen

    def fresh(self, **more):
        self.new_phone()
        self.stand_in()
        self.adb("push", os.path.join(HERE, "words", "RimWorld.dll"), "/data/local/tmp/w.dll")
        self.sh("chmod 644 /data/local/tmp/w.dll")
        self.app("cat /data/local/tmp/w.dll > %s/RimWorld.dll" % GAME)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=True, pd_device_results_asked=True, pd_played_mods_told=True, pd_data_ask=False,
                   pd_low_memory_try=True, **more)

    def no_questions(self, tag, seen):
        asked = [t for t in seen if "stop" in t.lower() or "did it run" in t.lower() or "closed" in t.lower()]
        self.want(not asked, "%s: nothing is asked %s" % (tag, asked))

    def run(self):
        self.prepare()
        self.look("u", "en", "up", "1.0")

        self.fact("== 1 a black screen before any colony, then swiped away")
        self.fresh()
        self.play("1", ["window:Dialog_X /\"<é", "map"], before="old")
        self.want(self.read(WORD) == "window:Dialog_X", "1: on disk while the game is up: %r" % self.read(WORD))
        self.want(self.result() is None, "1: no result while it runs: %s" % self.result())
        self.swiped()
        seen = self.home("1-home")
        r = self.result() or {}
        self.fact("1: the result %s" % r)
        self.want(r.get("uiFault") == "window:Dialog_X" and "crashed" not in r and r.get("sessionMin") == 0 and "session" in r and "modVersion" in r,
                  "1: it has the screen, the mod's version and no crash")
        self.want(self.read(WORD) == "" and "No such" in self.app("ls %s 2>&1" % WORD, check=False), "1: the word is used up")
        self.no_questions("1", seen)
        self.want(self.pref("pd_why_left_asked") is None, "1: 'What made you stop?' is still to come")
        self.want(self.pref("pd_device_results_sessions") in (None, "0"), "1: not counted: %s" % self.pref("pd_device_results_sessions"))
        self.want(self.pref("pd_device_results_last_game") is None, "1: no last game: %s" % self.pref("pd_device_results_last_game"))
        self.want(self.pref("pd_crash_last_end") is None, "1: the end is used up")

        self.fact("== 2 Home again: the same result waits, nothing new")
        self.stop()
        seen = self.home("2-home")
        self.want(self.result() == r, "2: unchanged")
        self.no_questions("2", seen)

        self.fact("== 3 the next game says nothing (an older mod): the older result stays, no word")
        self.play("3", ["quit"], before="stale")
        self.want(self.read(WORD) == "", "3: Play took out what was there: %r" % self.read(WORD))
        self.home("3-home")
        self.want(self.result() == r, "3: the waiting result is as it was: %s" % self.result())

        self.fact("== 4 a black screen, then the game crashes")
        self.play("4", ["newcolony", "crash"])
        seen = self.home("4-home")
        r = self.result() or {}
        self.fact("4: the result %s" % {k: v for k, v in r.items() if k not in ("memory", "before")})
        self.want(r.get("uiFault") == "newcolony" and r.get("crashed") is True and bool(r.get("exitReason")), "4: a crash with the screen")
        self.tap("Not now"); time.sleep(3)

        self.fact("== 5 a game of 12 minutes with a black screen in between")
        self.fresh()
        self.play("5", ["trade"])
        now = int(self.sh("date +%s")) * 1000
        self.app("mkdir -p files/device-results; cat > " + SESSION, stdin=json.dumps({"session": now, "sessionMin": 12, "fpsAvg": 41.5, "fps1Low": 22, "preset": "Balanced"}).encode())
        self.swiped()
        seen = self.home("5-home")
        r = self.result() or {}
        self.fact("5: the result %s" % r)
        self.want(r.get("uiFault") == "trade" and r.get("fpsAvg") == 41.5 and r.get("crashed") is False, "5: the game's own result has the screen too")
        self.want("41" in (self.pref("pd_device_results_last_game") or ""), "5: it is the last game: %s" % self.pref("pd_device_results_last_game"))
        self.want("uiFault" not in (self.pref("pd_device_results_last_session_json") or ""), "5: what reports take from has no screen")

        self.fact("== 6 to compare: a first game of one minute is asked")
        self.fresh()
        self.play("6", [""])
        now = int(self.sh("date +%s")) * 1000
        self.app("mkdir -p files/device-results; cat > " + SESSION, stdin=json.dumps({"session": now, "sessionMin": 1, "fpsAvg": 41.5}).encode())
        self.swiped()
        seen = self.home("6-home")
        self.want(any("stop" in t.lower() for t in seen), "6: 'What made you stop?' comes")
        self.want("uiFault" not in (self.result() or {}), "6: no screen in it")
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "u", False, 30, "1080x2340", 420
c = UiFault(a)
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
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
