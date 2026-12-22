#!/usr/bin/env python3
"""Game speed (TPS) from two RimWorld saves of the same colony.

Usage: python ticks.py <before.rws> <after.rws> <seconds>
Reads <ticksGame> from each save (plain XML or gzip) and prints ticks per second.
Method: load the copy, unpause at the third speed, save as A; after exactly <seconds> s save as B.
"""
import gzip, re, sys

def ticks(path):
    raw = open(path, 'rb').read()
    if raw[:2] == b'\x1f\x8b':
        raw = gzip.decompress(raw)
    m = re.search(rb'<ticksGame>(\d+)</ticksGame>', raw)
    if not m:
        sys.exit(f'no ticksGame in {path}')
    return int(m.group(1))

a, b, secs = ticks(sys.argv[1]), ticks(sys.argv[2]), float(sys.argv[3])
print(f'{b - a} ticks in {secs:g} s = {round((b - a) / secs, 1)} TPS (3x cap is 360)')
