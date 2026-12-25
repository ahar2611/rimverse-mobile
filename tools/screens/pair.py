#!/usr/bin/env python3
"""One-off check of L17 with a tiny game of our own that really runs (madeup/): it breaks by its own mod list, like the real one,
and writes down what the launcher gave it. The player only taps."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "find.py"), encoding="utf-8").read().split("\nap = argparse")[0], "find.py", "exec"))


class Pair(Find):
    def rules(self, *lines):
        self.app("cat > %s/madeup.txt" % GAME, stdin=("\n".join(lines) + "\n").encode())

    def alive(self):
        return ":clr" in self.sh("ps -A -o NAME | grep %s" % PKG, check=False)

    def through(self, tag, button="Play", kill=0):
        """Taps the button and waits for the game's end. Home has to come back by itself."""
        self.app("rm -f %s/madeup-got.txt" % GAME, check=False)
        self.sh("logcat -c", check=False)
        if not self.tap(button):
            self.fact("%s: no %s on the screen: %s" % (tag, button, self.on()))
        t0, seen = time.time(), None
        while time.time() - t0 < 80:
            if self.alive():
                seen = seen or time.time()
                if kill and time.time() - seen > kill:
                    self.app("kill -9 $(pidof %s:clr)" % PKG, check=False)
            elif seen:
                break
            time.sleep(0.3)
        time.sleep(4)
        front = self.front()
        got = self.app("cat %s/madeup-got.txt" % GAME, check=False).strip().split("\n")
        self.fact("%s: gone after %.0f s, then in front %s; it got: %s" % (tag, time.time() - t0 - 4, front, " | ".join(got)))
        if "PremiumActivity" not in front:
            self.problem(tag, "Home did not come back by itself")
            self.back()
        else:
            time.sleep(2)
        return dict(l.split(": ", 1) for l in got if ": " in l and not l.startswith("env")), got

    def hunt(self, tag, quiet=(), most=14):
        """Plays the search to its end. A game that only looks wrong (quiet) is closed by the player, who says so."""
        for n in range(1, most + 1):
            s = self.search()
            if not s:
                self.problem(tag, "no search kept"); return
            if s["step"] in ("ASK_TOGETHER", "ASK_SECOND"):
                self.show("%s-%s" % (tag, s["step"].lower()))
                self.tap("Go on"); time.sleep(2)
                s = self.search()
            if s["step"] in ("FOUND", "NOT_HERE", "NOT_MODS"):
                self.fact("%s: %s after %d games: %s, off with it %s" % (tag, s["step"], s["games"], s["one"], s["out"]))
                self.show(tag + "-end")
                return
            want = [m for m in OWN if m in s["on"] or m == UI or m.startswith(("ludeon", "brrainz"))]
            got, all_of_it = self.through("%s-game%d" % (tag, n))
            right = sorted((got.get("mods") or "").split()) == sorted(want)
            test = "env: RIMVERSE_TEST_COLONY=1" in all_of_it
            back = self.mods() == OWN
            self.fact("%s game %d, %s: %d mods, %s; right mods %s, test colony %s, own list back %s, now on screen: %s" % (
                tag, n, s["step"], len(s["on"]), got.get("does"), right, test, back, self.on()[:3]))
            if not (right and test and back):
                self.problem(tag, "game %d was not right" % n)
            if got.get("does") == "fine":
                self.tap("Still broken" if any(set(q) <= set(s["on"]) for q in quiet) else "It works"); time.sleep(2)
        self.problem(tag, "no end after %d games" % most)

    def begin(self):
        self.fresh()
        self.open(None)
        self.tap("Go on"); time.sleep(2)

    def run(self):
        self.ready()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))

        self.fact("== 1: a mod that breaks the loading, from Play on")
        self.rules("check.d=fails", "fine")
        self.through("1-play")
        self.show("1-card")
        self.tap("Find the broken mod"); time.sleep(3)
        self.show("1-intro")
        self.tap("Go on"); time.sleep(2)
        self.hunt("1")
        self.tap("Leave it off"); time.sleep(3)
        self.fact("1: list afterwards %s" % self.mods())
        self.through("1-play-again")
        self.fact("1: on screen after a normal game: %s" % self.on())

        self.fact("== 2: a mod that crashes in the menu, then a game that gets killed")
        self.rules("check.c=dies", "stays")
        self.begin()
        self.through("2-first", kill=9)
        self.show("2-first")
        self.rules("check.c=dies", "fine")
        s = self.search()
        self.fact("2: after a killed or crashed game: %s, %s games answered" % (s and s["step"], s and s["games"]))
        self.hunt("2")
        self.tap("Leave it off"); time.sleep(3)

        self.fact("== 3: a game that gets killed is no answer")
        self.rules("stays")
        self.begin()
        self.through("3-killed", kill=9)
        self.show("3-killed")
        self.fact("3: games answered %s, own list back %s" % (self.search()["games"], self.mods() == OWN))

        self.fact("== 4: only looks wrong, and only with two mods together")
        self.rules("fine")
        self.begin()
        self.hunt("4", quiet=(("check.a", "check.g"),))
        self.tap("Leave it off"); time.sleep(3)

        self.through("9-normal")
        now = self.saves()
        self.fact("saves afterwards: %s, the same: %s" % (now, now == self.before))
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 23, "1080x2340", 420
c = Pair(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
