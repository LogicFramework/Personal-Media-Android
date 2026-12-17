# Mobile contract, revision 2: how this app uses it

**The contract belongs to the server.** Read it there, not here:
[`docs/mobile-contract-v2.md`](https://github.com/LogicFramework/Personal-Media-Server/blob/main/docs/mobile-contract-v2.md) and
[`docs/contracts/mobile-v2/`](https://github.com/LogicFramework/Personal-Media-Server/tree/main/docs/contracts/mobile-v2) (schemas, examples, `index.json`)
in `LogicFramework/Personal-Media-Server`, branch `main`. This page only says where the app puts each part. Where it and the server differ,
the server is right and this page is a bug.

Every server is independent: credentials are stored per server origin and never sent to another one. An instance id only detects that an
address now answers as a different server; it never makes a server trusted (the certificate of the origin the person chose does).

## What the app does, by contract section

| Contract | In the app |
|---|---|
| 1. `GET /api/v1/server` | `ServerInfo` (`data/Contract.kt`): flat fields. `supported` = `contract_revision >= 2` and an `instance_id`. Anything else stops with "this server is too old"; members never fall back to username and password. `capabilities[]` decide what is offered (email code, browser sign-in, administrator password, invitations, sessions, permissions). Every request to the server's own `/api/` carries `X-PMS-Contract: 2`; `426 unsupported_contract` is shown as too old |
| 2. `GET /api/v1/invitations/{token}` | `HttpAuthGateway.invitation`: a preview only (consumes nothing); `404 invitation_not_found` is the one answer for a bad token |
| 3. `auth/code/start`, `resend`, `verify` | `SignInFlow`: purpose `invitation` with `invitation_token`, or `login`; the code is sent as text (leading zeros kept); `invalid_code` shows `attempts_left`; `transaction_expired` returns to the email step; resend honors `resend_after` and `Retry-After` |
| 3.4 `auth/password` | Administrators only. A member gets `password_not_allowed` |
| 5. `GET /api/v1/me/permissions` | `Permissions`, shown on the account screen (sources, limits) |
| 6. `auth/native/start`, `native/token` | `SignInFlow.runBrowser`: PKCE S256 and `state`, `authorization_url` opened in the external browser, polling no faster than `interval`, `state` checked, credentials accepted once. Used when `captcha.required` is true (the app never runs reCAPTCHA) and offered as a choice otherwise. `captcha_required` at a code or password request switches to it |
| 7. Credentials and renewal | `TokenManager`: one renewal at a time; the new pair replaces the old at once; `refresh_conflict` (409) waits `Retry-After` and uses the newest pair; `refresh_reuse_detected` / `invalid_refresh_token` / suspension / access end mark the session revoked. `POST /api/v1/auth/logout` ends the credential on sign-out and removal (queued if the server is unreachable) |
| 7. `GET /api/v1/sessions`, `DELETE /sessions/{id}`, `POST /sessions/revoke-others` | "My devices" screen. Ids are text (`d3`, `w7`) |
| 8. Television pairing | unchanged `devices/pair` and `devices/pair/token`; the answer keeps the revision 1 shape (`token`, scope `view`, no renewal) |

## Tests that keep the two sides together

- `app/src/test/resources/contract/mobile-v2/` is a **verbatim copy** of the server's `docs/contracts/mobile-v2/` (commit named in its README).
  Refresh it from the server, never edit it here.
- `ContractFixturesTest` decodes every example with the app's models **strictly** (an unmodelled field fails) and checks that every
  property a schema declares is known to the model.
- `ContractTest` drives each gateway call through a mock HTTP server and compares method, path and JSON body with the example.
- `tools/mock-server/contract_smoke.py` replays flows against the mock server and compares status and keys with the same examples.

## Not covered by the contract (open questions for the server)

1. **Invitation with a required challenge.** `auth/native/start` has no field for an invitation token, and the invitation is accepted by
   `code/verify`. With `captcha.required = true` the app cannot hand the invitation to the browser flow. The app starts the browser flow
   without it. How should an invitation be accepted there (the web `/invite/<token>` page first, or a field on `native/start`)?
2. **Invitation links.** The app accepts a pasted link or token (`https://host/invite/<token>`); the exact web path of an invitation link
   is not in the contract. App Links are not implemented.
3. **Fifth wrong guess.** The contract says it ends the transaction; whether that answer is `422 invalid_code` with `attempts_left: 0` or
   `410 transaction_expired` is not stated. The app handles both.
4. **`access_revoked` (403)** on a stream or progress report when a title leaves the grants is what the app stops on; it is not in the
   contract's list of error codes (`title-outside-grants` is a 404 for an object).
5. **Television pairing** answers in the revision 1 shape and has no refresh token: the television signs in again when the device is
   closed after 90 days unused.

## Home: what the app rebuilds and what it cannot (server 0.2.0)

The web home page gained a slider of up to five titles and rows of what is not watched yet and of genres. The JSON home
(`GET /api/v1/home`) still has `featured`, `continue` and `recent` only. The app therefore:

- **Slider:** picks the titles as the web page does (in progress first, then newest, a show once, five at most), takes the first from
  `featured` and reads backdrop, overview and the file to play of the others from `GET /api/v1/titles/{id}` (up to four extra requests).
  Phones and tablets only; a television keeps the one large title.
- **Movies you have not watched:** `GET /api/v1/titles?kind=movie&state=unwatched&sort=added&reverse=1`, the first 20.
- **Not shown, would need the server's home API to carry them:** *Episodes you have not watched* (one `up_next` lookup per show, up to
  40 requests) and the six *genre rows* (the API gives no genre sizes and no added date to merge movies and shows by).
- **Title requests** (members asking for a title) exist only as web pages (`/requests`); there is no API route for them.
