# TorBox & Real-Debrid API Contract Audit

## 1. TorBox `requestdl`, `controltorrent` & `createtorrent`

### Takeaway
`requestdl` and `controltorrent` match TorBox's OpenAPI spec; `createtorrent` sends the wrong `Content-Type`.

### Cited Findings
- **`Debrid.kt:621-631` (`GET /torrents/requestdl`) — CONFIRMED.** Sends `token`, `torrent_id`, `file_id`, omits `redirect`, expects JSON `data` URL string and error `detail`. Docs define `token` (req), `torrent_id` (int, req), `file_id` (int, default `0`), `zip_link` (`false`), `user_ip`, `redirect` (`false`; `true` returns `307`), `append_name` (`false`); no `seed` param. `redirect=false` returns `200` `{success,error,detail,data:"https://..."}` — [OpenAPI](https://api.torbox.app/openapi.json), [requestdl](https://api-docs.torbox.app/operations/request_torrent_download_link).
- **`Debrid.kt:308-319` (`POST /torrents/controltorrent`) — CONFIRMED.** Bearer auth, JSON `{"torrent_id":<int>,"operation":"delete"}`. Docs require `operation` in `reannounce`, `delete`, `resume`, `stop_seeding` and integer `torrent_id` (unless `all:true`) — [OpenAPI](https://api.torbox.app/openapi.json), [controltorrent](https://api-docs.torbox.app/operations/control_torrent).
- **`Debrid.kt:153-166` (`POST /torrents/createtorrent`) — MISMATCH.** Sends `application/x-www-form-urlencoded`; reads `data.torrent_id` via `optString`. Docs/SDK specify `multipart/form-data` (`magnet`/`file`/`seed`/`allow_zip`/`name`/`as_queued`/`add_only_if_cached`; `400 BAD_REQUEST` cites missing boundary), returning `data:{hash,torrent_id,auth_id}`. **Fix:** send `multipart/form-data` and read `data.str("torrent_id")` — [OpenAPI](https://api.torbox.app/openapi.json), [Torrents](https://api-docs.torbox.app/docs/torrents), [Kotlin SDK](https://github.com/TorBox-App/torbox-sdk-kotlin/blob/main/src/main/kotlin/app/torbox/sdk/apis/TorrentsApi.kt).

### Inferences
- FastAPI's form parser likely tolerates urlencoded magnets today, masking the contract violation.

### Gaps
- None.

## 2. TorBox `mylist` & `checkcached`

### Takeaway
`checkcached` and `mylist` fields match, but `download_state` readiness detection and unhandled `404 ITEM_NOT_FOUND` on empty lists are mismatches.

### Cited Findings
- **`Debrid.kt:251-263, 638-640` (`GET /torrents/mylist?id=` readiness) — MISMATCH.** Reads `download_state` (nonexistent fallback `status`); exact-matches `TB_READY` (incl. `completed`), `TB_NOT_CACHED` (`stalled`), `TB_FATAL` (`error`,`failed`). Docs warn `"completed" — Do not use this for download completion status`; require **`download_finished && download_present`**. States include `"stalled (no seeds)"`, `"failed (uploading)"`, and qBittorrent states (`stalledDL`, `missingFiles`). **Fix:** check `download_finished && download_present`; classify `failed*`/`error`/`missingfiles` fatal and `stalled*`/`downloading`/`queued*`/`metadl`/`paused*`/`checking*` uncached; drop `status` — [OpenAPI](https://api.torbox.app/openapi.json), [TorBox Skill](https://github.com/TorBox-App/ai-skills/blob/main/skills/torbox-api/SKILL.md).
- **`Debrid.kt:335-360, 571-605` (`GET /torrents/mylist` shape/fields) — MISMATCH.** `200` returns array (no `id`) or object (with `id`); fields `id`, `name`, `size`, nullable `files[]` (`null` until finished; items `id`, `name`, `short_name`, `size`) match. Empty accounts/missing `id` return **`404`** `{success:true,error:"ITEM_NOT_FOUND",data:null}`, causing `Net.get` to throw. **Fix:** treat `404` + `ITEM_NOT_FOUND` in `tbList` as `emptyList()` — [OpenAPI](https://api.torbox.app/openapi.json), [mylist](https://api-docs.torbox.app/operations/get_torrent_list), [TorBox Skill](https://github.com/TorBox-App/ai-skills/blob/main/skills/torbox-api/SKILL.md).
- **`Debrid.kt:514-558` (`POST /torrents/checkcached?format=list`) — CONFIRMED.** `POST` takes JSON `{"hashes":[...]}` (nearly unlimited; ~100 cap is `GET`-only) with `format=object|list`, `list_files`; returns `data:[{name,size,hash}]`, hash-keyed object, or empty/`null` — [OpenAPI](https://api.torbox.app/openapi.json), [checkcached](https://api-docs.torbox.app/operations/get_torrent_cached_availability_batch).

### Inferences
- `bypass_cache=true` every 3s hits TorBox's 3s cache floor; docs advise sparing use.

### Gaps
- None.

## 3. TorBox Device Sign-In

### Takeaway
`device/start` matches; `device/token` always returns `null` because it never reads `data.access_token`.

### Cited Findings
- **`TorBoxAuth.kt:21-35` (`GET /user/auth/device/start?app=AndroidTV`) — CONFIRMED.** No auth (30/min per IP), alphanumeric `app`, returns `data` with `device_code`, `code`, `verification_url`, `verification_url_complete`, `friendly_verification_url`, `interval`, `expires_in` (10 min), `expires_at` — [OpenAPI](https://api.torbox.app/openapi.json), [device/start](https://api-docs.torbox.app/operations/start_device_code_authorization_process).
- **`TorBoxAuth.kt:38-47` (`POST /user/auth/device/token`) — MISMATCH (CRITICAL).** `POST` JSON `{"device_code"}` matches, but `:46` checks `token`/`api_key`/`apiKey`, omitting **`access_token`**. Docs return `200` `data:{access_token,token_type:"Bearer"}` (`400 DEVICE_CODE_NOT_USED` pending; `400 DEVICE_CODE_USED`/`404 ITEM_NOT_FOUND` terminal). **Fix:** read `o.str("access_token")` first — [OpenAPI](https://api.torbox.app/openapi.json), [device/token](https://api-docs.torbox.app/operations/get_token_from_device_code_process).

### Inferences
- TV device sign-in always stalls until expiry until `access_token` is read.

### Gaps
- None.

## 4. Real-Debrid Endpoints, Statuses & Rate Limits

### Takeaway
Core Real-Debrid contracts and 250/min `429` limits match; `compressing`/`uploading` are missing from `RD_NOT_CACHED`, while duplicate-add and `links[]` order lack official guarantees.

### Cited Findings
- **`Debrid.kt:17, 369-370, 381` (Auth & `/user`) — CONFIRMED.** Base `https://api.real-debrid.com/rest/1.0/`, `Authorization: Bearer <token>`, `GET /user` returns `username` — [RD API](https://api.real-debrid.com/).
- **`Debrid.kt:293-303, 383-400` (`GET /torrents?limit=`) — CONFIRMED.** `limit` `0..5000` (default `100`); items have `id`, `filename`, `hash`, `bytes`, `status`, `links` — [RD API](https://api.real-debrid.com/).
- **`Debrid.kt:189-226, 636-637` (Statuses) — MISMATCH.** All 11 official statuses: `magnet_error`, `magnet_conversion`, `waiting_files_selection`, `queued`, `downloading`, `downloaded`, `error`, `virus`, `compressing`, `uploading`, `dead` (`speed` present in `downloading`/`compressing`/`uploading`). `RD_FATAL` matches all 4 fatal states, but `RD_NOT_CACHED` omits `compressing` and `uploading`, causing deletion after 15s at `:127-130`. **Fix:** add `compressing`, `uploading` to `RD_NOT_CACHED` — [RD API](https://api.real-debrid.com/).
- **`Debrid.kt:113-118, 144-151` (`POST /torrents/addMagnet`) — UNVERIFIED (duplicates).** Form `magnet` returning `201` `{id,uri}` matches; official docs omit duplicate behavior — [RD API](https://api.real-debrid.com/). Clients pre-check `/torrents` because re-adds duplicate — [StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/realdebrid/store.go).
- **`Debrid.kt:205-209, 433-438` (`POST /torrents/selectFiles/{id}`) — CONFIRMED.** Form `files` (IDs or `"all"`), returns `204` (`202` already done) — [RD API](https://api.real-debrid.com/).
- **`Debrid.kt:323-333, 402-427` (`GET /torrents/info/{id}` & `linkFor`) — UNVERIFIED (`links[]` order).** Returns JSON object (doc schema mistakenly wraps in `[...]`) with `files[]` (`id`, `path`, `bytes`, `selected` `0`/`1`) and `links[]` — [RD API](https://api.real-debrid.com/). Official docs omit 1:1 `links[]` guarantees; clients note `files=all` (`:437`) with non-video files can produce 1 archive link, breaking `linkFor` — [StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/realdebrid/torrent.go).
- **`Debrid.kt:307` (`DELETE /torrents/delete/{id}`) & `Debrid.kt:560-565` (`POST /unrestrict/link`) — CONFIRMED.** `DELETE` returns `204`; `/unrestrict/link` takes `link`, returns `download` — [RD API](https://api.real-debrid.com/).
- **`Net.kt:66, 91, 100` (Rate limits) — CONFIRMED.** RD: **250 req/min**, `429` (error `34`, counted) — [RD API](https://api.real-debrid.com/). TorBox: **300 req/min** (+60 uncached creates/hr), `429 RATE_LIMIT_EXCEEDED` + `Retry-After` — [TorBox Limits](https://api-docs.torbox.app/docs/rate-limits).

### Inferences
- `findExistingRdTorrent`'s `limit=100` (`:294`) can miss older items; `limit=5000` is allowed.

### Gaps
- Official RD docs omit `addMagnet` duplicate behavior, `links[]` mapping guarantees, and stricter per-account `addMagnet` caps (~30/min `429`, burst `451`) seen in [DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/realDebrid.ts).

## 5. Kept-Link Probing (`ResolvedLinks.kt`)

### Takeaway
`MAX_AGE_MS=6h` exceeds TorBox's 3-hour link expiry; Real-Debrid link TTL and `Range: bytes=0-0` behavior are officially undocumented.

### Cited Findings
- **`ResolvedLinks.kt:118-128, 133-149` (TorBox links) — MISMATCH.** Keeps URLs `FRESH_MS=15m`, `MAX_AGE_MS=6h`, probing `Range: bytes=0-0` (`200`/`206`). TorBox links expire after **3 hours** (OpenAPI mentions 1h once; support/guide state 3h) with invalid presigned token / `429`. **Fix:** cap TorBox `MAX_AGE_MS <= 3h` — [TorBox Support](https://support.torbox.app/en/articles/15315517-why-are-my-download-links-not-working), [Torrents](https://api-docs.torbox.app/docs/torrents). TorBox CDNs accept `Range: bytes=0-0` — [DMM Probe](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/lib/observability/torboxCdnProbe.ts).
- **`ResolvedLinks.kt:118-128, 133-149` (Real-Debrid links) — UNVERIFIED.** Official RD docs omit direct-link TTL and `Range: bytes=0-0` probe responses — [RD API](https://api.real-debrid.com/).

### Inferences
- `FRESH_MS=15m` fits TorBox's window, while `MAX_AGE_MS=6h` keeps dead TorBox links 3h past expiry.

### Gaps
- Real-Debrid CDN link TTL and `Range: bytes=0-0` behavior are undocumented officially.
