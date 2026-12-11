# Network: home, car, HTTPS

The app talks only to the server address you type. It never discovers or contacts anything else, does not open ports and
does not touch the router. Exposing the server outside your home is your decision and not something the app sets up.

## Which address to type

| Where the app runs | Address |
|---|---|
| Phone or TV on the home Wi-Fi | the PC or NAS name or IP, e.g. `nas.local:8091` or `192.168.1.10:8091` |
| Android emulator on the PC that runs the server | `10.0.2.2:8091` (the emulator's name for the host PC; `localhost` would be the emulator itself) |
| Away from home, through a VPN | the server's VPN address (WireGuard/Tailscale style, e.g. `100.x.y.z:8091`), with the VPN app connected on that device |
| Away from home, published address | `https://media.example.com`, only if you chose to publish the server and it has a public certificate |

The server's own web address (`site_url`) must match what the devices type if you rely on the pairing QR (see below).

## Plain HTTP and HTTPS

- Without a scheme the app tries **HTTPS first**. If that cannot connect and the address is private, it tries **HTTP** on the same name.
- **HTTP is accepted only for private addresses**: loopback, `10.x`, `172.16-31.x`, `192.168.x`, link-local, `100.64.0.0/10` (VPN),
  `fc00::/7`, `.local`, `.lan`, `.home.arpa`, `.internal` and single-label names. A public name over HTTP is refused with an explanation.
- The bearer token is sent only to `/api/` paths on the server's own host and port. Pictures, subtitles and HLS segments carry
  their own signed or granted address, so no token ever goes to another host.

## HTTPS with the project's local certificate authority

The server's Caddy uses an internal CA. Certificates are short-lived (about 12 hours for a leaf), so pinning a leaf is impractical.
The app therefore trusts the **authority** and keeps normal host-name verification on.

1. Preferred: install the root certificate on the device (Settings > Security > Encryption & credentials > Install a certificate > CA certificate).
   Get it from the server: `docker compose cp pms:/data/caddy/data/caddy/pki/authorities/local/root.crt .`
   The app honours user-installed authorities (Android 7+ apps normally ignore them; this app opts in).
2. Alternative inside the app: when the certificate is not trusted, the app shows the certificate **fingerprint, subject, issuer and expiry**.
   Compare the fingerprint with the one on the server, and tap *Trust*. The authority at the top of the chain is stored in this app only
   (Settings > Trusted certificates lists and removes it). The chain is fully validated against it, and the host name must still match.
3. A wrong host name or an expired chain is never accepted by this prompt.

Google TV: most TVs cannot install a user CA through the UI, so use option 2, or give the server a publicly trusted certificate.
Chromecast/Cast needs a public certificate regardless.

## Pairing a TV (address and QR)

`POST /api/v1/devices/pair` returns `verification_url` (the server's `/pair` page, built from its configured site address).
If the server is configured with `localhost`, the URL would be useless on another device, so the app **rewrites `localhost`,
`127.0.0.1`, `10.0.2.2` and `0.0.0.0` to the host the TV used** and shows that address plus a locally generated QR code
(`verification_url?code=CODE`). The QR can be scanned from a phone on the same network. The approving phone or computer must be
signed in to the server in its browser. Polling follows the server's `interval`, stops at expiry and handles refusal and `Retry-After`.

Recommended server setting: set the site address to the name the devices use (not `localhost`), so the page itself is reachable too.

## Car

Parked-car viewing means the head unit reaches the server over **its own network path**, which is different from the home Wi-Fi.
Options, best first:

1. **VPN to home** (WireGuard etc.) on the head unit or on a phone that shares its connection. Then type the server's VPN address.
   Many cheap head units cannot run a VPN app: check yours.
2. **Phone hotspot + VPN on the phone is usually not enough**: a VPN on the phone normally does not cover a device that uses the phone's hotspot. Use a VPN on the unit itself, or a router-level VPN at home
   and a published address.
3. **Published HTTPS address** with a public certificate, if you decide to expose the server. This is your choice and your risk;
   the app does not do it for you. Keep accounts strong, use device sign-in (tokens can be revoked per device in the server).

Resilience in the app: network drops pause and retry with back-off, expired stream sessions are re-created, and the last position is
reported often (every 10 s and on pause), so a killed process loses little. Standby resume: playback pauses when the screen goes away
and resumes from the saved position when the profile is opened again. Details of what to check on the unit: [CAR.md](CAR.md).

## Limits of what could be verified here

- Real-server traffic was verified for `GET /api/v1/server` only (it answered `{"product":"pms","api":1}` and the app accepted it).
- **The HTTPS paths were not exercised against a TLS endpoint**: no Caddy-issued certificate was available here. The certificate prompt,
  the stored-authority trust and the host-name check are implemented but untested at runtime. Only the private-address rule that decides
  between HTTP and HTTPS is covered by unit tests. This is the first thing to try with your real server (see the steps above).
- The hotspot remark in the car section reflects how Android hotspots usually behave; check it on your phone.
