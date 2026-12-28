#!/usr/bin/env python3
"""One-off check of PR 345: a game that catches its own error and ends with an exit code counts as a crash. The game is a
stand-in of our own (words/Words.cs): it runs in the app's real .NET and ends the way words.txt says."""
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
            if "words: done" in log or any(w in words for w in ("crash", "quit", "leave", "fail", "error")) and "words: up" in log and not self.clr():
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

    def ended(self, tag):
        lines = [l[l.index("last game ended"):] for l in self.sh("logcat -d -v brief -s RimDroid/CrashWatch:V", check=False).split("\n") if "last game ended" in l]
        r = self.result() or {}
        self.fact("%s: %s | where %s | summary %s | reason %s | result crashed %s, exitReason %s" % (tag, lines[-1:], self.pref("pd_crash_last_where"),
                  self.pref("pd_crash_last_summary"), self.pref("pd_crash_last_reason"), r.get("crashed"), r.get("exitReason")))
        return " ".join(lines[-1:])

    def carded(self, seen):
        return any("closed" in t.lower() or "crash" in t.lower() for t in seen)

    def run(self):
        self.prepare()
        self.look("u", "en", "up", "1.0")
        LOG = GAME + "/unity3d/Ludeon?Studios/RimWorld?by?Ludeon?Studios/Logs/Player.log"

        self.fact("== 1 left through the menu")
        self.fresh()
        self.play("1", ["leave"])
        seen = self.home("1-home")
        e = self.ended("1")
        self.want("status 0" in e and "crash" not in e and not self.carded(seen), "1: a normal end, no card")

        self.fact("== 2 its own error: into the log, then exit code 1")
        self.play("2", ["map", "error"])
        seen = self.home("2-home")
        e = self.ended("2")
        self.want("status 1" in e and "-> crash" in e and self.carded(seen), "2: a crash with its card")
        self.want(self.pref("pd_crash_last_where") == "InvalidOperationException in Sound.Device.Open", "2: where")
        self.want(self.pref("pd_crash_last_summary") == "Exit code 1: InvalidOperationException in Device.Open", "2: summary")
        self.want((self.result() or {}).get("crashed") is True, "2: the game's result says it too")
        self.tap("Not now"); time.sleep(3)

        self.fact("== 3 an error code without a word, the log is an older game's")
        self.app("touch -d 2026-01-01T00:00:00 " + LOG, check=False)
        self.play("3", ["fail"])
        seen = self.home("3-home")
        e = self.ended("3")
        self.want("status 1" in e and "-> crash" in e and self.carded(seen), "3: a crash with its card")
        self.want(self.pref("pd_crash_last_where") is None and self.pref("pd_crash_last_summary") == "Exit code 1", "3: nothing from the old log")
        self.tap("Not now"); time.sleep(3)

        self.fact("== 4 a real crash is what it was, though the log of a game that ended by itself lies there")
        self.app("touch " + LOG, check=False)
        self.play("4", ["crash"])
        seen = self.home("4-home")
        e = self.ended("4")
        self.want("-> crash" in e and self.carded(seen) and self.pref("pd_crash_last_where") is None and "Exit code" not in (self.pref("pd_crash_last_summary") or ""), "4: as before")
        self.tap("Not now"); time.sleep(3)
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
