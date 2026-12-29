"""How long Steam's servers take to answer a new connection: the plain connect, then TLS. A few of each."""
import json, socket, ssl, sys, threading, time, urllib.request
from concurrent.futures import ThreadPoolExecutor

url = "https://api.steampowered.com/ISteamDirectory/GetCMListForConnect/v1/?cellid=0&format=json"
servers = json.load(urllib.request.urlopen(url, timeout=20))["response"]["serverlist"]
print("list:", " ".join(f"{s['endpoint'].split('.')[0]}:{s['endpoint'].split(':')[1]}({s['wtd_load']:.0f})" for s in servers[:12]), "of", len(servers))
names = []
for s in servers:
    if s["type"] == "websockets" and s["endpoint"].endswith(":443") and s["endpoint"] not in names: names.append(s["endpoint"])
context = ssl.create_default_context()

def once(at):
    host, port = at.split(":")
    t = time.monotonic()
    try:
        with socket.create_connection((host, int(port)), timeout=40) as c:
            tcp = time.monotonic() - t
            with context.wrap_socket(c, server_hostname=host): return tcp, time.monotonic() - t
    except OSError as e:
        return time.monotonic() - t, repr(e)

def many(at, n, gap):
    with ThreadPoolExecutor(n) as pool:
        waits = []
        for _ in range(n):
            waits.append(pool.submit(once, at)); time.sleep(gap)
        return [w.result() for w in waits]

for at in names:
    got = many(at, 12, 0.4)
    print(f"{at:34} plain connect:", " ".join(f"{a:.2f}" for a, _ in got), "| with TLS:", " ".join(f"{b:.2f}" if isinstance(b, float) else b for _, b in got), flush=True)
