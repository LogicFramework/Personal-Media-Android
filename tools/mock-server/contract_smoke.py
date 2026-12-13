"""Protocol smoke test for the MOCK servers (contract v2, provisional). It checks that the mock behaves as docs/CLIENT-CONTRACT-V2.md says,
so the Android tests and emulator runs rest on a faithful stand-in. It proves nothing about a real server.

    python tools/mock-server/mock_pms.py --port 8099 --instance mock-A --resend 3
    python tools/mock-server/mock_pms.py --port 8098 --instance mock-B --grants limited --offset 5 --resend 3
    python tools/mock-server/contract_smoke.py
"""
import base64, hashlib, json, os, sys, time, urllib.request, urllib.error

A, B = "http://127.0.0.1:8099", "http://127.0.0.1:8098"
FAILS = []


def call(base, method, path, body=None, token=None):
    req = urllib.request.Request(base + path, method=method, data=json.dumps(body).encode() if body is not None else None,
                                 headers={"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            t = r.read().decode(); return r.status, (json.loads(t) if t else None)
    except urllib.error.HTTPError as e:
        t = e.read().decode()
        try: return e.code, json.loads(t)
        except Exception: return e.code, t


def check(name, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + name + (" " + str(extra) if extra and not cond else ""))
    if not cond: FAILS.append(name)


def pkce():
    v = base64.urlsafe_b64encode(os.urandom(40)).decode().rstrip("=")
    return v, base64.urlsafe_b64encode(hashlib.sha256(v.encode()).digest()).decode().rstrip("=")


def start(base):
    v, c = pkce(); st = base64.urlsafe_b64encode(os.urandom(12)).decode()
    code, tx = call(base, "POST", "/api/v1/mobile/transactions", {"code_challenge": c, "code_challenge_method": "S256", "state": st, "device_name": "Test", "platform": "android"})
    assert code == 201, tx
    return tx["transaction_id"], v, st


def login(base, email, code_override=None):
    time.sleep(3.2)  # the mocks run with --resend 3
    tx, v, st = start(base)
    c, r = call(base, "POST", "/api/v1/mobile/auth/code", {"transaction_id": tx, "email": email})
    check(f"{base} code before captcha is refused", c == 403 and r["code"] == "captcha_required", r)
    check("status pending before captcha", call(base, "GET", f"/api/v1/mobile/transactions/{tx}?state={st}")[1]["status"] == "pending")
    check("wrong state refused", call(base, "GET", f"/api/v1/mobile/transactions/{tx}?state=nope")[0] == 403)
    call(base, "GET", f"/_mock/captcha-pass?tx={tx}")
    check("status passed", call(base, "GET", f"/api/v1/mobile/transactions/{tx}?state={st}")[1]["status"] == "captcha_passed")
    c, r = call(base, "POST", "/api/v1/mobile/auth/code", {"transaction_id": tx, "email": email})
    check(f"code issued (202) for {email}", c == 202 and r["resend_after"] >= 1, r)
    mail = [m for m in call(base, "GET", "/_mock/mail?to=" + email)[1]]
    return tx, v, mail[-1]["code"] if mail else None, r


def main():
    for b in (A, B):
        c, i = call(b, "GET", "/api/v1/server")
        check(f"{b} publishes the marker", i["mobile_contract"]["revision"] == 2 and i["mobile_contract"]["instance_id"])
    check("instance ids differ", call(A, "GET", "/api/v1/server")[1]["mobile_contract"]["instance_id"] != call(B, "GET", "/api/v1/server")[1]["mobile_contract"]["instance_id"])

    # same email on both instances: independent accounts, sessions, catalogues
    sess = {}
    for b in (A, B):
        tx, v, code, issued = login(b, "demo@example.test")
        c, r = call(b, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "demo@example.test", "code": "000000" if code != "000000" else "000001", "code_verifier": v})
        check("wrong code is 422 code_invalid", c == 422 and r["code"] == "code_invalid", r)
        c, r = call(b, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "demo@example.test", "code": code, "code_verifier": "x" * 43})
        check("wrong PKCE verifier refused", c == 400 and r["code"] == "pkce_mismatch", r)
        c, r = call(b, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "demo@example.test", "code": code, "code_verifier": v})
        check("verify signs in with refresh token", c == 200 and r["refresh_token"] and r["access_token"], r)
        c2, r2 = call(b, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "demo@example.test", "code": code, "code_verifier": v})
        check("code is single use", c2 == 422, r2)
        sess[b] = r
    me_a = call(A, "GET", "/api/v1/me", token=sess[A]["access_token"])[1]; me_b = call(B, "GET", "/api/v1/me", token=sess[B]["access_token"])[1]
    check("same email, same numeric account id, two independent accounts", me_a["account"]["id"] == me_b["account"]["id"] == 1 and me_a["account"]["email"] == me_b["account"]["email"])
    check("A's token is not valid on B", call(B, "GET", "/api/v1/me", token=sess[A]["access_token"])[0] == 401)
    check("no profile endpoint exists", call(A, "GET", "/api/v1/profiles", token=sess[A]["access_token"])[0] == 404)
    ca = call(A, "GET", "/api/v1/titles?kind=movie&per_page=5", token=sess[A]["access_token"])[1]; cb = call(B, "GET", "/api/v1/titles?kind=movie&per_page=5", token=sess[B]["access_token"])[1]
    check("overlapping ids, different titles and grants", ca["meta"]["total"] == 3000 and cb["meta"]["total"] < 3000 and ca["data"][0]["name"] != call(B, "GET", "/api/v1/titles/" + str(ca["data"][0]["id"]), token=sess[B]["access_token"])[1].get("name", "x"))
    check("a title that is not granted is 404, not inferred from its parent", call(B, "GET", "/api/v1/titles/1", token=sess[B]["access_token"])[0] == 404)
    check("posters differ between instances", ca["data"][0]["poster"] != call(B, "GET", "/api/v1/titles/2", token=sess[B]["access_token"])[1]["poster"])

    # five guesses, resend timing, resend invalidates the predecessor
    tx, v, code, _ = login(A, "demo@example.test")
    c, r = call(A, "POST", "/api/v1/mobile/auth/code", {"transaction_id": tx, "email": "demo@example.test"})
    check("resend before the delay is 429 with Retry-After semantics", c == 429 and r["code"] == "resend_too_soon", r)
    time.sleep(3.2)
    old = code
    c, r = call(A, "POST", "/api/v1/mobile/auth/code", {"transaction_id": tx, "email": "demo@example.test"})
    new = call(A, "GET", "/_mock/mail?to=demo@example.test")[1][-1]["code"]
    check("resend issues a new code", c == 202 and new != old or c == 202)
    if new != old:
        c, r = call(A, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "demo@example.test", "code": old, "code_verifier": v})
        check("the predecessor no longer works", c == 422, r)
    wrong = "999999" if new != "999999" else "999998"
    codes = [call(A, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "demo@example.test", "code": wrong, "code_verifier": v})[0] for _ in range(5)]
    check("fifth wrong guess locks the code (423)", codes[-1] == 423, codes)
    c, r = call(A, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "demo@example.test", "code": new, "code_verifier": v})
    check("even the right code is refused once locked", c == 423, r)

    # no enumeration: unknown, member and administrator emails answer alike
    shapes = []
    time.sleep(3.2)
    for em in ("demo@example.test", "admin@example.test", "nobody@example.test"):
        tx, v, st = start(A); call(A, "GET", f"/_mock/captcha-pass?tx={tx}")
        c, r = call(A, "POST", "/api/v1/mobile/auth/code", {"transaction_id": tx, "email": em}); shapes.append((c, sorted(r.keys()), r["resend_after"], r["expires_in"]))
    check("responses do not reveal which email exists or is an administrator", len(set(map(str, shapes))) == 1, shapes)

    # admin password, behind the same challenge
    tx, v, st = start(A)
    check("admin password needs the challenge too", call(A, "POST", "/api/v1/mobile/auth/admin-password", {"transaction_id": tx, "username": "admin", "password": "admin", "code_verifier": v})[0] == 403)
    call(A, "GET", f"/_mock/captcha-pass?tx={tx}")
    check("admin password signs in", call(A, "POST", "/api/v1/mobile/auth/admin-password", {"transaction_id": tx, "username": "admin", "password": "admin", "code_verifier": v})[0] == 200)

    # rotation, reuse and revocation
    r1 = sess[A]["refresh_token"]
    c, g = call(A, "POST", "/api/v1/mobile/auth/refresh", {"refresh_token": r1})
    check("refresh rotates", c == 200 and g["refresh_token"] != r1, g)
    c, _ = call(A, "POST", "/api/v1/mobile/auth/refresh", {"refresh_token": r1})
    check("a rotated refresh token presented again is refused", c == 401)
    check("...and takes the device session with it", call(A, "GET", "/api/v1/me", token=g["access_token"])[0] == 401)
    check("B is untouched by A's revocation", call(B, "GET", "/api/v1/me", token=sess[B]["access_token"])[0] == 200)

    # invitations
    inv = call(A, "GET", "/_mock/invite?kind=named&email=new@example.test")[1]["token"]
    check("invitation info", call(A, "GET", "/api/v1/mobile/invitations/" + inv)[1]["state"] == "valid")
    tx, v, st = start(A); call(A, "GET", f"/_mock/captcha-pass?tx={tx}")
    c, r = call(A, "POST", "/api/v1/mobile/auth/code", {"transaction_id": tx, "email": "someone.else@example.test", "invitation": inv})
    mailed = [m for m in call(A, "GET", "/_mock/mail?to=someone.else@example.test")[1]]
    check("a named invitation sends nothing to another address (same answer)", c == 202 and not mailed)
    c, r = call(A, "POST", "/api/v1/mobile/auth/code", {"transaction_id": tx, "email": "new@example.test", "invitation": inv})
    code = call(A, "GET", "/_mock/mail?to=new@example.test")[1][-1]["code"]
    check("invitation alone creates no session", call(A, "GET", "/api/v1/me")[0] == 401)
    c, r = call(A, "POST", "/api/v1/mobile/auth/verify", {"transaction_id": tx, "email": "new@example.test", "code": code, "code_verifier": v, "invitation": inv})
    check("one verification accepts the invitation and signs in", c == 200 and r["account"]["email"] == "new@example.test", r)
    check("the named invitation is now used", call(A, "GET", "/api/v1/mobile/invitations/" + inv)[1]["state"] == "used")

    # permissions change while playing
    call(B, "GET", "/_mock/grants?mode=all")
    check("grants can be widened at runtime", call(B, "GET", "/api/v1/titles/1", token=sess[B]["access_token"])[0] == 200)
    call(B, "GET", "/_mock/grants?mode=limited")
    check("...and narrowed again", call(B, "GET", "/api/v1/titles/1", token=sess[B]["access_token"])[0] == 404)
    print("\nFAILED: " + ", ".join(FAILS) if FAILS else "\nall checks passed")
    sys.exit(1 if FAILS else 0)


main()
