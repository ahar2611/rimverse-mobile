#!/usr/bin/env python3
"""One-off check: the app looks for a new version by itself, downloads it, says so once, and one tap installs it.
The "new version" is this same app file under a higher number. --steps, ";" between them: one | game | ways | broken | looks"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "picker.py"), encoding="utf-8").read().split("\nap = argparse")[0], "picker.py", "exec"))

from check import HOME, RES

JOB = 0x52500002
DATA = "/data/user/0/" + PKG
NOTES = "## New\n- The next version is downloaded on Wi-Fi, so one tap installs it\n- A wrong game file says what it is\n\n## Fixes\n- The Mods page stays where it is"


import base64, zlib
_z = zlib.compressobj(9, zlib.DEFLATED, -15)
LINK = base64.urlsafe_b64encode(_z.compress("~Shared lamps\n~Shared walls".encode()) + _z.flush()).decode().rstrip("=")   # a shared list of two mods


class NextBeta(Picker):
    def texts(self):
        return [t for t, _ in self.nodes() if t]

    def says(self, seconds, *words):
        end = time.time() + seconds
        while time.time() < end:
            got = self.texts()
            for w in words:
                if any(w in t for t in got):
                    return w
            time.sleep(1)
        return None

    def release(self, tag, name="next.apk", sha=True, size=None):
        real = int(self.app("stat -c %%s files/%s" % name))
        digest = self.app("sha256sum files/" + name).split()[0]
        r = {"tag_name": tag, "prerelease": True, "draft": False, "body": NOTES, "assets": [dict(
            name="Rimverse-Mobile-%s.apk" % tag, browser_download_url="file://%s/files/%s" % (DATA, name),
            size=size or real, **({"digest": "sha256:" + digest} if sha else {}))]}
        self.app("cat > files/update-test.json", stdin=json.dumps(r).encode())

    def job(self, wait=25):
        said = self.sh("cmd jobscheduler run -f %s %d 2>&1" % (PKG, JOB), check=False)
        self.fact("job: %s" % said.strip()[:100])
        time.sleep(wait)

    def there(self):
        said = self.app("ls -l cache/updates 2>/dev/null", check=False).strip()
        return "" if said == "total 0" else said

    def planned(self):
        return self.sh("cmd jobscheduler get-job-state %s %d 2>&1" % (PKG, JOB), check=False).strip()

    def notes(self):
        """Our notifications: channel, title."""
        out, mine = [], False
        for l in self.sh("dumpsys notification --noredact", check=False).split("\n"):
            if "NotificationRecord(" in l:
                mine = "pkg=" + PKG in l
                ch = re.search(r"channel=(\w+)", l)
            m = re.search(r"android\.title=String \((.*)\)", l)
            if mine and m:
                out.append(((ch.group(1) if ch else "?"), m.group(1)))
        return sorted(set(out))

    def shade(self, on):
        self.sh("cmd statusbar " + ("expand-notifications" if on else "collapse")); time.sleep(2)

    def version(self):
        d = self.sh("dumpsys package " + PKG, check=False)
        return [m.group(1) for m in (re.search(k + r"=(.*)", d) for k in ("firstInstallTime", "lastUpdateTime")) if m]

    def set_up(self):
        self.new_phone()
        self.look("l", "en", "up", "1.0")
        self.stand_in()
        self.app("mkdir -p files; cp /data/local/tmp/next.apk files/next.apk")
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False, pd_low_memory_try=True)
        self.sh("cmd notification cancel_all 2>/dev/null; am broadcast -a com.android.systemui.demo -e command exit", check=False)
        self.start(wait=8)
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        have = self.sh("dumpsys jobscheduler " + PKG, check=False)
        self.fact("job is planned: %s" % ("/%d" % JOB in have or str(JOB) in have))
        self.fact("\n".join(l.strip() for l in have.split("\n") if "PERIODIC" in l or "Required constraints" in l)[:400])

    def tap_note(self, tag, title):
        self.shade(True)
        self.picture(tag + "-shade")
        for _ in range(3):
            got = [b for t, b in self.nodes() if title in t]
            if got:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", got[0]))
                self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
                return True
            time.sleep(2)
        self.problem(tag, "no notification to tap: %s" % self.texts()[:20])
        self.shade(False)
        return False

    def one(self):
        self.set_up()
        self.sh("appops set %s REQUEST_INSTALL_PACKAGES default" % PKG)
        saves = self.app("find files/instances -name '*.rws' | sort | xargs -d '\\n' md5sum | md5sum", check=False)
        self.release("v9.9.1-beta.1")
        self.job()
        self.fact("files: %s" % self.there()); self.fact("notifications: %s" % self.notes())
        if [c for c, _ in self.notes()] != ["rd_update"]:
            self.problem("one", "not exactly one quiet notification")
        self.job(8)
        self.fact("again: %s" % self.notes())
        before = self.version()
        if not self.tap_note("1-first", "9.9.1-beta.1"):
            return
        time.sleep(7)
        self.fact("after the tap: %s, %s" % (self.front(), self.texts()[:14])); self.picture("1-first-allow")
        # Android's own switch, only the first time.
        if "Settings" in self.front() or "settings" in self.front():
            self.any("Allow from this source"); time.sleep(2)
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(1)
            self.picture("1-first-installing")
            self.fact("then: %s, %s" % (self.front(), self.texts()[:14]))
        self.wait_new("1-first", before)
        # From now on: one tap.
        for n in (2, 3):
            self.sh("input keyevent KEYCODE_HOME")
            self.release("v9.9.%d-beta.1" % n)
            self.job()
            self.fact("%d: %s, %s" % (n, self.notes(), self.there()))
            before = self.version()
            t0 = time.time()
            if not self.tap_note("%d-next" % n, "9.9.%d-beta.1" % n):
                return
            for k in range(3):
                time.sleep(1.2); self.picture("%d-next-after-%d" % (n, k))
            self.wait_new("%d-next" % n, before)
            self.fact("%d: from the tap to the new version: %d s" % (n, time.time() - t0))
        self.fact("saves the same: %s" % (saves == self.app("find files/instances -name '*.rws' | sort | xargs -d '\\n' md5sum | md5sum", check=False)))

    def wait_new(self, tag, before):
        """Until the new version is in; every question of Android's on the way is written down."""
        for _ in range(150):
            now = self.version()
            if now[-1:] != before[-1:]:
                break
            f = self.front()
            if "packageinstaller" in f.lower():
                self.fact("%s: Android asks: %s" % (tag, self.texts()[:8])); self.picture(tag + "-asks")
                self.problem(tag, "Android asked")
                self.any("Update", "UPDATE", "Install", "INSTALL")
            time.sleep(1)
        else:
            self.problem(tag, "not installed: %s, %s" % (self.front(), self.texts()[:12])); self.picture(tag + "-not"); return
        time.sleep(1); self.picture(tag + "-in")
        self.fact("%s: installed: %s to %s; %s" % (tag, before, now, self.notes()))
        time.sleep(4); self.picture(tag + "-in-later")
        self.fact("%s: in front %s; notifications %s" % (tag, self.front(), self.notes()))
        if self.tap_note(tag + "-done", "is installed"):
            time.sleep(8); self.picture(tag + "-open")
            self.fact("%s: tapped, in front %s" % (tag, self.front()))

    def game(self):
        """A running game: nothing is downloaded, and a tap on a notification leaves it alone."""
        self.set_up()
        self.sh("appops set %s REQUEST_INSTALL_PACKAGES allow" % PKG)
        self.release("v9.9.1-beta.1"); self.job()
        self.fact("notifications: %s" % self.notes())
        # A tiny game of our own that only waits (madeup/), so it really runs.
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        self.start(wait=6)
        self.any("Play")
        pid = ""
        for _ in range(60):
            pid = self.sh("pidof %s:clr" % PKG, check=False).strip()
            if pid:
                break
            time.sleep(0.5)
        time.sleep(15); self.picture("game-runs")
        self.fact("game's process: %s, in front %s" % (pid, self.front()))
        front = self.front()
        self.job(12)
        self.fact("job while the game is in front: %s" % self.notes())
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.release("v9.9.2-beta.1"); self.job(15)
        self.fact("while the game runs: files %s, notifications %s" % (self.there() or "none", self.notes()))
        if "9.9.2" in self.there():
            self.problem("game", "downloaded while the game runs")
        if self.tap_note("game", "9.9.1-beta.1"):
            for k in range(3):
                time.sleep(1.5); self.picture("game-tapped-%d" % k)
            now = self.sh("pidof %s:clr" % PKG, check=False).strip()
            self.fact("tapped: in front %s, game %s, before %s" % (self.front(), now or "GONE", pid))
            if now != pid or self.front() != front:
                self.problem("game", "the game is gone or not in front")
        self.sh("am force-stop " + PKG, check=False); time.sleep(2)
        self.start(wait=5); self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.job()
        self.fact("after the game: files %s, notifications %s" % (self.there() or "none", self.notes()))
        if "9.9.2" not in self.there():
            self.problem("game", "not fetched after the game")

    def running(self):
        """Starts the tiny game that stays, from Home as it is; its process."""
        self.any("Play")
        pid = ""
        for _ in range(60):
            pid = self.sh("pidof %s:clr" % PKG, check=False).strip()
            if pid:
                break
            time.sleep(0.5)
        time.sleep(12)
        return pid

    def screens(self):
        """This app's screens, the top one first."""
        return re.findall(r"Hist +#\d+: ActivityRecord\{\S+ u0 com\.rimverse\.mobile/([\w.]+)", self.sh("dumpsys activity activities", check=False))

    def ways(self):
        """Every way into the app while a game runs: the game stays, and it is in front."""
        self.set_up()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        way = PKG + "/com.rimdroid.premium.WayInActivity -f 0x10000000"
        icon = "monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG
        ways = (("icon", icon), ("card", "am start -n " + way), ("button", "am start -a com.rimdroid.premium.CONTINUE -n " + way),
                ("mods", "am start -a com.rimdroid.premium.OPEN_PAGE --es page mods -n " + way),
                ("list", "am start -a android.intent.action.VIEW -d 'https://rimverse.app/m?d=1.%s' %s" % (LINK, PKG)))
        for root in ("component", "icon"):
            self.sh("am force-stop " + PKG, check=False); time.sleep(2)
            if root == "icon":
                self.sh(icon, check=False); time.sleep(6)
            else:
                self.start(wait=6)
            pid = self.running()
            front = self.front()
            self.fact("opened by the %s: game %s in front %s, screens %s" % (root, pid, front, self.screens()))
            for name, cmd in ways:
                self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
                said = self.sh(cmd + " 2>&1", check=False).strip().split("\n")[-1][:150]
                time.sleep(1.5); self.picture("ways-%s-%s" % (root, name)); time.sleep(4)
                now = self.sh("pidof %s:clr" % PKG, check=False).strip()
                self.fact("%s: in front %s, game %s, screens %s (%s)" % (name, self.front(), now or "GONE", self.screens(), said))
                if now != pid or self.front() != front or "ClrActivity" not in front:
                    self.problem("ways", "%s, opened by the %s: the game is gone or not in front" % (name, root))
            self.sh("kill -9 " + pid, check=False); time.sleep(8)
            self.fact("the game closed: in front %s, screens %s, %s" % (self.front(), self.screens(), self.texts()[:14])); self.picture("ways-%s-closed" % root)
            if not any("Shared lamps" in t for t in self.texts()):
                self.problem("ways", "the shared list doesn't show after the game")
            # Without a game each way still leads where it says.
            for name, cmd in ways[:2] + ways[3:]:
                self.sh("input keyevent KEYCODE_HOME"); time.sleep(2)
                self.sh(cmd + " 2>&1", check=False); time.sleep(6)
                self.fact("no game, %s: in front %s, screens %s, %s" % (name, self.front(), self.screens(), self.texts()[:8]))
                self.picture("ways-%s-%s-plain" % (root, name))
            self.sh("input keyevent KEYCODE_HOME"); time.sleep(2)
            self.sh(ways[2][1] + " 2>&1", check=False); time.sleep(15)
            self.fact("no game, button: in front %s, game %s" % (self.front(), self.sh("pidof %s:clr" % PKG, check=False).strip() or "none"))
            self.picture("ways-%s-button-plain" % root)

    def empty(self):
        """The game's screen is called to the front in the moment its process ends: Android makes both anew, without a
        game. The empty process has to go, Play has to work, and a crash just before has to be told."""
        self.set_up()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        call = "am start -f 0x10020000 -n %s/com.rimdroid.ClrActivity" % PKG   # NEW_TASK, REORDER_TO_FRONT
        icon = "monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG
        game = lambda: self.sh("pidof %s:clr" % PKG, check=False).strip()
        self.sh("am force-stop " + PKG, check=False); time.sleep(2)
        self.sh(icon, check=False); time.sleep(7)
        self.fact("called without a game: " + self.sh(call + " 2>&1", check=False).strip()[-150:])
        for k in range(6):
            self.fact("%.1f s: game's process %s, in front %s" % (k * 0.7, game() or "none", self.front())); time.sleep(0.7)
        time.sleep(3); self.picture("empty-1-called")
        if game():
            self.problem("empty", "the empty process stays")
        home = lambda: "PremiumActivity" in self.front() or "premium.Icon_" in self.front()
        if not home():
            self.problem("empty", "Home isn't in front: " + self.front())
        pid = self.running(); self.picture("empty-2-play")
        self.fact("Play: game %s, in front %s" % (pid or "none", self.front()))
        if not pid or "ClrActivity" not in self.front():
            self.problem("empty", "Play does nothing"); return
        # A real start in the same process while the empty one is about to end: it has to live, and its crash is told.
        # Home is away meanwhile, so the start by Play stays the one on record, and the crash is told as its end.
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.sh("kill -9 " + pid, check=False); time.sleep(3)
        name = self.app("ls files/instances", check=False).split()[0]
        real = "am start -n %s/com.rimdroid.ClrActivity --es rimdroid.instance %s" % (PKG, name)
        said = self.sh("%s; %s" % (call.replace("am start", "cmd activity start-activity"), real.replace("am start", "cmd activity start-activity"))
                + "; for i in 1 2 3 4 5 6 7 8 9 10 11 12; do echo at $(date +%S.%N | cut -c1-6) $(pidof " + PKG + ":clr); sleep 0.1; done", check=False); time.sleep(6)
        first = game(); time.sleep(8)
        self.fact("one after the other: " + " | ".join(l for l in said.split("\n") if l.startswith("at ")))
        self.fact("empty, then a real start at once: game %s, later %s, in front %s" % (first or "none", game() or "none", self.front()))
        self.picture("empty-2b-both")
        if not game() or game() != first:
            self.problem("empty", "the real start ended with the empty one")
        pid = game() or pid
        # A crash while Home isn't looking, then the empty call: Home still tells the crash.
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.sh("kill -11 " + pid, check=False); time.sleep(4)
        self.fact("after the crash: game %s, in front %s" % (game() or "none", self.front()))
        self.sh(call, check=False); time.sleep(5)
        self.fact("called: game %s, in front %s, screens %s" % (game() or "none", self.front(), self.screens()))
        if not home():
            self.sh(icon, check=False)
        time.sleep(7); self.picture("empty-3-crash-told")
        self.fact("Home says: %s" % self.texts()[:14])
        if not any("closed unexpectedly" in t for t in self.texts()):
            self.problem("empty", "the crash isn't told")
        self.sh("dumpsys activity exit-info %s > /data/local/tmp/exits.txt" % PKG, check=False)
        self.fact(self.sh("grep -E 'process=|reason=|status=|state=|timestamp=' /data/local/tmp/exits.txt | head -40", check=False))
        # A shared list that came during the game, and Android closed the launcher behind it.
        self.sh("am force-stop " + PKG, check=False); time.sleep(2)
        self.sh(icon, check=False); time.sleep(7)
        self.sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        if not home():
            self.sh(icon, check=False); time.sleep(5)
        pid = self.running()
        self.sh("am start -a android.intent.action.VIEW -d 'https://rimverse.app/m?d=1.%s' %s" % (LINK, PKG), check=False); time.sleep(5)
        self.fact("a list during the game: in front %s, game %s, before %s" % (self.front(), game() or "GONE", pid))
        mine = self.sh("pidof " + PKG, check=False).strip()
        self.sh("kill -9 %s" % mine, check=False); time.sleep(3)
        self.fact("launcher closed: %s, then %s, game %s, in front %s" % (mine, self.sh("pidof " + PKG, check=False).strip() or "none", game() or "GONE", self.front()))
        if game():
            self.sh("kill -9 " + game(), check=False)
        time.sleep(8)
        if not home():
            self.sh(icon, check=False); time.sleep(8)
        self.picture("empty-4-list")
        self.fact("Home says: %s" % self.texts()[:14])
        if not any("Shared lamps" in t for t in self.texts()):
            self.problem("empty", "the list doesn't show by itself")

    def lists(self):
        """A shared list opened during a game, many times: it has to show each time once the game is closed."""
        self.set_up()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        icon = "monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG
        good = 0
        for n in range(10):
            self.sh("am force-stop " + PKG, check=False); time.sleep(2)
            if n % 2:
                self.sh(icon, check=False); time.sleep(7)
            else:
                self.start(wait=7)
            pid = self.running()
            self.sh("am start -a android.intent.action.VIEW -d 'https://rimverse.app/m?d=1.%s' %s" % (LINK, PKG), check=False); time.sleep(4)
            self.sh("kill -9 " + pid, check=False); time.sleep(10)
            there = any("Shared lamps" in t for t in self.texts()); good += there
            self.fact("round %d: game %s, %s, %s" % (n, pid or "none", "the list shows" if there else "NO LIST", self.texts()[:3]))
            if not there:
                self.picture("lists-%d" % n)
        self.fact("the list showed %d times of 10" % good)
        if good < 10:
            self.problem("lists", "%d of 10" % good)

    def turns(self):
        """The same, and the phone is turned in the moment the launcher comes back: its screen is built once more."""
        self.set_up()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        icon = "monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG
        good = 0
        for n in range(10):
            self.sh("am force-stop " + PKG, check=False); time.sleep(2)
            if n % 2:
                self.sh(icon, check=False); time.sleep(7)
            else:
                self.start(wait=7)
            pid = self.running()
            self.sh("am start -a android.intent.action.VIEW -d 'https://rimverse.app/m?d=1.%s' %s" % (LINK, PKG), check=False); time.sleep(4)
            wait = 0.1 + 0.15 * n
            self.sh("kill -9 %s; sleep %.2f; settings put system user_rotation 1" % (pid, wait), check=False); time.sleep(10)
            there = any("Shared lamps" in t for t in self.texts()); good += there
            self.fact("turned %.2f s after: game %s, %s, %s" % (wait, pid or "none", "the list shows" if there else "NO LIST", self.texts()[:3]))
            self.sh("settings put system user_rotation 0"); time.sleep(3)
        self.fact("the list showed %d times of 10" % good)
        if good < 10:
            self.problem("turns", "%d of 10" % good)

    def told(self):
        """A game started with Play crashes while Home isn't looking, then its screen is called without a game: Home tells the crash."""
        self.set_up()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        call = "am start -f 0x10020000 -n %s/com.rimdroid.ClrActivity" % PKG
        icon = "monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG
        game = lambda: self.sh("pidof %s:clr" % PKG, check=False).strip()
        self.sh("am force-stop " + PKG, check=False); time.sleep(2)
        self.sh(icon, check=False); time.sleep(7)
        pid = self.running()
        self.fact("Play: game %s, in front %s" % (pid or "none", self.front()))
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.sh("kill -11 " + pid, check=False); time.sleep(4)
        self.fact("after the crash: game %s, in front %s" % (game() or "none", self.front()))
        self.sh(call, check=False); time.sleep(5)
        self.fact("called: game %s, in front %s, screens %s" % (game() or "none", self.front(), self.screens()))
        if "ClrActivity" in self.front():
            self.sh(icon, check=False)
        time.sleep(7); self.picture("told")
        self.fact("Home says: %s" % self.texts()[:14])
        if not any("closed unexpectedly" in t for t in self.texts()):
            self.problem("told", "the crash isn't told")

    def calls(self):
        """Which of Android's services the screen's own thread waits for: at the first open, at each return and after a game."""
        self.set_up()
        for f in ("RimWorld.dll", "Assembly-CSharp.dll"):
            self.adb("push", os.path.join(HERE, "madeup", f), "/data/local/tmp/" + f)
            self.sh("chmod 644 /data/local/tmp/" + f)
            self.app("cp /data/local/tmp/%s %s/%s" % (f, GAME, f))
        self.app('echo "stays" > %s/madeup.txt' % GAME)
        icon = "monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG
        self.sh("am force-stop " + PKG, check=False); time.sleep(3)
        self.sh("am trace-ipc start", check=False)   # only for the names of the calls in atrace; its own list takes minutes to write

        def watch(name, act, wait):
            self.sh("atrace --async_start -b 32768 -a %s am" % PKG, check=False); time.sleep(1)
            act(); time.sleep(wait)
            pid = self.sh("pidof " + PKG, check=False).strip()
            self.sh("atrace --async_stop > /data/local/tmp/at-%s.txt" % name, check=False)
            self.sh("chmod 644 /data/local/tmp/at-%s.txt" % name, check=False)
            self.adb("pull", "/data/local/tmp/at-%s.txt" % name, os.path.join(self.a.out, "at-%s.txt" % name))
            waits, where = self.waited(os.path.join(self.a.out, "at-%s.txt" % name), pid)
            self.fact("%s: process %s; the screen's thread waited %.0f ms in %d calls: %s" % (
                name, pid, sum(m for m, _ in waits), len(waits), ", ".join("%s %.0f" % (w, m) for m, w in waits[:9])))
            self.fact("%s: setDynamicShortcuts on %s" % (name, where or "no thread"))
        watch("open", lambda: self.sh(icon, check=False), 14)
        self.menu("open")
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        watch("back", lambda: self.sh(icon, check=False), 8)
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        watch("again", lambda: self.sh(icon, check=False), 8)
        self.sh("am force-stop " + PKG, check=False); time.sleep(3)
        watch("anew", lambda: self.sh(icon, check=False), 14)
        pid = self.running(); self.fact("Play: game %s" % (pid or "none")); time.sleep(5)
        watch("game", lambda: self.sh("kill -9 " + (pid or "0"), check=False), 10)
        self.menu("game")
        self.sh("am trace-ipc stop > /dev/null 2>&1 &", check=False)

    def waited(self, path, pid):
        """From an atrace: how long the thread of the screen waited in each call to a service, and which threads asked the icon menu's."""
        open_, waits, asked = {}, [], []
        for l in open(path, errors="replace"):
            m = re.match(r"\s*(.*)-(\d+)\s+\(\s*(\d+|-+)\).*?\s(\d+\.\d+): tracing_mark_write: ([BE])\|?(\d+)?\|?(.*)", l)
            if not m:
                continue
            name, tid, at, kind, p, what = m[1], m[2], float(m[4]), m[5], m[6], m[7].strip()
            if kind == "B":
                open_.setdefault(tid, []).append((at, what, p))
            elif open_.get(tid):
                since, what, p = open_[tid].pop()
                if p == pid and "$Stub$Proxy" in what:
                    what = ".".join(what.replace("$Stub$Proxy", "").split(".")[-2:])
                    if tid == pid:
                        waits.append(((at - since) * 1000, what))
                    if "setDynamicShortcuts" in what:
                        asked.append("%s (%s), %.0f ms" % ("the screen's own thread" if tid == pid else "another thread", name, (at - since) * 1000))
        return sorted(waits, reverse=True), "; ".join(asked)

    def menu(self, tag):
        """What the icon's menu holds, as Android keeps it."""
        got = self.sh("cmd shortcut get-shortcuts --user 0 --flags 2 " + PKG, check=False)
        rows = re.findall(r"ShortcutInfo \{id=(\w+).*?activity=ComponentInfo\{[^/]*/([\w.]+)\}", got, re.S)
        self.fact("%s: menu %s" % (tag, ", ".join("%s at %s" % (i, a.split(".")[-1]) for i, a in rows) or "empty: " + got[:300]))
        return [i for i, _ in rows], {a.split(".")[-1] for _, a in rows}

    def menus(self):
        """The icon's menu stays right: after another icon colour, switched off, switched on again."""
        self.set_up()
        cast = lambda *x: self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s %s" % (PKG, " ".join(x)))
        shown = lambda: self.sh("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER | grep " + PKG, check=False)
        self.start(wait=8)
        first, _ = self.menu("start")
        cast("--es", "page", "settings"); time.sleep(3)
        cast("--es", "press", "pd_set_icon"); time.sleep(3)
        self.picture("menus-icons")
        self.any("Forest"); time.sleep(8)
        self.fact("on the home screen: " + shown())
        ids, at = self.menu("another colour")
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.sh("monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG, check=False); time.sleep(6)
        ids, at = self.menu("another colour, opened again")
        if ids != first or not first or at != {"Icon_forest"}:
            self.problem("menus", "the menu isn't at the new icon: %s %s" % (ids, at))
        self.prefs(pd_dev_mode=True)
        self.start(wait=8)
        cast("--es", "page", "settings"); time.sleep(3)
        cast("--es", "press", "pd_set_app_shortcuts"); time.sleep(4)
        self.fact("switch: " + str(self.pref("pd_app_shortcuts")))
        ids, _ = self.menu("switched off")
        if ids:
            self.problem("menus", "the menu is still there")
        cast("--es", "press", "pd_set_app_shortcuts"); time.sleep(3)
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(3)
        self.sh("monkey -p %s -c android.intent.category.LAUNCHER 1" % PKG, check=False); time.sleep(6)
        ids, _ = self.menu("switched on again")
        if ids != first:
            self.problem("menus", "the menu didn't come back")

    def files(self):
        """The app closes as it opens: Android's own Files window still shows our folder, so the crash's file can be sent from Discord."""
        self.set_up()
        self.start(wait=6)
        self.sh("am crash " + PKG, check=False); time.sleep(5)
        self.picture("files-0-crash")
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(2)
        self.fact("our process now: %s" % (self.sh("pidof " + PKG, check=False) or "none"))
        for name, how in (("get", "-a android.intent.action.GET_CONTENT -c android.intent.category.OPENABLE -t '*/*'"),
                          ("open", "-a android.intent.action.OPEN_DOCUMENT -c android.intent.category.OPENABLE -t '*/*'")):
            self.sh("am force-stop com.google.android.documentsui; am force-stop com.android.documentsui; input keyevent KEYCODE_HOME", check=False)
            time.sleep(2)
            self.fact("%s: %s" % (name, self.sh("am start " + how, check=False).strip()[:120])); time.sleep(6)
            self.picture("files-%s-1" % name)
            if not self.any("Show roots"):
                continue
            time.sleep(3); self.picture("files-%s-2-roots" % name)
            self.fact("%s: the side list: %s" % (name, self.texts()[:30]))
            ours = [t for t in self.texts() if "Rimverse" in t]
            if not ours:
                self.problem("files", name + ": our folder isn't in the list"); continue
            self.tap(ours[0]); time.sleep(4)
            self.picture("files-%s-3-ours" % name)
            self.fact("%s: in our folder: %s" % (name, self.texts()[:60]))
            for _ in range(4):
                if any("crash_uncaught" in t for t in self.texts()):
                    break
                self.sh("input swipe 540 1700 540 700 400"); time.sleep(2)
            self.picture("files-%s-4-log" % name)
            self.fact("%s: the crash's file is there: %s" % (name, [t for t in self.texts() if "crash" in t]))
        self.fact("kept: %s" % self.app("ls -l files | grep -i crash", check=False))

    def files_in(self, files):
        with tempfile.TemporaryDirectory() as tmp:
            p = os.path.join(tmp, "more.tar")
            with tarfile.open(p, "w", format=tarfile.USTAR_FORMAT) as tar:
                for name, data in files.items():
                    t = tarfile.TarInfo(GAME + "/" + name)
                    t.size, t.mode, t.mtime = len(data.encode()), 0o600, 1760000000
                    tar.addfile(t, io.BytesIO(data.encode()))
            self.adb("push", p, "/data/local/tmp/more.tar")
        self.sh("chmod 644 /data/local/tmp/more.tar")
        self.app("tar xf /data/local/tmp/more.tar")

    def thai(self):
        """Letters of other scripts in the app: mods and a colony with Thai names, and which fonts the phone has for them."""
        self.set_up()
        self.fact("fonts: %s" % " ".join(self.sh("ls /system/fonts | grep -iE 'thai|cjk|arab|hebr|deva|Khmer|Lao|Myan'", check=False).split()))
        self.fact("thai in fonts.xml: %s" % self.sh("grep -n -A4 -i 'und-Thai' /system/etc/fonts.xml", check=False)[:900])
        self.sh("rm -rf /data/local/tmp/fonts; mkdir -p /data/local/tmp/fonts; cp /system/fonts/*Thai* /data/local/tmp/fonts/", check=False)
        self.adb("pull", "/data/local/tmp/fonts", os.path.join(self.a.out, "fonts"))
        self.files_in({"Mods/%s/About/About.xml" % k: about(n, "check." + k) for k, n in
                    (("th1", "\u0e20\u0e32\u0e29\u0e32\u0e44\u0e17\u0e22 RimWorld"), ("th2", "\u0e42\u0e25\u0e01\u0e17\u0e35\u0e48\u0e22\u0e34\u0e48\u0e07\u0e43\u0e2b\u0e0d\u0e48"),
                     ("ar1", "\u0627\u0644\u0644\u063a\u0629 \u0627\u0644\u0639\u0631\u0628\u064a\u0629"), ("hi1", "\u0939\u093f\u0928\u094d\u0926\u0940"), ("ja1", "\u65e5\u672c\u8a9e"))})
        self.start(wait=7)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es page mods" % PKG); time.sleep(6)
        self.sh("input swipe 540 1400 540 700 500"); time.sleep(2)
        self.picture("thai-mods"); self.fact("Mods: %s" % self.texts()[:60])
        self.sh("cmd locale set-app-locales %s --locales th" % PKG, check=False); time.sleep(2)
        self.stop(); self.start(wait=7)
        self.picture("thai-home"); self.fact("Home with a Thai phone: %s" % self.texts()[:20])
        self.sh("cmd locale set-app-locales %s --locales en" % PKG, check=False)

    def broken(self):
        """A file that isn't GitHub's, one that is no app at all, and the switch in Settings."""
        self.set_up()
        self.sh("appops set %s REQUEST_INSTALL_PACKAGES allow" % PKG)
        self.release("v9.9.1-beta.1")
        x = json.loads(self.app("cat files/update-test.json")); x["assets"][0]["digest"] = "sha256:" + "0" * 64
        self.app("cat > files/update-test.json", stdin=json.dumps(x).encode()); self.job()
        self.fact("another file than GitHub names: %s, %s" % (self.there() or "nothing kept", self.notes()))
        self.job(8)
        if self.there() or self.notes():
            self.problem("broken", "a wrong file was kept or told")
        # GitHub's file is put right under the same version, and later exchanged once more.
        self.release("v9.9.1-beta.1"); self.job()
        self.fact("the same version with the right file: %s, %s" % (self.there() or "nothing", self.notes()))
        if "9.9.1" not in self.there():
            self.problem("broken", "the exchanged file isn't fetched")
        self.app("head -c 5000000 /dev/urandom > files/other.apk")
        self.release("v9.9.1-beta.1", "other.apk"); self.job()
        self.fact("exchanged again: %s, %s" % (self.there() or "nothing", self.notes()))
        if " 5000000 " not in self.there():
            self.problem("broken", "the file here is still the old one")
        self.app("head -c 3000000 /dev/urandom > files/bad.apk")
        self.release("v9.9.2-beta.1", "bad.apk", sha=False); self.job()
        before = self.version()
        if self.tap_note("broken", "9.9.2-beta.1"):
            time.sleep(9); self.picture("broken-tapped")
            self.fact("no app at all: in front %s, %s" % (self.front(), self.texts()[:12]))
            self.sh("input keyevent KEYCODE_BACK"); time.sleep(3); self.picture("broken-back")
            self.fact("then: in front %s, %s" % (self.front(), self.texts()[:14]))
        # GitHub took it back.
        self.sh("input keyevent KEYCODE_HOME")
        self.release("v0.1.0"); self.job(8)
        self.fact("taken back: %s, %s" % (self.there() or "nothing kept", self.notes()))
        self.start(wait=5)
        self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es page settings" % PKG); time.sleep(4)
        for _ in range(8):
            if any("Download app updates automatically" in t for t in self.texts()):
                break
            self.sh("input swipe 540 1700 540 1000 600"); time.sleep(1)
        self.picture("switch"); self.any("Download app updates automatically"); time.sleep(2); self.picture("switch-off")
        self.fact("switched off, planned: %s" % self.planned())
        self.any("Download app updates automatically"); time.sleep(2)
        self.fact("on again, planned: %s" % self.planned())

    def looks(self):
        """The sheet with the version on the phone, in every language, upright with large text and on its side."""
        self.set_up()
        self.release("v9.9.1-beta.1"); self.job()
        langs = "en ca cs da de el es et fi fr hu id it ja ko nb nl pl pt ro ru sk sv tr uk zh-CN zh-TW".split()
        for way, font in (("up", "1.3"), ("wide", "1.3"), ("up", "1.0")):
            for lang in langs if font == "1.3" else ("en", "de", "ru", "ja", "zh-CN"):
                self.look("l", lang, way, font); self.start(wait=5)
                self.sh("am broadcast -a com.rimverse.TEXTFIT -p %s --es label x --es page home" % PKG); time.sleep(1)
                pill = [b for t, b in self.nodes() if self.text(lang, "pd_upd_install_ready") in t]
                if not pill:
                    self.problem(lang + way + font, "no pill: %s" % self.texts()[:10]); continue
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", pill[0]))
                self.sh("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2)); time.sleep(2)
                self.audit("%s-%s-%s" % (lang, way, font.replace(".", "")), [], "PremiumActivity", "home")
                self.shot("%s-%s-%s" % (lang, way, font.replace(".", "")))

    def text(self, lang, name):
        folder = {"en": "values", "id": "values-in"}.get(lang, "values-" + lang.replace("-", "-r"))
        for f in sorted(os.listdir(os.path.join(RES, folder))):
            if f.startswith("strings"):
                m = re.search(r'name="%s"[^>]*>(.*?)</string>' % name, open(os.path.join(RES, folder, f), encoding="utf-8").read(), re.S)
                if m:
                    return html.unescape(m.group(1).replace("\\'", "'").replace('\\"', '"'))

    def run(self):
        self.prepare()
        self.adb("push", self.a.apk, "/data/local/tmp/next.apk", timeout=600)
        self.sh("chmod 644 /data/local/tmp/next.apk")
        for step in self.a.steps.split(";"):
            self.fact("== " + step)
            getattr(self, step)()
            self.crashes(step)
        self.fact(self.sh("logcat -d -s RimDroid/AppUpdate RimDroid/AppInstall", check=False)[-6000:])


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 40, "1080x2340", 420
c = NextBeta(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
