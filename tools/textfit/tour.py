#!/usr/bin/env python3
"""Language tour: every launcher page in every launcher language, with screenshots and the
TextFitAudit report (cut, too wide, too tall, clipped, English-only text) for each.

Needs a debuggable launcher build (any test build) on an emulator or phone. Run on the PC:

    python tools/textfit/tour.py --serial emulator-5560 --out D:/.../_test/textfit-1222

Options: --langs et,ca (default: all 27), --font-scale 1.3 (a second pass with bigger system
text; the old value is put back), --adb PATH. The app's own language setting is put back at the end.
Output: <out>/<lang>/<page>[-<n>].png and <out>/reports/<lang>-<page>.txt, plus <out>/summary.txt.
"""
import argparse, os, subprocess, sys, time

PKG = "com.rimverse.mobile"
ACTION = "com.rimverse.TEXTFIT"
LANGS = ["en", "de", "fr", "ru", "es", "pt-BR", "zh-CN", "ja", "ko", "pl", "it", "tr", "uk", "cs",
         "zh-TW", "sk", "hu", "nl", "sv", "nb", "da", "fi", "el", "ro", "ca", "et", "id"]
# page name -> (broadcast extras, screenfuls to photograph)
PAGES = [
    ("home", ["--es", "page", "home"], 1),
    ("colonies", ["--es", "page", "colonies"], 2),
    ("mods", ["--es", "page", "mods"], 3),
    ("store", ["--es", "page", "store"], 3),
    ("settings", ["--es", "page", "settings"], 7),
    ("storage", ["--es", "page", "storage"], 2),
    ("thrumbo", ["--es", "open", "ThrumboActivity"], 1),
    ("report", ["--es", "open", "ReportActivity"], 2),
    ("workshop", ["--es", "open", "WorkshopBrowser", "--es", "instance", "RimWorld"], 2),
]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--langs", default=",".join(LANGS))
    ap.add_argument("--adb", default="adb")
    ap.add_argument("--font-scale", default=None)
    a = ap.parse_args()

    def adb(*args, out=None, check=True):
        cmd = [a.adb, "-s", a.serial] + list(args)
        if out:
            with open(out, "wb") as f:
                return subprocess.run(cmd, stdout=f, check=check)
        return subprocess.run(cmd, capture_output=True, text=True, check=check).stdout.strip()

    def shell(*args):
        return adb("shell", *args)

    remote = shell("echo", "/sdcard/Android/data/%s/files/textfit" % PKG)
    before = shell("cmd", "locale", "get-app-locales", PKG)   # e.g. "Locales for com... for user 0 are [en]"
    old = before[before.rfind("[") + 1:before.rfind("]")] if "[" in before else ""
    old_font = shell("settings", "get", "system", "font_scale") if a.font_scale else None
    os.makedirs(os.path.join(a.out, "reports"), exist_ok=True)
    summary = []
    passes = [("", None)] + ([("-big", a.font_scale)] if a.font_scale else [])
    try:
        for suffix, font in passes:
            if font:
                shell("settings", "put", "system", "font_scale", font)
            for lang in a.langs.split(","):
                tag = lang + suffix
                os.makedirs(os.path.join(a.out, tag), exist_ok=True)
                shell("cmd", "locale", "set-app-locales", PKG, "--locales", lang)
                shell("am", "start", "-W", "-n", PKG + "/com.rimdroid.premium.PremiumActivity")
                time.sleep(3)
                for page, extras, shots in PAGES:
                    label = "%s-%s" % (tag, page)
                    shell("am", "broadcast", "-a", ACTION, "-p", PKG, "--es", "label", label, *extras)
                    time.sleep(3.5 if "open" in extras else 2.5)
                    for n in range(shots):
                        if n:
                            shell("am", "broadcast", "-a", ACTION, "-p", PKG, "--ei", "scroll", str(n))
                            time.sleep(1.5)
                        png = os.path.join(a.out, tag, page + ("-%d" % n if shots > 1 else "") + ".png")
                        adb("exec-out", "screencap", "-p", out=png)
                    if "open" in extras:   # back to the launcher's pages
                        shell("input", "keyevent", "KEYCODE_BACK")
                        time.sleep(1.5)
                    rep = os.path.join(a.out, "reports", label + ".txt")
                    adb("pull", "%s/%s.txt" % (remote, label), rep, check=False)
                    if os.path.exists(rep):
                        with open(rep, encoding="utf-8") as f:
                            lines = f.read().splitlines()
                        summary += [l for l in lines[1:] if l.strip()] and [lines[0]] + lines[1:]
                    else:
                        summary.append("# %s · no report (screen did not open?)" % label)
                print(tag, "done", flush=True)
    finally:
        shell("cmd", "locale", "set-app-locales", PKG, "--locales", old)
        if old_font is not None:
            shell("settings", "put", "system", "font_scale", old_font or "1.0")
    with open(os.path.join(a.out, "summary.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(summary) + "\n")
    print("summary:", sum(1 for l in summary if not l.startswith("#")), "findings")


if __name__ == "__main__":
    sys.exit(main())
