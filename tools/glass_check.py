#!/usr/bin/env python3
"""Checks that every launcher glass shows exactly the part of the background under it.

Run the app (a debuggable build) with the check on:
    adb shell run-as com.rimdroid.mobile sh -c 'echo 0 > files/glass-check'
    (a number in the file shifts every glass by that many pixels: use 6 once to see the check fail)
Restart the app, open a page, then:
    adb exec-out screencap -p > shot.png
    adb logcat -d -s GlassCheck > rects.txt
    python3 tools/glass_check.py shot.png rects.txt
In check mode a glass draws a sharp test pattern as a difference against the same pattern laid flat
behind the page, so a glass in the right place is black apart from its own text and icons. A glass in the
wrong place shows the background's shapes. Turn the check off with: run-as ... rm files/glass-check

Exit status 0 when every glass on the screenshot passes.
"""
import re
import sys

from PIL import Image

# In check mode the glass and the layer behind it show the same sharp pattern of coloured lines, as a
# difference: a glass in place is black, one even 2 px off shows the lines in almost every tile.
# Share of a glass's tiles that may hold vivid pixels (its own coloured toggles, pictures, chips):
# in place scores up to 0.31 (the Theme picker), 2 px off scores 0.48 and more.
LIMIT = 0.4
# A pixel counts as pattern showing through when it is strongly coloured (the lines are vivid; text,
# icons and the glass's own grey are not).
CHROMA = 70


def fades(log_text):
    """Bands where a scrolling list fades its edges (drawn in a layer of their own: not checkable)."""
    out = set()
    for line in log_text.splitlines():
        m = re.search(r"fade (-?\d+) (-?\d+) (-?\d+) (-?\d+)", line)
        if m:
            out.add(tuple(int(v) for v in m.groups()))
    return out


def rects(log_text, w, h):
    """Where each glass is now: the last place logged for it (one line per move), unless it went."""
    seen = {}
    for line in log_text.splitlines():
        g = re.search(r"gone (#[0-9a-f]+)", line)
        if g:
            seen.pop(g.group(1), None)
            continue
        m = re.search(r"rect (\w+) (-?\d+) (-?\d+) (-?\d+) (-?\d+) r(\d+) (#[0-9a-f]+) (\S+)", line)
        if not m:
            continue
        kind, l, t, r, b, rad, gid, cls = m.groups()
        seen[gid] = (kind, int(l), int(t), int(r), int(b), int(rad), cls)
    out = []
    for kind, l, t, r, b, rad, cls in seen.values():
        box = (max(0, l), max(0, t), min(w, r), min(h, b))
        if box[2] - box[0] >= 8 and box[3] - box[1] >= 8:
            out.append((kind, cls, box, rad))
    return out


def score(img, box, rad, cover):
    """How much of the glass shows the pattern: the share of its 24 px tiles (away from the rounded
    corners, and only where no other glass overlaps it) that hold vivid pixels. Misplaced glass shows
    the pattern's lines in nearly every tile; its own coloured content (toggles, pictures, chips) sits
    in a few."""
    l, t, r, b = box
    inset = min(rad, (r - l) // 2, (b - t) // 2) // 2 + 3
    px = img.load()
    tiles = lit = 0
    for ty in range(t + inset, b - inset - 23, 24):
        for tx in range(l + inset, r - inset - 23, 24):
            own = hit = 0
            for y in range(ty, ty + 24, 2):
                for x in range(tx, tx + 24, 2):
                    if cover[y][x] != 1:
                        continue
                    own += 1
                    p = px[x, y]
                    if max(p) - min(p) >= CHROMA:
                        hit += 1
            if own < 100:
                continue
            tiles += 1
            lit += hit >= 3
    return (lit / tiles if tiles else 0.0), tiles


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    img = Image.open(sys.argv[1]).convert("RGB")
    raw = open(sys.argv[2], "rb").read()
    # PowerShell's ">" writes UTF-16.
    text = raw.decode("utf-16") if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else raw.decode("utf-8", "replace")
    found = rects(text, img.width, img.height)
    bands = fades(text)
    cover = [[0] * img.width for _ in range(img.height)]
    for _, _, (l, t, r, b), _ in found:
        for y in range(t, b):
            row = cover[y]
            for x in range(l, r):
                row[x] += 1
    for l, t, r, b in bands:
        for y in range(max(0, t), min(img.height, b)):
            row = cover[y]
            for x in range(max(0, l), min(img.width, r)):
                row[x] += 100
    bad = checked = 0
    for kind, cls, box, rad in sorted(found, key=lambda x: (x[2][1], x[2][0])):
        if kind != "same":
            print(f"skip  {kind:6} {cls} {box}")
            continue
        s, n = score(img, box, rad, cover)
        if n < 4:
            continue
        checked += 1
        ok = s <= LIMIT
        bad += not ok
        print(f"{'ok  ' if ok else 'FAIL'}  {s:5.3f}  {cls} {box}")
    print(f"{checked} glass checked, {bad} off")
    return 1 if bad or not checked else 0


if __name__ == "__main__":
    sys.exit(main())
