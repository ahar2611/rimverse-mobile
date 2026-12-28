#!/usr/bin/env python3
"""Builds app/src/main/assets/mods/newer-versions.txt: old Workshop mod -> the one made for the game now.

The launcher uses it when a player has, adds or turns on a mod whose author stopped before the game's
version ("Only for RimWorld 1.5") and somebody published one that has it.

Source: replacements.json from the mod "Use This Instead" by Mlie (MIT, Workshop 3396308787), a list
its author keeps for the whole RimWorld community. Every pair is checked on Steam before it goes in:
the new mod is still there and marked for the game version, the old one still isn't.

  python3 tools/newer-versions/build.py path/to/replacements.json [1.7]

Run it before a beta; Steam's anonymous download (steamcmd, item 3396308787) has the newest list.
"""
import json
import os
import sys
import time
import urllib.parse
import urllib.request

OUT = os.path.join(os.path.dirname(__file__), '../../app/src/main/assets/mods/newer-versions.txt')
API = 'https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/'
# Pairs that list doesn't have: named by the old mod's own author on its Workshop page, or tried by us
# (a colony made with the old mod opens with the new one, nothing lost).
OURS = {
    # "The 1.6 version of this mod can be found here: Vanilla Quests Expanded - Ancients"
    '2654846754': '3618306875',
    # Simple Sidearms: tried by us, Dec 28, 2026.
    '927155256': '3852840657',
}


def details(ids):
    out = {}
    for i in range(0, len(ids), 100):
        part = ids[i:i + 100]
        data = {'itemcount': len(part)}
        data.update({f'publishedfileids[{k}]': x for k, x in enumerate(part)})
        for attempt in range(4):
            try:
                with urllib.request.urlopen(API, urllib.parse.urlencode(data).encode(), timeout=60) as r:
                    for d in json.load(r)['response']['publishedfiledetails']:
                        out[d['publishedfileid']] = d
                break
            except OSError as e:
                if attempt == 3:
                    raise
                print('again:', e, file=sys.stderr)
                time.sleep(5 * (attempt + 1))
    return out


def main():
    source, game = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else '1.7'
    with open(source, encoding='utf-8') as f:
        data = json.load(f)
    pairs = {}
    for r in data['rules']:
        old, new = str(r['oldWorkshopId']), str(r['newWorkshopId'])
        if game not in r['newVersions'] or game in r['oldVersions'] or old == new:
            continue
        if old.isdigit() and new.isdigit():
            pairs.setdefault(old, []).append(new)
    for old, new in OURS.items():
        pairs[old] = [new]
    steam = details(sorted(set(pairs) | {n for v in pairs.values() for n in v}, key=int))

    def tags(i):
        return {t['tag'] for t in steam.get(i, {}).get('tags', [])}

    def usable(i):
        d = steam.get(i, {})
        return d.get('result') == 1 and not d.get('banned') and d.get('consumer_app_id') == 294100 and game in tags(i)

    rows, dropped = [], []
    for old, news in pairs.items():
        good = [n for n in news if usable(n)]
        if game in tags(old) or not good:
            dropped.append(old)
            continue
        # Several: the one most players have.
        best = max(good, key=lambda n: steam[n].get('subscriptions', 0))
        rows.append((int(old), int(best), ' '.join(steam[best]['title'].split())))
    rows.sort()
    with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
        f.write('# Old Workshop mod, the one made for the game version below, its name (tab between).\n'
                '# From "Use This Instead", Copyright (c) 2020 Mlie, MIT License (LICENSES/Use-This-Instead-MIT.txt),\n'
                f'# list of {data["version"]}, checked on Steam. Made by tools/newer-versions/build.py.\n'
                f'game\t{game}\n')
        for old, new, name in rows:
            f.write(f'{old}\t{new}\t{name}\n')
    print(f'{len(rows)} pairs, {len(dropped)} dropped, {os.path.getsize(OUT)} bytes')


main()
