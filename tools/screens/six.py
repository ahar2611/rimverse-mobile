#!/usr/bin/env python3
"""One-off check, Android 16: the app's time for downloads in the background is used up (25 seconds here instead of six hours).
The app must stay alive, say that the download is paused, and pick it up again when it is opened."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
exec(compile(open(os.path.join(HERE, "find.py"), encoding="utf-8").read().split("\nap = argparse")[0], "find.py", "exec"))
KEEP = PKG + "/com.rimdroid.DownloadKeepAliveService"
INSTALL = PKG + "/com.rimdroid.InstallerService"


class Six(Find):
    def picture(self, tag):
        self.sh("screencap -p /sdcard/s.png")
        self.adb("pull", "/sdcard/s.png", os.path.join(self.a.out, "shots", tag + ".png"))

    def state(self, tag):
        pid = self.sh("pidof " + PKG, check=False).strip()
        running = [l.strip()[:150] for l in self.sh("dumpsys activity services " + PKG, check=False).splitlines() if "ServiceRecord{" in l and ("KeepAlive" in l or "Installer" in l)]
        front = [l.strip()[:120] for l in self.sh("dumpsys activity services " + PKG, check=False).splitlines() if "isForeground=" in l]
        notes = [l.strip()[:120] for l in self.sh("dumpsys notification --noredact", check=False).splitlines() if "android.title=" in l or "android.text=" in l]
        log = [l[:260] for l in self.sh("logcat -d -v brief", check=False).splitlines()
               if any(k in l for k in ("did not stop within", "background is used up", "Time limit already", "not in the foreground", "FATAL EXCEPTION", "not picked up", "RemoteServiceException"))]
        self.fact("%s: process %s | services %s %s | notifications %s" % (tag, pid or "GONE", running, front, notes))
        for l in log:
            self.fact("%s:   %s" % (tag, l))
        self.sh("logcat -c", check=False)
        return pid, running, " ".join(notes)

    def run(self):
        self.ready()
        self.adb("root"); time.sleep(4); self.adb("wait-for-device")
        self.sh("device_config set_sync_disabled_for_tests until_reboot", check=False)
        self.sh("device_config put activity_manager data_sync_fgs_timeout_duration 25000")
        self.sh("pm grant %s android.permission.POST_NOTIFICATIONS" % PKG, check=False)
        self.fact("Android %s, limit %s ms" % (self.sh("getprop ro.build.version.release").strip(), self.sh("device_config get activity_manager data_sync_fgs_timeout_duration").strip()))
        self.sh("logcat -c", check=False)
        self.stop(); self.start(wait=6)
        self.sh("am start-foreground-service -n %s --es text 'Downloading mods'" % KEEP); time.sleep(3)
        before = self.state("1 downloading")[0]
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(50)
        pid, running, notes = self.state("2 after the limit")
        if pid != before:
            self.problem("after the limit", "the app is gone")
        if "Download paused" not in notes:
            self.problem("after the limit", "nothing says that the download is paused")
        self.sh("cmd statusbar expand-notifications"); time.sleep(3)
        self.picture("2-paused"); self.sh("cmd statusbar collapse"); time.sleep(1)
        before = pid
        self.sh("am start-foreground-service -n %s --es task INSTALL_DEPS" % INSTALL, check=False); time.sleep(8)
        pid = self.state("3 unpacking with no time left")[0]
        if pid != before:
            self.problem("unpacking with no time left", "the app is gone")
        self.start(wait=8)
        pid, running, notes = self.state("4 opened again")
        if not running:
            self.problem("opened again", "the download service is not back")
        if "Download paused" in notes:
            self.problem("opened again", "the note is still there")
        self.picture("4-again")
        self.sh("input keyevent KEYCODE_HOME"); time.sleep(12)
        self.state("5 in the background with new time")
        self.sh("am stopservice -n " + KEEP, check=False); time.sleep(2)
        self.state("6 done")


ap = argparse.ArgumentParser()
for k in ("apk", "out", "part", "steps"):
    ap.add_argument("--" + k, required=True)
a = ap.parse_args()
a.name, a.motion, a.minutes, a.size, a.density = "l", False, 14, "1080x2340", 420
c = Six(a)
broke = None
try:
    c.run()
except Exception as e:
    broke = "%s: %s" % (type(e).__name__, str(e)[:300])
    print("BROKE", broke, flush=True)
c.write(broke)
with open(os.path.join(a.out, "facts-%s.txt" % a.part), "w", encoding="utf-8") as f:
    f.write("\n".join(c.facts + ["PROBLEM " + p for p in c.problems] + (["BROKE " + broke] if broke else [])) + "\n")
