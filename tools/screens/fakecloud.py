"""The made-up GOG (fakegog.py) with cloud saves: the build's description, a pass for the game's folder, and the folder itself."""
import gzip, hashlib, json, time
from urllib.parse import parse_qs, unquote, urlparse
import fakegog
from fakegog import GAME, PORT

CLIENT, KEY = "made-up-client", "made-up-key"


class Cloud(fakegog.Gog):
    def __init__(self, *size):
        super().__init__(*size)
        self.saves = {}         # account -> {name: (gzip bytes, md5, time)}
        self.passes = {}        # pass -> account
        self.slow = 0           # seconds every list takes
        self.full = False       # takes no uploads

    def users(self, account):
        return "77%d" % sorted(self.accounts).index(account)

    def folder(self, account):
        return self.saves.setdefault(account, {})

    def keep(self, account, name, data, at):
        """A PC's Galaxy puts a save there."""
        packed = gzip.compress(data, mtime=0)
        self.folder(account)[name] = (packed, hashlib.md5(packed).hexdigest(), time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime(at)))

    def text(self, account, name):
        s = self.folder(account).get(name)
        return gzip.decompress(s[0]).decode("utf-8") if s else None


def handler(gog):
    class Handler(fakegog.handler(gog)):
        def do_GET(self):
            url = urlparse(self.path)
            q = {k: v[0] for k, v in parse_qs(url.query).items()}
            path = self.what = url.path
            if gog.down:
                return self.say(503)
            if path == "/products/%d/os/windows/builds" % GAME:
                return self.say(200, json.dumps({"items": [{"link": self.base() + "/build.json"}]}))
            if path == "/build.json":
                return self.say(200, json.dumps({"clientId": CLIENT, "clientSecret": KEY}))
            if path == "/token" and q.get("client_id") == CLIENT:
                self.what += " for the cloud"
                who = gog.refresh.get(q.get("refresh_token"))
                if not who or q.get("client_secret") != KEY or q.get("without_new_session") != "1":
                    return self.say(400, '{"error":"invalid_grant"}')
                gog.n += 1
                one = "made-up-pass-%d" % gog.n
                gog.passes[one] = who
                return self.say(200, json.dumps({"access_token": one, "refresh_token": "made-up-other", "expires_in": 3600, "user_id": gog.users(who)}))
            if path.startswith("/v1/"):
                return self.cloud()
            super().do_GET()

        def do_PUT(self):
            self.what = urlparse(self.path).path
            self.cloud()

        def do_DELETE(self):
            self.do_PUT()

        def cloud(self):
            body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
            who = gog.passes.get((self.headers.get("Authorization") or "").replace("Bearer ", ""))
            parts = [unquote(p) for p in self.what.strip("/").split("/", 3)]
            if gog.down:
                return self.say(503)
            if not who or parts[1:3] != [gog.users(who), CLIENT]:
                return self.say(401)
            mine = gog.folder(who)
            if len(parts) == 3:
                time.sleep(gog.slow)
                return self.say(200, json.dumps([{"name": "saves/" + n, "hash": h, "last_modified": at, "bytes": len(b)} for n, (b, h, at) in mine.items()]))
            name = parts[3][len("saves/"):]
            if self.command == "PUT":
                if gog.full:
                    return self.say(507)
                if hashlib.md5(body).hexdigest() != self.headers.get("Etag"):
                    return self.say(400)
                mine[name] = (body, self.headers["Etag"], self.headers.get("X-Object-Meta-LocalLastModified"))
                return self.say(201)
            if name not in mine:
                return self.say(404)
            if self.command == "DELETE":
                del mine[name]
                return self.say(204)
            b, h, at = mine[name]
            self.say(200, b, "application/octet-stream", X_Object_Meta_LocalLastModified=at)

    return Handler


def serve(gog):
    server = fakegog.ThreadingHTTPServer(("0.0.0.0", PORT), handler(gog))
    server.daemon_threads = True
    fakegog.threading.Thread(target=server.serve_forever, daemon=True).start()
    return server
