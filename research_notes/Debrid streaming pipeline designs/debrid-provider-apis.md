# Debrid provider APIs for streaming clients — mechanics, endpoints, limits

Scope: Real-Debrid, AllDebrid, Premiumize, TorBox, Debrid-Link. Status as of 2026-12-11. Facts sourced from official docs where they exist; anything measured by third parties (DMM/zurg notes, client source, or probes run for this note) is labelled as such.

## Real-Debrid: batch availability, add/select, unrestrict, limits, and the state of instant-availability

### Takeaway
Real-Debrid still exposes the full torrent → select → unrestrict pipeline at 250 req/min, but its cache probe `/torrents/instantAvailability` has been disabled since 2024-11-22 (`error_code` 37, "Disabled endpoint") and nothing replaced it. Clients must probe cache by adding the magnet and selecting files, then reading `/torrents/info/{id}`; a cached torrent is `downloaded` within roughly 0.4–1.5 s of `selectFiles`.

### Cited Findings
**Auth and envelope**
- Base URL `https://api.real-debrid.com/rest/1.0/`; OAuth base `https://api.real-debrid.com/oauth/v2/`. Auth is `Authorization: Bearer <token>`, with a fallback `?auth_token=` query parameter for clients that cannot set headers. Tokens are either the private API token or an OAuth2 access token — [Real-Debrid API docs](https://api.real-debrid.com/)
- Public client ID for open-source apps is `X245A4XAIBGVM`, allowed scopes `unrestrict, torrents, downloads, user`; the docs warn this ID "can have stricter limits than service limits" — [Real-Debrid API docs](https://api.real-debrid.com/)
- Flows: three-legged OAuth for websites (`/auth`, `/token`, `grant_type=authorization_code`), device flow for mobile/TV (`/device/code` → `{device_code, user_code, interval: 5, expires_in: 1800, verification_url}`), and an open-source variant that additionally calls `/device/credentials` to mint a per-user `client_id`/`client_secret`. Refresh is `POST /token` with `grant_type=http://oauth.net/grant_type/device/1.0` and `code=<refresh_token>` — [Real-Debrid API docs](https://api.real-debrid.com/)
- Every 2xx returns JSON; errors return 4xx/5xx with `{"error": "...", "error_code": N}`. ETag + `If-None-Match` are supported. All strings UTF-8, NFC-normalised — [Real-Debrid API docs](https://api.real-debrid.com/)
- `GET /user` returns `id, username, email, points, locale, avatar, type ("premium"|"free"), premium (seconds remaining), expiration (JSON date)` — [Real-Debrid API docs](https://api.real-debrid.com/)

**Rate limits and error codes**
- Documented limit: **250 requests per minute**; refusals return HTTP **429** and "will count in the limit"; brute-forcing leads to an undefined-length block — [Real-Debrid API docs](https://api.real-debrid.com/)
- Numeric error codes a client must branch on: `5` slow down, `8` bad token, `9` permission denied, `16` unsupported hoster, `17` hoster maintenance, `18` hoster limit reached, `21` too many active downloads, `22` IP address not allowed, `23` traffic exhausted, `24` file unavailable, `28` file not allowed, `29` torrent too big, `33` torrent already active, `34` too many requests, `35` infringing file, `36` fair usage limit, `37` disabled endpoint — [Real-Debrid API docs](https://api.real-debrid.com/)
- Independent measurement on a cold 3.3k-torrent library: 589 HTTP 429s, 85 HTTP 503s and 3 HTTP 451s in one build, all but the 451s on `unrestrict/link`; the client's own 250/min pacing did not prevent them — [DMM/zurg debrid baseline](https://notes.debridmediamanager.com/zurg/internals/debrid-baseline)

**Instant availability — deprecated**
- `GET /torrents/instantAvailability/{hash}/{hash}/…` is **not listed among current API methods**; only a vestigial response schema remains in the docs (a map keyed by hash, each value `{"rd": [{"<fileId>": {"filename", "filesize"}}, …]}`) — [Real-Debrid API docs](https://api.real-debrid.com/)
- It was disabled on **2024-11-22** and returns `error_code` **37**; "nothing replaced it. Real-Debrid has no cache probe" — [DMM cast-torbox implementation notes](https://raw.githubusercontent.com/debridmediamanager/debrid-media-manager/main/cast-torbox.md)
- The removal followed Real-Debrid's 2024-11-21 announcement that it would deactivate the `/instantAvaibility` endpoint alongside hash blocking and cache purges — [Real-Debrid announcement, quoted by WirelesSHack](https://www.wirelesshack.org/real-debrid-down-not-working.html); [Kodi-Tipps summary](https://www.kodi-tipps.de/real-debrid-antipiraterie-massnahmen)
- Historical batch shape: hashes were appended as path segments (`/torrents/instantAvailability/{h1}/{h2}/…`), not a comma list; client libraries took a variadic hash slice and appended one segment per hash — [go-debrid realdebrid client](https://github.com/Deflix-tv/go-debrid/blob/main/realdebrid/client.go); [real-debrid-api npm client](https://unpkg.com/real-debrid-api@1.1.0/lib/RealDebridClient.js)
- No per-request hash cap is documented for the (now dead) endpoint; historical clients chunked client-side rather than relying on a server cap — [go-debrid realdebrid client](https://github.com/Deflix-tv/go-debrid/blob/main/realdebrid/client.go)

**Add, select, list**
- `POST /torrents/addMagnet` with `magnet` (required) and optional `host`; returns **201** `{"id": "...", "uri": "https://api.real-debrid.com/rest/1.0/torrents/info/{id}"}` — [Real-Debrid API docs](https://api.real-debrid.com/)
- `PUT /torrents/addTorrent` uploads a `.torrent` (multipart) with optional `host`; also 201 — [Real-Debrid API docs](https://api.real-debrid.com/)
- `POST /torrents/selectFiles/{id}` with `files="all"` or a comma-separated file-ID list; returns **204**; `202` means already done, `404` means invalid file id(s) or unknown torrent — [Real-Debrid API docs](https://api.real-debrid.com/)
- `GET /torrents/info/{id}` returns `id, filename, original_filename, hash, bytes, original_bytes, host, split, progress, status, added, files[{id,path,bytes,selected}], links[], ended, speed, seeders`. Status vocabulary: `magnet_error, magnet_conversion, waiting_files_selection, queued, downloading, downloaded, error, virus, compressing, uploading, dead` — [Real-Debrid API docs](https://api.real-debrid.com/)
- `GET /torrents` paginates with `limit` 0–5000 (default 100) plus `offset` **or** `page` (page wins if both sent), `filter=active`; `/torrents/activeCount` returns `{nb, limit}`; `/torrents/availableHosts` returns `[{host, max_file_size}]` — [Real-Debrid API docs](https://api.real-debrid.com/)
- Measured cached-add sequence: `addMagnet` → `waiting_files_selection` (file list already populated, `links` empty) → `selectFiles=all` (204) → first `/torrents/info` is already `downloaded`, `progress=100`, `links` filled. End-to-end 0.43 s, 0.84 s and 1.54 s for three cached torrents — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- `progress` is a **float** and deliberately resets to 0 when status becomes `uploading`; `seeders` and `speed` keys disappear (not zero) outside `downloading`/`magnet_conversion`; `ended` on a freshly added cached torrent carries the date Real-Debrid first cached the content, not the add time — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- `selectFiles` answers `404 {"error":"parameter_missing","error_code":1}` while the torrent is still in `magnet_conversion` even when `files=all` was sent — the error message is misleading; the torrent is still alive — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- Metadata resolution gives up at **~318 s** (`magnet_conversion` → `magnet_error`); a magnet with no reachable peers never reaches a webseed — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)

**Unrestrict / downloads / streaming**
- `POST /unrestrict/link` with `link`, optional `password`, optional `remote=0|1` returns `id, filename, filesize, link (original), host, chunks, crc, download (generated URL), streamable`; multi-output sources (e.g. YouTube) add `alternative[] {id, filename, download, type}` — [Real-Debrid API docs](https://api.real-debrid.com/)
- `POST /unrestrict/check` is **public** (no auth) and returns `{host, link, filename, filesize, supported}`; `503` = file unavailable — [Real-Debrid API docs](https://api.real-debrid.com/)
- `GET /downloads` lists minted links (`id, filename, mimeType, filesize, link, host, chunks, download, generated`), same 5000/100 pagination, `X-Total-Count` header; `DELETE /downloads/delete/{id}` returns 204 — [Real-Debrid API docs](https://api.real-debrid.com/)
- `GET /streaming/transcode/{id}` returns server-side transcoding links (`apple` M3U8, `dash` MPD, `liveMP4`, `h264WebM`), and `GET /streaming/mediaInfos/{id}` returns container/codec/audio/subtitle metadata — [Real-Debrid API docs](https://api.real-debrid.com/)
- Host support: `GET /hosts`, `/hosts/status` (with `competitors_status`), `/hosts/regex`, `/hosts/regexFolder`, `/hosts/domains` — all **public** — [Real-Debrid API docs](https://api.real-debrid.com/)
- Link lifetime (community, measured): unrestricted `*.download.real-debrid.com` links expire after **7 days**; `/d/` cached links last longer than 7 days and were all still unrestrictable at 1–2 months, all dead by ~3 months (`hoster_unavailable`) — [DMM Real-Debrid behaviour](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior)
- Link IDs come in 13-char (≈70%) and 16-char (≈30%) forms. Truncating to 13 chars lets **any** premium account unrestrict the link; the full 16-char ID is account-bound and returns `unavailable_file` to everyone else — [DMM Real-Debrid behaviour](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior)
- Unrestricted links are IP-bound by **server-side tracking, not refusal**: the CDN serves a foreign IP with 206, but multi-IP use earns an account-sharing warning. The notes say to pass the downloader's IP to `unrestrict/link` via an `ip` parameter — that parameter is not in the current public docs — [DMM Real-Debrid behaviour](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior) vs [Real-Debrid API docs](https://api.real-debrid.com/)
- Deleting a `/downloads` row revokes the minted code: never-fetched → every host 404 `invalid_download_code`; fetched once → the serving host keeps answering 200 while all others 404. Re-unrestricting the same link returned the same dead id for **75 s**, minting a new one only at t+81 s — [DMM Real-Debrid behaviour](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior)
- Every unrestrict mints a persistent `/downloads` row; a benchmark account grew to **12,469** then **18,768** entries, and startup pages the whole list 5,000 at a time — [DMM debrid baseline](https://notes.debridmediamanager.com/zurg/internals/debrid-baseline)

**Throttling and filtering (community-measured)**
- Adds need **≥20 s spacing**: six clean releases at 10 s intervals were refused 6/6; the same six at 20 s succeeded 6/6. The refusal is HTTP **451** with `infringing_file`, i.e. indistinguishable from a name block, and the throttle has memory across minutes of quiet — [DMM Real-Debrid provider notes](https://notes.debridmediamanager.com/zurg/providers/realdebrid)
- Since **2026-10-14** eleven filename substrings are refused outright (`WEB-DL`, `WEB.x264`, `WEB.H264` case-sensitive; `WEBRip, BDRip, HDRip, DVDRip, HDTV.x264, HDTV.XviD, BluRay.x264, p.BluRay.DTS` case-insensitive) — [DMM Real-Debrid provider notes](https://notes.debridmediamanager.com/zurg/providers/realdebrid)
- A second copy of content the account already holds is accepted but never downloads (0% / 0 seeders forever); Real-Debrid does not deduplicate by infohash — [DMM Real-Debrid provider notes](https://notes.debridmediamanager.com/zurg/providers/realdebrid); [DMM debrid baseline](https://notes.debridmediamanager.com/zurg/internals/debrid-baseline)
- Per-host connection ceiling of **32** (dropped at TCP layer), undocumented — [DMM debrid baseline](https://notes.debridmediamanager.com/zurg/internals/debrid-baseline)
- `/torrents?limit=1&filter=active` + `/torrents/activeCount` are the cheap idle change-detection pair (11.4 calls/min idle) — [DMM debrid baseline](https://notes.debridmediamanager.com/zurg/internals/debrid-baseline)

### Inferences
- A client cannot honestly answer "is this hash cached?" before adding. The only reliable pre-add signal is a local cache of hashes previously observed as `downloaded`, or a `/downloads` probe of stored `/d/` links.
- Because 429s count toward the 250/min budget, retry logic must be a single global token bucket that pauses *all* workers, not per-request retries.
- The 451-on-throttle collision means "infringing" and "too fast" cannot be distinguished by status; the only discriminator is timing/history.
- Cached-only probing costs two round trips and ~0.5–1.5 s, so a 2 s window at 250 ms polling is sufficient; longer windows only spend budget.

### Gaps
- No official statement of the historical per-call hash cap for `instantAvailability` survives; community clients chunked arbitrarily (often 50–100). Not verifiable now that the endpoint is gone.
- The `ip` parameter on `unrestrict/link` is used by zurg but absent from the current docs; whether it is officially supported or legacy is unknown.
- Real-Debrid documents no `Retry-After`/rate-limit headers on 429; only the bare status is documented.

## AllDebrid: instant, upload, status, unlock/streaming, rate limits, IP restrictions

### Takeaway
AllDebrid's v4 API is 12 req/s and 600 req/min per key, and it has **no cache probe**: `/v4/magnet/instant` now answers HTTP 404 "Endpoint doesn't exist". The only cache signal is the per-magnet `ready` boolean on `magnet/upload`, which means a cache miss requires deleting the magnet you just added. `/v4/magnet/status` is also gone; v4.1 is the only status endpoint.

### Cited Findings
**Auth, envelope, limits**
- Endpoints are namespaced `/v4/` and `/v4.1/` under `https://api.alldebrid.com/`; since 2025-01-15 the API accepts POST and uses POST by default, and "agent and version requirements" were removed — [AllDebrid API docs](https://docs.alldebrid.com/)
- Auth: `Authorization: Bearer <apikey>`; keys from the apikey dashboard or the PIN flow. Auth error codes: `AUTH_MISSING_APIKEY`, `AUTH_BAD_APIKEY`, `AUTH_BLOCKED` ("geo-blocked or ip-blocked"), `AUTH_USER_BANNED` — [AllDebrid API docs](https://docs.alldebrid.com/)
- Response envelope is always `{"status":"success","data":{…}}` or `{"status":"error","error":{"code","message"}}`; HTTP is 200 for success, 404 for unknown endpoint, 429 for rate limit, 5xx for server errors — [AllDebrid API docs](https://docs.alldebrid.com/)
- Documented rate limits: **12 requests/second and 600 requests/minute**; excess returns **429 or 503**; the docs advise throttling or grouped calls — [AllDebrid API docs](https://docs.alldebrid.com/)
- `AUTH_BLOCKED` doubles as a new-location challenge: the error carries a `token`, and `POST /v4/user/verif {token}` returns `verif: waiting|allowed|denied` plus the `apikey` when allowed; `POST /user/verif/resend` resends once — [AllDebrid API docs](https://docs.alldebrid.com/)
- PIN auth: `GET /v4.1/pin/get` → `{pin, check, expires_in: 600, user_url, base_url}`; poll `POST /v4/pin/check {pin, check}` until `activated:true` and `apikey` is returned; endpoint lives 10 minutes — [AllDebrid API docs](https://docs.alldebrid.com/)
- Demo keys `staticDemoApikeyPrem` / `...Tria` / `...Free` return canned data with `"demo": true`, useful for client tests — [AllDebrid API docs](https://docs.alldebrid.com/)

**Cache checking**
- `/v4/magnet/instant` is **absent** from the current endpoint list — [AllDebrid API docs](https://docs.alldebrid.com/)
- Live probe 2026-12-11: `POST https://api.alldebrid.com/v4/magnet/instant` with a demo key returns **HTTP 404** `{"status":"error","error":{"code":"404","message":"Endpoint doesn't exist"}}` — [probe](https://api.alldebrid.com/v4/magnet/instant)
- The endpoint existed historically: legacy clients POSTed `magnets[]=<hash>` and read `data.magnets[].instant` — [go-debrid alldebrid legacy client](https://github.com/Deflix-tv/go-debrid/blob/main/alldebrid/legacy.go); [Umbrella addon alldebrid.py](https://raw.githubusercontent.com/umbrellaplug/umbrellaplug.github.io/master/piers/plugin.video.umbrella/resources/lib/debrid/alldebrid.py)
- Consequence measured on live accounts: "AllDebrid has no separate cache probe", so the `ready` flag on upload is the whole cache signal; "a false `ready` means the magnet is already added" and a cached-only path "has to delete the miss" — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- Cross-check: a third-party addon comparison still lists AllDebrid cache check as available — [Magnetio addon listing](https://stremio-addons.net/addons/magnetio); contradicted by the live 404 probe above.

**Upload / add**
- `POST /v4/magnet/upload` with `magnets[]` (magnet URI **or** bare 40-hex hash; also accepted as GET params) returns per entry `{magnet, hash, name, size, ready, id}` or a per-entry `error`. `ready:true` means already available — [AllDebrid API docs](https://docs.alldebrid.com/)
- `POST /v4/magnet/upload/file` is multipart `files[]` and returns results under **`files`**, not `magnets`, with the same fields — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle); [AllDebrid API docs](https://docs.alldebrid.com/)
- A bare hash for content AllDebrid has never seen comes back `name:"noname", size:0`; the `.torrent` upload path is the only way to get real name/size for a private release — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- Documented caps: `MAGNET_TOO_MANY_ACTIVE` = 30 active magnets, `MAGNET_TOO_MANY` = 1000 magnets across all tabs, `MAGNET_TOO_LARGE`/`MAGNET_MAGNET_TOO_BIG` = 1 TB, plus `MAGNET_MUST_BE_PREMIUM`, `MAGNET_NO_SERVER` — [AllDebrid API docs](https://docs.alldebrid.com/)
- `MAGNET_CANT_BOOTSTRAP` = "Not downloaded in 20 min"; `MAGNET_TOOK_TOO_LONG` = >72 h; `MAGNET_LINKS_REMOVED` = removed from hoster — [AllDebrid API docs](https://docs.alldebrid.com/)

**Status and files**
- `POST /v4.1/magnet/status` takes optional `id` and optional `status` filter (`active|ready|expired|error`); without `id` it returns `data.magnets` as a **list**, with `id` it is an **object** — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle); [AllDebrid API docs](https://docs.alldebrid.com/)
- Magnet fields: `id, filename, size, status, statusCode, downloaded, uploaded, seeders, downloadSpeed, uploadSpeed, uploadDate, completionDate, files[]` (files only when a single magnet is requested) — [AllDebrid API docs](https://docs.alldebrid.com/)
- Status codes: 0 In queue, 1 Downloading, 2 Compressing/Moving, 3 Uploading, 4 Ready; 5–15 are error states (upload fail, unpack error, 20-min timeout, too big, internal, >72 h, deleted on hoster, processing failed, tracker error, no peer) — [AllDebrid API docs](https://docs.alldebrid.com/)
- `/v4/magnet/status` was removed in favour of v4.1 and returns `{"status":"error","error":{"code":"DISCONTINUED"},"deprecated":true}`; probe 2026-12-11 with a demo key returned HTTP 200 with `"deprecated": true` — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle); [probe](https://api.alldebrid.com/v4/magnet/status)
- Progress is `downloaded / size`, both integer bytes; there is no percentage. During `Uploading`, progress lives in `uploaded`/`uploadSpeed` while `downloadSpeed` is 0. `Ready` drops six progress fields entirely — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- Worst observed behaviour: `Downloading` with `size:0` and every counter at zero for **580 s and 622 s** before completing normally — a 10-minute no-movement timeout would kill healthy jobs — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- `POST /v4/magnet/files` returns the file tree for one or more magnet ids; `POST /v4/magnet/delete {id}` and `/magnet/restart {id}` manage them — [AllDebrid API docs](https://docs.alldebrid.com/)
- Live Mode (`session` + `counter`) returns only deltas, `fullsync:true` on first call, empty `magnets` when unchanged — [AllDebrid API docs](https://docs.alldebrid.com/)

**Links**
- `POST /v4/link/unlock` with `link` (+ optional `password`) → `{link, host, filename, paws, filesize, streams[], id, hostDomain, delayed}`; `delayed` is an ID for the delayed-link flow — [AllDebrid API docs](https://docs.alldebrid.com/)
- Delayed links: `POST /v4/link/delayed {id}` → `status` 1 processing / 2 link ready / 3 error, `time_left`, `link`; poll every **≥5 s** — [AllDebrid API docs](https://docs.alldebrid.com/)
- Streaming sources with multiple qualities: `link/unlock` returns `streams[] {id, ext, quality, filesize, proto}`; `POST /v4/link/streaming {id, stream}` returns either a download `link` or a `delayed` id — [AllDebrid API docs](https://docs.alldebrid.com/)
- `POST /v4/link/infos` accepts an **array** `link[]` and returns `infos[]` with per-link `{link, filename, size, host, hostDomain}` or a per-link `error` (`LINK_HOST_NOT_SUPPORTED`, `LINK_DOWN`, `LINK_PASS_PROTECTED`, `LINK_TEMPORARY_UNAVAILABLE`) — [AllDebrid API docs](https://docs.alldebrid.com/)
- `POST /v4/link/redirector {link}` returns encrypted `https://redirect.alldebrid.com/…` links that are only valid when passed to `link/unlock` or `link/infos` — [AllDebrid API docs](https://docs.alldebrid.com/)
- Unlock errors to branch on: `LINK_TOO_MANY_DOWNLOADS`, `LINK_HOST_FULL`, `LINK_HOST_LIMIT_REACHED`, `MUST_BE_PREMIUM`, `FREE_TRIAL_LIMIT_REACHED` ("7 days // 25GB downloaded or host uneligible"), `NO_SERVER` ("Servers are not allowed to use this feature. Visit alldebrid.com/vpn if you're using a VPN") — [AllDebrid API docs](https://docs.alldebrid.com/)
- `GET /v4.1/user/hosts` returns per-host `quota`, `quotaMax`, `quotaType` (`traffic` MB or `nb_download`) and `limitSimuDl` (remaining simultaneous download slots); quotas reset daily for premium — [AllDebrid API docs](https://docs.alldebrid.com/)
- Per-host connection ceiling of **32** (33rd gets HTTP 429), undocumented; AllDebrid mints a fresh delivery hostname per unlock — [DMM AllDebrid provider notes](https://notes.debridmediamanager.com/zurg/providers/alldebrid)
- AllDebrid hands out null-routed CDN hosts (`l4m5n6/l7p8q9/c1uw74.debrid.it` → 0.0.0.0) for ~15.6% of resolved links in one sample; the correct client response is to **re-unlock** (new host) rather than reduce concurrency — [DMM debrid baseline](https://notes.debridmediamanager.com/zurg/internals/debrid-baseline)

### Inferences
- A cache-check call per hash is impossible; the practical design is "upload → read `ready` → delete on miss", which costs one add + one delete per candidate and consumes the 30-active-magnet budget transiently.
- Because unlock returns a *new* hostname each time, link caching is cheap but host-level failures are transient and self-healing on re-unlock.
- Datacenter egress is effectively unsupported (`NO_SERVER`); any server-side component needs residential egress.

### Gaps
- No public date or announcement for the removal of `/magnet/instant`; only the live 404 and its absence from docs.
- Whether AllDebrid delivery links are IP-bound is not documented; only `AUTH_BLOCKED` (API) and `NO_SERVER` (datacenter) are documented.
- The 30-active/1000-total magnet caps are documented as error text, not as a limits section; enforcement details are unverified.

## Premiumize: cache/check, transfer/create, item/list, directdl, fair use, OAuth

### Takeaway
Premiumize is the most cache-friendly of the five: `POST /cache/check` accepts an `items[]` array of links, magnets or info hashes and returns parallel arrays, and hits cost no fair-use quota. It also returns **HTTP 200 for business errors**, so clients must parse `status`/`code` rather than trust status codes. Transcoding has been retired; `stream_link` now mirrors `link`.

### Cited Findings
**Auth**
- Endpoints accept either an API key or an OAuth access token in `Authorization: Bearer`; legacy `?apikey=` and `?pin=` query/body params still work — [Premiumize API docs](https://www.premiumize.me/api)
- OAuth client registration at `/registerclient`; authorize at `https://www.premiumize.me/authorize`, token at `https://www.premiumize.me/token`; the only scope is `full` — [Premiumize API docs](https://www.premiumize.me/api)
- Flows: Authorization Code + PKCE (recommended; `code_verifier` 43–128 chars, `code_challenge` = base64url(SHA-256(verifier))), Device Code for TVs (`response_type=device_code` → `verification_uri`, `user_code` in `xxxx-xxxx`, `expires_in` 600, `interval` 5), plain Authorization Code, legacy password and implicit — [Premiumize API docs](https://www.premiumize.me/api)
- Device polling errors are HTTP **400** with `error` values `authorization_pending`, `slow_down`, `access_denied`, `invalid_grant`; the docs advise adding 5 s to the interval on `slow_down` — [Premiumize API docs](https://www.premiumize.me/api)

**Envelope and errors**
- Every endpoint returns `{"status":"success", …}` or `{"status":"error","message":…,"code":…}`; **HTTP is 200 for normal responses including business-logic errors**, 500 only for catastrophic failures — [Premiumize API docs](https://www.premiumize.me/api)
- Error codes grouped by retry semantics: transient `link_generation_failed`, `transient_error`; semi-permanent `service_down`, `service_limit_reached`, `account_limit_reached`, `rate_limit_reached`, `semi_permanent_error`; permanent `service_unsupported`, `not_found`, `authentication_failed`, `permission_denied`, `invalid_request`, `permanent_error`; `unknown_error` is the only one on HTTP 500 — [Premiumize API docs](https://www.premiumize.me/api)
- No numeric request-per-second limit is documented; `rate_limit_reached` is the signal. A production client parks the account for **60 s** on that code — [DMM Premiumize provider notes](https://notes.debridmediamanager.com/zurg/providers/premiumize)

**Cache**
- `POST /api/cache/check` with `items[]` returns parallel arrays indexed by request order: `response` (booleans), `filename`, `filesize` (strings, `0` on miss) — [Premiumize API docs](https://www.premiumize.me/api)
- Items may be "any link that Premiumize supports: Containers, direct links, magnet URLs, torrent info hashes" — [go-debrid premiumize client](https://github.com/Deflix-tv/go-debrid/blob/main/premiumize/client.go)
- The cache lookup "does not use up any fair use quota"; a hit is available instantly at 100% availability; lookup is by link, filehash or magnet; the cache is best-effort (`/services/list` lists services whose links *can* be looked up, "a hit is not guaranteed") — [Premiumize blog: API best practices for the cache](https://blog.premiumize.me/old-api-phaseout-new-api-changes-and-best-practices-for-the-cache); [Premiumize API docs](https://www.premiumize.me/api)
- `transcoded` in the cache response is now a vestigial extension heuristic (`null` on miss, `true` if any cached file has a video extension) — do not use — [Premiumize API docs](https://www.premiumize.me/api)

**Transfers, items, direct links**
- `POST /api/transfer/create` with `src` (URI string or multipart file), optional `folder_id`, `password` → `{id, name}`; container sources (`.dlc/.ccf/.rsdf`) return `{"status":"success","type":"container","content":[…links…]}` — [Premiumize API docs](https://www.premiumize.me/api)
- `POST /api/transfer/directdl` with `src` generates links **without storing** in the cloud; response `content[{path,size,link}]`, one entry per file for magnets/torrents — [Premiumize API docs](https://www.premiumize.me/api)
- `GET /api/transfer/list` → `transfers[{id,name,status,progress,message,folder_id,file_id,created_at}]`, status ∈ `queued|running|finished|seeding|error`, `progress` 0.0–1.0 — [Premiumize API docs](https://www.premiumize.me/api)
- `GET /api/item/listall` → `files[{id,name,path,size,created_at,mime_type}]`; `GET /api/folder/list?id=|path=` returns `content[]` where files carry `size`, `mime_type`, `link`; `GET /api/item/details?id=` for one file — [Premiumize API docs](https://www.premiumize.me/api)
- `POST /api/zip/generate` with `files[]`/`folders[]` is **synchronous** and returns `{location}`; filename is encoded in the URL, no `Content-Disposition` — [Premiumize API docs](https://www.premiumize.me/api)
- `GET /api/services/list` → `cache[]`, `directdl[]`, `queue[]`, `fairusefactor{}`, `aliases{}`, `regexpatterns{}`; use `fairusefactor` to prefer cheaper hosts — [Premiumize API docs](https://www.premiumize.me/api)

**Fair use**
- `GET /api/account/info` → `customer_id, premium_until, limit_used` (fraction 0–1), `booster_points` — [Premiumize API docs](https://www.premiumize.me/api)
- Official help: 1000 points at start and 1000 maximum, **30 points added daily at 00:00 UTC**, 1 point ≈ 1 GB, 1 TB cloud storage included and not billed against points; booster points cover overflow and extra storage at 1/30 point per GB per day — [Premiumize help: How much can I download?](https://www.premiumize.me/help/article/download-limit)
- Conflicting official copy: the reamaze KB says "every day … another 100 points" and frames it as up to 3 TB/month — [Premiumize KB mirror](https://premiumize.reamaze.com/kb/technical/download-limit); contradicted by [Premiumize help](https://www.premiumize.me/help/article/download-limit)
- Per-service multipliers apply (e.g. Usenet factor 2 means 100 GB costs 200 points) — [Premiumize blog: fair use and boosters](https://blog.premiumize.me/fair-use-boosters-and-other-limits)

**Retired features**
- Transcoding infrastructure is retired: `stream_link` "will always equal `link` or `null`", `transcode_status` is a dummy (`good_as_is`/`not_applicable`), and `directlink` is identical to `link` — [Premiumize API docs](https://www.premiumize.me/api)
- Generated delivery URLs "work for anyone who has them" and are not IP-bound; delivery quotas are the account's own — [DMM Premiumize provider notes](https://notes.debridmediamanager.com/zurg/providers/premiumize)
- Premiumize answers a missing key and a wrong key identically (`authentication_failed`), and `download_tokens`/`strm_link_token` rotation is refused outright — [DMM Premiumize provider notes](https://notes.debridmediamanager.com/zurg/providers/premiumize)

### Inferences
- Cache checking is the only provider here where a client can pre-filter hundreds of candidates with zero quota cost and zero side effects, making Premiumize the natural "probe first" backend in a multi-provider design.
- Because errors are HTTP 200, generic HTTP retry middleware is useless; retry must key off `code`.
- The retired transcode path means clients must decode/remux locally or rely on player capabilities; `stream_link` is not a fallback.

### Gaps
- No documented per-request cap for `items[]` in `/cache/check`; clients chunk conservatively.
- Delivery-link TTL is not documented; only that URLs are bearer-style and not IP-bound.
- The fair-use refill figure conflicts between two official Premiumize pages (30 vs 100 points/day); the newer help page says 30.

## TorBox: checkcached, createtorrent, mylist, requestdl, plans, download vs stream

### Takeaway
TorBox is the only one of the five with a working non-destructive batch cache probe: `GET /torrents/checkcached?hash=a,b,c&format=object|list`, roughly 100 hashes per request. Its constraints are slot-based (3/5/10 active torrents by plan) and its `requestdl` endpoint is a **budget** (~100 calls then a 5-minute account-wide 429), not a smooth rate.

### Cited Findings
**Auth and envelope**
- All paths are under `https://api.torbox.app/v1/api`; auth is `Authorization: Bearer <key>` **except** `requestdl`, which takes the key as the `token` query parameter so the URL itself can be used as a link — [TorBox docs: getting started](https://api-docs.torbox.app/docs/getting-started); [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- Standard envelope `{success, error, detail, data}` — [TorBox docs: getting started](https://api-docs.torbox.app/docs/getting-started)
- A free key gets `PLAN_RESTRICTED_FEATURE` on every library request; a lapsed paid plan degrades to free — [DMM TorBox provider notes](https://notes.debridmediamanager.com/zurg/providers/torbox)

**Cache**
- `GET /v1/api/torrents/checkcached` takes comma-separated hashes in `hash` ("around 100 per request; repeat `hash` for more") and `format=object|list` — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- It is non-destructive: in a measured campaign it was asked about nine hashes before anything was added and returned the correct cached/uncached split — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- There is also `GET /torrents/torrentinfo` for hash-level metadata, and `checkcached` exists for usenet (`/usenet/checkcached`) — [TorBox.py endpoint table](https://github.com/eliasbenb/TorBox.py/blob/main/README.md)

**Add / control / list**
- `POST /v1/api/torrents/createtorrent` is `multipart/form-data` with **either** `magnet` or `file`; optional `seed` (`1` auto, `2` seed, `3` don't), `allow_zip`, `name`, `as_queued`, `add_only_if_cached` (miss → `404 DOWNLOAD_NOT_CACHED`) — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- Success returns `{"success":true,"error":null,"detail":"…","data":{"hash","torrent_id","auth_id"}}`; `detail` indicates whether it was cached — [TorBox docs: getting started](https://api-docs.torbox.app/docs/getting-started); [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- The multipart part name must be `file`; any other name yields `MISSING_REQUIRED_OPTION` ("You must provide either a file or magnet link") — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- There is **no per-file selection**; adding a torrent fetches all of it and repair re-adds the release entire — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents); [DMM TorBox provider notes](https://notes.debridmediamanager.com/zurg/providers/torbox)
- `GET /v1/api/torrents/mylist?id=&offset=&limit=1000&bypass_cache=true` returns an object when `id` is given, otherwise a list; the list is only refreshed every **600 s** unless `bypass_cache` — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- `POST /v1/api/torrents/controltorrent` takes JSON `{torrent_id | all:true, operation}` with operations `reannounce`, `delete`, `resume` — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- Torrent states include `downloading, uploading, stalled (no seeds), paused, completed, cached, metaDL, checkingResumeData` plus qBittorrent states — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- Wire fields: `progress` is a **fraction of one**, `seeds`, `peers`, `download_speed`, `upload_speed`, `eta` (seconds; **8640000** is the "unknown" sentinel), `total_downloaded`, `availability` (goes to −1), `download_path` — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- `size` is **−1** while in `checking`; `download_finished:true` with `download_present:false` is a normal finalizing window lasting ~9.6 s on a 754 MiB file — treating it as failure deletes healthy downloads — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)
- Deleting/getting an unknown id returns **HTTP 500** `{"success":false,"error":"DATABASE_ERROR"}`, indistinguishable from an outage by status code — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)

**Download links (download vs stream)**
- `GET /v1/api/torrents/requestdl?token=…&torrent_id=…&file_id=…` returns a CDN link; `zip_link=true` returns a zip of the whole torrent — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- The link "opens … for **3 hours** for downloads"; the limit applies only to *starting* a download, after which it can run as long as needed — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- **Permalink** pattern: `…/requestdl?token=APIKEY&torrent_id=N&file_id=N&redirect=true` redirects (302) to a fresh CDN link, so clients can store a stable URL and avoid one API call per playback; `user_ip` selects the nearest CDN when requesting on a user's behalf — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- Batch variants exist: `GET` and `POST /torrents/requestdl` plural forms for many files at once — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)
- There is no separate "stream" endpoint: playback uses the same CDN link. TorBox exposes `redirect=true` instead of a stream-specific flag — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents)

**Limits and plans**
- Rate limits are per **API token**, not per IP; no edge rate limiting. Default **300/min**; `createtorrent`/`asynccreatetorrent` are **300/min** *and* **60 uncached torrents/hour shared across both**; usenet/webdl create **60/hour**; `/notifications/test` 3/hour; `/vendors` 1/sec — [TorBox rate limits](https://api-docs.torbox.app/docs/rate-limits)
- Over-limit responses are **429** with error `RATE_LIMIT_EXCEEDED` and the limit in `detail`, plus headers `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset`, `Retry-After`; IP whitelisting is no longer accepted — [TorBox rate limits](https://api-docs.torbox.app/docs/rate-limits)
- Worked example from the docs: 250 cached + 50 uncached through one endpoint in a minute hits the per-minute cap and leaves 10 uncached for the rest of the hour — [TorBox rate limits](https://api-docs.torbox.app/docs/rate-limits)
- Active slots by plan (community table): Free 1 (API unusable), Essential **3**, Standard **5**, Pro **10**; an unreadable plan is treated as 3 — [DMM TorBox provider notes](https://notes.debridmediamanager.com/zurg/providers/torbox)
- `requestdl` behaves as a budget, not a rate: a 429 with `Retry-After: 300` arrived at cumulative call **100** when fired flat-out and at call **94** when paced to 1/s; the lockout is account-wide — [DMM TorBox provider notes](https://notes.debridmediamanager.com/zurg/providers/torbox)
- The 21st simultaneous connection to one CDN host gets 429 (per host, not per key); undocumented — [DMM TorBox provider notes](https://notes.debridmediamanager.com/zurg/providers/torbox)
- Other error strings seen in practice: `DOWNLOAD_TOO_LARGE`, `ACTIVE_LIMIT`, `MISSING_REQUIRED_OPTION`, `PLAN_RESTRICTED_FEATURE` — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents); [DMM TorBox provider notes](https://notes.debridmediamanager.com/zurg/providers/torbox)
- A `.torrent` upload resolves metadata immediately; a bare hash with no DHT swarm stays in `checking` with `size:-1` indefinitely (still there at a 910 s cap) — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle)

### Inferences
- A client can pre-filter a hundred hashes per call cheaply, but must budget `requestdl` separately from general API calls: a library scan that resolves every file once will exhaust the ~100-call allowance and lock the account for 5 minutes.
- Because `download_finished` precedes `download_present`, any state machine must treat that pair as `finalizing`, not failure.
- `add_only_if_cached` effectively provides an atomic cache-gated add, avoiding the add/delete churn AllDebrid requires.

### Gaps
- TorBox's official docs do not publish the slot counts per plan; the 3/5/10 table is community-observed.
- No documented TTL for the `redirect=true` permalink itself (only that resetting the API key or deleting the item invalidates it).
- The exact `checkcached` server-side cap ("around 100") is approximate in the docs.

## Debrid-Link: auth, seedbox/downloader endpoints, cache checking

### Takeaway
Debrid-Link exposes a clean v2 REST surface at `https://debrid-link.fr/api/v2/` with `Authorization: Bearer`, separate `seedbox/` (torrents) and `downloader/` (hoster links) namespaces, and per-object `stream/transcode` endpoints. Its documented cache probe `seedbox/cached` still exists on the wire (HTTP 401 `badToken`, not 404), but at least one major client treats cache checking as retired — a conflict clients must handle defensively.

### Cited Findings
- Base URL `https://debrid-link.fr/api/v2/` with `Authorization: Bearer <token>`; the client library defaults to `.fr` and appends `ip` to GET params/POST forms when configured — [DebridLinkClient.js](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js)
- Error envelope is flat, not nested: `{"success":false,"error":"badToken","error_description":"The authentication token is invalid or expired."}` with HTTP 401 — [probe 2026-12-11](https://debrid-link.fr/api/v2/seedbox/cached?url=dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c)
- Account: `GET account/infos`; `POST account/update` (`https, themeDark, forceTranscode, hideOldLinks, avatarUrl`) — [DebridLinkClient.js](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js)
- Seedbox: `GET seedbox/list?ids&page&perPage=50`, `GET seedbox/activity` (lightweight status), `POST seedbox/add {url, wait, async}`, `GET seedbox/cached?url`, `DELETE seedbox/{ids}/remove`, `POST seedbox/{id}/zip {ids}`, `POST seedbox/{id}/config {'files-unwanted': ids}`, `GET seedbox/limits`, `GET seedbox/limits/compare` — [DebridLinkClient.js](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js)
- Downloader (hoster links): `GET downloader/list?page&perPage`, `POST downloader/add {url, password}`, `DELETE downloader/{ids}/remove`, `GET downloader/hosts?types&keys`, `GET downloader/domains`, `GET downloader/limits` — [DebridLinkClient.js](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js)
- Files/streaming: `GET files/{idParent}/list?page&perPage`, `POST stream/transcode/add {id}`, `GET stream/transcode/{id}/infos` — [DebridLinkClient.js](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js)
- `seedbox/add` accepts a magnet, a torrent URL, or an info hash; `wait=true` makes the call block until the torrent is described, which is when `seedbox/{id}/config` can exclude files — [Debrid-Link API v2 MCP server description](https://lobehub.com/mcp/sigmundwei-sys-debrid-link-mcp-server)
- Error codes a client must map: `badToken`/`badSign` (bad credential), `floodDetected` (park the account **1 hour**), `maxTorrent`/`maxData`/`maxLink` and `…Host` variants (daily add/traffic quota), `serverNotAllowed`/`maintenanceHost`/`maxTransfer` (temporarily unavailable), `badId` (torrent gone) — [DMM Debrid-Link provider notes](https://notes.debridmediamanager.com/zurg/providers/debridlink)
- Limits (community): **20 active slots**, **8 concurrent API requests**, content expires, and "there is no cache check — Debrid-Link retired that endpoint and zurg does not use it" — [DMM Debrid-Link provider notes](https://notes.debridmediamanager.com/zurg/providers/debridlink)
- Contradiction: the client library still ships `seedbox.cached('hash1,hash2')` and the route answers 401 (auth) rather than 404 — [DebridLinkClient.js](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js); [probe](https://debrid-link.fr/api/v2/seedbox/cached?url=dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c). A third-party comparison also lists Debrid-Link cache check as "No" — [Magnetio addon listing](https://stremio-addons.net/addons/magnetio)
- Official site claims **up to 400 GB/day** of seedbox traffic and 41 supported downloader hosts — [Debrid-Link seedbox info](https://www.debrid-link.com/infos/seedbox); [Debrid-Link home](https://debrid.link)
- API key management is at `debrid-link.fr/webapp/apikey`; the API doc page itself is JavaScript-rendered and not machine-readable — [DMM Debrid-Link provider notes](https://notes.debridmediamanager.com/zurg/providers/debridlink); [Debrid-Link API doc](https://debrid-link.com/api_doc)
- `download_tokens`/`strm_link_token` rotation is refused: file IDs belong to the listing account, so a second account is a separate provider entry — [DMM Debrid-Link provider notes](https://notes.debridmediamanager.com/zurg/providers/debridlink)

### Inferences
- Because `seedbox/cached` still routes but is declared retired by the largest consumer, a client should implement it behind a capability flag with a fallback of "add and inspect the response".
- `wait=true` on `seedbox/add` is the only way to get a deterministic "is this cached" answer without a separate probe, at the cost of a long-running request.
- `floodDetected` penalising for an hour means Debrid-Link requires the most conservative pacing of the five.

### Gaps
- No official, machine-readable spec for Debrid-Link v2 was retrievable; endpoint list is reconstructed from a maintained client library plus a live 401 probe.
- Whether `seedbox/cached` returns data (vs. being a stub) could not be verified without an account.
- The 20-slot / 8-concurrent / 400 GB-day figures are community or marketing claims, not API-documented limits.

## Cross-cutting: link lifetime, IP binding, refresh, retry/backoff, status codes, redirects, User-Agent

### Takeaway
There is no common contract. TTLs range from 3 hours (TorBox) to 7 days (Real-Debrid unrestricted) to ~3 months (Real-Debrid cached `/d/` links); error signalling ranges from HTTP 429 + headers (TorBox) to HTTP 200 with a `code` string (Premiumize); and IP binding ranges from explicit tracking (Real-Debrid) to none (Premiumize). A portable client needs a per-provider policy object, not shared retry middleware.

### Cited Findings
| Concern | Real-Debrid | AllDebrid | Premiumize | TorBox | Debrid-Link |
|---|---|---|---|---|---|
| Direct-link TTL | 7 days (unrestricted); `/d/` cached links ~3 months — [DMM](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior) | not documented; new host per unlock — [DMM](https://notes.debridmediamanager.com/zurg/providers/alldebrid) | not documented; not IP-bound — [DMM](https://notes.debridmediamanager.com/zurg/providers/premiumize) | 3 h to *start* a download — [TorBox](https://api-docs.torbox.app/docs/torrents) | not documented |
| IP binding | tracked, not refused; multi-IP = account-sharing warning — [DMM](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior) | undocumented; datacenter IPs refused (`NO_SERVER`) — [AD docs](https://docs.alldebrid.com/) | none — [DMM](https://notes.debridmediamanager.com/zurg/providers/premiumize) | `user_ip` param to pick CDN — [TorBox](https://api-docs.torbox.app/docs/torrents) | undocumented |
| Replacing an expired link | re-`unrestrict`; same dead id for up to 81 s after a delete — [DMM](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior) | re-`link/unlock` (also fixes dead CDN hosts) — [DMM](https://notes.debridmediamanager.com/zurg/internals/debrid-baseline) | re-`transfer/directdl` or re-read `link` — [PM docs](https://www.premiumize.me/api) | rebuild permalink or re-`requestdl` — [TorBox](https://api-docs.torbox.app/docs/torrents) | re-`downloader/add` — [client](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js) |
| Rate-limit signal | 429 (counts toward quota) — [RD docs](https://api.real-debrid.com/) | 429 or 503 — [AD docs](https://docs.alldebrid.com/) | HTTP 200 `rate_limit_reached` — [PM docs](https://www.premiumize.me/api) | 429 + `Retry-After` — [TB docs](https://api-docs.torbox.app/docs/rate-limits) | `floodDetected`, 1 h — [DMM](https://notes.debridmediamanager.com/zurg/providers/debridlink) |
| "Not cached" | no probe; `unavailable_file` on evicted content — [DMM](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior) | `ready:false` on upload — [AD docs](https://docs.alldebrid.com/) | `response[i] == false` — [PM docs](https://www.premiumize.me/api) | `checkcached` false / `404 DOWNLOAD_NOT_CACHED` — [TB docs](https://api-docs.torbox.app/docs/torrents) | disputed (`seedbox/cached` vs "retired") |
| Infringing/blocked | HTTP 451 `infringing_file` (also used for throttling) — [DMM](https://notes.debridmediamanager.com/zurg/providers/realdebrid) | no dedicated code; `LINK_DOWN`/`MAGNET_LINKS_REMOVED` — [AD docs](https://docs.alldebrid.com/) | `service_unsupported` / `permission_denied` — [PM docs](https://www.premiumize.me/api) | `PLAN_RESTRICTED_FEATURE`, `DOWNLOAD_TOO_LARGE` — [DMM](https://notes.debridmediamanager.com/zurg/providers/torbox) | `maxTorrent`/`maxLink` quota codes — [DMM](https://notes.debridmediamanager.com/zurg/providers/debridlink) |

- Retry semantics differ in kind: Real-Debrid 429s are *counted*, so retrying extends the block and requires a global stall; TorBox 429s carry `Retry-After` and are per-token; AllDebrid returns 429 **or 503** for the same condition; Premiumize never signals via HTTP — [Real-Debrid docs](https://api.real-debrid.com/); [TorBox rate limits](https://api-docs.torbox.app/docs/rate-limits); [AllDebrid docs](https://docs.alldebrid.com/); [Premiumize docs](https://www.premiumize.me/api)
- Token refresh: Real-Debrid access tokens carry `expires_in` and a long-lived `refresh_token` (refresh via `/token`, `grant_type=http://oauth.net/grant_type/device/1.0`); AllDebrid and TorBox API keys have no refresh — rotation is a new key; Premiumize OAuth responses document `expires_in` but no refresh token in any flow — [Real-Debrid docs](https://api.real-debrid.com/); [AllDebrid docs](https://docs.alldebrid.com/); [Premiumize docs](https://www.premiumize.me/api); [TorBox docs](https://api-docs.torbox.app/docs/authentication)
- Redirect handling: TorBox `redirect=true` deliberately emits a 302 to a fresh CDN URL and clients should follow it per playback rather than persist the resolved URL; AllDebrid `redirect.alldebrid.com/...` links are "virtual" and only valid when submitted to `link/unlock`/`link/infos`; Real-Debrid CDN hosts serve the same 13-char code across numbered hosts — [TorBox docs](https://api-docs.torbox.app/docs/torrents); [AllDebrid docs](https://docs.alldebrid.com/); [DMM](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior)
- User-Agent: AllDebrid explicitly **removed** agent and version requirements on 2025-01-15, after which no UA is required; no other provider documents a UA requirement — [AllDebrid docs](https://docs.alldebrid.com/); [Real-Debrid docs](https://api.real-debrid.com/); [Premiumize docs](https://www.premiumize.me/api); [TorBox docs](https://api-docs.torbox.app/docs/getting-started)
- Verification: a `HEAD` can be answered incorrectly by some Real-Debrid servers, so link liveness should be checked with a one-byte ranged GET (`Range: bytes=0-0`) — [DMM Real-Debrid provider notes](https://notes.debridmediamanager.com/zurg/providers/realdebrid)
- Content removal is normal, not corruption: Real-Debrid evicts cached content (`unavailable_file`), AllDebrid removes magnets over time, TorBox removes content after the plan's retention window, Debrid-Link content "expires" — [DMM Real-Debrid behaviour](https://notes.debridmediamanager.com/zurg/internals/realdebrid-behavior); [DMM AllDebrid](https://notes.debridmediamanager.com/zurg/providers/alldebrid); [DMM TorBox](https://notes.debridmediamanager.com/zurg/providers/torbox); [DMM Debrid-Link](https://notes.debridmediamanager.com/zurg/providers/debridlink)

### Inferences
- A multi-provider client should model capabilities explicitly: `hasCacheProbe`, `cacheProbeIsDestructive`, `linkTtl`, `ipBound`, `errorInBody`, `rateLimitStyle`, `supportsFileSelection`, `supportsTranscode`.
- Only Real-Debrid supports per-file selection and server-side transcoding; TorBox and AllDebrid fetch whole torrents, and Premiumize has retired transcoding. A common UI must hide or emulate those features.
- Retry budgets should be per provider and per endpoint class: TorBox `requestdl` is a countable allowance, Real-Debrid `unrestrict/link` is the dominant 429 source, and Debrid-Link's flood penalty is an hour.

### Gaps
- No provider documents a formal `Retry-After` contract except TorBox; Real-Debrid and AllDebrid publish only the status code.
- CDN TTLs for AllDebrid, Premiumize and Debrid-Link are undocumented; only observed behaviour exists.
- Whether any provider rejects non-browser User-Agents at the CDN layer is unverified; no documentation claims it.

## Batch cache-check operations and their documented caps

### Takeaway
Only TorBox and Premiumize offer a real multi-item cache probe today. Real-Debrid's is gone, AllDebrid's is gone, and Debrid-Link's is disputed. Practical throughput: ~100 hashes/call on TorBox, unbounded-but-undocumented `items[]` on Premiumize, and "one add per hash" on Real-Debrid/AllDebrid.

### Cited Findings
- **TorBox**: `GET /v1/api/torrents/checkcached?hash=h1,h2,…&format=object|list`, "around 100 per request; repeat `hash` for more"; repeated `hash` params extend the batch — [TorBox docs: torrents](https://api-docs.torbox.app/docs/torrents). No hard numeric cap is stated.
- **Premiumize**: `POST /api/cache/check` with `items[]` returning parallel `response`/`filename`/`filesize` arrays; accepts links, magnets and info hashes; costs no fair-use points — [Premiumize docs](https://www.premiumize.me/api); [go-debrid client](https://github.com/Deflix-tv/go-debrid/blob/main/premiumize/client.go); [Premiumize blog](https://blog.premiumize.me/old-api-phaseout-new-api-changes-and-best-practices-for-the-cache)
- **Real-Debrid**: batch endpoint `/torrents/instantAvailability/{h1}/{h2}/…` disabled 2024-11-22 (`error_code` 37); no replacement; historical shape was one path segment per hash and clients chunked themselves — [DMM cast-torbox notes](https://raw.githubusercontent.com/debridmediamanager/debrid-media-manager/main/cast-torbox.md); [go-debrid](https://github.com/Deflix-tv/go-debrid/blob/main/realdebrid/client.go); [RD docs](https://api.real-debrid.com/)
- **AllDebrid**: `/v4/magnet/instant` removed (live 404); `magnet/upload` accepts an **array** `magnets[]` so multiple hashes can be submitted in one call, but each is added and must be deleted on miss; caps of 30 active and 1000 total magnets bound the batch size — [AD docs](https://docs.alldebrid.com/); [probe](https://api.alldebrid.com/v4/magnet/instant)
- **AllDebrid** also batches non-torrent link metadata: `POST /link/infos` takes `link[]` and returns per-link success/error — [AD docs](https://docs.alldebrid.com/)
- **Debrid-Link**: `seedbox/cached?url=` takes a single `url` in the maintained client signature (the README example passes a comma string); no documented multi-hash form — [DebridLinkClient.js](https://cdn.jsdelivr.net/npm/debrid-link-api@1.1.1/lib/DebridLinkClient.js)
- Real-Debrid's practical per-hash cost is two calls (`addMagnet`, `selectFiles`) plus polling; a cached torrent resolves in 0.43–1.54 s, so a "probe" of N hashes is 2N calls against 250/min — [DMM torrent lifecycle](https://notes.debridmediamanager.com/zurg/internals/torrent-lifecycle); [RD docs](https://api.real-debrid.com/)

### Inferences
- At 250 req/min, Real-Debrid can pre-check at most ~100 hashes/minute via add+select (2 calls each), and each miss costs a delete too, so effective throughput is closer to 60–80 hashes/minute.
- A cross-provider cache aggregator should query TorBox and Premiumize first (cheap, non-destructive), then fall back to add-and-inspect on Real-Debrid/AllDebrid for the remainder.
- Because Premiumize reports `filesize` as a string and TorBox reports `size` as an int (with `-1` sentinel), normalisation is required before comparing hits across providers.

### Gaps
- Premiumize publishes no maximum `items[]` length; whether the server truncates large batches is unknown.
- TorBox's "around 100" is approximate and has no documented hard failure mode above it.
- Debrid-Link's `seedbox/cached` semantics (single vs comma-separated, hit shape) could not be verified without an account, and the largest open-source consumer declares it retired.
