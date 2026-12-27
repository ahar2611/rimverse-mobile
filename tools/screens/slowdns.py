#!/usr/bin/env python3
"""A slow name server: slowdns.py PORT SECONDS. Passes every question on to the machine's own one and holds the answer back."""
import socket, sys, threading, time
port, wait = int(sys.argv[1]), float(sys.argv[2])
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
s.bind(("127.0.0.1", port))


def one(q, who):
    began = time.time()
    u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    u.settimeout(8)
    try:
        u.sendto(q, ("127.0.0.53", 53))
        a = u.recv(4096)
        time.sleep(max(0, wait - (time.time() - began)))
        s.sendto(a, who)
    except OSError as e:
        print("no answer:", e, flush=True)
    finally:
        u.close()


while True:
    q, who = s.recvfrom(4096)
    threading.Thread(target=one, args=(q, who), daemon=True).start()
