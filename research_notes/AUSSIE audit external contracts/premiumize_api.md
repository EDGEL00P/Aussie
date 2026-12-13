# Premiumize.me HTTP API Reference (Dec 2026)

## Transport, Auth & Envelope

- **Base URL:** `https://www.premiumize.me/api` ([Docs](https://www.premiumize.me/api)).
- **Auth:** Send `Authorization: Bearer <API_KEY>` (recommended; accepts API key or OAuth 2.0 token, including TV Device Code flow via `POST /token`) ([Docs](https://www.premiumize.me/api#auth)). Use capital `B` and one space; lowercase `bearer` is rejected ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)). Legacy `?apikey=<KEY>`, POST `apikey=<KEY>`, and `pin` remain accepted ([Docs](https://www.premiumize.me/api#auth)).
- **Methods & encoding:** Documented reads use `GET`; mutations, `cache/check`, and `transfer/directdl` use `POST` (`application/x-www-form-urlencoded`, or `multipart/form-data` for `.torrent` upload) ([Docs](https://www.premiumize.me/api#methods)). Production router ignores HTTP verb ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumizeProxy.ts)), so stick to documented verbs.
- **Envelope:** Every `/api/*` response is flat JSON with top-level `"status": "success"` or `"status": "error"`, `"message"`, `"code"`. HTTP status is `200` for **both** successes and business errors; `500` indicates `unknown_error` ([Docs](https://www.premiumize.me/api#response)). Guard against non-JSON HTML on edge 4xx/5xx ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)).
- **Invalid key:** HTTP `200`, `{"status":"error","message":"Not logged in.","code":"authentication_failed"}` ([Docs](https://www.premiumize.me/api#errors), [DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.test.ts)).
- **Free account:** `GET /api/account/info` succeeds (HTTP `200`) with `"premium_until": null` ([Docs](https://www.premiumize.me/api#account)). Paid endpoints fail with HTTP `200` and `"message":"Account not premium."` ([StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/error.go)); exact error `code` string on free-account transfer/directdl is **UNVERIFIED**.

## (a) Verify API Key & Account Info

**`GET /api/account/info`** — Params: none ([Docs](https://www.premiumize.me/api#account)).
```json
{"status":"success","customer_id":"1234567","premium_until":1799999999,"limit_used":0.42,"booster_points":0}
```
- Premium is active when `premium_until != null && premium_until > now` (Unix seconds) ([Docs](https://www.premiumize.me/api#account)).
- `limit_used` is fair-use fraction `[0,1]`; `space_used` is deprecated (informational/cached only) ([Docs](https://www.premiumize.me/api#account)).
- Root folder ID is **not** returned here; omit `id`/`path` on `folder/list` to read root (returns `folder_id`) ([Docs](https://www.premiumize.me/api#folders)).

## (b) Add Magnet/Torrent & Poll Until Ready

**`POST /api/transfer/create`** — Params: `src` (magnet/URL string or multipart `.torrent` file), optional `folder_id`, `password` ([Docs](https://www.premiumize.me/api#transfers), [Decypharr](https://github.com/sirrobot01/decypharr/blob/main/pkg/debrid/providers/premiumize/premiumize.go)). No `async` parameter exists in official docs (`create` always queues asynchronously); whether a legacy `async` param is accepted is **UNVERIFIED**.
```json
{"status":"success","id":"tr_abc","name":"video.mkv"}
```
(Container files `.dlc`/`.ccf`/`.rsdf` return `{"status":"success","type":"container","content":[...]}`; ignore deprecated `type` otherwise) ([Docs](https://www.premiumize.me/api#transfers)).
- **Duplicate/already in cloud:** While a live transfer exists, `transfer/create` is idempotent and returns the existing `id` ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)); behavior when files exist in cloud after `transfer/clearfinished` is **UNVERIFIED**.

**Poll `GET /api/transfer/list`** — Params: none (uncached, newest first) ([Docs](https://www.premiumize.me/api#transfers)).
```json
{"status":"success","transfers":[{"id":"tr_abc","name":"movie.mkv","status":"finished","progress":1.0,"message":"","folder_id":"fld_1","file_id":"fil_1","created_at":1700000000}]}
```
- `status`: `queued`, `running`, `finished`, `seeding` (downloaded & ready in cloud), `error` ([Docs](https://www.premiumize.me/api#transfers)); treat legacy/unknown statuses (`waiting`/`banned`/`deleted`/`timeout`) as failed ([StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/transfer.go), [Decypharr](https://github.com/sirrobot01/decypharr/blob/main/pkg/debrid/providers/premiumize/premiumize.go)).
- `progress` (`0.0`–`1.0`) and `message` can be `null` in production ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)). Ignore deprecated `src` ([Docs](https://www.premiumize.me/api#transfers)).
- Once `finished`/`seeding`, single-file transfers set `file_id`, multi-file set `folder_id` (both `null` while active/errored) ([Docs](https://www.premiumize.me/api#transfers)). Re-poll briefly if `folder/list` initially lacks links ([Decypharr](https://github.com/sirrobot01/decypharr/blob/main/pkg/debrid/providers/premiumize/premiumize.go)).

## (c) Resolve Files & Direct Playable Link

**Cloud path (after transfer):**
- Single file (`file_id != null`): **`GET /api/item/details`** (`id=<file_id>`) ([Docs](https://www.premiumize.me/api#items)).
- Multi-file (`folder_id != null`): **`GET /api/folder/list`** (`id=<folder_id>`, recurse into `type:"folder"`) ([Docs](https://www.premiumize.me/api#folders)).
```json
{"status":"success","id":"fil_1","name":"video.mkv","size":123456789,"created_at":1700000000,"folder_id":"fld_1","mime_type":"video/x-matroska","link":"https://..."}
```
- Transcode infrastructure is retired: ignore deprecated `stream_link`, `directlink`, and `transcode_status`; always play `link` ([Docs](https://www.premiumize.me/api#items)).

**Instant cached shortcut (no cloud storage):** **`POST /api/transfer/directdl`** — Param: `src` (magnet URI or URL) ([Docs](https://www.premiumize.me/api#transfers)).
```json
{"status":"success","content":[{"path":"Folder/video.mkv","size":123456789,"link":"https://..."}]}
```
- Iterate `content[]`; ignore deprecated top-level `location`/`filename`/`filesize` (mirrors `content[0]`, often a poster) ([Docs](https://www.premiumize.me/api#transfers), [DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)). Verify `link` host ends in `.energycdn.com` because unresolved URLs may echo back with `size: null` ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)).
- **Playability & TTL:** `link` is a signed `*.energycdn.com` URL supporting direct playback and HTTP Range requests without an API key ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts), [Rclone](https://github.com/rclone/rclone/blob/master/backend/premiumizeme/premiumizeme.go), [Decypharr](https://github.com/sirrobot01/decypharr/blob/main/pkg/debrid/providers/premiumize/premiumize.go)). Exact link validity duration is **UNVERIFIED** (Decypharr caches 48h and refreshes via `item/details`) ([Decypharr](https://github.com/sirrobot01/decypharr/blob/main/pkg/debrid/providers/premiumize/premiumize.go)).

## (d) Bulk Cache Check

**`POST /api/cache/check`** — Param: repeated form key `items[]` (also works with `GET`, but `POST` avoids URL limits) ([Docs](https://www.premiumize.me/api#cache), [StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/cache.go)).
```json
{"status":"success","response":[true,false],"filename":["Release.Name",null],"filesize":["12345678901",0]}
```
- Accepts 40-char hex info hashes, magnet URIs, and supported hoster URLs ([StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/store.go), [Decypharr](https://github.com/sirrobot01/decypharr/blob/main/pkg/debrid/providers/premiumize/premiumize.go), [Docs](https://www.premiumize.me/api#services)).
- Preserves request wire order across parallel arrays (`filesize` is string on hit, `0` on miss; `transcoded` is deprecated) ([Docs](https://www.premiumize.me/api#cache), [DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)). Strip blank entries and assert `response.length == items.length` because empty items are silently dropped, shifting indices ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)).
- **Max items/call:** **UNVERIFIED** officially; clients batch 100 ([StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/store.go)) to 1,000 (bounded by ~30s request budget) ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)).

## (e) Delete Created Resources

All return `{"status":"success"}` ([Docs](https://www.premiumize.me/api#methods)):
- **`POST /api/transfer/delete`** (`id=<transfer_id>`) — Docs say "deletes a transfer record", **but in production it also deletes the transfer's cloud folder/files** ([Docs](https://www.premiumize.me/api#transfers); contradicted by [DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts) & [StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/transfer.go)). Use **`POST /api/transfer/clearfinished`** (no params) to prune finished transfer entries while keeping files ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts)).
- **`POST /api/item/delete`** (`id=<file_id>`) — Deletes one file ([Docs](https://www.premiumize.me/api#items)).
- **`POST /api/folder/delete`** (`id=<folder_id>`) — Deletes folder and contents ([Docs](https://www.premiumize.me/api#folders)).

## (f) List Existing Cloud Files

- **`GET /api/folder/list`** — Optional `id` or `path` (omit both for root; `"0"` also aliases root in [Rclone](https://github.com/rclone/rclone/blob/master/backend/premiumizeme/premiumizeme.go)), optional `includebreadcrumbs=true`. Returns `name`, `parent_id`, `folder_id`, `content[]` (`type`: `"folder"`|`"file"`, plus `size`, `mime_type`, `link` on files) ([Docs](https://www.premiumize.me/api#folders)).
- **`GET /api/item/listall`** — Params: none. Flat list of all cloud files **without `link`** (call `item/details` to play) ([Docs](https://www.premiumize.me/api#items)).
```json
{"status":"success","files":[{"id":"fil_1","name":"video.mkv","path":"folder/video.mkv","size":123456789,"created_at":1700000000,"mime_type":"video/x-matroska"}]}
```

## Rate Limits, Quotas & Error Codes

- **Rate limit:** Exact RPS/RPM cap is **UNVERIFIED** (not documented; DMM measured 640 req/s unthrottled; handle `code:"rate_limit_reached"` and HTTP 429) ([Docs](https://www.premiumize.me/api#errors), [DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts), [StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/client.go)).
- **Quotas:** 1,000 fair-use points max (+100/day UTC, 1 pt ≈ 1 GB) ([Help](https://www.premiumize.me/help/article/download-limit)); 1,000 GB cloud storage ([Help](https://www.premiumize.me/help/article/cloud-storage-limit)); 25 concurrent active downloads observed in error text ([StremThru](https://github.com/MunifTanjim/stremthru/blob/main/store/premiumize/error.go)), officially **UNVERIFIED**.
- **Documented `code` values** ([Docs](https://www.premiumize.me/api#errors)):
  - Transient (200): `link_generation_failed`, `transient_error` (caution: production also emits `transient_error` for permanent errors like missing params/deleted files — don't blindly retry ([DMM](https://github.com/debridmediamanager/debrid-media-manager/blob/main/src/services/premiumize.ts))).
  - Semi-permanent (200): `service_down`, `service_limit_reached`, `account_limit_reached`, `rate_limit_reached`, `semi_permanent_error`.
  - Permanent (200): `service_unsupported`, `not_found`, `authentication_failed`, `permission_denied`, `invalid_request`, `permanent_error`.
  - Catastrophic (500): `unknown_error`.
