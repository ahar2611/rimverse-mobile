#!/usr/bin/env python3
"""Puts the results of check.py together and compares them with master's last ones.

    python3 tools/screens/report.py <new folder> [<master's folder>] --out <folder>

Reads result-*.json, shots/ and text/ in both. Writes to --out:
  overview-*.jpg   every screen, small, a sheet per pass
  changed-*.jpg    screens that look different from master, before and after side by side
  report.md        what was found
  status.txt       two lines: the commit status (success or failure) and its text
Only a crash, a screen that doesn't open or an empty one is a failure. Text that no longer fits and
changed pictures are said in the text and stay a success, so nobody's merge waits for them.
"""
import argparse, glob, json, os, re

from PIL import Image, ImageChops, ImageDraw, ImageFont

LIVE = ("-store", "-workshop", "-workshop-filters", "-workshop-mod", "-workshop-add", "-steam-page")   # news and mods straight from Steam: different every day


def load(folder):
    out = {"problems": [], "broke": [], "quiet": [], "shots": [], "text": {}, "presses": []}
    for f in sorted(glob.glob(os.path.join(folder, "result-*.json"))):
        with open(f, encoding="utf-8") as h:
            r = json.load(h)
        out["problems"] += r["problems"]
        out["quiet"] += r.get("quiet", [])
        out["shots"] += r["shots"]
        out["presses"] += r.get("presses", [])
        if r.get("covered"):
            out["broke"].append("a sheet hides %s: close it in check.py first" % ", ".join(r["covered"]))
        if r["broke"]:
            out["broke"].append("%s: %s" % (r["name"], r["broke"]))
    for f in sorted(glob.glob(os.path.join(folder, "text", "*.txt"))):
        with open(f, encoding="utf-8") as h:
            out["text"][os.path.basename(f)[:-4]] = [l for l in h.read().splitlines()[1:] if l.strip()]
    return out


NAMES = ("app_name", "workshop_menu")   # the same in every language
# Translated, and the words are the English ones: "Downloads over 50 MB", "Full".
SAME = {"da": ("(pd_dg_meta)",), "nb": ("(pd_sharp_full)",), "sv": ("(pd_sharp_full)",)}


def live(label):
    return re.sub(r"-\d+$", "", label).endswith(LIVE)


def language(label):
    m = re.match(r"[^-]+-(.+?)-(?:up|wide)", label)
    return m.group(1) if m else "en"


def ours(label):
    """The launcher's own texts in the language of a picture. On a page that shows Steam's words only these count."""
    if label not in OURS:
        lang = language(label)
        folder = {"en": "values", "id": "values-in"}.get(lang, "values-" + lang.replace("-", "-r"))
        said = set()
        for f in glob.glob(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/res", folder, "strings*.xml")):
            with open(f, encoding="utf-8") as h:
                for t in re.findall(r"<(?:string|item)\b[^>]*>(.*?)</(?:string|item)>", h.read(), re.S):
                    t = re.sub(r"\\(['\"@?])", r"\1", t.replace("\\n", " ")).replace("&amp;", "&").replace("&lt;", "<")
                    said.add(t)
        OURS[label] = said
    return OURS[label]


OURS = {}


def counts(label, line):
    """A finding that is about a text of ours: on a live page one of Steam's titles may well be cut."""
    if not live(label):
        return True
    t = re.search(r'"(.*)"', line)
    return bool(t) and t.group(1) in ours(label)


def key(line):
    """The same finding with other sizes in it is the same finding. ROW only lists a row that scrolls."""
    return re.sub(r"\d+", "#", line)


def open_shot(folder, label):
    f = os.path.join(folder, "shots", label + ".jpg")
    return Image.open(f).convert("RGB") if os.path.exists(f) else None


def difference(a, b):
    """The part of the picture that changed, in percent (small shifts of colour don't count)."""
    if a.size != b.size:
        return 100.0
    small = (max(1, a.width // 6), max(1, a.height // 6))
    d = ImageChops.difference(a.resize(small, Image.BOX), b.resize(small, Image.BOX)).convert("L")
    return 100.0 * sum(d.histogram()[24:]) / (small[0] * small[1])


def sheet(cells, path, columns, height):
    """cells: (caption, [pictures side by side])"""
    font = ImageFont.load_default(16)
    tiles = []
    for caption, pics in cells:
        pics = [p.resize((max(1, p.width * height // p.height), height), Image.LANCZOS) for p in pics]
        w = sum(p.width for p in pics) + 6 * (len(pics) - 1)
        t = Image.new("RGB", (max(w, 200), height + 26), (24, 24, 26))
        ImageDraw.Draw(t).text((2, 3), caption, fill=(230, 230, 230), font=font)
        x = 0
        for p in pics:
            t.paste(p, (x, 26))
            x += p.width + 6
        tiles.append(t)
    rows = [tiles[i:i + columns] for i in range(0, len(tiles), columns)]
    im = Image.new("RGB", (max(sum(t.width + 12 for t in r) for r in rows) + 12, sum(max(t.height for t in r) + 12 for r in rows) + 12), (24, 24, 26))
    y = 12
    for r in rows:
        x = 12
        for t in r:
            im.paste(t, (x, y))
            x += t.width + 12
        y += max(t.height for t in r) + 12
    im.save(path, quality=85)


def plural(n, one, many):
    return "%d %s" % (n, one if n == 1 else many)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("new")
    ap.add_argument("master", nargs="?")
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    new = load(a.new)
    old = load(a.master) if a.master and os.path.isdir(a.master) else None
    if old and not old["shots"]:
        old = None

    text, changed = [], []
    for label, lines in new["text"].items():
        known = {key(l) for l in old["text"].get(label, [])} if old else set()
        for l in lines:
            if l.startswith("ENGLISH") and any(n in l for n in SAME.get(language(label), ())):
                continue
            if counts(label, l) and not any(n in l for n in NAMES) and not l.startswith("ROW") and key(l) not in known:
                text.append("%s: %s" % (label, l))
    if old:
        for label in new["shots"]:
            if live(label):
                continue
            n, o = open_shot(a.new, label), open_shot(a.master, label)
            if n and o:
                d = difference(o, n)
                if d >= 0.4:
                    changed.append((d, label, o, n))
    changed.sort(key=lambda c: -c[0])

    by_pass = {}
    for label in new["shots"]:
        m = re.match(r"(.+?-(?:up|wide)(?:-bigtext|-smalltext)?)-(.+)", label)
        im = open_shot(a.new, label)
        if im:
            by_pass.setdefault(m.group(1), []).append((m.group(2), [im]))
    for tag, cells in by_pass.items():
        wide = cells[0][1][0].width > cells[0][1][0].height
        sheet(cells, os.path.join(a.out, "overview-%s.jpg" % tag), 3 if wide else 7, 360 if wide else 620)
    for i in range(0, min(len(changed), 48), 12):
        sheet([("%s (%.1f%%), master left" % (l, d), [o, n]) for d, l, o, n in changed[i:i + 12]],
              os.path.join(a.out, "changed-%d.jpg" % (i // 12 + 1)), 3, 620)

    problems, broke = new["problems"], new["broke"]
    # One walk without Steam is Steam's doing. All of them, on machines of their own, is more likely the build's:
    # network rules in a debug manifest once cut it off, and the check called it a day without mods.
    tried = {t for t, cells in by_pass.items() if any(n == "workshop-add" for n, _ in cells)}
    without = {l[:-len("-workshop-add")] for l in new["quiet"] if l.endswith("-workshop-add")}
    if len(tried) > 2 and tried <= without:
        problems = problems + ["Steam was reached in none of %d walks: does this build still connect?" % len(tried)]
    md = ["## Launcher screens", "", "%s looked at." % plural(len(new["shots"]), "picture", "pictures")]
    if broke:
        md += ["", "**The check itself broke, so part of it was not looked at:**", ""] + ["- " + b for b in broke]
    md += ["", "### Problems", ""] + (["- " + p for p in problems] or
                                        ["None in what was looked at." if broke else "None: every screen opened, nothing crashed."])
    if new["quiet"]:
        md += ["", "Steam didn't answer, so these show no mods: " + ", ".join(new["quiet"])]
    md += ["", "### Text that doesn't fit" + (" and did on master" if old else " (nothing to compare with yet)"), ""] + (["- `%s`" % t.replace("`", "'") for t in text] or ["Nothing new."])
    if new["presses"]:
        md += ["", "### Buttons pressed", ""] + ["- %s: %s" % (n, w or "ok") for n, w in new["presses"]]
    if old:
        md += ["", "### Look different from master", ""] + (["- %s (%.1f%%)" % (l, d) for d, l, _, _ in changed] or ["None."])
        gone = sorted(l for l in set(old["shots"]) - set(new["shots"]) if any(l.startswith(tag + "-") for tag in by_pass) and "-do-" not in l)
        if not any("-do-" not in l for l in new["shots"]):   # only the buttons were pressed this time
            gone = []
        if gone and not broke:
            md += ["", "Not reached this time: " + ", ".join(gone)]
    with open(os.path.join(a.out, "report.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(md) + "\n")

    said = []
    if problems:
        said.append(plural(len(problems), "problem", "problems") + ": " + problems[0])
    if broke:
        said.append("NOT FULLY CHECKED, the check itself broke")
    if not problems and not broke:
        said.append("%s, all open, no crash" % plural(len(new["shots"]), "picture", "pictures"))
    if new["quiet"]:
        said.append("Steam didn't answer on %s" % plural(len(new["quiet"]), "page", "pages"))
    wrong = sum(1 for _, w in new["presses"] if w)
    if wrong:
        said.append("%d of %d button checks failed" % (wrong, len(new["presses"])))
    if old:
        said.append(plural(len(text), "new text", "new texts") + " cut off")
        said.append("%d look different" % len(changed))
    line = " · ".join(said)
    with open(os.path.join(a.out, "status.txt"), "w", encoding="utf-8") as f:
        f.write("%s\n%s\n" % ("failure" if problems else "success", line if len(line) <= 140 else line[:139] + "…"))
    print("\n".join(md))


if __name__ == "__main__":
    main()
