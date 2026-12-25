#!/usr/bin/env python3
"""One-off check: Android closes the launcher's own process while the made-up game runs (seen on a real 4 GB phone)."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "loadf.py"), encoding="utf-8").read().split("\nap = argparse")[0], "loadf.py", "exec"))
exec(compile(open(os.path.join(HERE, "find.py"), encoding="utf-8").read().split("\nap = argparse")[0].split("class Find(Light)")[0], "find.py", "exec"))
exec(compile("class Find(LoadFails)" + open(os.path.join(HERE, "find.py"), encoding="utf-8").read().split("\nap = argparse")[0].split("class Find(Light)")[1], "find.py", "exec"))


class Killed(Find):
    kill = True

    def pids(self):
        """The app's processes by name; the game's ends in :clr."""
        return {l.split()[1]: l.split()[0] for l in self.sh("ps -A -o PID,NAME | grep %s" % PKG, check=False).split("\n") if len(l.split()) == 2}

    def snap(self, name):
        # Called a few seconds into the game: the moment to close the launcher behind it.
        if self.kill and "-game-" in name:
            before = self.pids()
            if PKG in before:
                # Android takes it only once it is put away for good (700), its state saved.
                for _ in range(30):
                    adj = self.sh("cat /proc/%s/oom_score_adj" % before[PKG], check=False)
                    if adj.isdigit() and int(adj) >= 700:
                        break
                    time.sleep(0.2)
                self.sh("kill -9 " + before[PKG], check=False)
                time.sleep(1)
                self.fact("%s: launcher process closed (oom_score_adj %s); processes %s, then %s" % (name, adj, sorted(before), sorted(self.pids())))
            else:
                self.fact("%s: no launcher process left: %s" % (name, sorted(before)))
        super().snap(name)

    def again(self, tag):
        """The player's icon, as after any game; then what the launcher says."""
        self.fact("%s: in front before the icon is tapped: %s" % (tag, self.front()))
        self.start(wait=6)
        self.card(tag + "-launcher")

    def run(self):
        self.setup()
        for kill in {"kept": (False,), "closed": (True,), "search": ()}[self.a.part]:
            self.kill = kill
            way = "closed" if kill else "kept"
            for what in ("fine", "fails", "dies"):
                tag = "%s-%s" % (way, what)
                self.round("Play", tag, what, (3,))
                self.again(tag)
                self.stop()
                self.prefs(pd_failed_starts=None, pd_crash_open_cause=None, pd_crash_open_step=None, pd_crash_last_summary=None)
                self.start(wait=5)
                if any(t == "Not now" for t, _ in self.nodes()):
                    self.tap("Not now"); time.sleep(2)
        if self.a.part != "search":
            self.crashes("all")
            return
        self.fact("== the mod search, launcher closed during its test game")
        self.more_mods()
        self.write_own()
        self.start(wait=6)
        self.open(None)
        self.tap("Go on"); time.sleep(2)
        for n, what in ((1, "dies"), (2, "fine"), (3, "fails")):
            tag = "search%d-%s" % (n, what)
            self.round("Play", tag, what, (3,))
            s = self.search() or {}
            self.fact("%s: search at %s after %s games; own list back %s" % (tag, s.get("step"), s.get("games"), self.mods() == OWN))
            self.again(tag)
            s = self.search() or {}
            self.fact("%s: search at %s after %s games; own list back %s" % (tag, s.get("step"), s.get("games"), self.mods() == OWN))
            if what == "fine":
                self.tap("It works"); time.sleep(2)
        self.crashes("all")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 20, "1080x2340", 420
c = Killed(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
