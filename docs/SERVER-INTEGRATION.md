# Server integration

> **Accounts, invitations and sign-in follow the server's mobile contract, revision 2** (`docs/mobile-contract-v2.md` and `docs/contracts/mobile-v2/` in the server repository, which owns it). How the app uses each part: [MOBILE-CONTRACT.md](MOBILE-CONTRACT.md). It has been exercised against the project's mock server and the server's own examples, **never against a running real server**. Rows marked *(v1, removed)* describe the old flow and are no longer used.

Older text built against the server revision `3e2bee9` (`docs/API.md`, `openapi.yaml`, `STREAMING.md`, `SECURITY.md`, `DEPLOYMENT.md`).
JSON is snake_case, durations are milliseconds, errors are `application/problem+json` with a stable `code`.
The server repository was only read, never changed.

## Endpoints by screen

| Screen / action | Calls |
|---|---|
| Server address | `GET /api/v1/server` must answer `product: "pms"` with `contract_revision >= 2` and an `instance_id`; otherwise "too old" |
| Phone sign-in *(v1, removed)* | `POST /api/v1/devices` {username, password, name, platform `android`} gives token, device (scope `full`), account |
| TV pairing | `POST /api/v1/devices/pair` (platform `google_tv`), poll `POST /api/v1/devices/pair/token` at `interval`: 202 pending, 200 token (scope `view`), 403 `access_denied`, 410 `expired`, 429 + `Retry-After` |
| Reconnect on start | `GET /api/v1/me` with the stored token; 401 shows "signed out by the server" and the sign-in screen |
| Sign in | `auth/code/start`, `resend`, `verify` (email code); `auth/password` (administrators); `auth/native/start` and `native/token` (external browser, PKCE) when a challenge is required |
| Sign out | `POST /api/v1/auth/logout`, then the local token and cached data are wiped |
| My devices | `GET /api/v1/sessions`, `DELETE /api/v1/sessions/{id}`, `POST /api/v1/sessions/revoke-others` |
| What this account may do | `GET /api/v1/me/permissions` |
| Profiles *(v1, removed: one identity per account per server)* | `GET /api/v1/profiles`, `POST /api/v1/profiles/{id}/select` {pin?} (a `view` device selects with PIN only) |
| Home | `GET /api/v1/home`: featured, continue watching, recently added |
| Movies / Shows | `GET /api/v1/titles?kind=movie\|show&page&per_page=60&sort&reverse&state`, next page requested 12 items before the end |
| Search | `GET /api/v1/search?q=` (debounced, 2+ characters) |
| Details | `GET /api/v1/titles/{id}`; seasons/episodes `GET /api/v1/titles/{id}/children`; `up_next` drives the show's primary button |
| Watched / remove from continue | `PUT` / `DELETE /api/v1/titles/{id}/watched`, `DELETE /api/v1/titles/{id}/continue` |
| Next episode | `GET /api/v1/titles/{id}/next?media_file_id=`, shown as a card with a 10 s countdown |
| Pictures | signed `GET /artwork/{signed}` addresses from the payloads, anonymous, sized by the card that shows them |
| Playback | below |

Every request carries `Accept-Language` (the app language). A 401 on any authenticated call clears the session and returns to
sign-in; Changing server or account clears all cached lists, details and
positions on screen, so nothing from the previous profile stays visible.

## Playback flow

1. **Capabilities.** The app reads `MediaCodecList` and the display: container names (`mp4`, `mkv`, `webm`, `mpegts`), codecs with
   profile and level in tenths (`h264:high:5.1`, `hevc:main10`, `vp9`, `av1`), audio codecs and passthrough (AC3/EAC3 only if the
   device really supports them), `max_height` (4K only if a decoder and the display allow it), `hdr`, `max_audio_channels`,
   `audio_track_switching` (true: ExoPlayer switches tracks itself) and `native_hls`.
2. **Start.** `POST /api/v1/playback` {media_file_id, target `browser`, start_ms, audio_stream_index?, subtitle_id?, capabilities}.
   Direct Play is requested first by the server's own decision; the answer's `mode` (`direct`, `remux`, `audio_transcode`,
   `video_transcode`) and `reasons` are shown in the player's info dialog in plain words.
3. **Open.** `url` is `/stream/{token}/file` or `/hls/index.m3u8` on the same host. Media requests need no header: the grant token in
   the path is the credential. Media3 uses an OkHttp data source on a client whose interceptor adds the device token only to `/api/` paths of
   the server's own host, so no stream, subtitle or picture request carries it.
4. **Position.** On HLS the run starts at `actual_offset_ms` (from `GET /api/v1/playback/{id}`); the on-screen and reported time is
   `actual_offset + player time`. Seeking outside the current run uses `POST /api/v1/playback/{id}/seek` {position_ms}.
5. **Tracks.** Audio from `audio_tracks`; if the server does not offer the requested track in this session a new session is started
   with `audio_stream_index`. Subtitles are sideloaded WebVTT from `subtitles[].url` (`?offset_ms=` is added when an HLS run
   starts later than 0); image subtitles that need `burn_in` start a new session with `subtitle_id`; formats with no usable URL are
   listed as not available on this device. The profile's audio and subtitle language preferences are applied by the app, as the
   server leaves that to the client.
6. **Progress.** `POST /stream/{token}/progress` {position_ms, state `playing|paused|ended`} every 10 s and on pause, seek and end.
   On leaving the player or releasing it: `release:true`. Without a stream token `DELETE /api/v1/playback/{id}` is used.
7. **Recovery.** Network drop: pause, retry with back-off, resume at the last position. 404/403 on the stream: new session at the
   current position. Decode failure in direct mode: one retry that declares no supported containers, so the server remuxes or transcodes.
   422 errors (`video_transcode_disabled`, `file_missing`, `stream_limit_reached`, …) are explained with the next step.
8. **Lifecycle.** Rotation does not restart playback (configuration changes are handled by the activity). Leaving the app pauses and reports the position;
   leaving the player ends the session (`release:true`). Opening the title again resumes from the saved position. On Android Automotive playback
   also pauses on `onPause` as the car guidelines require.

## Casting to a television

The player's Cast button (phones and tablets only) opens one list of Google Cast receivers and DLNA renderers, plus a shortcut to the
system's screen mirroring (Miracast). Choosing a television starts a **new playback session** at the current position, declaring the
receiver's common ground instead of the phone's codecs (`receiverCapabilities`: MP4, H.264 up to 1080p, AAC stereo; `native_hls` true
for Cast, false for DLNA). The receiver is given the session's `url` as an absolute address; the grant token in the path is the
credential, so the receiver sends no header. Progress is reported from the television's position; leaving the player stops it.

What the server and network must allow, none of it checked against a real server yet:
- The receiver reaches the server directly (same LAN, or a public HTTPS address). A private CA, as in `docs/DEPLOYMENT.md`, is not
  trusted by a Chromecast.
- Chromecast's stock receiver needs CORS headers (`Access-Control-Allow-Origin`) on HLS playlists, segments and WebVTT subtitles.
  Plain MP4 over `/stream/{token}/file` needs none.
- DLNA renderers take one address and usually do not play HLS: a file that must be converted may need a progressive output from the server.
  Subtitles are not sent to DLNA renderers.

## API gaps and suggestions

No blocking gap was found while reading the contract. Observations for the server (none required to use the app):

| Operation or situation | Screen | Minimal server change |
|---|---|---|
| `verification_url` for pairing is built from the configured site address and may be `localhost` | TV pairing, QR | Use the address the pairing request arrived on (`Host` / `X-Forwarded-*`) when the configured one is loopback. The app already rewrites loopback hosts defensively. |
| Image-based subtitles (PGS/VobSub) without `burn_in` have no `url` | Subtitle menu | Nothing required; the app marks them as not available. Offering `burn_in` for them in the negotiation would make them usable. |
| No endpoint to list the devices of an account from a device | Settings | Not needed for viewing; device management stays in the web UI. |

Items that could not be checked against the real server (no credentials were available, so nothing was created or changed on it):
the exact field set of `/home`, `/titles`, `/titles/{id}` payloads with real data, 4K/HDR capability strings the real negotiation
accepts, and the real HLS seek semantics. The client ignores unknown fields and treats missing ones as absent, so a small mismatch
degrades a label rather than breaking a screen, but the first sign-in against the real server is the true integration test.
