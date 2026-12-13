# Client contract v2 (PROVISIONAL)

Status: **proposal written by the Android client**. The server owner has not published `docs/mobile-contract-v2.md` (server HEAD `d8c39da`).
Nothing here is verified against a real server. All paths live in `data/Contract.kt` (`ContractV2.Paths`) so one file reconciles them.
Servers are independent: no central account, aggregation or federation; an instance ID alone never establishes trust.

## Negotiation
`GET /api/v1/server` returns `mobile_contract: {revision: 2, instance_id, api_revision, login_methods[], captcha}`. Without the marker the app
shows "this server does not support accounts yet". It never falls back to member passwords.

## Flow
1. `POST /api/v1/mobile/transactions` {code_challenge (PKCE S256), state} -> `transaction_id, captcha_url, interval, expires_in`. The app opens `captcha_url` in the **external browser**.
2. Poll `GET /api/v1/mobile/transactions/{id}?state=` at `interval` (back-off on 429) until `captcha_passed`. No token travels in a URL; no cookies are copied.
3. `POST /api/v1/mobile/auth/code` {email, transaction_id}: always the same 202, whether or not the email is known. Code: 6 decimal characters (leading zeros kept, sent as a string), valid 15 min, single use, 5 guesses (then 423), resend after 60 s (429 earlier), a resend invalidates the previous code.
4. `POST /api/v1/mobile/auth/verify` {email, code, code_verifier, invitation?} -> `SessionGrant`. The first verification **accepts the invitation and signs in in one call**; the invitation alone never creates a session.
5. Admin only: `POST /api/v1/mobile/auth/admin-password` (behind the same captcha transaction).
6. `POST /api/v1/mobile/auth/refresh` rotates the refresh credential; reuse of an old one revokes the device. `POST /api/v1/mobile/auth/logout`.
7. `GET /api/v1/mobile/invitations/{token}` previews an invitation. `GET/DELETE /api/v1/mobile/devices[/{id}]`, `POST /api/v1/mobile/devices/revoke-others`.
8. TV: existing `/api/v1/devices/pair` and `/pair/token` (approval on a trusted device; an email code is never typed on a TV). The grant may carry `token` instead of `access_token`.
9. `GET /api/v1/me` -> `{account, identity, device, permissions}`. Errors: `access_revoked` (403) on streams/progress when a title is no longer granted.

Android credentials are rotating and revocable with no fixed end date; browser sessions (6 calendar months) are separate and not touched by the app.

## Open questions for the server owner
Real paths and field names; whether `captcha_required` can be returned on verify; the web page for device management (`/account/devices` is a guess);
App Links for invitations (today: paste the link or token); how permission changes are pushed (today: the next request / progress report).
