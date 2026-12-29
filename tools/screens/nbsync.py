#!/usr/bin/env python3
"""One-off check (PR 405): the app's own update keeps off while saves sync or a download runs, and no game starts while it goes
in. With the made-up GOG and its cloud. --steps, ";" between them: sync | play | load | newgame"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "syncsheet.py"), encoding="utf-8").read().split("\nap = argparse")[0], "syncsheet.py", "exec"))

JOB = 0x52500002
DATA = "/data/user/0/" + PKG


class Busy(Sync):
    n = 0

    def signed_in(self):
        self.ready()
        self.start(PAGE, wait=3)
        self.gog.auto = "all"
        self.wait_for(lambda: "<string" in self.app("cat shared_prefs/gog_account.xml 2>/dev/null", check=False), 60)
        self.prefs(pd_cloud_sync_gog=True, pd_sync_answered_GOG=True, pd_sync_answered_STEAM=True)

    def new_version(self, home=True):
        """A new one is out, and the app has it by itself. Returns its name as the notification says it."""
        Busy.n += 1
        name = "9.9.%d-beta.1" % Busy.n
        self.sh("appops set %s REQUEST_INSTALL_PACKAGES allow" % PKG)
        self.app("mkdir -p files; [ -f files/next.apk ] || cp /data/local/tmp/next.apk files/next.apk")
        r = {"tag_name": "v" + name, "prerelease": True, "draft": False, "body": "## New\n- Something new", "assets": [dict(
            name="Rimverse-Mobile-%s.apk" % name, browser_download_url="file://%s/files/next.apk" % DATA,
            size=int(self.app("stat -c %s files/next.apk")), digest="sha256:" + self.app("sha256sum files/next.apk").split()[0])]}
        self.app("cat > files/update-test.json", stdin=json.dumps(r).encode())
        if home:
            self.start(wait=6)
            self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.facts.append("     job: " + self.sh("cmd jobscheduler run -f %s %d 2>&1" % (PKG, JOB), check=False).strip()[:100])
        self.fact(bool(self.wait_for(lambda: name in self.app("ls cache/updates 2>/dev/null | grep -v part", check=False), 60)), name + " is on the phone")
        time.sleep(3)
        return name

    def version(self):
        m = re.search(r"lastUpdateTime=(.*)", self.sh("dumpsys package " + PKG, check=False))
        return m.group(1).strip() if m else ""

    def tap_note(self, name):
        self.sh("cmd statusbar expand-notifications"); time.sleep(2)
        hit = self.wait_for(lambda: [b for t, b, _ in self.nodes() if name in t], 10)
        self.fact(bool(hit), "its notification is there")
        if hit:
            self.press(hit[0])
        return bool(hit)

    def closed_with(self, **values):
        """Android closed the app in the background (its notifications and jobs stay), and these settings are in place."""
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.sh("am kill " + PKG, check=False); time.sleep(2)
        self.kill()
        stop, self.stop = self.stop, lambda: None
        try:
            self.prefs(**values)
        finally:
            self.stop = stop

    def kill(self):
        pid = self.sh("pidof " + PKG, check=False).strip()
        if pid:
            self.sh("kill -9 %s; run-as %s kill -9 %s" % (pid, PKG, pid), check=False); time.sleep(1)

    def pending(self):
        return re.findall(r'name="(pd_cloud_push_\w+)"(?: value="(\d+)")?', self.app("cat " + PREFS, check=False))

    def put(self, day):
        self.app("cat > %sSaves/Old\\ Harbor.rws" % USER, stdin=standin.save("Old Harbor", day, "PhoebeChillax", CORE).encode())

    def watch(self, tag, before, seconds, day=None):
        """What the sheet says until the new version is in: (first time it said Syncing, the save in the cloud, the new version in)."""
        began, waits, cloud, there = time.time(), None, None, None
        while time.time() - began < seconds and not there:
            if day and not cloud and self.cloud_day("Old Harbor.rws") == day:
                cloud = time.time() - began
            if self.version() != before:
                there = time.time() - began
                break
            said = self.said()
            if self.w("pd_sync_running") in said and not waits:
                waits = time.time() - began
                self.facts.append("     %s: %s" % (tag, said)); self.shot(tag + "-waits")
            time.sleep(0.3)
        self.facts.append("     %s: waits %s, save in the cloud %s, new version in %s (s after the tap)" % (tag, waits, cloud, there))
        return waits, cloud, there

    def sync(self):
        self.signed_in()
        name = self.new_version()
        self.put(47)
        self.closed_with(pd_cloud_push_pending="RimWorld")
        self.gog.slow = 10
        before = self.version()
        self.tap_note(name)
        waits, cloud, there = self.watch("sync-1", before, 120, 47)
        self.fact(waits is not None, "a tap right after a game: it says that it syncs")
        self.fact(cloud is not None and there is not None and cloud <= there, "the save goes up first, then the new version goes in by itself")
        time.sleep(4)
        self.fact(not self.pending(), "nothing is noted as still to send: %s" % self.pending())
        self.crashes("sync-1")
        # ---- put away while it waits ----
        self.gog.slow = 0
        name = self.new_version()
        self.closed_with(pd_cloud_push_pending="RimWorld")
        self.gog.slow = 12
        before = self.version()
        self.tap_note(name)
        self.fact(bool(self.wait_for(lambda: self.sees(self.w("pd_sync_running")), 20, 0.3)), "it waits again")
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(45)
        self.fact(self.version() == before, "put away while it waits: nothing is installed afterwards")
        self.shot_text("sync-2-put-away")
        self.gog.slow = 0
        self.tap(self.w("pd_upd_install_ready"), wait=2)
        self.shot_text("sync-2-sheet")
        self.tap(self.w("pd_install"), wait=0)
        self.fact(self.watch("sync-2", before, 90)[2] is not None, "Install, a second time: it is in")
        self.crashes("sync-2")
        # ---- the app is closed in the middle of sending ----
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.put(52)
        self.closed_with(pd_cloud_push_pending="RimWorld")
        self.gog.slow = 15
        self.start(wait=6)
        self.kill(); time.sleep(2)
        self.fact(self.cloud_day("Old Harbor.rws") == 47 and len(self.pending()) == 2, "closed in the middle: the save isn't up, and it is still noted: %s" % self.pending())
        self.gog.slow = 0
        self.start(wait=14)
        self.fact(self.cloud_day("Old Harbor.rws") == 52, "the next start sends it: day %s" % self.cloud_day("Old Harbor.rws"))
        self.fact(not self.pending(), "and the note is gone: %s" % self.pending())
        self.crashes("sync-3")

    def play(self):
        self.ready()
        self.start(wait=6)
        self.facts.append("     home: %s" % self.said())
        play = [b for t, b, _ in self.nodes() if t.strip() in (self.w("pd_play"), "Continue", "Play")]
        self.fact(bool(play), "Play's place is known")
        for k in range(2):
            name = self.new_version()
            before = self.version()
            self.sh("logcat -b events -c; logcat -c", check=False)
            self.tap_note(name)
            self.wait_for(lambda: self.sees(self.w("installing")), 15, 0.1)
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(0.6)
            self.press(play[-1]); time.sleep(0.4)
            self.shot("play-%d-tapped" % k)
            self.fact(self.watch("play-%d" % k, before, 90)[2] is not None, "the new version goes in")
            started = [l for l in self.sh("logcat -b events -d | grep am_proc_start", check=False).split("\n") if PKG + ":clr" in l]
            self.fact(not started, "no game was started meanwhile: %s" % started[:2])
            self.facts.append("     log: " + self.sh("logcat -d -v time -s RimDroid/AppUpdate RimDroid/AppInstall | tail -8", check=False))
            time.sleep(4)
        self.crashes("play")

    def load(self):
        """The game itself is being downloaded for the first time."""
        self.fresh(page=False)
        name = self.new_version()
        self.start(wait=4)
        self.tap(self.w("pd_w_gog"))
        self.gog.rate = 2 * MB
        self.sign_in("all")
        self.wait_for(lambda: any(w.startswith("/cdn") for _, w, _ in self.gog.log) or self.gate(), 60)
        if self.sees(self.w("pd_sync_ask_title")):
            self.tap(self.w("pd_crash_not_now"), wait=2)
        self.shot_text("load-1-downloading")
        before = self.version()
        self.tap_note(name)
        for k in range(3):
            time.sleep(1.2)
            self.shot_text("load-2-tapped-%d" % k)
        time.sleep(15)
        self.fact(self.version() == before, "while the game downloads, nothing is installed")
        self.fact(bool(self.gate()), "and the download goes on")
        self.gog.rate = 0
        self.fact(bool(self.wait_for(lambda: len(self.installed()) == 6, 240, 2)), "the game is there in the end: %s" % self.installed())
        time.sleep(8)
        self.shot_text("load-3-done")
        self.start(wait=6)
        if not self.sees(self.w("pd_install")):
            self.tap(self.w("pd_upd_install_ready"), wait=2)
        self.shot_text("load-4-sheet")
        self.tap(self.w("pd_install"), wait=0)
        self.fact(self.watch("load", before, 90)[2] is not None, "then Install puts it in")
        self.fact(len(self.installed()) == 6, "with the whole game still there: %s" % self.installed())
        self.crashes("load")

    def newgame(self):
        """RimWorld itself is being updated when the player taps the notification."""
        self.gog.release("1.7.5028 rev893")
        self.fresh()
        self.tested("1.7.5028")
        self.sign_in("all")
        self.wait_done("newgame", list(fakegog.DLC.values()))
        self.gog.release("1.7.5041 rev1065")
        self.tested("1.7.5041")
        self.app("sed -i '/name=.newest./d' shared_prefs/gog_account.xml")
        self.stop()
        name = self.new_version()
        self.start(wait=8)
        if self.button():
            self.tap(self.w("pd_crash_not_now"), wait=3)   # the question about cloud saves, once after signing in
        self.page("settings")   # Home's pill names the app's own update first
        for _ in range(8):
            if self.sees(self.w("pd_set_rimworld")):
                break
            self.sh("input swipe 540 1700 540 1000 600"); time.sleep(1)
        self.sh("input swipe 540 1500 540 1200 800"); time.sleep(1.5)   # clear of the bar at the bottom
        self.tap(self.w("pd_set_rimworld"), wait=3)
        self.shot_text("newgame-0-offer")
        self.gog.rate = 2 * MB
        self.tap(self.w("pd_upd_go"), wait=5)
        self.shot_text("newgame-1-downloading")
        before = self.version()
        # The bar in the shade and in the sheet moves all the time, so the screen can't be read, only pictured.
        self.sh("rm -rf /data/local/tmp/nn; mkdir /data/local/tmp/nn; am start -a com.rimverse.UPDATE_INSTALL -n %s/com.rimdroid.premium.UpdateNoteActivity;"
                " for i in 01 02 03 04 05 06 07 08 09 10 11 12 13 14 15 16 17 18; do screencap /data/local/tmp/nn/$i-$(date +%%S%%3N).raw; done" % PKG, check=False)
        raws = os.path.join(self.a.out, "nn")
        self.adb("pull", "/data/local/tmp/nn", raws)
        from PIL import Image
        import struct
        for f in sorted(os.listdir(raws)):
            d = open(os.path.join(raws, f), "rb").read(); w, h = struct.unpack("<II", d[:8])
            im = Image.frombuffer("RGBA", (w, h), d[len(d) - w * h * 4:], "raw", "RGBA", 0, 1).convert("RGB")
            im.resize((w // 3, h // 3)).save(os.path.join(raws, f[:-4] + ".jpg"), quality=85); os.remove(os.path.join(raws, f))
        self.sh("rm -rf /data/local/tmp/nn", check=False)
        self.shot_text("newgame-2-tapped")
        time.sleep(12)
        self.fact(self.version() == before, "nothing is installed while RimWorld downloads: %s" % self.made())
        self.gog.rate = 0
        self.fact(bool(self.wait_for(lambda: self.made()["game"] == "1.7.5041", 150, 1)), "RimWorld's update goes in: %s" % self.made())
        time.sleep(10)
        self.fact(self.version() == before, "and the app's own waits for its tap")
        self.shot_text("newgame-3-after")
        self.start(wait=6)
        if not self.sees(self.w("pd_install")):
            self.tap(self.w("pd_upd_install_ready"), wait=2)
        self.shot_text("newgame-4-sheet")
        self.tap(self.w("pd_install"), wait=0)
        self.fact(self.watch("newgame", before, 90)[2] is not None, "then Install puts it in")
        self.fact(self.made()["game"] == "1.7.5041" and len(self.installed()) == 6, "RimWorld is whole: %s %s" % (self.made(), self.installed()))
        self.crashes("newgame")

    def run(self):
        self.adb("push", self.a.apk, "/data/local/tmp/next.apk", timeout=600)
        self.sh("chmod 644 /data/local/tmp/next.apk")
        super().run()


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density, a.looks = "g", False, 40, "1080x2340", 420, ""
c = Busy(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
