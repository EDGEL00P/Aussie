# Stremio addon + debrid streaming pipeline (engineering notes)

Scope note: everything below is protocol/architecture — how a Stremio addon turns a
content id into a playable URL, where caches live, and what knobs the projects expose.
Repository observations are from each project's default branch as read in December 2026;
values may have changed since.

## How a title (IMDb id / season / episode) becomes a playable direct HTTP URL

### Takeaway
Stremio asks the addon for `/stream/{type}/{id}.json`, where `id` is `tt1234567` for a movie
and `tt1234567:SEASON:EPISODE` for a series episode. The addon may answer with **either** a
P2P descriptor (`infoHash` + optional `fileIdx`) **or** a direct `url`. Debrid-backed addons
answer with `url`, because they resolve the torrent server-side and hand back a time-limited
HTTP link (often through their own proxy).

### Cited Findings
- The stream handler receives `type` (`movie`, `series`, `channel`, `tv`), `id` (a Video ID),
  and `config` (user settings from the manifest install URL). For IMDb series the id is
  `"tt0898266:9:17"` — meta id, season, episode joined by colons; for live TV the id is the
  channel meta id, not the programme id — [Stremio Addon SDK, defineStreamHandler](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/requests/defineStreamHandler.md)
- The handler must return `{ streams: [...] }` and **the array should be ordered highest to
  lowest quality** — Stremio does not re-rank for you — [Stremio Addon SDK, defineStreamHandler](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/requests/defineStreamHandler.md)
- The same response may carry `cacheMaxAge`, `staleRevalidate`, `staleError` (seconds), which
  the SDK turns into `Cache-Control: max-age=`, `stale-while-revalidate=`, `stale-if-error=`
  respectively — [Stremio Addon SDK, defineStreamHandler](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/requests/defineStreamHandler.md)
- Torrentio's own response model mirrors this exactly: `StreamsResponse { streams, cache_max_age,
  stale_revalidate, stale_error }`, serialized as `cacheMaxAge`/`staleRevalidate`/`staleError`
  — [torrentio-scraper addon/crates/addon/src/domain/stream.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/domain/stream.rs)
- `infoHash` without `fileIdx` means "the largest file in the torrent will be selected" — the
  client, not the addon, does file selection in the P2P path — [Stremio Addon SDK, Stream Object](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md)
- `sources` is an optional array of `tracker:<http|udp>://host:port` and `dht:<node/infohash>`
  entries used only for peer discovery alongside `infoHash` — [Stremio Addon SDK, Stream Object](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md)
- `behaviorHints.proxyHeaders` (with mandatory `notWebReady: true`) lets an addon declare
  request/response headers the player must send for a `url` stream — the hook most debrid
  proxies use for `User-Agent`/`Referer` gating — [Stremio Addon SDK, Stream Object](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md)

### Inferences
- Two-phase model is the core design constraint for a TV client: the addon list is a *menu*
  (cheap, cacheable, ordered by the addon), while resolution to bytes happens either in the
  player (P2P) or in the addon (debrid). That is why debrid streams can be `url`-only: the
  addon has already done add→select→unrestrict before answering.
- Because ordering is the addon's responsibility, every aggregator (AIOStreams, StremThru
  Wrap, Comet) re-implements sort/dedupe server-side; a client that re-sorts would fight the
  server's ranking.
- `cacheMaxAge` on a stream response is the only lever for telling Stremio/the client that a
  result list is stale-able; aggregators that mix many upstreams generally cannot use long
  max-age (each upstream has different freshness).

### Gaps
- No published figures for what Stremio desktop/Android clients do with `stale-if-error` in
  practice, or how long they hold a stream list before re-requesting.
- No official spec for `behaviorHints` keys beyond the SDK doc; different addons emit
  different extra keys (Torrentio flattens unknown keys via `#[serde(flatten)]`).

## Stream object fields: what each project actually emits

### Takeaway
The Stremio stream object is small and stable: `url` XOR `infoHash`(+`fileIdx`) XOR
`externalUrl`, plus `name` (short badge/label), `title`/`description` (multi-line info block),
optional `subtitles`, `sources`, and `behaviorHints`. Debrid results always carry `url`;
P2P results always carry `infoHash` and usually `fileIdx`.

### Cited Findings
- Required-one-of pointers: `url`, `ytId`, `infoHash`+`fileIdx`, `nzbUrl`+`servers`,
  `rarUrls`/`zipUrls`/`7zipUrls`/`tgzUrls`/`tarUrls`, `externalUrl`; `fileMustInclude` is a
  regex for archive/NZB file picking and is **not supported for torrents yet** — [Stremio Addon SDK, Stream Object](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md)
- `title` is described as "soon to be deprecated in favor of `stream.description`"; both are
  plain strings and are what addons use for the multi-line size/seeders/tracker block — [Stremio Addon SDK, Stream Object](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md)
- `behaviorHints` keys with semantics: `bingeGroup` (auto-pick the same group next episode),
  `notWebReady` (must be true for non-HTTPS or non-MP4 urls), `proxyHeaders`,
  `videoHash`/`videoSize`/`filename` (passed to subtitle addons), `countryWhitelist` —
  [Stremio Addon SDK, Stream Object](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md)
- Torrentio models `BehaviorHints` as `bingeGroup`, `filename`, `videoSize` (i64), `videoHash`
  and a flattened `extra: Map<String, Value>` so unknown hints round-trip — [torrentio-scraper domain/stream.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/domain/stream.rs)
- Torrentio's `Stream.name` and `Stream.title` are **non-optional strings** (always serialized,
  empty string when absent), while everything else is skipped when `None` — [torrentio-scraper domain/stream.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/domain/stream.rs)
- In Torrentio's Real-Debrid catalog path, a debrid item's stream URL is built as
  `"{api_key}/{info_hash}/null/{file_id - 1}"` — i.e. api key, infohash, a literal `null`
  slot, then the zero-based file index — [torrentio-scraper providers/realdebrid.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs)
- StremThru's Torz objects expose the file-level view debrid addons need: each file has
  `index`, `link`, `name`, `path`, `size`, `video_hash`; `index == -1` means unknown (use
  `name`), `size == -1` means unknown — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)

### Inferences
- The `null` slot in Torrentio's URL is almost certainly a placeholder for a season/episode
  or file selector that is unused for single-file items (inference from the literal `"null"`
  string in the format! call).
- `fileIdx` semantics differ by side: for a P2P stream the client maps it into the torrent's
  file list; for debrid the *addon* resolves it and encodes it in the URL, so the client never
  sees file indices. This is why debrid addons must know file ordering for season packs.
- Because `name`/`title` are free-form, "cached" is not a protocol field — it is a convention
  (bolt emoji, "⚡", "[RD+]" style prefixes, or a `💾` marker) baked into `name`/`description`
  text. There is no machine-readable cache flag in the protocol (inference; see Gap).

### Gaps
- No standardized machine-readable "cached/debrid provider" field exists in the SDK; AIOStreams
  keeps that state in its own `ParsedStream` model instead (see `stream.type` values
  `debrid`/`p2p`/`usenet`/`stremio-usenet`/`info`/`uncached` observed in its deduplicator source).
- MediaFusion's exact `Stream` serialization was not read at source level in this pass; its
  README only documents behaviour (debrid + P2P, 11 providers, Torznab) — [MediaFusion README](https://github.com/mhdzumair/MediaFusion)

## StremThru as cache proxy and Torznab endpoint

### Takeaway
StremThru is a Go service that presents one uniform "Store" interface over ~10 debrid
providers, plus a proxy that byte-serves store content, plus a Torz (torrent) API that is the
canonical bulk cache-check surface in this ecosystem: up to 500 hashes per request, returning
per-file metadata and a status enum. It also exposes a Torznab endpoint so *arr tools can use
the same stores as indexers.

### Cited Findings
- Core concepts: **Store** = external service StremThru interfaces with; **Store Content
  Proxy** = StremThru relays content and supports byte serving (HTTP Range) chunk-by-chunk;
  **Store Tunnel** = route store traffic through an HTTP(S) proxy when the client IP is
  blocked — [StremThru README](https://github.com/MunifTanjim/stremthru)
- Supported stores: AllDebrid, Debrider, Debrid-Link, EasyDebrid, Offcloud, PikPak, Premiumize,
  Real-Debrid, TorBox, Torrin — [StremThru README](https://github.com/MunifTanjim/stremthru)
- `POST /v0/store/torz` accepts either `{"link": "<magnet or torrent url>"}` or a
  `multipart/form-data` torrent file in field `file`; the response returns `id`, `hash`,
  `magnet`, `name`, `size`, `status`, `private`, `files[]`, `added_at`; `files` is only
  populated when `.status == downloaded` — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- `GET /v0/store/torz/check?hash=<csv>&sid=<stremio stream id>` takes **1–500 comma-separated
  hashes** and returns `{hash, magnet, status, files[]}` per hash; `files` is populated when
  `.status == cached` — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- Status enum: `cached`, `queued`, `downloading`, `processing`, `downloaded`, `uploading`,
  `failed`, `invalid`, `unknown` — the mapping layer that hides provider differences
  — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- Provider caveats are documented inline: for `offcloud` `.files` is always empty; `index == -1`
  means unknown index; `size == -1` means unknown size — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- `POST /v0/store/torz/link/generate` takes `{link}` and returns `{link}`; the generated
  direct link "should be valid for 12 hours" — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- `GET /v0/torznab/api` is Torznab-compatible for Prowlarr/Radarr/Sonarr; output format is
  chosen with the `o` query param (`xml` default, `json` supported) — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- Store selection/auth: `X-StremThru-Store-Name` picks the store (default: first one from
  `STREMTHRU_STORE_AUTH`); `X-StremThru-Store-Authorization` or `Authorization` are forwarded
  to the store; `GET /v0/store/user` returns `id`, `email`, `subscription_status`
  (`expired`|`premium`|`trial`), `has_usenet` — [StremThru Store API](https://docs.stremthru.13377001.xyz/api/store)
- Published timeouts (env): `STREMTHRU_STREMIO_TORZ_INDEXER_MAX_TIMEOUT` default **10s**
  (min 2s, max 60s); `..._NEWZ_INDEXER_MAX_TIMEOUT` default **15s**;
  `..._NEWZ_PLAYBACK_WAIT_TIME` default **15s** — [StremThru env reference](https://docs.stremthru.13377001.xyz/configuration/stremio-addons)
- Published limits: wrap addon allows **5** upstreams and **3** stores on a public instance;
  Torz allows **2** indexers and **3** stores publicly; store catalog item limit **2000** with
  **10m** cache; `STREMTHRU_STREMIO_TORZ_LAZY_PULL` trades first-query completeness for latency
  — [StremThru env reference](https://docs.stremthru.13377001.xyz/configuration/stremio-addons)
- Addon suite: `/stremio/list`, `/stremio/wrap`, `/stremio/store`, `/stremio/torz`,
  `/stremio/newz`, `/stremio/sidekick`; Wrap is explicitly for "add debrid support to P2P
  stream addons", "reconfigure debrid service for debrid stream addons", "combine multiple
  addons into one", "unified filter and sort", "content proxy" — [StremThru addons overview](https://docs.stremthru.13377001.xyz/stremio-addons), [Wrap](https://docs.stremthru.13377001.xyz/stremio-addons/wrap)

### Inferences
- StremThru's Torz `check` is deliberately shaped as a *bulk* primitive: the 500-hash cap and
  per-hash `files[]` array mean one round trip can decide cache state **and** pick the correct
  file index for a season pack, which is exactly the two things a debrid addon needs.
- The `status` enum is an abstraction over three different provider realities: providers with
  a real cache probe (TorBox `GET /torrents/checkcached`), providers where you must add the
  magnet and read back the torrent status (Real-Debrid post-2024), and providers that expose
  no probe at all (offcloud files empty). `unknown`/`invalid` are the escape hatches.
- 12h link validity is the de-facto TTL that must be assumed when caching resolved URLs
  client-side (inference: matches the documented "should be valid for 12 hours", but no
  guarantee is stated).

### Gaps
- No published TTL for StremThru's internal availability cache, nor its concurrency limiter
  values, nor whether `/torz/check` deduplicates in-flight identical hashes.
- No published rate-limit table per store in the docs; provider limits must be inferred from
  vendor docs (see next section).

## Bulk debrid cache checks, season packs, and file-index selection

### Takeaway
Since Real-Debrid killed `/torrents/instantAvailability` on 2024-11-22, there is no universal
"is this hash cached" probe. Implementations either (a) use a provider batch endpoint
(TorBox `checkcached`, StremThru `torz/check`), (b) add the magnet and read the torrent status
back (RD), or (c) rely on locally ingested hash lists (DMM hashlists, Comet's ingester,
Zilean). Season packs are handled by resolving the pack, then choosing a file index from the
provider's file list — never by guessing.

### Cited Findings
- Real-Debrid: "`GET /torrents/instantAvailability/{hash}` has been **disabled since
  2024-11-22** (`error_code` 37) and nothing replaced it. Real-Debrid has no cache probe."
  — [DMM cast-torbox.md](https://github.com/debridmediamanager/debrid-media-manager/blob/main/cast-torbox.md)
- Same doc's provider matrix: RD link generation is `POST /unrestrict/link`, file selection is
  **required** via `POST /torrents/selectFiles/{id}`, torrent creation is
  `POST /torrents/addMagnet`, deletion `DELETE /torrents/delete/{id}`; TorBox needs **no**
  file selection ("downloads all files automatically"), uses
  `GET /torrents/requestdl?token=&torrent_id=&file_id=` for links, and has
  `GET /torrents/checkcached?hash=` — [DMM cast-torbox.md](https://github.com/debridmediamanager/debrid-media-manager/blob/main/cast-torbox.md)
- Rate limits per the same doc: RD **250 req/min** documented, but "/unrestrict/link needs
  ≥5 s spacing and addMagnet about 20 s, both undocumented"; TorBox **5 req/sec**
  — [DMM cast-torbox.md](https://github.com/debridmediamanager/debrid-media-manager/blob/main/cast-torbox.md)
- Torrentio's RD path checks cache against a local availability map keyed by info hash,
  filters out hashes flagged `infringing`, and decides "cached" by asking whether *any* file id
  for the requested `file_idx` (or any file, if `file_idx` is absent) is available —
  `!cached_file_ids(stream.file_idx.map(i64::from), available.get(info_hash)).is_empty()`
  — [torrentio-scraper providers/realdebrid.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs)
- Torrentio constants in that file: `MIN_SIZE = 5 * 1024 * 1024` (5 MB floor), `CATALOG_PAGE_SIZE = 50`,
  `NOT_FOUND_RETRIES = 2`, `NOT_FOUND_RETRY_DELAY = 1000 ms`, `OPEN_POLL_RATE = 2000 ms`,
  `OPEN_MAX_POLLS = 15` (≈30 s budget for a magnet to open), `FIND_LIST_LIMIT = 20`
  — [torrentio-scraper providers/realdebrid.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs)
- StremThru's check returns per-file `index` so a pack's episode file can be chosen without a
  second call, and deliberately defines `index = -1` / `size = -1` as "unknown — rely on name"
  — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- Comet exposes cache/availability tuning as env: `DEBRID_CACHE_TTL=86400` (1 day),
  `DEBRID_CACHE_CHECK_RATIO=0.0` ("minimum ratio … of cached torrents/total torrents required
  to skip re-checking availability on the debrid service" — the sample comment renders this as
  `0.5 = 5%`, which looks like a typo in the sample), `SCRAPE_LOCK_TTL=300`
  — [Comet .env-sample](https://github.com/g0ldyy/comet/blob/main/.env-sample)
- Comet's DMM integration is an **ingester**, not an API client: `DMM_INGEST_ENABLED`,
  `DMM_INGEST_INTERVAL=86400`, `DMM_INGEST_CONCURRENT_WORKERS=4`, `DMM_INGEST_BATCH_SIZE=100`,
  and `SCRAPE_DMM` searches the *local* cache — [Comet .env-sample](https://github.com/g0ldyy/comet/blob/main/.env-sample)
- AIOStreams ships "Zilean — a Zilean DMM hashlist instance" as a built-in addon, i.e. hashlist
  lookup as a first-class stream source — [AIOStreams README](https://github.com/Viren070/AIOStreams)

### Inferences
- The practical pattern for a Kotlin client is: keep a local `hash -> (cached, files[])` table
  with a TTL (Comet uses 24 h for debrid availability, 7 d for "should I re-scrape"), and treat
  `DEBRID_CACHE_CHECK_RATIO`-style thresholds as a guard against hammering the provider when
  most of the list is uncached.
- Because a season pack's file indices differ per provider, the index must be resolved against
  the *provider's* file list, not the .torrent's — that is why StremThru returns `files[]`
  alongside `cached` rather than just a boolean.
- 30 s (Torrentio's `OPEN_MAX_POLLS × OPEN_POLL_RATE`) is a reasonable upper bound for
  "magnet accepted → metadata available"; anything longer should be surfaced to the user as a
  "downloading" state rather than blocking the stream response (inference from the constants).

### Gaps
- Real-Debrid's current official rate-limit table for `/torrents/addMagnet` and
  `/unrestrict/link` is not published; only the DMM doc's community-derived spacing (≈20 s and
  ≥5 s) exists, and it labels them undocumented.
- No public documentation of how many hashes a single TorBox `checkcached` call accepts
  (StremThru caps at 500 in its own API, which may be its own limit, not TorBox's).
- MediaFusion's cache-check cadence and batch size were not verified at source level in this pass.

## AIOStreams: fan-out, merge, dedupe, filter, rank

### Takeaway
AIOStreams is a pipeline of discrete stages — `StreamFetcher → StreamFilterer →
StreamDeduplicator → StreamSorter → StreamLimiter` (plus a precomputer) — over a normalized
`ParsedStream`. Fan-out is one request per addon, results are merged as they arrive, and an
**exit-condition expression language** (`totalTimeTaken > 5000`) can terminate the fan-out
early and mark stragglers `cut_off`. Dedupe keys default to `filename` + `infoHash`; sorting is
a user-defined ordered criteria list evaluated separately for cached vs uncached and for
movie/series/anime.

### Cited Findings
- Module layout: `packages/core/src/streams/{fetcher,filterer,sorter,deduplicator,precomputer,limiter}.ts`,
  exported as `StreamFetcher`, `StreamFilterer`, `StreamSorter`, `StreamDeduplicator`,
  `StreamPrecomputer`, `StreamUtils`, `StreamContext` — [AIOStreams streams/index.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/index.ts)
- Fan-out: `addons.forEach(addon => fetchAndProcessAddons([addon]).then(result => { allStreams.push(...result.streams); ... await checkExit(true); }))`
  — one task per addon, results appended incrementally, exit condition re-evaluated after each
  completion — [AIOStreams streams/fetcher.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/fetcher.ts)
- Exit conditions are parsed for numeric `totalTimeTaken` checkpoints (both
  `totalTimeTaken > 5000` and `5000 > totalTimeTaken` forms) and scheduled with
  `setTimeout(..., checkpointTime + 50)`; the evaluator runs against a **deduplicated snapshot**
  of streams collected so far — [AIOStreams streams/fetcher.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/fetcher.ts)
- Addons that never returned when the exit condition fires are tagged `cut_off`; successful ones
  are `merged`, failures `error` — used later for per-addon analytics — [AIOStreams streams/fetcher.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/fetcher.ts)
- Default HTTP timeouts (ms): `MANIFEST_TIMEOUT` **3000**, `MANIFEST_INCREASED_TIMEOUT` **10000**,
  `META_TIMEOUT` **30000**, `CATALOG_TIMEOUT` **30000** — [AIOStreams config/schema/resources.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/config/schema/resources.ts)
- Background requests keep running after the client timed out (cache warming) up to
  `background.maxConcurrent` default **50**, then are cancelled; background timeout defaults to
  the max HTTP timeout; `PRELOAD_STREAMS_CONCURRENCY` default **5**; `PRELOAD_MIN_INTERVAL`
  default **3600 s**; `PRECACHE_NEXT_EPISODE_MIN_INTERVAL` default **86400 s**
  — [AIOStreams config/schema/resources.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/config/schema/resources.ts)
- Request execution uses `AbortSignal.any([signal, AbortSignal.timeout(fetchTimeout)])` and logs
  `'request timed out, continuing in background'` vs `'request timed out and the background
  budget is exhausted, cancelling'` — [AIOStreams main/wrapper.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/main/wrapper.ts)
- Dedupe keys: `const deduplicationKeys = deduplicator.keys || ['filename', 'infoHash']`;
  the `infoHash` key is composed as `` `infoHash:${stream.torrent.infoHash}${stream.torrent.fileIdx ?? 0}` ``
  so **the same hash with a different file index is not a duplicate** (packs vs singles);
  for usenet the key falls back to `stream.nzbUrl` — [AIOStreams streams/deduplicator.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/deduplicator.ts)
- `smartDetect` fingerprinting: `smartDetectRounding` default **10** (percent) plus
  `DEFAULT_SMART_DETECT_ATTRIBUTES`, producing `smartDetect:<hash>` as a dedupe key
  — [AIOStreams streams/deduplicator.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/deduplicator.ts)
- Per-type dedupe modes `aggressive` | `conservative` | `disabled`, default multi-group
  behaviour `aggressive`; tiebreakers `torrent_seeders` and `usenet_age` with a `position` of
  `before_addon`/`after_addon` — [AIOStreams streams/deduplicator.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/deduplicator.ts)
- Sort criteria enum (from the sorter's switch): `cached`, `library`, `size`, `bitrate`,
  `seeders`, `private`, `age`, `encode`, `addon`, `resolution`, `quality`, `visualTag`,
  `audioTag`, `audioChannel`, `streamType`, `language`, `subtitle`, `regexPatterns`,
  `streamExpressionMatched`, `streamExpressionScore`, `regexScore`, `keyword`, `service`,
  `seadex`, `releaseGroup` — [AIOStreams streams/sorter.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/sorter.ts)
- Four separate sort lists: `global`, `cached`, `uncached`, each with movie overrides
  (`movies`, `cachedMovies`, `uncachedMovies`); the effective "type" key is `anime` when the
  context is anime, else the request type; addons can be pinned `top`/`bottom` out of the sort
  entirely — [AIOStreams streams/sorter.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/sorter.ts)
- Result limits are configurable per `indexer`, `releaseGroup`, `resolution`, `quality`,
  `global`, `addon`, `streamType`, `service`, in either `conjunctive` mode (a unique combination
  of enabled limits gets `min(enabled limits)` as its cap) or per-category mode
  — [AIOStreams streams/limiter.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/limiter.ts)
- User-facing feature claims that match the code: dedupe "by file name, info hash, or a
  fingerprint of the file's details", sorting "by any stack of criteria, separately for movies,
  series and anime and for cached and uncached results", **groups** that "ask backup addons only
  when the main ones come up short", and **stream expressions** for list-level rules
  — [AIOStreams README](https://github.com/Viren070/AIOStreams)

### Inferences
- The dedupe snapshot inside `checkExit` is a meaningful cost: the exit condition evaluator
  re-runs dedupe on the partial list after every addon completion. With N addons that is O(N)
  partial dedupes per request — cheap for ≤30 addons, but it means dedupe must be idempotent.
- `totalTimeTaken` checkpoints effectively implement a per-request deadline *without cancelling*
  in-flight upstreams; results that arrive later are discarded but the HTTP request may continue
  in the background until the wrapper's background budget (default: max HTTP timeout) expires.
  A Kotlin client can copy this: return early, let the scope keep warming.
- The 3 s manifest timeout is aggressive and implies manifests are expected to be cached at the
  aggregator, not fetched per stream request (inference from 3000 vs 30000 for meta/catalog).
- `infoHash + fileIdx` dedupe is the single most important detail for pack handling: two results
  pointing at different episodes of the same pack hash must not collapse.

### Gaps
- No published per-addon stream-request timeout separate from manifest/meta/catalog; the code
  reads `this.addon.timeout` and falls back through `appConfig.resources.*`, but the *effective*
  default for a stream call was not traced end-to-end in this pass.
- No published max total addons per request, nor a documented global concurrency cap for the
  stream fan-out itself (as opposed to preload/background caps).
- Exact default sort criteria ordering (what "default" means out of the box) not verified.

## Published resolve sequences and error states

### Takeaway
The only fully public, end-to-end resolve sequence in source is Torrentio's Real-Debrid
provider: `create_or_find_torrent_id → torrent_info → status switch → unrestrict_link`, with a
recreate-on-not-found retry and provider errors mapped to **static status videos** the player
can open (access denied, infringing, limits exceeded, torrent too big, magnet error, downloading).
StremThru generalizes the same idea into a status enum + `link/generate`, and DMM documents the
equivalent provider calls per service.

### Cited Findings
- Torrentio RD resolve: `resolve_torrent(info_hash, file_index)` → `create_or_find_torrent_id`
  → `torrent_info(&id)` → if `status_ready`: `unrestrict_link(&torrent, file_index, true)`;
  if `status_downloading`: log "Downloading to RealDebrid", call
  `remove_availability(info_hash, &selected_ids(&torrent))` and return
  `StaticResponse::Downloading`; if `status_magnet_error`: `StaticResponse::FailedOpening`;
  if `status_error`: `retry_create_torrent` — [torrentio-scraper providers/realdebrid.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs)
- Stale-entry handling: a not-found error triggers `"Stale RealDebrid torrent, recreating"` and
  `retry_create_torrent` with `NOT_FOUND_RETRIES = 2` at `1000 ms` spacing
  — [torrentio-scraper providers/realdebrid.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs)
- Error → static response rules (each with a log template): `is_access_denied → FailedAccess`,
  `is_infringing → FailedInfringement` (also `cache_infringing(&info_hash)` so the hash is
  suppressed later), `is_too_many_requests → FailedUnavailable`,
  `is_limit_exceeded → LimitsExceeded`, `is_torrent_too_big → FailedTooBig`,
  `is_failed_opening → FailedOpening`; anything else → `adding_error("RealDebrid", message_json(error))`
  — [torrentio-scraper providers/realdebrid.rs](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs)
- The static video assets shipped with the addon are the vocabulary of error states:
  `blocked_access`, `download_failed`, `downloading`, `failed_access`, `failed_infringement`,
  `failed_opening`, `failed_rar`, `failed_too_big`, `failed_unavailable`, `failed_unexpected`,
  `limits_exceeded` — [torrentio-scraper addon/static/videos](https://github.com/TheBeastLT/torrentio-scraper/tree/master/addon/static/videos)
- StremThru's status machine is the same idea without the videos: `cached` (immediately
  playable), `queued`/`downloading`/`processing` (needs time), `downloaded`/`uploading`,
  `failed`/`invalid`/`unknown` — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz)
- StremThru playability handoff: `POST /v0/store/torz/link/generate` returns a direct link
  valid ~12 h; the Store Content Proxy then byte-serves it with Range support so the player can
  seek — [StremThru Torz API](https://docs.stremthru.13377001.xyz/api/torz), [StremThru README](https://github.com/MunifTanjim/stremthru)
- Provider call matrix for the same sequence: RD `addMagnet` → `selectFiles/{id}` (required) →
  `unrestrict/link`; TorBox `createtorrent` → **no select** → `requestdl?torrent_id&file_id`
  — [DMM cast-torbox.md](https://github.com/debridmediamanager/debrid-media-manager/blob/main/cast-torbox.md)
- AIOStreams keeps an explicit **play chain** concept (`packages/core/src/main/play-chain.ts`,
  imported by the deduplicator as `isExternalDebridFailover`) plus `failoverVariants` on
  `ParsedStream`, i.e. a resolved stream can carry ordered fallbacks rather than a single URL
  — [AIOStreams streams/deduplicator.ts](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/deduplicator.ts)

### Inferences
- Synthesized pipeline (composite of the above, inference where not directly sourced):
  1. **Normalize** `tt1234567:2:5` → title + year + season/episode (TMDB/TVDB/Cinemeta id mapping).
  2. **Fan out** to indexers/addons in parallel with a short deadline; collect torrent descriptors
     `{infoHash, fileIdx?, size, seeders, releaseName}`.
  3. **Bulk cache check** in batches (≤500 hashes for StremThru; provider-specific otherwise),
     store `hash → {cached, files[]}` with a TTL (~24 h is the Comet default for debrid).
  4. **Filter** (resolution/quality/language/size/blocklist), **dedupe** (filename + infoHash+fileIdx),
     **rank** (cached first, then seeders/resolution/bitrate/…).
  5. **Resolve on play**: for a cached hash, ask the provider for a direct link
     (`unrestrict`/`requestdl`/`link/generate`), else add the magnet and poll status
     (~2 s × 15 ≈ 30 s budget) and return a "downloading" state.
  6. **Hand off** `{ url, behaviorHints.filename, videoSize }` and let the player Range-request it,
     optionally through the addon's own byte-serving proxy to pin the egress IP.
- The "static video instead of an error" trick is directly reproducible on Android TV: return a
  normal playable `url` for state messages so the UI never falls into a dead end, and keep the
  human-readable reason in `name`/`description`.
- Error states worth modelling explicitly in a Kotlin client (from Torrentio's rule set):
  `NOT_CACHED`, `RESOLVING/DOWNLOADING`, `ACCESS_DENIED`, `INFRINGING`, `RATE_LIMITED`,
  `QUOTA_EXCEEDED`, `TORRENT_TOO_BIG`, `MAGNET_ERROR`, `NOT_FOUND_RETRYING`, `UNKNOWN`.

### Gaps
- No official Real-Debrid documentation of `/unrestrict/link` semantics was fetched in this pass;
  the sequence is sourced from an implementation (Torrentio) and a third-party design doc (DMM).
- No public design doc from Comet or MediaFusion describing their resolve order; Comet's
  behaviour is only visible through env knobs (proxy debrid stream, direct torrent support) and
  its Torznab doc. MediaFusion's docs site exists but its resolve sequence was not read at source.
- Whether AIOStreams' `play-chain` performs provider-side failover at play time (server-side) or
  just pre-computes alternate URLs was not confirmed from source.

## Cross-project parameter table (published values only)

| Project | Knob | Value | Source |
|---|---|---|---|
| Stremio SDK | stream list order | must be highest→lowest quality | [link](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/requests/defineStreamHandler.md) |
| Stremio SDK | `fileIdx` absent | largest file chosen | [link](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/api/responses/stream.md) |
| Torrentio | min torrent size | 5 MB | [link](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs) |
| Torrentio | magnet open poll | 2 s × 15 ≈ 30 s | [link](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs) |
| Torrentio | not-found retry | 2 × 1 s | [link](https://github.com/TheBeastLT/torrentio-scraper/blob/master/addon/crates/addon/src/providers/realdebrid.rs) |
| StremThru | bulk cache check | 1–500 hashes/req | [link](https://docs.stremthru.13377001.xyz/api/torz) |
| StremThru | torz indexer timeout | 10 s (2–60) | [link](https://docs.stremthru.13377001.xyz/configuration/stremio-addons) |
| StremThru | newz indexer timeout | 15 s | [link](https://docs.stremthru.13377001.xyz/configuration/stremio-addons) |
| StremThru | generated link validity | ~12 h | [link](https://docs.stremthru.13377001.xyz/api/torz) |
| Comet | debrid availability TTL | 86 400 s | [link](https://github.com/g0ldyy/comet/blob/main/.env-sample) |
| Comet | live scrape timeout | 30 s | [link](https://github.com/g0ldyy/comet/blob/main/.env-sample) |
| Comet | live cache re-search TTL | 604 800 s (7 d) | [link](https://github.com/g0ldyy/comet/blob/main/.env-sample) |
| Comet | torrent hard TTL | 2 592 000 s (30 d) | [link](https://github.com/g0ldyy/comet/blob/main/.env-sample) |
| AIOStreams | manifest / meta / catalog timeout | 3 s / 30 s / 30 s | [link](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/config/schema/resources.ts) |
| AIOStreams | background max concurrent | 50 | [link](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/config/schema/resources.ts) |
| AIOStreams | preload streams concurrency | 5 | [link](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/config/schema/resources.ts) |
| AIOStreams | dedupe keys default | `filename`, `infoHash`(hash+fileIdx) | [link](https://github.com/Viren070/AIOStreams/blob/main/packages/core/src/streams/deduplicator.ts) |
| Real-Debrid | documented rate limit | 250 req/min | [link](https://github.com/debridmediamanager/debrid-media-manager/blob/main/cast-torbox.md) |
| Real-Debrid | `instantAvailability` | disabled 2024-11-22, `error_code` 37 | [link](https://github.com/debridmediamanager/debrid-media-manager/blob/main/cast-torbox.md) |
| TorBox | rate limit | 5 req/sec | [link](https://github.com/debridmediamanager/debrid-media-manager/blob/main/cast-torbox.md) |

## Reproduction notes for a Kotlin / Android TV client (inference)

- Model the stream as a sealed type: `P2P(infoHash, fileIdx, sources)` vs
  `Direct(url, headers, filename, size)` vs `Status(kind, message)` — the three shapes the
  ecosystem actually returns.
- Keep the addon's ordering. Only re-sort across *different* addons, and only if you replicate
  the aggregator's rules (cached-first, then seeders/resolution/bitrate/age).
- Cache resolved debrid URLs with a hard 12 h cap and never persist provider API keys in
  exported state; keep them in private prefs.
- Batch cache checks: build a `HashSet<infoHash>` for the visible list, chunk to ≤500 for
  StremThru-style endpoints, and keep a `hash+fileIdx` key so packs don't collapse.
- Treat `behaviorHints.filename` / `videoSize` as required when you emit `url` streams — they
  are what subtitle addons and the player use to identify the file.
- For a "resolving" UX: poll provider status at ~2 s intervals with a ~30 s budget, then surface
  `DOWNLOADING` rather than blocking; that matches Torrentio's published constants.
