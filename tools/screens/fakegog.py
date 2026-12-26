#!/usr/bin/env python3
"""A made-up GOG for the launcher checks: sign-in page, tokens, library, product page and a file server.

It answers what the launcher asks GOG, in GOG's shapes, for made-up accounts, and hands out installers that are built
here from a few empty files with the names the launcher looks for and random filler. Nothing of GOG or the game.
A debug build of the launcher uses it when files/gog-test.txt holds its address (GogHosts).

    python3 tools/screens/fakegog.py            serves on port 8199, to try the page in a browser
"""
import hashlib, html, io, json, os, random, re, socket, sys, threading, time, zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

PORT = 8199
GAME = 1094900565
DLC = {1233017772: "Royalty", 1827857764: "Ideology", 1865538500: "Biotech", 1547069028: "Anomaly", 1940312433: "Odyssey"}
VERSION = "1.7.5041 rev1065"
MB = 1 << 20

HEAD = b"""#!/bin/sh
# This script was generated using Makeself 2.2.0
# A stand-in for launcher checks: its header, then a plain zip, like GOG's own Linux installers.
exit 0
"""


def about(name, package):
    return ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModMetaData>\n<packageId>%s</packageId>\n<name>%s</name>\n<author>Launcher check</author>\n"
            "<supportedVersions><li>1.7</li></supportedVersions>\n<description>A stand-in for launcher checks.</description>\n</ModMetaData>\n" % (package, name))


def installer(files, filler, seed):
    """filler: name in the game folder and its size in MB, so there is something to download."""
    out = io.BytesIO()
    out.write(HEAD + b"\n" * 4096)
    with zipfile.ZipFile(out, "a", zipfile.ZIP_DEFLATED) as z:
        z.writestr("data/noarch/gameinfo", "RimWorld\n%s\n" % VERSION)
        for name, data in files.items():
            z.writestr("data/noarch/" + name, data)
        rnd = random.Random(seed)
        for name, mb in filler:
            z.writestr(zipfile.ZipInfo("data/noarch/game/" + name), rnd.randbytes(mb * MB))
        z.writestr("data/noarch/support/postinst.sh", "#!/bin/sh\n")
    return out.getvalue()


class Gog:
    """The state behind the server; the checks change it while the app talks to it."""

    def __init__(self, game_mb=60, dlc_mb=12):
        self.lock = threading.Lock()
        self.log = []                       # (seconds since the start, what was asked, how it was answered)
        self.began = time.time()
        self.accounts = {"all": {GAME, *DLC}, "none": {1207658691}, "game": {GAME, 1233017772}}
        self.code_of, self.refresh, self.access = {}, {}, {}
        self.n = 0
        self.life = 3600                    # seconds a token lives
        self.rate = 0                       # bytes a second for files, 0 for as fast as it goes
        self.cuts = []                      # after so many bytes of an answer the connection breaks, one per answer
        self.claim = 1                      # how much bigger the files are said to be
        self.auto = ''                      # this account signs in by itself, where typing can't be relied on
        self.down = False                   # GOG itself is out of order: 503 for everything
        self.release(VERSION, game_mb, dlc_mb)

    def release(self, version, game_mb=60, dlc_mb=12):
        """GOG puts out this version: its installers are the only ones from now on."""
        global VERSION
        VERSION = version
        self.files = {GAME: installer({
            "game/RimWorld.dll": b"", "game/RimWorld.runtimeconfig.json": b"{}", "game/Assembly-CSharp.dll": b"", "game/Assets.zip": b"",
            "game/Version.txt": VERSION, "game/start_RimWorld.sh": "#!/bin/sh\n", "game/goggame-1094900565.info": "{}",
            "game/Data/Core/About/About.xml": about("Core", "ludeon.rimworld"), "game/Data/Core/made.txt": VERSION}, [("Data/Core/filler.bin", game_mb)], 1)}
        for i, (product, name) in enumerate(DLC.items()):
            self.files[product] = installer({"game/Data/%s/About/About.xml" % name: about(name, "ludeon.rimworld." + name.lower()),
                                             "game/Data/%s/made.txt" % name: VERSION,
                                             "game/How to install %s.txt" % name: "x"}, [("Data/%s/filler.bin" % name, dlc_mb)], i + 2)

    def md5(self, product):
        return hashlib.md5(self.files[product]).hexdigest()

    def note(self, what, answer):
        with self.lock:
            self.log.append((round(time.time() - self.began, 1), what, answer))

    def new_tokens(self, account, old=None):
        with self.lock:
            self.n += 1
            if old:
                self.refresh.pop(old, None)     # GOG gives a new one each time
            a, r = "made-up-access-%d" % self.n, "made-up-refresh-%d" % self.n
            self.refresh[r] = account
            self.access[a] = (account, time.time() + self.life)
        return {"expires_in": self.life, "scope": "", "token_type": "bearer", "access_token": a, "refresh_token": r,
                "user_id": "100%d" % self.n, "session_id": "1"}

    def sign_everybody_out(self):
        with self.lock:
            self.refresh.clear()
            self.access.clear()

    def who(self, header):
        account, until = self.access.get((header or "").replace("Bearer ", ""), (None, 0))
        return account if time.time() < until else None


# Built like GOG's own page (looked at Dec 25, signed out): a grey box, 390 wide whatever the screen, that scrolls by
# itself; "Google" and the like open a window of their own, and the page waits two minutes for its answer with
# everything on it switched off.
PAGE = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><title>Log in</title><style>
html,body{margin:0;height:100%%;overflow:hidden;background:#fff;font-family:sans-serif;color:#212121}
.box{position:absolute;left:50%%;top:50%%;transform:translate(-50%%,-50%%);width:390px;max-height:90%%;overflow:auto;background:#ddd;box-shadow:0 0 12px #999}
form{width:390px;padding:24px;box-sizing:border-box}
h1{font-size:22px;text-align:center}input,button,a.b{display:block;width:100%%;box-sizing:border-box;margin:12px 0;padding:14px;font-size:16px;border:1px solid #bbb;border-radius:4px}
input{background:#eee}button{background:#78387b;color:#fff;border:0}a.b{text-align:center;background:#fff}p{font-size:13px;color:#555;text-align:center}.off{opacity:.4}</style></head><body>
<div class="box"><form method="post" action="/login"><h1>Made-up GOG</h1><p>A stand-in for checks</p>%s
<input name="user" placeholder="Email" autocomplete="off"><input name="pass" type="password" placeholder="Password" autocomplete="off">
<button type="submit">Log in now</button><p>or continue with</p>
<a class="b" role="button" data-url="/login/providers/google/init">Google</a><a class="b" role="button" data-url="/login/providers/discord/init">Discord</a></form></div><script>
var win=null,timer=null,tries=0;
function off(yes){document.querySelectorAll('input,button').forEach(function(e){e.disabled=yes});document.querySelector('form').className=yes?'off':'';}
document.querySelectorAll('a.b').forEach(function(a){a.addEventListener('click',function(e){
 e.preventDefault();
 if(win===null||win.closed){off(true);win=window.open(a.getAttribute('data-url'),'Login','resizable=no,menubar=no,toolbar=no,location=no,status=no,width=400,height=600,left=100,top=100');
  clearInterval(timer);timer=setInterval(function(){if(tries>120||win===null||win.closed){clearInterval(timer);off(false);return;}tries++;},1000);}
 else win.focus();});});
addEventListener('message',function(e){if(e.origin!==location.origin)return;location.replace('/on_login_success_external?login_token='+encodeURIComponent(e.data));},false);
setInterval(function(){fetch('/auto').then(function(r){return r.text()}).then(function(w){if(w){document.querySelector('input').value=w;document.querySelector('form').submit();}});},1000);
addEventListener('unload',function(){try{if(win!==null&&!win.closed)win.close();}catch(x){}});
</script></body></html>"""

TOLD = """<!DOCTYPE html><html><head><title>Signed in</title></head><body><script>if(window.opener)window.opener.postMessage('made-up-login','*');</script></body></html>"""

LINKED = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><title>Another sign-in</title></head>
<body style="font-family:sans-serif;padding:24px"><h1>Made-up Google</h1><a style="display:block;padding:20px;background:#ddd" href="%s">Continue as Somebody</a></body></html>"""


def handler(gog):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *a):
            pass

        def say(self, code, body=b"", kind="application/json", **headers):
            body = body.encode() if isinstance(body, str) else body
            self.send_response(code)
            for k, v in headers.items():
                self.send_header(k.replace("_", "-"), v)
            self.send_header("Content-Type", kind)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)
            if self.what != "/auto":
                gog.note(self.command + " " + self.what, code)

        def base(self):
            return "http://" + self.headers.get("Host", "10.0.2.2:%d" % PORT)

        def do_POST(self):
            url = urlparse(self.path)
            self.what = url.path
            form = parse_qs(self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode())
            who = form.get("user", [""])[0].split("@")[0]
            if url.path != "/login":
                return self.say(404)
            if who not in gog.accounts:
                return self.say(200, PAGE % "<p>Wrong e-mail or password</p>", "text/html")
            self.done(who)

        def linked(self):
            """On another address of this computer, as Google is another host than GOG."""
            return "http://%s:%d/linked" % (own_address(), PORT)

        def done(self, who):
            code = "code%d" % random.randrange(10 ** 9)
            gog.code_of[code] = who
            self.say(302, Location="http://10.0.2.2:%d/on_login_success?origin=client&code=%s" % (PORT, code),
                     Set_Cookie="made_up_session=%s; Path=/" % who)

        def do_HEAD(self):
            self.do_GET()

        def do_GET(self):
            url = urlparse(self.path)
            q = {k: v[0] for k, v in parse_qs(url.query).items()}
            path = self.what = url.path
            if gog.down:
                return self.say(503)
            known = re.search(r"made_up_session=(\w+)", self.headers.get("Cookie") or "")
            if path == "/auth" and known:                   # like GOG: whoever is signed in there isn't asked again
                return self.done(known.group(1))
            if path == "/auth":
                return self.say(200, PAGE % "", "text/html; charset=utf-8")
            if path == "/auto":
                who, gog.auto = gog.auto, ''
                return self.say(200, who.encode(), "text/plain")
            if path == "/linked":
                return self.say(200, LINKED % ("http://10.0.2.2:%d/login/providers/google/back" % PORT), "text/html")
            if path.startswith("/login/providers/"):        # external-accounts.gog.com: out to the other company, and back
                return self.say(200, TOLD, "text/html") if path.endswith("/back") else self.say(302, Location=self.linked())
            if path == "/on_login_success_external":
                return self.done("all")
            if path == "/on_login_success":
                return self.say(200, "", "text/html")       # GOG's is empty as well
            if path == "/token":
                self.what += " " + q.get("grant_type", "?")
                if q.get("grant_type") == "authorization_code":
                    who = gog.code_of.pop(q.get("code"), None)
                    return self.say(200, json.dumps(gog.new_tokens(who))) if who else self.say(400, '{"error":"invalid_grant"}')
                who = gog.refresh.get(q.get("refresh_token"))
                return self.say(200, json.dumps(gog.new_tokens(who, q["refresh_token"]))) if who else self.say(400, '{"error":"invalid_grant"}')
            if path == "/products/%d" % GAME:
                return self.say(200, json.dumps(self.product(GAME)))
            who = gog.who(self.headers.get("Authorization"))
            if path == "/user/data/games":
                return self.say(200, json.dumps({"owned": sorted(gog.accounts[who])})) if who else self.say(302, Location=self.base() + "/auth##openlogin")
            parts = path.strip("/").split("/")
            if len(parts) == 5 and parts[0] == "products" and parts[2] == "downlink":
                if not who:
                    return self.say(401, '{"error":"unauthorized"}')
                if int(parts[1]) not in gog.accounts[who]:
                    return self.say(403, "{}")
                return self.say(200, json.dumps({"downlink": "%s/cdn/%s?sig=made-up" % (self.base(), parts[1]), "checksum": "%s/sum/%s.xml" % (self.base(), parts[1])}))
            if parts[0] == "sum":
                p = int(parts[1][:-4])
                return self.say(200, '<file name="x.sh" available="1" md5="%s" total_size="%d"/>' % (gog.md5(p), len(gog.files[p])), "text/xml")
            if parts[0] == "cdn":
                return self.file(int(parts[1]))
            self.say(404)

        def product(self, p):
            size = -(-len(gog.files[p]) // MB) * MB * gog.claim      # GOG rounds to whole MB
            out = {"id": p, "title": "RimWorld" if p == GAME else "RimWorld - " + DLC[p], "downloads": {"installers": [
                {"id": "installer_%s_en" % system, "name": "x", "os": system, "language": "en", "language_full": "English", "version": VERSION, "total_size": size,
                 "files": [{"id": "en%dinstaller0" % n, "size": size, "downlink": "%s/products/%d/downlink/installer/en%dinstaller0" % (self.base(), p, n)}]}
                for n, system in ((1, "windows"), (2, "mac"), (3, "linux"))]}}
            if p == GAME:
                out["expanded_dlcs"] = [self.product(d) for d in DLC]
            return out

        def file(self, p):
            data = gog.files[p]
            at, ranged = 0, self.headers.get("Range")
            if ranged:
                at = int(ranged.split("=")[1].split("-")[0])
                if at >= len(data):
                    return self.say(416, Content_Range="bytes */%d" % len(data))
            self.what += " from %d" % at + (" WITH A TOKEN" if self.headers.get("Authorization") else "")
            cut = gog.cuts.pop(0) if gog.cuts else None
            self.send_response(206 if ranged else 200)
            if ranged:
                self.send_header("Content-Range", "bytes %d-%d/%d" % (at, len(data) - 1, len(data)))
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Length", str(len(data) - at))
            self.end_headers()
            sent = 0
            try:
                while at < len(data):
                    if cut is not None and sent >= cut:
                        gog.note(self.what, "cut after %d" % sent)
                        self.close_connection = True
                        self.connection.shutdown(socket.SHUT_RDWR)
                        return
                    piece = data[at:at + 65536]
                    self.wfile.write(piece)
                    at += len(piece)
                    sent += len(piece)
                    if gog.rate:
                        time.sleep(len(piece) / gog.rate)
                gog.note(self.what, "%d bytes" % sent)
            except OSError:
                gog.note(self.what, "the app went away after %d" % sent)

    return Handler


def own_address():
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.connect(("10.255.255.255", 1))        # sends nothing
        return s.getsockname()[0]


def serve(gog):
    server = ThreadingHTTPServer(("0.0.0.0", PORT), handler(gog))
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


if __name__ == "__main__":
    serve(Gog(3, 1))
    print("http://127.0.0.1:%d/auth" % PORT, flush=True)
    while True:
        time.sleep(60)
