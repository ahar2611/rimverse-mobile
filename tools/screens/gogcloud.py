#!/usr/bin/env python3
"""One-off check of GOG cloud saves: the switch, Play, the way back, conflicts, deleting and signing out, with the made-up GOG."""
import datetime, gzip, os, re, sys, time
import gog as base
import fakegog
from standin import save, USER
from check import PKG, PREFS

CORE = [("ludeon.rimworld", "Core"), ("brrainz.harmony", "Harmony")]
SAVES = USER + "Saves/"


class Cloud(base.Gog):
    def saves(self):
        """name: (seconds, size) of every save on the phone, and the backups' names."""
        out = {}
        for line in self.app('cd "%s" && for f in *.rws; do stat -c "%%Y %%s %%n" "$f"; done' % SAVES, check=False).split("\n"):
            m = re.match(r"(\d+) (\d+) (.+\.rws)$", line)
            if m:
                out[m[3]] = (int(m[1]), int(m[2]))
        return out

    def everywhere(self):
        return self.app('find files -name "*.rws*" ! -path "*/Saves/*"', check=False)

    def cloud(self):
        return self.gog.cloud.get("all", {})

    def pc_saves(self, name, colony, day, ago=60):
        at = datetime.datetime.fromtimestamp(self.now() - ago, datetime.timezone.utc)
        self.gog.save("all", "saves/" + name, save(colony, day, "CassandraClassic", CORE), at.isoformat())
        return int(at.timestamp())

    def now(self):
        return int(self.sh("date +%s"))

    def page(self, name):
        self.start(wait=4)
        for _ in range(3):      # the made-up game dies at once, and the launcher asks about it
            if not self.sees("Not now"):
                break
            self.tap("Not now")
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es page %s" % (PKG, name)); time.sleep(3)

    def settings(self, name):
        self.page("settings")
        for n in range(12):
            if self.sees(self.w(name)):
                return True
            self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --ei scroll %d" % (PKG, n + 1)); time.sleep(1.8)
        return False

    def play(self, tag, back=True):
        since = len(self.gog.log)
        self.page("home")
        if not self.tap("Play"):
            self.shot_text(tag + "-no-play")
        time.sleep(10)
        self.shot(tag + "-played") if self.front().startswith(PKG) else None
        self.fact(True, "%s: in front after Play: %s" % (tag, self.front()))
        self.fact(True, "%s: on the phone %s" % (tag, self.saves()))
        if back:
            self.start(wait=2)
            self.shot(tag + "-back-1")
            time.sleep(1.5)
            self.shot(tag + "-back-2")
            time.sleep(4)
        self.facts.append("     %s, what the app asked: %s" % (tag, "; ".join("%s %s = %s" % l for l in self.gog.log[since:])))
        self.sh("logcat -b crash -c", check=False)     # the made-up game's own, each time

    def same(self, name):
        """The save is the same on the phone and in the cloud."""
        here = self.app('cat "%s"' % (SAVES + name), check=False).strip()
        there = self.cloud().get("saves/" + name)
        return bool(there) and gzip.decompress(there[0]).decode().strip() == here

    def ready(self):
        self.fresh()
        self.sign_in("all")
        self.wait_done("ready", list(fakegog.DLC.values()))
        self.stand_in()                     # two saves and a last colony on the phone
        self.stop()

    def way(self):
        self.ready()
        when = self.pc_saves("PC Colony.rws", "Harbor of the PC", 33, 7200)
        since = len(self.gog.log)
        self.play("off")
        self.fact(not any("/v1/" in w or "cloud" in w for _, w, _ in self.gog.log[since:]), "switched off: nothing is asked of GOG's cloud")
        self.fact(self.settings("pd_set_gog_sync"), "Settings has the switch")
        self.shot_text("way-1-settings-off")
        self.tap(self.w("pd_set_gog_sync"))
        self.shot("way-2-settings-on")
        self.play("way-first")
        s = self.saves()
        self.fact(s.get("PC Colony.rws", (0,))[0] == when, "the PC's save came with its date: %s, wanted %d" % (s.get("PC Colony.rws"), when))
        self.fact(self.same("PC Colony.rws"), "and with every letter")
        self.fact(all(self.same(n) for n in s), "every save of the phone is in the cloud: %s" % sorted(self.cloud()))
        self.asked("way", since)
        self.page("colonies")
        self.shot_text("way-3-colonies")

        # ---- nothing changed: nothing moves ----
        since = len(self.gog.log)
        self.play("way-again")
        moved = [w for _, w, _ in self.gog.log[since:] if "/saves/" in w]
        self.fact(not moved, "nothing changed, so nothing moves: %s" % moved)

        # ---- played on both sides ----
        self.pc_saves("New Tidewater.rws", "New Tidewater PC", 80, 30)
        self.app('echo "<!-- played on -->" >> "%sNew Tidewater.rws"' % SAVES)
        self.play("way-both")
        s = self.saves()
        self.fact(True, "played on both sides: %s; kept elsewhere: %s" % (sorted(s), self.everywhere()))
        texts = self.app('find files -name "*.rws*" -exec cat {} +', check=False)
        self.fact("New Tidewater PC" in texts and "played on" in texts, "both versions are on the phone")

        # ---- deleted on the PC: gone here, into Backups ----
        self.cloud().pop("saves/PC Colony.rws", None)
        self.play("way-deleted")
        self.fact("PC Colony.rws" not in self.saves() and "PC Colony" in self.everywhere(), "deleted on the PC: in Backups here: %s" % self.everywhere())

        # ---- GOG changes the game's key, and its cloud is out of order ----
        self.gog.key = "key-for-checks-2"
        self.gog.passes.clear()
        self.pc_saves("After Key.rws", "After the Key", 5, 20)
        self.play("way-key")
        self.fact("After Key.rws" in self.saves(), "a new key at GOG is found by itself")
        self.gog.down = True
        before = self.saves()
        self.play("way-down")
        self.gog.down = False
        self.fact(self.saves() == before, "GOG out of order: the game starts and nothing is lost")
        self.play("way-up-again")
        self.fact(self.gog.who("Bearer " + list(self.gog.access)[-1]) == "all" and len(self.gog.refresh) >= 1, "the sign-in is still good")

        # ---- deleted here, everywhere ----
        self.page("colonies")
        self.shot_text("way-4-colonies")
        more = [b for t, b, _ in self.nodes() if t.startswith("The Long Winter")]
        if more:
            self.press(more[-1]); time.sleep(2)
            self.shot_text("way-5-colony-menu")
            self.tap(self.w("pd_c_delete"))
            self.shot_text("way-6-delete")
            n = len(self.cloud())
            self.tap(self.w("pd_c_delete_everywhere"), wait=1)
            self.shot("way-7-deleted")
            time.sleep(4)
            self.fact(len(self.cloud()) == n - 1, "deleted everywhere: %d saves in the cloud, before %d" % (len(self.cloud()), n))
        else:
            self.fact(False, "no menu on a colony")
        self.secrets("way")

        # ---- the sign-in is over, then signing out ----
        self.gog.sign_everybody_out()
        self.play("way-expired")
        self.settings("pd_set_gog_sync")
        self.tap(self.w("pd_set_gog"))
        self.tap(self.w("pd_set_sign_out"))
        self.shot_text("way-8-signed-out")
        self.fact(not self.sees(self.w("pd_set_gog_sync")), "signed out: the switch is gone")
        self.fact('pd_cloud_sync_gog" value="true"' not in self.app("cat " + PREFS, check=False), "and off")
        since = len(self.gog.log)
        self.play("way-signed-out")
        self.fact(len(self.gog.log) == since, "signed out: GOG is asked nothing")
        with open(os.path.join(self.a.out, "gog-log.txt"), "w") as f:
            f.write(self.sh("logcat -d -v time -s RimDroid/GOG:V RimDroid/CloudSync:V", check=False))

    def ended(self):
        """GOG ends the sign-in while saves are kept in sync: signing in again from Settings, then signing out."""
        self.ready()
        self.prefs(pd_cloud_sync_gog=True)
        self.play("ended-before")
        self.fact(len(self.cloud()) == 2, "in sync before: %s" % sorted(self.cloud()))
        self.gog.sign_everybody_out()
        self.play("ended")
        self.fact(self.settings("pd_set_gog_sync"), "the sign-in ended: the switch is still there")
        self.shot_text("ended-1-settings")
        self.tap(self.w("pd_set_gog"))
        self.fact(bool(self.form()), "the GOG row leads to GOG's page")
        self.sign_in("all")
        self.wait_for(self.at_home, 30)
        time.sleep(2)
        self.shot_text("ended-2-signed-in-again")
        when = self.pc_saves("PC Colony.rws", "Harbor of the PC", 33, 7200)
        self.play("ended-after")
        self.fact(self.saves().get("PC Colony.rws", (0,))[0] == when, "signed in again: the PC's save comes")
        self.settings("pd_set_gog_sync")
        self.tap(self.w("pd_set_gog"))
        self.tap(self.w("pd_set_sign_out"))
        self.shot_text("ended-3-signed-out")
        self.fact('pd_cloud_sync_gog" value="true"' not in self.app("cat " + PREFS, check=False), "signed out: the sync is off")
        self.fact(not self.settings("pd_set_gog_sync"), "and the switch is gone")
        since = len(self.gog.log)
        self.play("ended-signed-out")
        self.fact(len(self.gog.log) == since, "signed out: GOG is asked nothing")
        self.secrets("ended")

    def words(self):
        """The switch in Settings and the question before deleting, in many languages."""
        self.ready()
        self.prefs(pd_cloud_sync_gog=True)
        for one in self.a.looks.split(","):
            self.lang, way, font = one.split(":")
            tag = "%s-%s-%s" % (self.lang, way, font)
            self.look("g", self.lang, way, font)
            self.fact(self.settings("pd_set_gog_sync"), tag + ": the switch is there")
            self.seen(tag, "settings", "PremiumActivity")
            self.page("colonies")
            more = self.wait_for(lambda: [b for t, b, _ in self.nodes() if t.startswith("The Long Winter")], 10)
            if more:
                self.press(more[-1]); time.sleep(2)
                self.tap(self.w("pd_c_delete"))
                self.seen(tag, "delete", "PremiumActivity")
                self.sh("input keyevent KEYCODE_BACK"); time.sleep(1.5)
            self.crashes(tag)
        self.look("g", "en", "up", "1.0")


if __name__ == "__main__":
    base.main(Cloud, 6, 1)
