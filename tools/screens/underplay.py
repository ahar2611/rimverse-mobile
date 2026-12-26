#!/usr/bin/env python3
"""One-off check: a RimWorld update that finishes downloading while the (made-up) game is open waits until it is closed."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "gog.py"), encoding="utf-8").read().split("\nap = argparse")[0], "gog.py", "exec"))


class UnderPlay(Gog):
    def pids(self):
        return {l.split()[1]: l.split()[0] for l in self.sh("ps -A -o PID,NAME | grep %s" % PKG, check=False).split("\n") if len(l.split()) == 2}

    def alive(self):
        return PKG + ":clr" in self.pids()

    def says(self, text):
        return text in self.sh("logcat -d -v brief", check=False)

    def playable(self):
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app("echo stays > %s/madeup.txt" % GAME)

    def under(self, tag, old, new, close_launcher):
        self.playable()
        self.gog.release(new + " rev1")
        self.tested(new)
        self.app("sed -i '/name=.newest./d' shared_prefs/gog_account.xml")
        self.stop(); self.start(wait=8)
        for t in ("Not now", "Got it"):
            if self.sees(t):
                self.tap(t)
        self.sh("logcat -c", check=False)
        # The bar moves all the time while it downloads, so the screen's list can't be read then: Play's place from before.
        play = self.wait_for(lambda: [b for t, b, _ in self.nodes() if t.strip() == "Play"], 20)
        self.tap(self.w("pd_gu_pill"), wait=3)
        self.gog.rate = 2 * MB
        self.tap(self.w("pd_upd_go"), wait=2)
        self.shot(tag + "-1-downloading")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        self.press(play[-1])
        self.fact(bool(self.wait_for(self.alive, 40, 0.5)), tag + ": Play works while it downloads")
        self.fact(self.made()["game"] == old and not self.says("it goes in once the game is closed"), tag + ": the download is still going")
        time.sleep(3)
        self.sh("screencap -p /sdcard/s.png"); self.adb("pull", "/sdcard/s.png", os.path.join(self.a.out, "shots", tag + "-1b-game.png"))
        self.gog.rate = 12 * MB
        self.fact(bool(self.wait_for(lambda: self.says("it goes in once the game is closed"), 70)), tag + ": downloaded, and it waits for the game")
        time.sleep(5)
        self.fact(self.alive() and self.made()["game"] == old, "%s: 5 s later the game is open and its files are the old ones: %s" % (tag, self.made()))
        if close_launcher:
            p = self.pids()
            self.sh("kill -9 " + p.get(PKG, "0"), check=False)
            time.sleep(2)
            self.fact(self.alive() and PKG not in self.pids(), "%s: the launcher alone is closed: %s, then %s" % (tag, sorted(p), sorted(self.pids())))
            self.fact(self.made()["game"] == old, tag + ": still the old files")
        self.sh("kill -9 " + self.pids().get(PKG + ":clr", "0"), check=False)
        time.sleep(1)
        self.start(wait=2)
        self.shot_text(tag + "-2-back")
        ok = self.wait_for(lambda: self.made().get("game") == new, 40, 1)
        self.fact(bool(ok), tag + ": back in the launcher it goes in by itself")
        time.sleep(5)
        self.shot_text(tag + "-3-done")
        made = self.made()
        self.fact(all(v == new for k, v in made.items() if k != "Zipped"), "%s: everything is %s: %s" % (tag, new, made))
        self.still_there(tag)
        said = self.app("cat shared_prefs/*.xml | grep -c 'name=\"ready\"'", check=False).strip()
        self.fact(said == "0", tag + ": nothing is remembered any more: " + said)
        self.facts.append("     %s, log: %s" % (tag, [l[-160:] for l in self.sh("logcat -d -v brief", check=False).split("\n") if re.search(r"GameUpdate|InstanceUpdater|InstallerService|goes in once", l)][-20:]))

    def play(self):
        self.gog.release("1.7.5028 rev893")
        self.fresh()
        self.tested("1.7.5028")
        self.sign_in("all")
        self.wait_done("first", list(fakegog.DLC.values()))
        self.players_things()
        self.under("kept", "1.7.5028", "1.7.5041", False)
        self.under("closed", "1.7.5041", "1.7.5050", True)


exec(compile("ap = argparse" + open(os.path.join(HERE, "gog.py"), encoding="utf-8").read().split("\nap = argparse")[1].replace("Gog(a)", "UnderPlay(a)"), "gog.py", "exec"))
