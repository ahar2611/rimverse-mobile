#!/usr/bin/env python3
"""Frame stats from `adb shell dumpsys SurfaceFlinger --timestats -dump`, the same way for any app.

Usage: python frames.py <dump.txt> <layer-substring> [--json]
  layer-substring: part of the game layer name, e.g. com.rimverse.mobile or the stock RimDroid package.
Prints: frames, average fps, median / 1% low / 0.1% low fps (from present-to-present times),
frames over 50 ms and over 100 ms (stutters), and the share of frames on each refresh step.

Take it like this (same for both apps, 180 s each):
  adb shell dumpsys SurfaceFlinger --timestats -disable
  adb shell dumpsys SurfaceFlinger --timestats -clear -enable
  ... play 180 s ...
  adb shell dumpsys SurfaceFlinger --timestats -dump > run.txt
  adb shell dumpsys SurfaceFlinger --timestats -disable
"""
import json, re, sys

def layers(text):
    """Yield (layerName, block text) for each layer section."""
    parts = re.split(r'(?m)^\s*layerName\s*=\s*', text)
    for p in parts[1:]:
        name, _, rest = p.partition('\n')
        yield name.strip(), rest

def histogram(block, kind='present2present'):
    lines = block.splitlines()
    for i, ln in enumerate(lines):
        if kind + ' histogram' in ln:
            h = {}
            for nxt in lines[i + 1:]:
                pairs = re.findall(r'(\d+)ms=(\d+)', nxt)
                if not pairs:
                    break
                for a, b in pairs:
                    if int(b):
                        h[int(a)] = h.get(int(a), 0) + int(b)
            return h
    return {}

def field(block, key):
    m = re.search(r'(?m)^\s*' + key + r'\s*=\s*([\d.]+)', block)
    return float(m.group(1)) if m else None

def pct_ms(h, q):
    """Frame time (ms) at quantile q of frames, worst side."""
    n = sum(h.values())
    if not n:
        return None
    need = n * q
    acc = 0
    for ms in sorted(h, reverse=True):
        acc += h[ms]
        if acc >= need:
            return ms
    return min(h)

def stats(h, total=None, avg=None):
    n = sum(h.values())
    if not n:
        return None
    tot_ms = sum(ms * c for ms, c in h.items())
    def fps(ms):
        return round(1000.0 / ms, 1) if ms else None
    return {
        'frames': n,
        'avg_fps_sf': avg,
        'avg_fps_hist': round(1000.0 * n / tot_ms, 1) if tot_ms else None,
        'median_fps': fps(pct_ms(h, 0.5)),
        'low1_fps': fps(pct_ms(h, 0.01)),
        'low01_fps': fps(pct_ms(h, 0.001)),
        'over50ms': sum(c for ms, c in h.items() if ms > 50),
        'over100ms': sum(c for ms, c in h.items() if ms > 100),
        'worst_ms': max(h),
        'seconds': round(tot_ms / 1000.0, 1),
    }

def main():
    if len(sys.argv) < 3:
        print(__doc__)
        sys.exit(2)
    text = open(sys.argv[1], encoding='utf-8', errors='replace').read()
    want = sys.argv[2]
    found = []
    for name, block in layers(text):
        if want in name:
            h = histogram(block)
            s = stats(h, field(block, 'totalFrames'), field(block, 'averageFPS'))
            if s:
                found.append((s['frames'], name, s))
    if not found:
        print('no layer with', want, '; layers seen:')
        for name, _ in layers(text):
            print('  ', name)
        sys.exit(1)
    found.sort(reverse=True)
    _, name, s = found[0]  # the busiest matching layer = the game surface
    s['layer'] = name
    if '--json' in sys.argv:
        print(json.dumps(s))
    else:
        print(f"{name}\n  {s['frames']} frames in {s['seconds']} s: avg {s['avg_fps_hist']} fps (SF says {s['avg_fps_sf']}), "
              f"median {s['median_fps']}, 1% low {s['low1_fps']}, 0.1% low {s['low01_fps']}, "
              f">50 ms {s['over50ms']}, >100 ms {s['over100ms']}, worst {s['worst_ms']} ms")

if __name__ == '__main__':
    main()
