"""A stand-in for Personal Media Server, for developing and testing the Android app without touching a real server.

It follows docs/API.md of the real server for the catalogue and playback (Direct Play, HLS, progress) with a generated catalogue.
Sign-in follows docs/CLIENT-CONTRACT-V2.md of the Android client, which is PROVISIONAL: the real server had no mobile-contract-v2 when
this was written. This file is therefore a MOCK of a proposal, not evidence that any real server implements it.

Accounts (per instance): member demo@example.test (member, signs in by email code only), administrator admin@example.test
(user "admin" / password "admin", or an email code). Codes never leave this process: GET /_mock/mail lists them (test capture only).
The reCAPTCHA step is replaced by a test page (GET /captcha/<tx>) that a script or a person can pass; no real Google keys are involved.

    python tools/mock-server/mock_pms.py --port 8099 --instance mock-A --name "Mock A"
    python tools/mock-server/mock_pms.py --port 8098 --instance mock-B --name "Mock B" --grants limited --offset 5

Two instances give the same email, overlapping numeric ids (1, 5001, ...), different titles, posters, grants and progress.
Admin switches: /_mock/revoke (confirmed revocation of every session), /_mock/expire (access tokens stop working, refresh still works),
/_mock/suspend?on=1|0, /_mock/grants?mode=all|limited, /_mock/empty?on=1|0, /_mock/reset, /_mock/down?on=1|0,
/_mock/slow?start=MS&stream=MS, /_mock/mail, /_mock/captcha-pass?tx=ID, /_mock/invite?kind=named|shareable&email=..., /_mock/log, /_mock/state.
Never use real media or accounts here.
"""
import argparse, base64, hashlib, json, os, random, re, subprocess, sys, threading, time, uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse, parse_qs

ROOT = Path(__file__).resolve().parent
MEDIA = ROOT / "media"
CFG = {"instance": "mock-A", "name": "Mock A", "grants": "all", "offset": 0, "resend": 60, "access_ttl": 900, "code_ttl": 900, "port": 8099}
STATE = {"tokens": {}, "tx": {}, "codes": {}, "mail": [], "invites": {}, "refresh": {}, "devices": {}, "suspended": False, "next_device": 10, "pairs": {}, "progress": {}, "watched": set(), "sessions": {}, "empty": False, "down": False, "slow_stream_ms": 0, "slow_start_ms": 0, "report_log": []}
LOCK = threading.Lock()

WORDS_A = ["Ember", "Silent", "Crimson", "Northern", "Paper", "Glass", "Hollow", "Velvet", "Iron", "Midnight", "Golden", "Winter", "Lost", "Electric", "Quiet", "Savage"]
WORDS_B = ["Coast", "Garden", "Signal", "Harbor", "Orchard", "Frontier", "Echo", "Lantern", "Kingdom", "Highway", "Machine", "Library", "Voyage", "Season", "Station", "Horizon"]
N_MOVIES, N_SHOWS = 3000, 600


def name_of(i): return f"{WORDS_A[(i + CFG['offset']) % 16]} {WORDS_B[((i + CFG['offset']) // 16) % 16]} {i}"
def year_of(i): return 1980 + (i * 7) % 45


def kind_of(i):
    if 1 <= i <= N_MOVIES: return "movie"
    if 5001 <= i <= 5000 + N_SHOWS: return "show"
    if 100000 <= i < 200000: return "season"
    if i >= 200000: return "episode"
    return None


def season_ids(show): return [100000 + (show - 5000) * 10 + s for s in (1, 2, 3)]
def episode_ids(season):
    show = 5000 + (season - 100000) // 10; s = (season - 100000) % 10
    return [200000 + (show - 5000) * 100 + s * 10 + e for e in range(1, 9)]
def ep_parts(ep): n = ep - 200000; return 5000 + n // 100, (n % 100) // 10, n % 10


def sign(path): return "/artwork/" + hashlib.sha1((CFG["instance"] + path).encode()).hexdigest()[:8] + "~" + CFG["instance"] + "_" + path.replace("/", "_")
def poster(i): return sign(f"poster_{i}")
def backdrop(i): return sign(f"backdrop_{i}")
def file_id(t): return t * 10 + 1
def title_of_file(f): return f // 10


def granted(t):
    """Effective access of the signed-in member: all, or a restricted set (some films, a few series, never an episode's parent by inference)."""
    if CFG["grants"] == "all": return True
    k = kind_of(t)
    if k == "movie": return t % 2 == 0 and t <= 200
    if k == "show": return t <= 5010
    if k == "season": return granted(5000 + (t - 100000) // 10)
    if k == "episode": return granted(ep_parts(t)[0])
    return False


def visible(ids): return [i for i in ids if granted(i)]


def pstate(pid, t):
    p = STATE["progress"].get((pid, t))
    if (pid, t) in STATE["watched"]: return "watched", 0
    if p and p > 5000: return "partial", p
    return "unwatched", 0


def card(pid, i):
    k = kind_of(i)
    st, pos = pstate(pid, i)
    dur = 120000
    c = {"id": i, "kind": k, "name": name_of(i if k != "episode" else ep_parts(i)[0]) if k != "episode" else f"Episode {ep_parts(i)[2]}", "year": year_of(i), "poster": poster(i if k != "episode" else ep_parts(i)[0]),
         "state": st, "percent": int(pos * 100 / dur) if st == "partial" else (100 if st == "watched" else 0), "position_ms": pos, "duration_ms": dur,
         "remaining_episodes": 24 if k == "show" else None, "resolution": None, "media_file_id": None, "season_number": None, "episode_number": None, "show_id": None}
    if k == "episode":
        sh, s, e = ep_parts(i); c.update(season_number=s, episode_number=e, show_id=sh, name=name_of(sh) + f" — Episode {e}", media_file_id=file_id(i))
    return c


def files_for(i):
    return [{"id": file_id(i), "name": f"{name_of(i)}.mkv", "status": "present", "duration_ms": 120000, "part": 1, "version": None,
             "video": {"codec": "h264", "width": 1280, "height": 720, "hdr_format": None},
             "audio": [{"index": 1, "codec": "aac", "channels": 2, "language": "en", "label": None, "default": True},
                       {"index": 2, "codec": "aac", "channels": 2, "language": "ro", "label": None, "default": False}],
             "subtitles": [{"id": 1, "language": "en", "forced": False, "sdh": False, "format": "srt"},
                           {"id": 2, "language": "ro", "forced": False, "sdh": False, "format": "srt"},
                           {"id": 3, "language": "fr", "forced": False, "sdh": False, "format": "pgs"}]}]


def details(pid, i):
    k = kind_of(i); st, pos = pstate(pid, i)
    base = {"id": i, "kind": k, "enabled": True, "favorite": False, "watchlist": False, "genres": [{"id": 1, "name": "Drama"}, {"id": 2, "name": "Sci-Fi"}],
            "cast": [{"name": "Ana Popescu", "character": "Mara"}, {"name": "Ion Vasile", "character": "Dan"}], "directors": ["Elena Marin"], "rating": 7.4, "content_rating": "PG-13"}
    if k == "movie":
        base.update(name=name_of(i), original_name=name_of(i), year=year_of(i), release_date=f"{year_of(i)}-05-01", overview="A generated film used only to test the Android client. " * 3, duration_ms=120000, resolution="720p",
                    poster=poster(i), backdrop=backdrop(i), state={"state": st, "position_ms": pos, "duration_ms": 120000, "media_file_id": file_id(i), "play_count": 0, "last_played_at": None}, files=files_for(i))
    elif k == "show":
        s_st = "partial" if any(pstate(pid, e)[0] != "unwatched" for s in season_ids(i) for e in episode_ids(s)[:8]) else "unwatched"
        up = None
        for s in season_ids(i):
            for e in episode_ids(s):
                es, ep = pstate(pid, e)
                if es != "watched":
                    up = {"title": {"id": e, "kind": "episode", "name": f"Episode {ep_parts(e)[2]}", "year": None, "season_number": ep_parts(e)[1], "episode_number": ep_parts(e)[2], "show": {"id": i, "name": name_of(i), "year": year_of(i)}},
                          "media_file_id": file_id(e), "position_ms": ep, "kind": "resume" if es == "partial" else ("start" if s == season_ids(i)[0] and ep_parts(e)[2] == 1 else "next")}
                    break
            if up: break
        base.update(name=name_of(i), original_name=name_of(i), year=year_of(i), release_date=None, overview="A generated series. " * 6, poster=poster(i), backdrop=backdrop(i),
                    state={"state": s_st, "episodes": 24, "watched": 0, "partial": 0}, up_next=up)
    elif k == "episode":
        sh, s, e = ep_parts(i)
        base.update(name=f"Episode {e}", season_number=s, episode_number=e, show={"id": sh, "name": name_of(sh), "year": year_of(sh)}, overview="Generated episode.", release_date=None, duration_ms=120000, still=sign(f"still_{i}"),
                    state={"state": st, "position_ms": pos, "duration_ms": 120000, "media_file_id": file_id(i), "play_count": 0, "last_played_at": None}, files=files_for(i))
    else:
        base.update(season_number=(i - 100000) % 10, show={"id": 5000 + (i - 100000) // 10, "name": "x", "year": None}, state={"state": "unwatched", "episodes": 8, "watched": 0, "partial": 0})
    return base


def page(items, q):
    pg = int(q.get("page", ["1"])[0]); per = min(int(q.get("per_page", ["50"])[0]), 200)
    return {"data": items[(pg - 1) * per: pg * per], "meta": {"page": pg, "per_page": per, "total": len(items)}}


def ensure_media():
    MEDIA.mkdir(exist_ok=True)
    mp4, hls = MEDIA / "test.mp4", MEDIA / "hls" / "index.m3u8"
    import imageio_ffmpeg
    ff = imageio_ffmpeg.get_ffmpeg_exe()
    if not mp4.exists():
        subprocess.run([ff, "-y", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=25", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "120", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p",
                        "-g", "50", "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", str(mp4)], check=True, capture_output=True)
    if not hls.exists():
        (MEDIA / "hls").mkdir(exist_ok=True)
        # Run inside the folder: ffmpeg resolves the init segment name against the working directory.
        subprocess.run([ff, "-y", "-i", str(mp4), "-c", "copy", "-f", "hls", "-hls_time", "6", "-hls_playlist_type", "vod", "-hls_segment_type", "fmp4",
                        "-hls_fmp4_init_filename", "init.mp4", "-hls_segment_filename", "seg%03d.m4s", "index.m3u8"], check=True, capture_output=True, cwd=str(MEDIA / "hls"))


def render_png(text, w, h, seed):
    from PIL import Image, ImageDraw, ImageFont
    import io
    hue = int(hashlib.md5((str(seed) + text).encode()).hexdigest()[:2], 16)
    img = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / h
        d.line([(0, y), (w, y)], fill=(int(40 + hue * 0.3 + 40 * t), int(50 + 60 * (1 - t)), int(90 + (255 - hue) * 0.2)))
    try: f = ImageFont.truetype("C:/Windows/Fonts/bahnschrift.ttf", max(18, w // 9))
    except OSError: f = ImageFont.load_default()
    words = text.replace("poster_", "").replace("backdrop_", "").replace("still_", "")
    d.text((w // 12, h // 3), name_of(int(words)) if words.isdigit() and int(words) < 200000 else words, font=f, fill=(255, 255, 255))
    b = io.BytesIO(); img.save(b, "PNG"); return b.getvalue()


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, fmt, *a): sys.stderr.write("%s %s\n" % (getattr(self, "command", "?"), getattr(self, "path", "?")))

    def send_json(self, code, obj, headers=None):
        b = json.dumps(obj).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b)))
        for k, v in (headers or {}).items(): self.send_header(k, v)
        self.end_headers(); self.wfile.write(b)

    def problem(self, code, name, detail="", headers=None):
        self.send_json(code, {"type": "about:blank", "title": name, "status": code, "code": name, "detail": detail or name, "errors": {}}, headers)

    def body(self):
        return self._body

    def _read_body(self):
        n = int(self.headers.get("Content-Length") or 0)
        try: self._body = json.loads(self.rfile.read(n) or b"{}") if n else {}
        except Exception: self._body = {}

    def auth(self):
        a = self.headers.get("Authorization", "")
        if a.startswith("Bearer "):
            t = STATE["tokens"].get(a[7:])
            d = STATE["devices"].get(t["device"]) if t else None
            if t and d and d["alive"] and t["exp"] > time.time() and not STATE["suspended"]:
                d["last"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
                return {"token": t["token"], "acct": d["acct"], "device": d, "name": d["name"], "platform": d["platform"], "scope": d["scope"]}
        return None

    def raw(self, code, data, ctype, extra=None):
        self.send_response(code); self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(data)))
        for k, v in (extra or {}).items(): self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD": self.wfile.write(data)

    def serve_file(self, path, ctype):
        size = path.stat().st_size; rng = self.headers.get("Range"); start, end = 0, size - 1; code = 200
        if rng:
            m = re.match(r"bytes=(\d*)-(\d*)", rng)
            if m:
                if m.group(1): start = int(m.group(1))
                if m.group(2): end = min(int(m.group(2)), size - 1)
                code = 206
        with open(path, "rb") as f:
            f.seek(start); data = f.read(end - start + 1)
        extra = {"Accept-Ranges": "bytes"}
        if code == 206: extra["Content-Range"] = f"bytes {start}-{end}/{size}"
        self.raw(code, data, ctype, extra)

    def do_HEAD(self): self.do_GET()
    def do_OPTIONS(self): self.send_response(204); self.send_header("Content-Length", "0"); self.end_headers()
    def do_PUT(self): self.route()
    def do_DELETE(self): self.route()
    def do_POST(self): self.route()
    def do_GET(self): self.route()

    def route(self):
        self._read_body()
        u = urlparse(self.path); p = u.path; q = parse_qs(u.query); m = self.command
        if p.startswith("/_mock/"):
            with LOCK:
                if p.endswith("revoke"):
                    STATE["tokens"].clear(); STATE["refresh"].clear()
                    for d in STATE["devices"].values(): d["alive"] = False
                elif p.endswith("empty"): STATE["empty"] = q.get("on", ["1"])[0] == "1"
                elif p.endswith("down"): STATE["down"] = q.get("on", ["1"])[0] == "1"
                elif p.endswith("slow"): STATE["slow_stream_ms"] = int(q.get("stream", ["0"])[0]); STATE["slow_start_ms"] = int(q.get("start", ["0"])[0])
                elif p.endswith("reset"): STATE.update(progress={}, watched=set(), sessions={}, report_log=[])
                elif p.endswith("log"): return self.send_json(200, STATE["report_log"][-50:])
                elif p.endswith("expire"):
                    for t in STATE["tokens"].values(): t["exp"] = 0
                elif p.endswith("suspend"): STATE["suspended"] = q.get("on", ["1"])[0] == "1"
                elif p.endswith("grants"): CFG["grants"] = q.get("mode", ["all"])[0]
                elif p.endswith("mail"): return self.send_json(200, [x for x in STATE["mail"] if not q.get("to") or x["to"] == q["to"][0]])
                elif p.endswith("captcha-pass"):
                    t = STATE["tx"].get(q.get("tx", [""])[0])
                    if t: t["passed"] = True
                elif p.endswith("invite"):
                    tok = base64.urlsafe_b64encode(os.urandom(18)).decode().rstrip("=")
                    STATE["invites"][tok] = {"kind": q.get("kind", ["named"])[0], "email": (q.get("email", [""])[0]).lower(), "state": "valid", "exp": time.time() + int(q.get("ttl", ["86400"])[0])}
                    return self.send_json(200, {"token": tok, "link": f"http://{self.headers.get('Host')}/invite/{tok}"})
                elif p.endswith("state"): return self.send_json(200, {"instance": CFG["instance"], "grants": CFG["grants"], "devices": [d for d in STATE["devices"].values()], "progress": {f"{a}:{t}": v for (a, t), v in STATE["progress"].items()}})
            return self.send_json(200, {"ok": True})
        if STATE["down"] and not p.startswith("/_mock"):
            self.close_connection = True; return
        try:
            mm = re.fullmatch(r"/captcha/(\w+)(/pass)?", p)
            if mm:
                t = STATE["tx"].get(mm.group(1))
                if not t: return self.raw(404, b"unknown or expired", "text/plain")
                if mm.group(2) and m == "POST": t["passed"] = True
                html = ("<!doctype html><meta name=viewport content='width=device-width'><title>Test challenge</title><body style='font-family:sans-serif;padding:2em'>"
                        "<h2>Test challenge (mock, not Google reCAPTCHA)</h2>" + ("<p>Passed. Return to the app.</p>" if t["passed"] else
                        f"<form method=post action='/captcha/{mm.group(1)}/pass'><button style='font-size:1.4em;padding:.6em 1em'>I am not a robot</button></form>") + "</body>")
                return self.raw(200, html.encode(), "text/html; charset=utf-8")
            if p.startswith("/artwork/"): return self.artwork(p)
            if p.startswith("/stream/"): return self.stream(p, m)
            self.api(p, m, q)
        except (BrokenPipeError, ConnectionResetError): pass

    def artwork(self, p):
        key = p.split("~", 1)[1] if "~" in p else p
        tag = key.split("_", 1)[0] if key.startswith("mock") else ""
        key = key[len(tag) + 1:] if tag else key
        w, h = (900, 506) if key.startswith(("backdrop", "still")) else (300, 450)
        if key.startswith("still"): w, h = (400, 225)
        self.raw(200, render_png(key, w, h, tag), "image/png", {"Cache-Control": "private, max-age=86400"})

    def stream(self, p, m):
        parts = p.split("/"); tok = parts[2]; s = STATE["sessions"].get(tok)
        if not s: return self.problem(404, "not_found")
        rest = "/".join(parts[3:])
        if not granted(s["title"]): return self.problem(403, "access_revoked", "This title is no longer shared with this account")
        if STATE["slow_stream_ms"] and not rest.endswith("progress"): time.sleep(STATE["slow_stream_ms"] / 1000)
        if rest == "file": return self.serve_file(MEDIA / "test.mp4", "video/mp4")
        if rest.startswith("hls/"):
            name = rest[4:]; f = MEDIA / "hls" / name
            if not f.exists(): return self.problem(404, "not_found")
            return self.serve_file(f, "application/vnd.apple.mpegurl" if name.endswith(".m3u8") else "video/mp4")
        if rest.startswith("subtitles/"):
            off = int(q_get(self.path, "offset_ms") or 0)
            cues = ["WEBVTT", ""]
            for i in range(24):
                a = i * 5000 - off; b = a + 3500
                if b <= 0: continue
                a = max(a, 0); cues += [f"{fmt(a)} --> {fmt(b)}", f"Subtitle line {i + 1} ({parts[-1].split('.')[0]})", ""]
            return self.raw(200, "\n".join(cues).encode(), "text/vtt")
        if rest == "progress" and m == "POST":
            b = self.body()
            with LOCK:
                STATE["progress"][(s["profile"], s["title"])] = int(b.get("position_ms", 0))
                STATE["report_log"].append({"title": s["title"], "profile": s["profile"], "position_ms": b.get("position_ms"), "state": b.get("state"), "release": b.get("release", False)})
                if b.get("state") == "ended": STATE["watched"].add((s["profile"], s["title"]))
                if b.get("release"): STATE["sessions"].pop(tok, None)
            return self.raw(204, b"", "text/plain")
        self.problem(404, "not_found")

    def api(self, p, m, q):
        if p == "/api/v1/server":
            return self.send_json(200, {"product": "pms", "api": 1, "name": CFG["name"], "mobile_contract": {
                "revision": 2, "instance_id": CFG["instance"], "api_revision": 2, "login_methods": ["email_code", "admin_password", "admin_email_code", "tv_pairing"],
                "captcha": {"provider": "recaptcha", "mode": "browser"}}})
        if p.startswith("/api/v1/mobile/") and self.mobile(p, m, q): return
        if p == "/api/v1/devices/pair" and m == "POST":
            b = self.body(); dc = uuid.uuid4().hex; code = "".join(ch for ch in uuid.uuid4().hex.upper() if ch in "BCDFGHJKLMNPQRSTVWXZ23456789")[:8].ljust(8, "B")
            with LOCK: STATE["pairs"][dc] = {"polls": 0, "name": b.get("name", "TV"), "created": time.time()}
            host = self.headers.get("Host", "localhost")
            return self.send_json(201, {"device_code": dc, "user_code": f"{code[:4]}-{code[4:]}", "verification_url": f"http://{host}/pair", "expires_in": 600, "interval": 5})
        if p == "/api/v1/devices/pair/token" and m == "POST":
            dc = self.body().get("device_code"); pr = STATE["pairs"].get(dc)
            if not pr or time.time() - pr["created"] > 600: return self.problem(410, "expired")
            pr["polls"] += 1
            if pr["polls"] < 3: return self.send_json(202, {"status": "authorization_pending"})
            STATE["pairs"].pop(dc); return self.send_json(200, self.grant(1, pr["name"], "google_tv", "view"), {"Cache-Control": "no-store"})
        acct = self.auth()
        if not acct: return self.problem(401, "unauthenticated")
        pid = acct["acct"]
        if p == "/api/v1/me":
            a = account_of(pid)
            return self.send_json(200, {"account": acct_json(a), "identity": identity_json(a), "device": {"id": acct["device"]["id"], "name": acct["name"], "platform": acct["platform"], "scope": acct["scope"]},
                                        "permissions": {"max_streams": 2, "max_height": 1080, "allow_transcode": True, "allow_download": False, "all_libraries": CFG["grants"] == "all"}})
        empty = STATE["empty"]
        if p == "/api/v1/home":
            if empty: return self.send_json(200, {"featured": None, "continue": [], "recent": []})
            cont = sorted([t for (pp, t), v in STATE["progress"].items() if pp == pid and kind_of(t) in ("movie", "episode") and granted(t) and pstate(pid, t)[0] == "partial"], key=lambda t: -t)[:20]
            recent = [card(pid, i) for i in visible(range(N_MOVIES, 0, -1))[:20]]
            cc = [card(pid, t) for t in cont]
            feat = cc[0] if cc else (recent[0] if recent else None)
            if feat is None: return self.send_json(200, {"featured": None, "continue": [], "recent": []})
            return self.send_json(200, {"featured": {"title": feat, "media_file_id": file_id(feat["id"]), "backdrop": backdrop(feat["id"] if feat["kind"] != "episode" else feat["show_id"]), "overview": "A generated film used only to test the Android client."}, "continue": cc, "recent": recent})
        if p == "/api/v1/libraries": return self.send_json(200, {"data": [], "meta": {"page": 1, "per_page": 50, "total": 0}})
        if p == "/api/v1/titles" and "/" not in p[len("/api/v1/titles"):]:
            if empty: return self.send_json(200, page([], q))
            kind = q.get("kind", [""])[0]
            ids = visible(list(range(1, N_MOVIES + 1)) if kind == "movie" else list(range(5001, 5001 + N_SHOWS)))
            sort = q.get("sort", ["name"])[0]
            ids.sort(key=(lambda i: name_of(i).lower()) if sort == "name" else (lambda i: i))
            if q.get("reverse", ["0"])[0] == "1": ids.reverse()
            st = q.get("state", [None])[0]
            items = [card(pid, i) for i in ids]
            if st: items = [c for c in items if c["state"] == st]
            return self.send_json(200, page(items, q))
        if p == "/api/v1/search":
            s = q.get("q", [""])[0].lower()
            if len(s) < 2 or empty: return self.send_json(200, {"collections": [], "movies": [], "shows": [], "episodes": [], "people": []})
            mv = [card(pid, i) for i in visible(range(1, N_MOVIES + 1)) if s in name_of(i).lower()][:30]
            sh = [card(pid, i) for i in visible(range(5001, 5001 + N_SHOWS)) if s in name_of(i).lower()][:30]
            return self.send_json(200, {"collections": [], "movies": mv, "shows": sh, "episodes": [], "people": [{"name": "Ana Popescu", "titles": [{"id": 12, "kind": "movie", "name": name_of(12), "year": year_of(12), "season_number": None, "episode_number": None, "show": None}]}] if "ana" in s else []})
        mm = re.fullmatch(r"/api/v1/titles/(\d+)", p)
        if mm:
            i = int(mm.group(1))
            return self.send_json(200, details(pid, i)) if kind_of(i) and granted(i) else self.problem(404, "not_found")
        mm = re.fullmatch(r"/api/v1/titles/(\d+)/children", p)
        if mm:
            i = int(mm.group(1)); k = kind_of(i)
            if not granted(i): return self.problem(404, "not_found")
            if k == "show": return self.send_json(200, page([{"id": s, "kind": "season", "season_number": (s - 100000) % 10, "state": "unwatched", "episodes": 8, "watched": 0, "partial": 0} for s in season_ids(i)], q))
            if k == "season":
                out = []
                for e in episode_ids(i):
                    st, pos = pstate(pid, e); sh, s, n = ep_parts(e)
                    out.append({"id": e, "kind": "episode", "name": f"Episode {n}", "season_number": s, "episode_number": n, "overview": "Generated episode.", "duration_ms": 120000, "still": sign(f"still_{e}"), "state": st, "position_ms": pos, "media_file_id": file_id(e)})
                return self.send_json(200, page(out, q))
            return self.send_json(200, page([], q))
        mm = re.fullmatch(r"/api/v1/titles/(\d+)/state", p)
        if mm:
            i = int(mm.group(1)); st, pos = pstate(pid, i)
            return self.send_json(200, {"title_id": i, "state": st, "position_ms": pos, "duration_ms": 120000, "media_file_id": file_id(i), "play_count": 0, "last_played_at": None})
        mm = re.fullmatch(r"/api/v1/titles/(\d+)/next", p)
        if mm:
            i = int(mm.group(1))
            if kind_of(i) != "episode": return self.send_json(200, {"data": None, "autoplay": True})
            sh, s, e = ep_parts(i)
            if e >= 8: return self.send_json(200, {"data": None, "autoplay": True})
            n = i + 1
            return self.send_json(200, {"data": {"title": {"id": n, "kind": "episode", "name": f"Episode {e + 1}", "year": None, "season_number": s, "episode_number": e + 1, "show": {"id": sh, "name": name_of(sh), "year": None}}, "media_file_id": file_id(n), "position_ms": 0, "duration_ms": 120000}, "autoplay": True})
        mm = re.fullmatch(r"/api/v1/titles/(\d+)/(watched|continue)", p)
        if mm:
            i = int(mm.group(1))
            with LOCK:
                if mm.group(2) == "watched":
                    (STATE["watched"].add if m == "PUT" else STATE["watched"].discard)((pid, i))
                    if m == "DELETE": STATE["progress"].pop((pid, i), None)
                else: STATE["progress"].pop((pid, i), None)
            return self.raw(204, b"", "text/plain")
        if p == "/api/v1/playback" and m == "POST":
            if STATE["slow_start_ms"]: time.sleep(STATE["slow_start_ms"] / 1000)
            b = self.body(); f = int(b.get("media_file_id", 0)); t = title_of_file(f)
            if not kind_of(t): return self.problem(404, "not_found")
            if not granted(t): return self.problem(403, "access_revoked", "This title is not shared with this account")
            tok = "pmsg_" + uuid.uuid4().hex; sid = str(uuid.uuid4())
            hls = (t % 7 == 0) or b.get("audio_stream_index") == 2 or not (b.get("capabilities") or {}).get("containers")
            if t % 13 == 0: return self.problem(422, "video_transcode_disabled", "needs video transcode")
            with LOCK: STATE["sessions"][tok] = {"id": sid, "profile": pid, "title": t}; STATE["sessions"][sid] = STATE["sessions"][tok]
            subs = [{"id": 1, "language": "en", "forced": False, "sdh": False, "format": "srt", "url": f"/stream/{tok}/subtitles/1.vtt", "burn_in": False, "selected": False},
                    {"id": 2, "language": "ro", "forced": False, "sdh": False, "format": "srt", "url": f"/stream/{tok}/subtitles/2.vtt", "burn_in": False, "selected": False},
                    {"id": 3, "language": "fr", "forced": False, "sdh": False, "format": "pgs", "url": None, "burn_in": False, "selected": False}]
            aud = [{"index": 1, "codec": "aac", "channels": 2, "language": "en", "label": None, "default": True, "selected": b.get("audio_stream_index") in (None, 1)},
                   {"index": 2, "codec": "aac", "channels": 2, "language": "ro", "label": None, "default": False, "selected": b.get("audio_stream_index") == 2}]
            return self.send_json(201, {"id": sid, "mode": "remux" if hls else "direct", "reasons": ["container_unsupported"] if hls else [], "url": f"/stream/{tok}/hls/index.m3u8" if hls else f"/stream/{tok}/file",
                                        "content_type": "application/vnd.apple.mpegurl" if hls else "video/mp4", "start_offset_ms": b.get("start_ms", 0), "duration_ms": 120000, "audio_tracks": aud, "subtitles": subs,
                                        "expires_at": "2099-01-01T00:00:00Z"}, {"Cache-Control": "no-store"})
        mm = re.fullmatch(r"/api/v1/playback/([0-9a-f-]+)(/seek)?", p)
        if mm:
            if m == "DELETE": STATE["sessions"].pop(mm.group(1), None); return self.raw(204, b"", "text/plain")
            return self.send_json(200, {"id": mm.group(1), "media_file_id": 0, "target": "browser", "mode": "remux", "status": "active", "start_offset_ms": 0, "actual_offset_ms": 0, "error": None, "expires_at": "2099-01-01T00:00:00Z"})
        self.problem(404, "not_found")

    def grant(self, acct_id, name, platform, scope="full"):
        """A new device session: short access token, rotating refresh token."""
        a = account_of(acct_id); now = time.time()
        with LOCK:
            did = STATE["next_device"]; STATE["next_device"] += 1
            d = {"id": did, "name": name, "platform": platform, "scope": scope, "acct": acct_id, "alive": True, "last": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "created_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())}
            STATE["devices"][did] = d
            tok, rt = "acc_" + uuid.uuid4().hex, "ref_" + uuid.uuid4().hex
            STATE["tokens"][tok] = {"token": tok, "device": did, "exp": now + CFG["access_ttl"]}
            STATE["refresh"][rt] = {"device": did, "used": False}
        return {"access_token": tok, "expires_in": CFG["access_ttl"], "refresh_token": rt, "account": acct_json(a), "identity": identity_json(a),
                "device": {"id": did, "name": name, "platform": platform, "scope": scope}, "instance_id": CFG["instance"]}

    def tx_ok(self, b, need_pass=True):
        t = STATE["tx"].get(b.get("transaction_id"))
        if not t or time.time() - t["created"] > 600: self.problem(410, "transaction_expired"); return None
        if need_pass and not t["passed"]: self.problem(403, "captcha_required"); return None
        return t

    def pkce_ok(self, t, verifier):
        d = base64.urlsafe_b64encode(hashlib.sha256((verifier or "").encode()).digest()).decode().rstrip("=")
        if d != t["challenge"]: self.problem(400, "pkce_mismatch"); return False
        return True

    def mobile(self, p, m, q):
        """Client contract v2 (PROVISIONAL). Returns True when it answered."""
        b = self.body()
        if p == "/api/v1/mobile/transactions" and m == "POST":
            tx = uuid.uuid4().hex[:20]
            STATE["tx"][tx] = {"challenge": b.get("code_challenge"), "state": b.get("state"), "passed": False, "created": time.time()}
            self.send_json(201, {"transaction_id": tx, "captcha_url": f"http://{self.headers.get('Host')}/captcha/{tx}", "interval": 2, "expires_in": 600}); return True
        mm = re.fullmatch(r"/api/v1/mobile/transactions/(\w+)", p)
        if mm and m == "GET":
            t = STATE["tx"].get(mm.group(1))
            if not t or time.time() - t["created"] > 600: self.send_json(200, {"status": "expired"}); return True
            if q.get("state", [""])[0] != t["state"]: self.problem(403, "state_mismatch"); return True
            self.send_json(200, {"status": "captcha_passed" if t["passed"] else "pending"}); return True
        mm = re.fullmatch(r"/api/v1/mobile/invitations/([\w-]+)", p)
        if mm and m == "GET":
            inv = STATE["invites"].get(mm.group(1))
            if not inv: self.problem(404, "invitation_invalid"); return True
            st = "expired" if time.time() > inv["exp"] else inv["state"]
            self.send_json(200, {"kind": inv["kind"], "state": st, "server_name": CFG["name"], "instance_id": CFG["instance"], "email_hint": mask(inv["email"]) if inv["email"] else None}); return True
        if p == "/api/v1/mobile/auth/code" and m == "POST":
            t = self.tx_ok(b)
            if t is None: return True
            em = str(b.get("email", "")).strip().lower(); now = time.time()
            prev = STATE["codes"].get(em)
            if prev and now - prev["issued"] < CFG["resend"]:
                self.problem(429, "resend_too_soon", headers={"Retry-After": str(int(CFG["resend"] - (now - prev["issued"])) + 1)}); return True
            known = em in ACCOUNTS
            inv = STATE["invites"].get(b.get("invitation") or "")
            if inv:
                if time.time() > inv["exp"]: self.problem(410, "invitation_expired"); return True
                if inv["state"] != "valid": self.problem(409, "invitation_used"); return True
                known = known or inv["kind"] == "shareable" or inv["email"] == em
            elif b.get("invitation"): self.problem(404, "invitation_invalid"); return True
            # The answer is the same for every address, known or not, administrator or not; only the mail differs.
            if known:
                code = f"{random.randint(0, 999999):06d}"
                STATE["codes"][em] = {"code": code, "issued": now, "exp": now + CFG["code_ttl"], "guesses": 0, "used": False}
                STATE["mail"].append({"to": em, "code": code, "ts": now})
            else: STATE["codes"][em] = {"dummy": True, "issued": now}
            self.send_json(202, {"masked_destination": mask(em), "expires_in": CFG["code_ttl"], "resend_after": CFG["resend"]}); return True
        if p == "/api/v1/mobile/auth/verify" and m == "POST":
            t = self.tx_ok(b)
            if t is None or not self.pkce_ok(t, b.get("code_verifier")): return True
            em = str(b.get("email", "")).strip().lower(); c = STATE["codes"].get(em)
            if not c or c.get("dummy") or c["used"]: self.problem(422, "code_invalid"); return True
            if time.time() > c["exp"]: self.problem(410, "code_expired"); return True
            if c["guesses"] >= 5: self.problem(423, "code_locked"); return True
            if str(b.get("code", "")) != c["code"]:
                c["guesses"] += 1
                if c["guesses"] >= 5: self.problem(423, "code_locked")
                else: self.problem(422, "code_invalid", f"{5 - c['guesses']} attempts left")
                return True
            inv = STATE["invites"].get(b.get("invitation") or "")
            if em not in ACCOUNTS:
                if not inv or inv["state"] != "valid": self.problem(422, "code_invalid"); return True
                ACCOUNTS[em] = {"id": 100 + len(ACCOUNTS), "role": "member", "name": em.split("@")[0].title(), "username": em.split("@")[0]}
            if inv and inv["kind"] == "named": inv["state"] = "used"
            c["used"] = True
            if STATE["suspended"]: self.problem(403, "account_suspended"); return True
            self.send_json(200, self.grant(ACCOUNTS[em]["id"], t.get("name", "Phone"), "android"), {"Cache-Control": "no-store"}); return True
        if p == "/api/v1/mobile/auth/admin-password" and m == "POST":
            t = self.tx_ok(b)
            if t is None or not self.pkce_ok(t, b.get("code_verifier")): return True
            if b.get("username") != "admin" or b.get("password") != "admin": self.problem(401, "invalid_credentials"); return True
            self.send_json(200, self.grant(ACCOUNTS["admin@example.test"]["id"], "Phone", "android"), {"Cache-Control": "no-store"}); return True
        if p == "/api/v1/mobile/auth/refresh" and m == "POST":
            with LOCK:
                r = STATE["refresh"].get(b.get("refresh_token"))
                d = STATE["devices"].get(r["device"]) if r else None
                if not r or not d or not d["alive"]: pass
                elif STATE["suspended"]: self.problem(401, "account_suspended"); return True
                elif r["used"]:
                    d["alive"] = False; r = None   # a rotated token presented twice: the whole device session is revoked
                else:
                    r["used"] = True
                    tok, rt = "acc_" + uuid.uuid4().hex, "ref_" + uuid.uuid4().hex
                    STATE["tokens"][tok] = {"token": tok, "device": d["id"], "exp": time.time() + CFG["access_ttl"]}; STATE["refresh"][rt] = {"device": d["id"], "used": False}
                    a = account_of(d["acct"])
                    self.send_json(200, {"access_token": tok, "expires_in": CFG["access_ttl"], "refresh_token": rt, "account": acct_json(a), "identity": identity_json(a), "device": {"id": d["id"], "name": d["name"], "platform": d["platform"], "scope": d["scope"]}}, {"Cache-Control": "no-store"}); return True
            self.problem(401, "refresh_revoked"); return True
        if p == "/api/v1/mobile/auth/logout" and m == "POST":
            acct = self.auth(); r = STATE["refresh"].get(b.get("refresh_token") or "")
            d = acct["device"] if acct else (STATE["devices"].get(r["device"]) if r else None)
            if d is None: self.problem(401, "unauthenticated"); return True
            d["alive"] = False; self.raw(204, b"", "text/plain"); return True
        if p.startswith("/api/v1/mobile/devices"):
            acct = self.auth()
            if not acct: self.problem(401, "unauthenticated"); return True
            mine = [d for d in STATE["devices"].values() if d["acct"] == acct["acct"] and d["alive"]]
            if p == "/api/v1/mobile/devices" and m == "GET":
                self.send_json(200, {"data": [{"id": d["id"], "name": d["name"], "platform": d["platform"], "scope": d["scope"], "last_active_at": d["last"], "created_at": d["created_at"], "current": d["id"] == acct["device"]["id"]} for d in mine]}); return True
            if acct["scope"] == "view": self.problem(403, "forbidden", "A television session cannot revoke devices"); return True
            if p.endswith("revoke-others") and m == "POST":
                for d in mine:
                    if d["id"] != acct["device"]["id"]: d["alive"] = False
                self.raw(204, b"", "text/plain"); return True
            mm = re.fullmatch(r"/api/v1/mobile/devices/(\d+)", p)
            if mm and m == "DELETE":
                d = next((d for d in mine if d["id"] == int(mm.group(1))), None)
                if not d: self.problem(404, "not_found"); return True
                d["alive"] = False; self.raw(204, b"", "text/plain"); return True
        return False


ACCOUNTS = {
    "demo@example.test": {"id": 1, "role": "member", "name": "Anwar", "username": "demo"},
    "admin@example.test": {"id": 2, "role": "admin", "name": "Admin", "username": "admin"},
}


def account_of(i): return next(({**a, "email": e} for e, a in ACCOUNTS.items() if a["id"] == i), {"id": i, "role": "member", "name": "?", "username": "?", "email": None})
def acct_json(a): return {"id": a["id"], "username": a["username"], "role": a["role"], "email": a.get("email")}
def identity_json(a): return {"display_name": a["name"], "avatar": "fox", "locale": "en", "preferred_audio_lang": None, "preferred_subtitle_lang": "ro", "subtitle_mode": "off", "view_mode": "grid", "autoplay_next": True}
def mask(e): return (e[:1] + "***@" + e.split("@", 1)[1]) if "@" in e else "***"


def q_get(path, key): v = parse_qs(urlparse(path).query).get(key); return v[0] if v else None
def fmt(ms): s, ms = divmod(int(ms), 1000); m, s = divmod(s, 60); h, m = divmod(m, 60); return f"{h:02d}:{m:02d}:{s:02d}.{ms:03d}"


if __name__ == "__main__":
    ap = argparse.ArgumentParser(); ap.add_argument("--port", type=int, default=8099)
    ap.add_argument("--instance", default="mock-A"); ap.add_argument("--name", default="Mock A"); ap.add_argument("--grants", default="all", choices=["all", "limited"])
    ap.add_argument("--offset", type=int, default=0, help="shifts every title name, so two instances differ for the same numeric id")
    ap.add_argument("--resend", type=int, default=60); ap.add_argument("--access-ttl", type=int, default=900); ap.add_argument("--code-ttl", type=int, default=900)
    a = ap.parse_args()
    CFG.update(instance=a.instance, name=a.name, grants=a.grants, offset=a.offset, resend=a.resend, access_ttl=a.access_ttl, code_ttl=a.code_ttl, port=a.port)
    ensure_media()
    srv = ThreadingHTTPServer(("0.0.0.0", a.port), H)
    print(f"mock PMS {a.instance} on :{a.port}  (member demo@example.test by email code at /_mock/mail; admin / admin)", flush=True)
    srv.serve_forever()
