#!/usr/bin/env python3
"""A slow name server: slowdns.py PORT. Passes every question on to the machine's own one and holds the answer back,
as many seconds as /tmp/slow says at that moment."""
import socket, sys, threading, time
port = int(sys.argv[1])
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
s.bind(("127.0.0.1", port))


def name(a, i):
    while a[i]:
        if a[i] >= 192:
            return i + 2
        i += a[i] + 1
    return i + 1


def fresh(a):
    """The answer with a lifetime of one minute."""
    a, i = bytearray(a), 12
    for _ in range(int.from_bytes(a[4:6], "big")):
        i = name(a, i) + 4
    for _ in range(sum(int.from_bytes(a[k:k + 2], "big") for k in (6, 8, 10))):
        i = name(a, i)
        kind, size = int.from_bytes(a[i:i + 2], "big"), int.from_bytes(a[i + 8:i + 10], "big")
        if kind != 41:
            a[i + 4:i + 8] = bytes((0, 0, 0, 60))
        i += 10 + size
    return bytes(a)


def one(q, who):
    began, wait = time.time(), float(open("/tmp/slow").read() or 0)
    u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    u.settimeout(8)
    try:
        u.sendto(q, ("127.0.0.53", 53))
        a = fresh(u.recv(4096))
        time.sleep(max(0, wait - (time.time() - began)))
        s.sendto(a, who)
    except OSError as e:
        print("no answer:", e, flush=True)
    finally:
        u.close()


while True:
    q, who = s.recvfrom(4096)
    threading.Thread(target=one, args=(q, who), daemon=True).start()
