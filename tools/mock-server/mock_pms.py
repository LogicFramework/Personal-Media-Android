"""A stand-in for Personal Media Server, for developing and testing the Android app without touching a real server.

It follows docs/API.md of the real server (device sign-in, pairing, profiles with PIN, catalog, playback with Direct Play
and HLS, progress reports) with a generated catalogue large enough to show scrolling and paging problems.
Test accounts: user "demo", password "demo"; profiles "Anwar" (no PIN) and "Kids" (PIN 1234).

    python tools/mock-server/mock_pms.py --port 8099

Admin switches for scenarios: POST /_mock/revoke, /_mock/empty?on=1|0, /_mock/reset, /_mock/down?on=1|0, /_mock/slow?start=MS&stream=MS (delay the playback answer / stream data).
Never use real media or accounts here.
"""
import argparse, hashlib, json, os, re, subprocess, sys, threading, time, uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse, parse_qs

ROOT = Path(__file__).resolve().parent
MEDIA = ROOT / "media"
STATE = {"tokens": {}, "profile_of": {}, "pairs": {}, "progress": {}, "watched": set(), "sessions": {}, "empty": False, "down": False, "slow_stream_ms": 0, "slow_start_ms": 0, "report_log": []}
LOCK = threading.Lock()

WORDS_A = ["Ember", "Silent", "Crimson", "Northern", "Paper", "Glass", "Hollow", "Velvet", "Iron", "Midnight", "Golden", "Winter", "Lost", "Electric", "Quiet", "Savage"]
WORDS_B = ["Coast", "Garden", "Signal", "Harbor", "Orchard", "Frontier", "Echo", "Lantern", "Kingdom", "Highway", "Machine", "Library", "Voyage", "Season", "Station", "Horizon"]
N_MOVIES, N_SHOWS = 3000, 600


def name_of(i): return f"{WORDS_A[i % 16]} {WORDS_B[(i // 16) % 16]} {i}"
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


def sign(path): return "/artwork/" + hashlib.sha1(path.encode()).hexdigest()[:8] + "~" + path.replace("/", "_")
def poster(i): return sign(f"poster_{i}")
def backdrop(i): return sign(f"backdrop_{i}")
def file_id(t): return t * 10 + 1
def title_of_file(f): return f // 10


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
    hue = int(hashlib.md5(text.encode()).hexdigest()[:2], 16)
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
        if a.startswith("Bearer ") and a[7:] in STATE["tokens"]: return STATE["tokens"][a[7:]]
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
                if p.endswith("revoke"): STATE["tokens"].clear()
                elif p.endswith("empty"): STATE["empty"] = q.get("on", ["1"])[0] == "1"
                elif p.endswith("down"): STATE["down"] = q.get("on", ["1"])[0] == "1"
                elif p.endswith("slow"): STATE["slow_stream_ms"] = int(q.get("stream", ["0"])[0]); STATE["slow_start_ms"] = int(q.get("start", ["0"])[0])
                elif p.endswith("reset"): STATE.update(progress={}, watched=set(), sessions={}, report_log=[])
                elif p.endswith("log"): return self.send_json(200, STATE["report_log"][-50:])
            return self.send_json(200, {"ok": True})
        if STATE["down"] and not p.startswith("/_mock"):
            self.close_connection = True; return
        try:
            if p.startswith("/artwork/"): return self.artwork(p)
            if p.startswith("/stream/"): return self.stream(p, m)
            self.api(p, m, q)
        except (BrokenPipeError, ConnectionResetError): pass

    def artwork(self, p):
        key = p.split("~", 1)[1] if "~" in p else p
        w, h = (900, 506) if key.startswith(("backdrop", "still")) else (300, 450)
        if key.startswith("still"): w, h = (400, 225)
        self.raw(200, render_png(key.replace("_", "_", 1), w, h, 0), "image/png", {"Cache-Control": "private, max-age=86400"})

    def stream(self, p, m):
        parts = p.split("/"); tok = parts[2]; s = STATE["sessions"].get(tok)
        if not s: return self.problem(404, "not_found")
        rest = "/".join(parts[3:])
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
        if p == "/api/v1/server": return self.send_json(200, {"product": "pms", "api": 1})
        if p == "/api/v1/devices" and m == "POST":
            b = self.body()
            if b.get("username") != "demo" or b.get("password") != "demo": return self.problem(401, "invalid_credentials")
            return self.sign_in(b.get("name", "x"), b.get("platform", "android"))
        if p == "/api/v1/devices/pair" and m == "POST":
            b = self.body(); dc = uuid.uuid4().hex; code = "".join(ch for ch in uuid.uuid4().hex.upper() if ch in "BCDFGHJKLMNPQRSTVWXZ23456789")[:8].ljust(8, "B")
            with LOCK: STATE["pairs"][dc] = {"polls": 0, "name": b.get("name", "TV"), "created": time.time()}
            host = self.headers.get("Host", "localhost")
            return self.send_json(201, {"device_code": dc, "user_code": f"{code[:4]}-{code[4:]}", "verification_url": "http://localhost:8099/pair", "expires_in": 600, "interval": 5})
        if p == "/api/v1/devices/pair/token" and m == "POST":
            dc = self.body().get("device_code"); pr = STATE["pairs"].get(dc)
            if not pr or time.time() - pr["created"] > 600: return self.problem(410, "expired")
            pr["polls"] += 1
            if pr["polls"] < 3: return self.send_json(202, {"status": "authorization_pending"})
            STATE["pairs"].pop(dc); return self.sign_in(pr["name"], "google_tv", view=True)
        acct = self.auth()
        if not acct: return self.problem(401, "unauthenticated")
        pid = STATE["profile_of"].get(acct["token"])
        if p == "/api/v1/me": return self.send_json(200, {"account": {"id": 1, "username": "demo", "role": "member"}, "profile": PROFILES_BY_ID.get(pid), "device": {"id": 3, "name": acct["name"], "platform": acct["platform"], "scope": acct["scope"]}})
        if p == "/api/v1/auth/logout": STATE["tokens"].pop(acct["token"], None); return self.raw(204, b"", "text/plain")
        if p == "/api/v1/profiles": return self.send_json(200, {"data": list(PROFILES_BY_ID.values()), "meta": {"page": 1, "per_page": 50, "total": 2}})
        mm = re.fullmatch(r"/api/v1/profiles/(\d+)/select", p)
        if mm:
            prof = PROFILES_BY_ID.get(int(mm.group(1)))
            if not prof: return self.problem(404, "not_found")
            if prof["has_pin"] and self.body().get("pin") != "1234": return self.problem(403, "invalid_pin")
            STATE["profile_of"][acct["token"]] = prof["id"]; return self.send_json(200, prof)
        if pid is None: return self.problem(403, "profile_required")
        empty = STATE["empty"]
        if p == "/api/v1/home":
            if empty: return self.send_json(200, {"featured": None, "continue": [], "recent": []})
            cont = sorted([t for (pp, t), v in STATE["progress"].items() if pp == pid and kind_of(t) in ("movie", "episode") and pstate(pid, t)[0] == "partial"], key=lambda t: -t)[:20]
            recent = [card(pid, i) for i in range(N_MOVIES, N_MOVIES - 20, -1)]
            cc = [card(pid, t) for t in cont]
            feat = cc[0] if cc else recent[0]
            return self.send_json(200, {"featured": {"title": feat, "media_file_id": file_id(feat["id"]), "backdrop": backdrop(feat["id"] if feat["kind"] != "episode" else feat["show_id"]), "overview": "A generated film used only to test the Android client."}, "continue": cc, "recent": recent})
        if p == "/api/v1/libraries": return self.send_json(200, {"data": [], "meta": {"page": 1, "per_page": 50, "total": 0}})
        if p == "/api/v1/titles" and "/" not in p[len("/api/v1/titles"):]:
            if empty: return self.send_json(200, page([], q))
            kind = q.get("kind", [""])[0]
            ids = list(range(1, N_MOVIES + 1)) if kind == "movie" else list(range(5001, 5001 + N_SHOWS))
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
            mv = [card(pid, i) for i in range(1, N_MOVIES + 1) if s in name_of(i).lower()][:30]
            sh = [card(pid, i) for i in range(5001, 5001 + N_SHOWS) if s in name_of(i).lower()][:30]
            return self.send_json(200, {"collections": [], "movies": mv, "shows": sh, "episodes": [], "people": [{"name": "Ana Popescu", "titles": [{"id": 12, "kind": "movie", "name": name_of(12), "year": year_of(12), "season_number": None, "episode_number": None, "show": None}]}] if "ana" in s else []})
        mm = re.fullmatch(r"/api/v1/titles/(\d+)", p)
        if mm:
            i = int(mm.group(1))
            return self.send_json(200, details(pid, i)) if kind_of(i) else self.problem(404, "not_found")
        mm = re.fullmatch(r"/api/v1/titles/(\d+)/children", p)
        if mm:
            i = int(mm.group(1)); k = kind_of(i)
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

    def sign_in(self, name, platform, view=False):
        tok = uuid.uuid4().hex
        scope = "view" if view or platform in ("google_tv", "webos", "tizen") else "full"
        with LOCK: STATE["tokens"][tok] = {"token": tok, "name": name, "platform": platform, "scope": scope}
        self.send_json(201 if not view else 200, {"token": tok, "device": {"id": 3, "name": name, "platform": platform, "scope": scope}, "account": {"id": 1, "username": "demo", "role": "member"}}, {"Cache-Control": "no-store"})


def q_get(path, key): v = parse_qs(urlparse(path).query).get(key); return v[0] if v else None
def fmt(ms): s, ms = divmod(int(ms), 1000); m, s = divmod(s, 60); h, m = divmod(m, 60); return f"{h:02d}:{m:02d}:{s:02d}.{ms:03d}"


PROFILES_BY_ID = {
    1: {"id": 1, "name": "Anwar", "avatar": "fox", "has_pin": False, "locale": "en", "preferred_audio_lang": None, "preferred_subtitle_lang": "ro", "subtitle_mode": "off", "view_mode": "grid", "autoplay_next": True},
    2: {"id": 2, "name": "Kids", "avatar": "frog", "has_pin": True, "locale": "ro", "preferred_audio_lang": "ro", "preferred_subtitle_lang": None, "subtitle_mode": "off", "view_mode": "grid", "autoplay_next": True},
}

if __name__ == "__main__":
    ap = argparse.ArgumentParser(); ap.add_argument("--port", type=int, default=8099); a = ap.parse_args()
    ensure_media()
    srv = ThreadingHTTPServer(("0.0.0.0", a.port), H)
    print(f"mock PMS on :{a.port}  (user demo / demo, PIN 1234 for Kids)", flush=True)
    srv.serve_forever()
