import re, subprocess, sys, time
def adb(*a, t=60):
    try: return subprocess.run(["adb", "shell", *a], capture_output=True, text=True, timeout=t).stdout
    except subprocess.TimeoutExpired: return "TIMEOUT"
def log(): return subprocess.run(["adb", "logcat", "-d", "-v", "time", "-s", "LEAVELAB:*", "RimDroid/LeaveSave:*", "ActivityManager:*", "ActivityTaskManager:W"], capture_output=True, text=True).stdout
def start(old, work):
    adb("am", "force-stop", "com.rimdroid"); time.sleep(2); subprocess.run(["adb", "logcat", "-c"])
    adb("am", "start", "-W", "-n", "com.rimdroid/.Lab", "--ez", "old", "true" if old else "false", "--ei", "work", str(work)); time.sleep(6)
def show(name, back=None):
    out = log(); print(f"\n===== {name}")
    for l in out.splitlines():
        if "LEAVELAB" in l or "LeaveSave" in l or "ANR" in l or "not respond" in l.lower(): print("  " + l[6:230])
    print(f"===== {name}: ANR", "YES" if "ANR in" in out else "no"); return out
adb("settings", "put", "secure", "anr_show_background", "1"); adb("input", "keyevent", "82"); time.sleep(5)
start(False, 200); adb("input", "keyevent", "3"); time.sleep(25); o = show("calibrate")
m = re.search(r"save done in (\d+) ms", o); per = int(m.group(1)) / 200 if m else 40
print("ms per unit", per)
for secs in (3, 9):
    work = max(10, int(secs * 1000 / per))
    for old in (True, False):
        n = f"{'old' if old else 'new'} save of {secs} s"
        start(old, work); adb("input", "keyevent", "3"); time.sleep(1); adb("input", "tap", "500", "500"); time.sleep(secs + 14); show(n + ", home")
        subprocess.run(["adb", "logcat", "-c"]); adb("am", "start", "-n", "com.rimdroid/.Lab"); time.sleep(6); show(n + ", back later")
        adb("input", "keyevent", "4") if "ANR" in log() else None
        start(old, work); adb("input", "keyevent", "3"); time.sleep(1.2); adb("am", "start", "-n", "com.rimdroid/.Lab", t=30); time.sleep(secs + 12); show(n + ", back at once")
