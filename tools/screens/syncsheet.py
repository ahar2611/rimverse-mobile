#!/usr/bin/env python3
"""One-off check of "Sync saves" (PR "sync-sheet"): the sheet with a made-up GOG that keeps saves, and a made-up sign-in to Steam.

--steps: do                        what the button and the sheet do, one thing after another
         looks=<lang:way:font,..>  the Colonies page and the sheet in many languages
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "gog.py"), encoding="utf-8").read().split("\nap = argparse")[0], "gog.py", "exec"))
import fakecloud, standin

USER = GAME + "/unity3d/Ludeon\\ Studios/RimWorld\\ by\\ Ludeon\\ Studios/"
STEAM = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"account\">somebody</string>\n    <string name=\"token\">made-up</string>\n</map>\n"
CORE = [("ludeon.rimworld", "Core"), ("brrainz.harmony", "Harmony")]
HOUR = 3600


class Sync(Gog):
    def steam(self, on):
        self.stop()
        if on:
            self.app("mkdir -p shared_prefs; cat > shared_prefs/steam_account.xml", stdin=STEAM.encode())
        else:
            self.app("rm -f shared_prefs/steam_account.xml", check=False)

    def ready(self, **more):
        self.new_phone()
        self.stand_in()
        self.app("mkdir -p files; printf http://10.0.2.2:%d > files/gog-test.txt" % fakegog.PORT)
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_data_ask=False, pd_played_mods_told=True, pd_low_memory_try=True, **more)

    def colonies(self):
        self.page("colonies")

    def said(self):
        return [t for t, _, _ in self.nodes() if t]

    def button(self):
        return bool(self.sees(self.w("pd_sync_ask_yes")))

    def open_sheet(self, tag):
        self.tap(self.w("pd_sync_ask_yes"))
        self.shot_text(tag)

    def saves(self):
        return sorted(l.split(None, 1)[-1] for l in self.app("cd %sSaves && for f in *.rws; do echo \"$(wc -c < \"$f\") $f\"; done" % USER, check=False).split("\n") if l.strip())

    def day(self, name):
        """The day in a save on the phone, by its ticks."""
        m = re.search(r"<ticksGame>(\d+)", self.app("cat \"%sSaves/%s\"" % (USER.replace("\\", ""), name), check=False))
        return int(m[1]) // 60000 if m else None

    def cloud_day(self, name):
        m = re.search(r"<ticksGame>(\d+)", self.gog.text("all", name) or "")
        return int(m[1]) // 60000 if m else None

    def now(self, tag, seconds=40):
        """Taps "Sync now" and waits until it can be tapped again."""
        self.tap(self.w("pd_sync_now"), wait=1)
        run = self.sees(self.w("pd_sync_running"))
        self.facts.append("     %s: right after the tap: %s" % (tag, run))
        self.wait_for(lambda: self.sees(self.w("pd_sync_now")) or not self.sees(self.w("pd_sync_running")), seconds)
        time.sleep(1)
        self.shot_text(tag)

    def do(self):
        ask, now, failed = self.w("pd_sync_ask_yes"), self.w("pd_sync_now"), self.w("pd_s_failed_meta")
        # ---- nobody is signed in ----
        self.ready()
        self.colonies()
        self.fact(not self.button(), "signed in to neither: no button")
        self.shot("a1-neither")
        # ---- Steam only ----
        self.steam(True)
        self.colonies()
        self.fact(self.button(), "signed in to Steam: the button is there, without Developer mode")
        self.shot("b1-steam")
        self.open_sheet("b2-steam-sheet")
        self.fact(self.sees(self.w("pd_c_cloud")) != [] and not self.sees("GOG"), "only Steam's row")
        self.tap(self.w("pd_c_cloud"))
        self.fact('name="pd_cloud_sync" value="true"' in self.app("cat " + PREFS, check=False), "its row switches it on")
        self.now("b3-steam-failed")
        self.fact(bool(self.sees(failed)), "a sync that can't run says so")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(1.5)
        # ---- Steam has ended the sign-in ----
        self.steam(False)
        self.colonies()
        self.fact(not self.button(), "signed out, never in sync: no button")
        self.prefs(pd_cloud_last_RimWorld=int(time.time() * 1000) - 22 * HOUR * 1000)
        self.colonies()
        self.shot_text("c1-line")
        self.open_sheet("c2-sign-in-again")
        self.fact(bool(self.sees(self.w("pd_cloud_rejected"))), "Steam ended the sign-in: the row says so")
        self.tap(self.w("pd_c_cloud"), wait=4)
        self.fact(self.front().endswith("WelcomeActivity"), "and a tap opens Steam's sign-in: " + self.front())
        self.stop()
        # ---- a GOG account without RimWorld ----
        self.ready()
        self.page("store")
        for n in range(8):
            if self.sees(self.w("pd_menu_gog")):
                break
            self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --ei scroll %d" % (PKG, n + 1)); time.sleep(1.8)
        self.shot_text("d1-store")
        self.tap(self.w("pd_menu_gog"), wait=4)
        self.sign_in("none")
        self.wait_for(lambda: self.sees(self.w("pd_gog_none_title")), 40)
        self.shot_text("d2-no-rimworld")
        self.fact(len(self.sees(self.w("pd_gog_none_title"), self.w("pd_gog_none_meta"))) == 2, "an account without RimWorld is told so")
        self.fact("<string" not in self.app("cat shared_prefs/gog_account.xml 2>/dev/null", check=False), "and is signed out again")
        # ---- one that has it, with a colony from the PC in the cloud ----
        self.gog.keep("all", "Old Harbor.rws", standin.save("Old Harbor", 33, "PhoebeChillax", CORE).encode(), time.time() - 5 * HOUR)
        since = len(self.gog.log)
        self.tap(self.w("pd_gog_other_account"), wait=4)
        self.sign_in("all")
        self.wait_for(lambda: self.sees(self.w("pd_sync_ask_title")), 40)
        self.shot_text("e1-question")
        self.fact(bool(self.sees(self.w("pd_sync_ask_title"))), "one that has it is asked about save sync")
        self.tap(ask, wait=8)
        self.fact("Old Harbor.rws" in self.saves(), "yes: the PC's colony comes: %s" % self.saves())
        self.shot("e2-after-yes")
        self.colonies()
        self.shot_text("e3-colonies")
        self.open_sheet("e4-gog-sheet")
        self.fact(bool(self.sees("GOG")) and not self.sees(self.w("pd_c_cloud")), "only GOG's row")
        self.gog.slow = 3
        self.now("e5-synced")
        self.gog.slow = 0
        self.fact(sorted(self.gog.folder("all")) == self.saves(), "this phone's saves are in the cloud: %s" % sorted(self.gog.folder("all")))
        # ---- played on at the PC, then here ----
        self.gog.keep("all", "Old Harbor.rws", standin.save("Old Harbor", 41, "PhoebeChillax", CORE).encode(), time.time())
        self.now("f1-from-the-pc")
        self.fact(self.day("Old Harbor.rws") == 41, "the PC's newer save comes: day %s" % self.day("Old Harbor.rws"))
        time.sleep(2)
        self.app("cat > %sSaves/Old\\ Harbor.rws" % USER, stdin=standin.save("Old Harbor", 47, "PhoebeChillax", CORE).encode())
        self.now("f2-to-the-pc")
        self.fact(self.cloud_day("Old Harbor.rws") == 47, "this phone's newer save goes up: day %s" % self.cloud_day("Old Harbor.rws"))
        # ---- GOG out of order, then the sign-in ended ----
        self.gog.down = True
        self.now("g1-gog-down")
        self.fact(bool(self.sees(failed)), "GOG out of order: the row says so")
        self.gog.down = False
        self.now("g2-again")
        self.fact(not self.sees(failed), "and it goes again")
        self.gog.sign_everybody_out()
        self.gog.passes.clear()
        self.now("g3-signed-out")
        self.fact(bool(self.sees(self.w("pd_cloud_gog_rejected"))), "GOG ended the sign-in: the row says so")
        self.tap("GOG", wait=4)
        self.fact(self.front().endswith("GogActivity"), "and a tap opens GOG's page: " + self.front())
        self.facts.append("     what the app asked: %s" % "; ".join("%s %s = %s" % l for l in self.gog.log[since:])[-3500:])
        self.stop()
        self.secrets("all")
        self.crashes("do")

    def last(self):
        """The time of the last sync with GOG, as the app keeps it."""
        m = re.search(r'name="pd_cloud_last_of_GOG_RimWorld" value="(\d+)"', self.app("cat " + PREFS, check=False))
        return int(m[1]) if m else 0

    def counts(self):
        """When a sync counts (PR "sync-time"): not while the cloud takes nothing, and a sign-in that ended at the very first one keeps its row."""
        failed = self.w("pd_s_failed_meta")
        self.ready()
        self.page("store")
        for n in range(8):
            if self.sees(self.w("pd_menu_gog")):
                break
            self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --ei scroll %d" % (PKG, n + 1)); time.sleep(1.8)
        self.tap(self.w("pd_menu_gog"), wait=4)
        self.sign_in("all")
        self.wait_for(lambda: self.sees(self.w("pd_sync_ask_title")), 40)
        self.tap(self.w("pd_crash_not_now"), wait=4)
        self.colonies()
        self.open_sheet("h1-off")
        self.tap("GOG")
        self.fact('name="pd_cloud_sync_gog" value="true"' in self.app("cat " + PREFS, check=False), "GOG's row switches it on")
        self.fact(self.last() == 0, "never in sync so far")
        # ---- the saves come down, nothing goes up ----
        self.gog.full = True
        self.now("h2-takes-nothing")
        self.fact(not self.gog.folder("all"), "the cloud took nothing: %s" % sorted(self.gog.folder("all")))
        self.fact(self.last() == 0, "so it isn't a sync: last %s" % self.last())
        self.fact(bool(self.sees(failed)), "and the row says so")
        # ---- the sign-in ends at the very first sync ----
        self.gog.full = False
        self.gog.sign_everybody_out()
        self.gog.passes.clear()
        self.now("h3-ended-at-the-first")
        self.fact(bool(self.sees(self.w("pd_cloud_gog_rejected"))), "GOG ended the sign-in at the very first sync: its row is still there and says so")
        self.tap("GOG", wait=4)
        self.fact(self.front().endswith("GogActivity"), "and a tap opens GOG's page: " + self.front())
        self.stop()
        self.secrets("counts")
        self.crashes("counts")

    def looks(self):
        """Signed in to GOG and in step, Steam's sign-in ended: the longest lines of the sheet in one picture."""
        self.lang = "en"
        self.look("g", "en", "up", "1.0")
        self.ready(pd_cloud_sync=True, pd_cloud_sync_gog=True, pd_cloud_last_RimWorld=int(time.time() * 1000) - 22 * HOUR * 1000)
        self.start(PAGE, wait=3)
        self.gog.auto = "all"
        self.wait_for(lambda: "<string" in self.app("cat shared_prefs/gog_account.xml 2>/dev/null", check=False), 60)
        now = int(time.time() * 1000)
        self.prefs(pd_cloud_last_of_GOG_RimWorld=now - 22 * HOUR * 1000, pd_cloud_last_of_STEAM_RimWorld=now - 22 * HOUR * 1000, pd_cloud_last_RimWorld=now - 22 * HOUR * 1000)
        for one in self.a.looks.split(","):
            self.lang, way, font = one.split(":")
            tag = "%s-%s-%s" % (self.lang, way, font)
            self.look("g", self.lang, way, font)
            self.start(wait=5)
            if self.audit(tag + "-colonies", ["--es", "page", "colonies"], "PremiumActivity", "colonies"):
                time.sleep(1)
                self.shot(tag + "-colonies")
            if self.audit(tag + "-sheet", ["--es", "press", "pd_sync_ask_yes"], "PremiumActivity", "sheet"):
                time.sleep(1)
                self.shot(tag + "-sheet")
            self.crashes(tag)

    def run(self):
        fakecloud.fakegog.serve = fakecloud.serve
        fakegog.Gog = fakecloud.Cloud
        super().run()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density, a.looks = "g", False, 70, "1080x2340", 420, ""
c = Sync(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
