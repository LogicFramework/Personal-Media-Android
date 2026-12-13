"""Protocol smoke test for the MOCK servers. It replays flows against the mock and compares every answer with the SERVER'S OWN EXAMPLES
(app/src/test/resources/contract/mobile-v2/examples, a verbatim copy of docs/contracts/mobile-v2 in the server repository): same status,
same JSON keys. So the Android tests and emulator runs rest on a stand-in that speaks the real contract. It proves nothing about a real server.

    python tools/mock-server/mock_pms.py --port 8099 --instance mock-A --resend 3
    python tools/mock-server/mock_pms.py --port 8098 --instance mock-B --grants limited --offset 5 --resend 3
    python tools/mock-server/contract_smoke.py
"""
import base64, hashlib, json, os, sys, time, urllib.request, urllib.error
from pathlib import Path

A, B = "http://127.0.0.1:8099", "http://127.0.0.1:8098"
EXAMPLES = Path(__file__).resolve().parents[2] / "app/src/test/resources/contract/mobile-v2/examples"
FAILS = []


def call(base, method, path, body=None, token=None, headers=None):
    req = urllib.request.Request(base + path, method=method, data=json.dumps(body).encode() if body is not None else (b"{}" if method == "POST" else None),
                                 headers={"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {}), **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            t = r.read().decode(); return r.status, (json.loads(t) if t else None), dict(r.headers)
    except urllib.error.HTTPError as e:
        t = e.read().decode()
        try: return e.code, json.loads(t), dict(e.headers)
        except Exception: return e.code, t, dict(e.headers)


def check(name, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + name + (" " + str(extra)[:300] if extra and not cond else ""))
    if not cond: FAILS.append(name)


def keys(x):
    """The key structure of a JSON value: nested key sets; a list is described by its first element; scalars and null carry no structure."""
    if isinstance(x, dict): return {k: keys(v) for k, v in x.items()}
    if isinstance(x, list): return [keys(x[0])] if x else []
    return None


def same_keys(got, want):
    if want is None or got is None: return True
    if isinstance(want, dict): return isinstance(got, dict) and set(got) == set(want) and all(same_keys(got[k], want[k]) for k in want)
    if isinstance(want, list): return isinstance(got, list) and (not want or not got or same_keys(got[0], want[0]))
    return True


def ex(name): return json.loads((EXAMPLES / f"{name}.json").read_text(encoding="utf-8"))


def like(label, name, got):
    """The answer has the example's status and the example's JSON keys."""
    status, body = got[0], got[1]
    e = ex(name)["response"]
    # Problem documents may add detail the example does not carry; the server's own examples are the floor for them.
    want = keys(e["body"])
    ok = status == e["status"] and (same_keys(keys(body), want) or (isinstance(want, dict) and "code" in want and isinstance(body, dict) and set(want) <= set(body)))
    check(f"{label}: like example '{name}'", ok, (status, body, "want", e["status"], want))
    return body


def pkce():
    v = base64.urlsafe_b64encode(os.urandom(40)).decode().rstrip("=")
    return v, base64.urlsafe_b64encode(hashlib.sha256(v.encode()).digest()).decode().rstrip("=")


def mail_code(base, email): return [m for m in call(base, "GET", "/_mock/mail?to=" + email)[1]][-1]["code"]


def sign_in_by_code(base, email):
    c = {"email": email, "purpose": "login", "client": {"kind": "app", "name": "Pixel 8", "platform": "android"}}
    s, tx, _ = call(base, "POST", "/api/v1/auth/code/start", c)
    s2, cred, _ = call(base, "POST", "/api/v1/auth/code/verify", {"transaction_id": tx["transaction_id"], "code": mail_code(base, email)})
    return s2, cred


def native_start(base, st, c):
    s, n, _ = call(base, "POST", "/api/v1/auth/native/start", {"name": "Pixel 8", "platform": "android", "state": st, "code_challenge": c, "code_challenge_method": "S256"})
    return s, n


def main():
    for b in (A, B):
        for sw in ("reset", "captcha?on=0", "suspend?on=0", "legacy?on=0"): call(b, "GET", "/_mock/" + sw)
    info = {}
    for b in (A, B):
        s, i, _ = call(b, "GET", "/api/v1/server", headers={"X-PMS-Contract": "2"})
        like(f"{b} server info", "server-info", (s, i)); info[b] = i
        check(f"{b} instance id is a UUID", len(i["instance_id"]) == 36)
        check(f"{b} login: members email code only, admin password or code", i["login"]["member"] == ["email_code"] and i["login"]["admin"] == ["password", "email_code"])
    check("two servers are two instances", info[A]["instance_id"] != info[B]["instance_id"])
    like("unsupported revision", "unsupported-contract", call(A, "GET", "/api/v1/server", headers={"X-PMS-Contract": "9"})[:2])
    call(A, "GET", "/_mock/legacy?on=1")
    check("a revision 1 server has no contract_revision", "contract_revision" not in call(A, "GET", "/api/v1/server")[1])
    call(A, "GET", "/_mock/legacy?on=0")

    # Invitation: a preview consumes nothing; the first verification accepts it and signs in in one call.
    tok = call(A, "GET", "/_mock/invite?kind=email&email=new@example.test")[1]["token"]
    like("invitation preview", "invitation-preview", call(A, "GET", f"/api/v1/invitations/{tok}")[:2])
    call(A, "GET", f"/api/v1/invitations/{tok}")
    like("unknown invitation", "invitation-not-found", call(A, "GET", "/api/v1/invitations/REVOKED_OR_EXPIRED")[:2])
    s, tx, _ = call(A, "POST", "/api/v1/auth/code/start", {"email": "new@example.test", "purpose": "invitation", "invitation_token": tok, "client": {"kind": "app", "name": "Pixel 8", "platform": "android"}})
    like("code start", "code-start", (s, tx))
    s, r, h = call(A, "POST", "/api/v1/auth/code/resend", {"transaction_id": tx["transaction_id"]})
    like("resend too soon", "code-resend-too-soon", (s, r)); check("resend too soon names Retry-After", int(h.get("Retry-After", 0)) >= 1, h)
    good = mail_code(A, "new@example.test"); wrong = "000000" if good != "000000" else "000001"
    s, r, _ = call(A, "POST", "/api/v1/auth/code/verify", {"transaction_id": tx["transaction_id"], "code": wrong})
    body = like("wrong code", "code-verify-invalid", (s, r)); check("wrong code names 4 guesses left", isinstance(body, dict) and body.get("attempts_left") == 4)
    time.sleep(3.2)
    s, r2, _ = call(A, "POST", "/api/v1/auth/code/resend", {"transaction_id": tx["transaction_id"]})
    like("resend after the wait", "code-resend", (s, r2))
    s, cred, _ = call(A, "POST", "/api/v1/auth/code/verify", {"transaction_id": tx["transaction_id"], "code": mail_code(A, "new@example.test")})
    like("verify accepts the invitation and signs in", "code-verify-app", (s, cred))
    check("the code is a six-character string", len(mail_code(A, "new@example.test")) == 6)
    check("an email invitation is single use", call(A, "GET", f"/api/v1/invitations/{tok}")[0] == 404)
    s, r, _ = call(A, "POST", "/api/v1/auth/code/verify", {"transaction_id": tx["transaction_id"], "code": "123456"})
    like("a finished transaction", "code-verify-expired", (s, r))

    # Five wrong guesses end the transaction.
    s, tx5, _ = call(A, "POST", "/api/v1/auth/code/start", {"email": "demo@example.test", "purpose": "login", "client": {"kind": "app"}})
    for _ in range(5): last = call(A, "POST", "/api/v1/auth/code/verify", {"transaction_id": tx5["transaction_id"], "code": "000001"})
    check("the fifth wrong guess ends it", last[0] in (410, 422) and call(A, "POST", "/api/v1/auth/code/verify", {"transaction_id": tx5["transaction_id"], "code": mail_code(A, "demo@example.test")})[0] == 410)

    # Credentials, identity, permissions, sessions.
    s_, cred = sign_in_by_code(A, "demo@example.test")
    check("a member signs in by code", s_ == 200 and cred["account"]["role"] == "member", cred)
    at, rt = cred["access_token"], cred["refresh_token"]
    like("me", "me", call(A, "GET", "/api/v1/me", token=at)[:2])
    like("permissions", "permissions", call(A, "GET", "/api/v1/me/permissions", token=at)[:2])
    like("sessions", "sessions", call(A, "GET", "/api/v1/sessions", token=at)[:2])
    check("A's token is refused by B", call(B, "GET", "/api/v1/me", token=at)[0] == 401)

    # Rotating refresh.
    s, r1, _ = call(A, "POST", "/api/v1/auth/refresh", {"refresh_token": rt})
    like("refresh", "refresh", (s, r1))
    s, r, h = call(A, "POST", "/api/v1/auth/refresh", {"refresh_token": rt})
    like("reuse within 30 s", "refresh-conflict", (s, r)); check("a conflict names Retry-After 1", h.get("Retry-After") == "1", h)
    like("unknown refresh token", "refresh-invalid", call(A, "POST", "/api/v1/auth/refresh", {"refresh_token": "pms_rt_UNKNOWN"})[:2])
    check("the new pair works", call(A, "GET", "/api/v1/me", token=r1["access_token"])[0] == 200)
    check("revoke others returns a count", call(A, "POST", "/api/v1/sessions/revoke-others", token=r1["access_token"])[1].get("revoked", -1) >= 0)
    check("logout is 204", call(A, "POST", "/api/v1/auth/logout", token=r1["access_token"])[0] == 204)
    like("after logout", "after-revocation", call(A, "GET", "/api/v1/me", token=r1["access_token"])[:2])

    # Administrator password; a member may not use one.
    like("a member's password is refused", "password-member-denied", call(A, "POST", "/api/v1/auth/password", {"username": "demo@example.test", "password": "x"})[:2])
    s, adm, _ = call(A, "POST", "/api/v1/auth/password", {"username": "admin", "password": "admin", "client": {"kind": "app", "name": "Pixel 8", "platform": "android"}})
    like("administrator password", "password-admin", (s, adm))
    check("a wrong administrator password is 401", call(A, "POST", "/api/v1/auth/password", {"username": "admin", "password": "no"})[0] == 401)

    # A server that requires a challenge: native sign-in with PKCE, approval, polling.
    call(A, "GET", "/_mock/captcha?on=1")
    like("server info with captcha", "server-info-captcha", call(A, "GET", "/api/v1/server")[:2])
    like("code start needs the native flow", "code-start-captcha-required", call(A, "POST", "/api/v1/auth/code/start", {"email": "demo@example.test", "purpose": "login"})[:2])
    v, c = pkce(); st = base64.urlsafe_b64encode(os.urandom(18)).decode().rstrip("=")
    s, n = native_start(A, st, c)
    like("native start", "native-start", (s, n))
    like("pending", "native-pending", call(A, "POST", "/api/v1/auth/native/token", {"device_code": n["device_code"], "code_verifier": v})[:2])
    call(A, "GET", f"/_mock/native-approve?code={n['authorization_url'].split('code=')[1]}")
    like("a wrong verifier", "native-pkce-mismatch", call(A, "POST", "/api/v1/auth/native/token", {"device_code": n["device_code"], "code_verifier": "x" * 43})[:2])
    s, n = native_start(A, st, c)
    call(A, "GET", f"/_mock/native-approve?code={n['authorization_url'].split('code=')[1]}")
    s, t, _ = call(A, "POST", "/api/v1/auth/native/token", {"device_code": n["device_code"], "code_verifier": v})
    like("native token", "native-token", (s, t)); check("the state comes back", isinstance(t, dict) and t.get("state") == st)
    like("credentials are given once", "native-expired", call(A, "POST", "/api/v1/auth/native/token", {"device_code": n["device_code"], "code_verifier": v})[:2])
    s, n = native_start(A, st, c)
    call(A, "GET", f"/_mock/native-approve?code={n['authorization_url'].split('code=')[1]}&deny=1")
    like("a refused approval", "native-denied", call(A, "POST", "/api/v1/auth/native/token", {"device_code": n["device_code"], "code_verifier": v})[:2])
    call(A, "GET", "/_mock/captcha?on=0")

    # Suspension.
    call(A, "GET", "/_mock/suspend?on=1")
    s, r = sign_in_by_code(A, "admin@example.test")
    like("a suspended account", "code-verify-suspended", (s, r))
    call(A, "GET", "/_mock/suspend?on=0")

    print(f"\n{len(FAILS)} failure(s)" if FAILS else "\nAll checks passed")
    sys.exit(1 if FAILS else 0)


if __name__ == "__main__":
    main()
