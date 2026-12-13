# Performance engineering in debrid-backed streaming pipelines

Scope note: the strongest primary evidence available is **AIOStreams** (its published configuration docs and its TypeScript source for the debrid layer) and **media3/ExoPlayer** API docs. **Torrentio**'s sort module is partially visible (source snippet). Claims about Vidi, Nuvio, Flixclusive, Sora, Seren, Fen Light and Umbrella could not be verified within budget and are listed as gaps rather than guessed.

---

## Source aggregation: fan-out, timeouts, cancellation, hedging, streaming results

### Takeaway
The mature pattern is *query every indexer at once with a per-addon timeout, then optionally cut the wait short with a condition-driven "dynamic" strategy*. AIOStreams' default is a hard fan-out with a **7 s per-addon budget**, and its documented failure mode is that total latency equals the **slowest** addon, not the average.

### Cited Findings
- Default fetching strategy: "every addon is asked at once and AIOStreams waits for all of them"; with this strategy "your slowest addon's timeout is how long you can wait for results". Per-addon **Timeout default 7 seconds**, instances "usually allow 1 to 50 seconds" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Concurrency is bounded by a per-instance addon cap: `MAX_ADDONS` **15 by default** (counts generated addons, so marketplace addons that expand per-service and Service Wrap copies each consume budget); `MAX_GROUPS` **20** — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Three strategies: **Default** (all at once, wait for all), **Groups** (condition-gated tiers; Parallel or Sequential; later groups evaluated against "results so far"), and **Dynamic** (each addon is its own group; the exit condition is re-checked *every time an addon answers* and "AIOStreams stops waiting" when it passes) — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options). Dynamic is the closest thing in this ecosystem to a hedged/early-exit request: it trades completeness for tail latency.
- Cost model is documented: Dynamic "costs a filter and duplicate pass per addon"; with Groups/Dynamic, stream expressions are evaluated per batch, so whole-list operators (`slice()`, `count()`) only see one batch — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- `totalTimeTaken` in a group condition is "the sum of the groups' times in Sequential, and the longest in Parallel"; a Dynamic condition using `totalTimeTaken` "is also checked on a timer" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Results are not awaited wholesale before processing: "Process each batch of results **as it arrives**: tag it …, filter it, …, remove duplicates, and work out preferred and ranked matches" (step 3 of 10) — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options). Note this is incremental *processing*; the Stremio addon response itself is still one payload (inference, see below).
- Service Wrap is explicitly documented as a latency tax: the cross-service cache check "starts only after every addon has answered, and is followed by a second round of filtering and duplicate removal" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Slow auxiliary lookups are bounded separately: RemuxDB "waits up to **2 seconds per batch**"; SeaDex is awaited before anime results are filtered ("a slow SeaDex slows anime results") — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- AIOStreams ships per-addon telemetry: a **Stats** page reports "results, timing and failures, per addon and per service", and optional "Statistic Streams" rows inject each addon's result count and timing into the list itself — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options). This is the mechanism by which operators discover which addon is blowing the 7 s budget.
- Downstream client-side chaining is largely absent in Stremio: streams are grouped by addon and displayed "strictly following your Stremio addon priority order" — [IPTVWire](https://iptvwire.org/stremio-addon-priority-order) (secondary, promotional source).

### Inferences
- Because the Stremio stream protocol is a single JSON response per request, batch-by-batch processing buys **CPU overlap and earlier dedupe**, not progressive UI rendering. True progressive rendering would require a custom client (the AIOStreams app / Jellyfin path) rather than a Stremio addon. Marked as inference: the docs describe incremental processing, not incremental delivery.
- A 7 s default against 15 addons means the worst-case wall clock is ~7 s regardless of fan-out width; the practical tuning knob is therefore *which* addons are enabled, not how many run in parallel.
- Dynamic's documented per-addon filter+dedupe pass implies an O(n²)-ish cost profile on large result sets; the early exit pays off only when addons answer at very different times.

### Gaps
- No published p50/p95 fan-out timings from any project. AIOStreams exposes timings to operators but does not publish aggregates.
- No evidence found of **staggered** (delayed) request starts or per-request hedging *within* a single addon; hedging here is at the addon-set level only.
- Cancellation semantics for in-flight addon HTTP requests (AbortController on early exit) are not documented; only the debrid resolve path visibly uses `AbortSignal`.

---

## Deduplication and ranking: how signals are combined

### Takeaway
Dedupe and ranking are deliberately **separated**: duplicates are collapsed *before* sorting using service/addon priority (not your sort order), then ranking is a lexicographic list of keys with optional numeric scoring. Torrentio, by contrast, uses a fixed 4-mode sort over quality buckets plus seeder health tiers.

### Cited Findings
- AIOStreams duplicate detection: same **file name**, same **info hash with the same file**, same **NZB URL**, or a **Smart Detect** fingerprint = "size within **10%** by default, plus the attributes you pick". Matches are transitive ("if A matches B and B matches C, all three are one release") — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Dedupe modes: Single Result / Per Service / Per Addon / Disabled; multi-group behaviour Aggressive (keep cached only), Conservative, Keep All — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Winner selection order is fixed, "not decided by your sort order": (1) library when set to Prefer, (2) **service order**, (3) tiebreakers before addon order, (4) **addon order**, (5) tiebreakers after, (6) preferred stream types. Tiebreakers are **seeders** (torrents/uncached) and **Usenet age** ("only when the ages differ by more than a day"). Optional **Merge** copies languages/subtitles/sizes/library/SeaDex marks from losers into the winner and keeps losers as failover fallbacks — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Available sort keys: cached, resolution, quality, encode, visual tag, audio tag, audio channel, language, size, bitrate, stream type, service, addon, age, seeders, library, regex score, stream-expression score — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options); enumerated in the older V1 docs as `cached, resolution, language, size, streamType, visualTag, service, audioTag, encode, quality, seeders, addon` — [AIOStreams V1 docs](https://guides.viren070.me/stremio/addons/aiostreams/documentation-v1).
- Cached-first is a *special case in the sorter*, not just another key: "When the first key is **Cached** and both a cached and an uncached list are set, cached and uncached results are sorted separately by their own list. Results with no service count as cached here" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Scored sorting is additive and signed: ranked regex filters and ranked Stream Expression Language rules each carry a **Score** ("points to add (can be negative)"); "a stream can match multiple ranked rules and the scores are summed", requiring both `regexScore` and `seScore` criteria to be added to the sort list — [AIOStreams Scored Sorting](https://docs.aiostreams.viren070.me/guides/scored-sorting). Preferred lists differ: only the **first** matching rule applies — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Release-name parsing is a first-class dependency (`@aiostreams/release-parser`, `parseTorrentTitleCached`) returning structured `seasons[]`, `episodes[]`, `date`, `year`, `country`, `title`, and it is memoised per file name — [AIOStreams debrid/utils.ts](https://raw.githubusercontent.com/Viren070/AIOStreams/main/packages/core/src/debrid/utils.ts).
- Matching tolerances: title fuzzy match requires **similarity 0.85** (Exact vs Contains modes); Year matching allows **±1 year**; keyword matching treats a space as also matching `.`, `-` or `_`, max **30** keywords per list — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Torrentio exposes exactly four sorts: `quality` ("By quality then seeders"), `qualitysize`, `seeders`, `size`; the module notes "streams are already presorted by seeders and upload date" before sorting, buckets streams by seeder health (`MIN_HEALTHY_COUNT = 50`, `MAX_UNHEALTHY_COUNT = 5`), sorts resolutions descending with untagged resolutions pushed down, slices **per quality bucket** to `limit`, then concatenates the buckets — [Torrentio sort.js (source snippet)](https://raw.githubusercontent.com/TheBeastLT/torrentio-scraper/master/addon/lib/sort.js). Full file returned 404 on direct fetch; values above are from an indexed source snippet, so treat the two count constants as lower-confidence.
- Practical Torrentio guidance for debrid users is *not* seeder-based: "By quality then size … with a debrid service the number of seeders is irrelevant to you" — [Viren070 Torrentio guide](https://guides.viren070.me/stremio/addons/torrentio). This is the same logic AIOStreams encodes by making cached status a first-class sort key.

### Inferences
- Dedupe-before-sort plus fixed winner priority means a user's ranking cannot rescue a stream that lost dedupe; conversely, "Merge" is the only way to keep attributes of losing copies without keeping the copies visible.
- Doing per-bucket `slice(limit)` in Torrentio (rather than a global slice) guarantees quality diversity in the visible list at the cost of showing fewer total high-quality results; a global top-N would concentrate on one resolution.
- Health tiers (50/5) are an anti-flap device: they keep a stream from jumping buckets on small seeder-count noise, which matters because seeder counts update continuously.

### Gaps
- No published ranking algorithm for **Vidi**, **Nuvio**, **Flixclusive**, **Sora**, **Seren**, **Fen Light** or **Umbrella** was retrievable; their rankers may be materially different (Kodi addons historically rank on provider + cached + resolution + size, unverified).
- No source found for how AIOStreams weights *bitrate* vs *size* when runtime is unknown, beyond "results with no known size or bitrate pass" the size/bitrate filters.
- No evidence of ML/learned ranking in any of these projects.

---

## Cache checking: batching, TTLs, negative caching, budgets

### Takeaway
Cache state is checked in **large hash batches (500)**, cached locally with an explicit TTL, and misses are re-checked on a *separate* cadence from hits. Negative results are cached too — both "not downloaded" (60 s) and "failed/invalid" (failure cache) — which is what keeps 250 req/min provider budgets survivable.

### Cited Findings
- StremThru provider path: `CHECK_CACHE_READ_BATCH = 500` for cache *reads* (`getMany` in 500-key slices), and cache *checks* are chunked at `BATCH_SIZE = 500` then issued with `Promise.all` over the chunks — [AIOStreams stremthru.ts](https://raw.githubusercontent.com/Viren070/AIOStreams/main/packages/core/src/debrid/stremthru.ts).
- Cache-first flow: hashes are looked up locally first; only misses go to the provider (`hashesToCheck`), and new results are written back with `instantAvailabilityCacheTtl` — same file.
- Negative caching #1: when a torrent/NZB is not yet `downloaded` and cache-and-play is off, the playback-link cache is set to **`null` with a 60 s TTL**, so repeat plays in the next minute do not re-hit the provider — same file.
- Negative caching #2: a `DebridFailureCache` is consulted *before any service call* (`DebridFailureCache.check(...)`), and `failed`/`invalid` statuses are marked into it; library items with status `failed`/`invalid` are also pre-seeded into a `failedHashes` set that overrides cache results — same file.
- Library cache: page size = `clamp(libraryPageSize, 100, 500)`; stored with `libraryCacheTtl`; **stale-while-revalidate** — if age > `libraryStaleThreshold` it returns cached data and triggers a background refresh; refresh is guarded by a distributed lock (fetch lock **10 s**, background refresh lock **1 s**) — same file.
- Documented user-facing version of the same policy: "Reads up to **500 items per service**. The list is kept for up to **a week** and refreshed in the background when it is more than **10 minutes** old" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Provider budget, documented: Real-Debrid's API is limited to **250 requests per minute**; requests over the limit return **HTTP 429** and "still count toward the limit" (as reported from the official API docs in a community thread) — [r/RealDebrid discussion](https://www.reddit.com/r/RealDebrid/comments/1rwadox/question_about_rate_limiting). Client libraries encode the same number as a hard ceiling: "With custom rate limit (1-250 requests per minute)" — [real_debrid_ex](https://github.com/SushyDev/real_debrid_ex).
- Practical backoff design in the wild: target **200/min (20% headroom)** below the 250 ceiling; a token bucket plus a **global penalty timestamp** on any 429 so "any 429 globally stalls ALL threads, not just" the one that hit it; `RD_MAX_CONCURRENT = 8`; `RD_PAGE_LIMIT = 5000`; `MAX_RETRIES = 3` — [unrestrict.py](https://github.com/dinjojo/realdebridscripts/blob/main/unrestrict.py).
- Same shape in another client: `RD_RATE_PER_MINUTE=250` default, per-token (not global) limits — [stremio-addon-debrid-search config](https://deepwiki.com/sooti/stremio-addon-debrid-search/2.2-configuration-reference).
- Provider-specific second-order limits that break naive batching: DMM/zurg notes for Real-Debrid list `api_rate_limit_per_minute: 250`, `torrents_rate_limit_per_minute: 75`, `fetch_torrents_page_size: 5000`, and report a measured *add* spacing floor: "Six clean release names added ten seconds apart were refused six times out of six. The same six twenty seconds apart were accepted six times out of six" (measured 2026-08-17) — [DMM notes](https://notes.debridmediamanager.com/providers/realdebrid).
- StremThru's own storage/caching knobs: SQLite or Postgres for persistence, **Redis optional** ("used for caching instead of in-memory storage"); each SQLite connection gets a **64 MB page cache**, pool default **8** ≈ **512 MB** — [StremThru docs](https://docs.stremthru.13377001.xyz/configuration/database-and-cache).

### Inferences
- 500-hash batches are the key throughput multiplier: at 250 req/min, single-hash checks cap you at 250 releases/min, while 500-per-request makes the practical cap the *size of the result list* rather than the request budget. This is why the batch constant appears identically for reads and checks.
- The 60 s negative TTL on "not downloaded" is tuned to the cache-and-play poll interval (5–10 s): it suppresses duplicate resolves during the download window without blocking a retry once the file lands.
- Caching "failed/invalid" *before* calling the provider is the highest-leverage anti-rate-limit measure: dead hashes are the ones most likely to be re-queried across users.
- Stale-while-revalidate with a 1-week TTL and 10-minute staleness threshold means library/"already owned" badges are effectively always served from cache and never on the critical path.

### Gaps
- `instantAvailabilityCacheTtl`, `playbackLinkCacheTtl` and `libraryCacheTtl` defaults live in AIOStreams' env/appConfig module, which was not fetched; only the documented "up to a week" library TTL is confirmed.
- No published per-provider budget table for AllDebrid / Premiumize / TorBox equivalents (RD's 250/min is the only documented figure found).
- No evidence of adaptive/EWMA backoff being used by any of these projects; the observed pattern is fixed token bucket + global 429 penalty + bounded retries.

---

## Link lifecycle: pre-resolve, refresh, keep-alive, 403/410 recovery

### Takeaway
The robust designs **defer** link generation to playback time and put their own stable URL in front of the provider, so an expired or 403-ing link can be re-resolved server-side without the player ever knowing. AIOStreams encodes a failover chain *in the URL path* and coalesces concurrent resolves with a distributed lock.

### Cited Findings
- AIOStreams' playback URL is its own endpoint: `/api/v1/debrid/playback/{encryptedStoreAuth}/{fallbackKey}/{fileInfo}/{metadataId}/{filename}`, where the fallback-key segment is `"{index}.{count}.{listKey}"` and the placeholder `-` means "no chain". The path carries it deliberately: "Carrying it as a PATH segment (not a query param) keeps it intact for clients like Infuse that strip query strings" — [AIOStreams debrid/utils.ts](https://raw.githubusercontent.com/Viren070/AIOStreams/main/packages/core/src/debrid/utils.ts).
- Resolve coalescing: every resolve runs inside `DistributedLock` keyed by service, hashed credential, client IP, hash, fileIndex, season/episode, air date and filename — so two players opening the same episode share one provider call. Lock `timeout` is **30 s** (torrent, non-cache-and-play) with `ttl` **40 s**; with cache-and-play it is `maxWaitTime + pollingInterval` (≈**125 s**) and TTL +10 s — [AIOStreams stremthru.ts](https://raw.githubusercontent.com/Viren070/AIOStreams/main/packages/core/src/debrid/stremthru.ts).
- Link caching: successful links go into `playbackLinkCache` with `playbackLinkCacheTtl`; a `null` sentinel with **60 s** TTL marks "known not-ready" — same file.
- Provider call budgets: StremThru client timeouts `global: 10000 ms`, `add: 30000 ms` — same file.
- Cache-and-play: polls every **5000 ms** for up to **120000 ms** in code; the docs state "checks every **10 seconds** for up to **2 minutes** (every **2 seconds** for up to **90 seconds** with NzbDAV, AltMount and StremThru Newz)" — same file + [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Failover defaults: **Max Failover Attempts 3** (instance cap `MAX_FAILOVER_ATTEMPTS` **5**), **Same-Release attempts 2**, **Parallel Attempts 1** (instance cap **2**), **Backup delay 1 s**, **Same-release backup delay 0 s**, **Preferred-item grace 2 s**, **Max wait 30 s** (parallel only; serial has no overall limit) — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Failure classification drives recovery: "Sign-in and quota errors **stop the chain**, since the next result would fail the same way. A file your service blocks for legal reasons **moves on** to the next one." Failover "happens when you press play, while the link is being created. Once a video is playing, it can't help." — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Side-effect hygiene under parallelism: `removeDownloadOnAbort` deletes the torrent/NZB added by a losing parallel attempt ("every torrent/usenet resolve adds the item to the account, even cached ones"), skipping private torrents for seeding obligations; aborts surface as **HTTP 499** `resolve aborted (failover lost)` — [AIOStreams debrid/utils.ts](https://raw.githubusercontent.com/Viren070/AIOStreams/main/packages/core/src/debrid/utils.ts) and [stremthru.ts](https://raw.githubusercontent.com/Viren070/AIOStreams/main/packages/core/src/debrid/stremthru.ts).
- Auto-cleanup: `Auto Remove Downloads` removes the torrent/NZB after a playback link is created, and losing parallel attempts are "always removed, except private torrents" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Pre-resolution is a client-side option, not a server default: Jellyfin apps have "**Resolve streams when an item opens** (on by default) — fetches results as soon as you open a title, so the version list is ready" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).

### Inferences
- The "own URL in front of the provider" pattern is the only reliable answer to 403/410 mid-playback: the player retries the same URL, the server re-resolves and 302s to a fresh provider link. Direct provider links handed to ExoPlayer cannot be refreshed, which is a structural reason direct-link setups fail after token expiry (inference; no project documents its 403 path explicitly).
- 30 s lock timeout vs 40 s TTL implies the lock is meant to survive one slow provider round-trip and then be safely re-acquirable — i.e. a lost lock is preferable to a stuck one.
- Serial failover has *no* total time cap by design: the first play is allowed to take as long as needed because the user is already staring at a spinner, whereas parallel failover is capped at 30 s because it burns provider slots.
- Because failover only runs during link creation, mid-playback recovery must come from the player's retry logic hitting the stable URL again — the two mechanisms are complementary, not redundant.

### Gaps
- No public documentation of keep-alive/heartbeat behaviour for long debrid links, and no evidence any of these projects pre-emptively refreshes a link *while* playing.
- Redirect handling specifics (302 vs 307, range-request preservation through the proxy) are not documented by AIOStreams; the built-in proxy's behaviour is described only functionally.
- Could not verify whether AIOStreams serves `206 Partial Content` correctly through its proxy for seeking remux files — a critical but undocumented detail.

---

## Torrent file selection inside season packs

### Takeaway
File selection is a **weighted scoring problem over parsed file names**, with hard vetoes at the end. AIOStreams publishes its exact weights: video +1000, exact episode +800 vs batch +250, wrong season −800, sample/creditless −500 each, size contributes at most +50.

### Cited Findings
- Scoring constants (verbatim from source): video file **+1000**; year match **+500**; season-year match (anime) **+750**; season explicitly present and correct **+500**, season present but wrong **−800**, season expected but missing **−300**; air-date match **+800** / wrong date **−800**; exact episode **+800**, multi-episode batch **+250**; missing episode when one was requested **−500**; title match **+200**, country mismatch **−200**; sample/trailer/preview **−500**; creditless NCED/NCOP **−500**; size score `(file.size / maxSize) * 50`; caller-supplied chosen index / filename **+25** each — [AIOStreams debrid/utils.ts](https://raw.githubusercontent.com/Viren070/AIOStreams/main/packages/core/src/debrid/utils.ts).
- Absolute-numbering has its own weight ladder: file without season info → absolute exact **+600**, absolute batch **+200**, relative-absolute exact **+400**, relative-absolute batch **+100**, regular exact **+200**, regular batch **+75**; file *with* season info → regular exact **+800**, regular batch **+250**, absolute exact **+200**, relative-absolute exact **+150**, absolute batch **+100**, relative-absolute batch **+50** — same file.
- Largest-file fallback is a **filter, not a tiebreak**: `FEATURE_MIN_SHARE = 0.1` — "Below this share of the largest video, a file is a clip, not a feature"; `featureFiles()` drops samples, creditless clips and anything under 10% of the largest video — same file.
- Non-video rejection is by extension blacklist plus MIME (`isNotVideoFile`), with a single-dot extension rule to avoid false positives; `MAX_SELECTABLE_FILES = 10_000` guards pathological packs — same file.
- Hard veto after scoring: if the winning *file* or the *torrent title* parses to a different episode, the whole result is rejected ("Episode X not found in … skipping"), i.e. a pack that cannot be matched confidently is dropped rather than guessed — same file.
- Event-loop hygiene during parsing: `parseFileNames` yields with `setImmediate` every **200** names, so a 500-file pack does not block the request thread — same file.
- Explicit index wins: if `playbackInfo.fileIndex` is set, scoring is bypassed entirely and the file is looked up by index (erroring with `NO_MATCHING_FILE` if absent) — same file.

### Inferences
- The weight ordering encodes a clear priority: *is it a feature video* > *is it the right episode* > *is it the right show* > *is it big*. Size is deliberately capped at 50 points so it can never outvote an episode mismatch — the system prefers the correct small file over the wrong large one.
- The −800 wrong-season and −500 missing-episode penalties combined with the final veto mean a season pack with unparseable episode numbers is dropped, not played. That is a correctness-over-availability choice; a "largest file fallback" exists only within already-validated video files.
- `+25` bonuses for caller-supplied index/filename make user intent a tiebreak rather than an override — it cannot rescue a file that fails the veto.
- The 10% `FEATURE_MIN_SHARE` cut is the practical anti-extras mechanism for disc remuxes, where extras are often 1–5% of the main feature.

### Gaps
- No published heuristics from Seren/Fen Light/Umbrella for comparison; those addons are widely used for season-pack handling but their selection code was not examined.
- No data on how often multi-episode packs (`S01E01-E03`) are selected vs exact episodes in practice; the 800-vs-250 gap implies strong preference, magnitude unmeasured.
- No handling documented for split-feature discs (movie split across two `.m2ts`), which would fail the 10% rule relative to each other.

---

## Player integration on Android TV (media3 / ExoPlayer)

### Takeaway
media3's defaults are conservative and *time*-based: **50 s min/max buffer**, start at **1 s**, resume after rebuffer at **2 s**, with an auto target that can reach **~210 MB**. For high-bitrate remuxes the binding constraint is the byte cap and the audio clock, not the time cap.

### Cited Findings
- `DefaultLoadControl` constants: `DEFAULT_MIN_BUFFER_MS = 50000`, `DEFAULT_MAX_BUFFER_MS = 50000`, `DEFAULT_BUFFER_FOR_PLAYBACK_MS = 1000`, `DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2000`, `DEFAULT_TARGET_BUFFER_BYTES = -1` (auto), `DEFAULT_MAX_BUFFER_SIZE = 210188160`, `DEFAULT_VIDEO_BUFFER_SIZE = 131040000`, `DEFAULT_MUXED_BUFFER_SIZE = 144275040`, `DEFAULT_AUDIO_BUFFER_SIZE = 13104000`, `DEFAULT_BACK_BUFFER_DURATION_MS = 0`, `DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS = false` — [DefaultLoadControl reference](https://developer.android.com/reference/androidx/media3/exoplayer/DefaultLoadControl).
- There is a separate **local playback** profile applied to local schemes: `DEFAULT_MIN_BUFFER_FOR_LOCAL_PLAYBACK_MS = 1000`, `DEFAULT_BUFFER_FOR_PLAYBACK_FOR_LOCAL_PLAYBACK_MS = 1000`, `DEFAULT_VIDEO_BUFFER_SIZE_FOR_LOCAL_PLAYBACK = 19656000`, `DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS_FOR_LOCAL_PLAYBACK = true`, gated by `LOCAL_PLAYBACK_SCHEMES` — same reference.
- Preload outside the player has its own target: `DEFAULT_TARGET_BUFFER_BYTES_FOR_PRELOAD = 144144000` — same reference.
- Tunneling definition: the framework receives compressed video and compressed-or-PCM audio and takes over "decoding, synchronizing and rendering… Tunneling can improve A/V sync, optimise video playback and reduce application processor load. It is mainly used on Android TVs" — [media3 glossary](https://developer.android.com/media/media3/exoplayer/glossary). Platform requirements: a decoder advertising `<Feature name="tunneled-playback">`, an `audioSessionId`, and an audio path with `FLAG_HW_AV_SYNC` + `AUDIO_OUTPUT_FLAG_DIRECT` (Android 10 or lower) — [AOSP multimedia tunneling](https://source.android.com/docs/devices/tv/multimedia-tunneling).
- Tunneling is only enabled when targeting a `SurfaceView`, and ExoPlayer "will only enable tunneling if the above call has been made and if the necessary conditions are met… automatically disabled and re-enabled as necessary" — [Tunneled video playback in ExoPlayer](https://medium.com/google-exoplayer/tunneled-video-playback-in-exoplayer-84f084a8094d).
- Known limitation: ExoPlayer requires a valid audio renderer to select a tunneled decoder, so **video-only tunneling is unsupported**; codec2 devices with `REALTIME` sync-mode could do it but the library blocks it — [androidx/media issue #2541](https://github.com/androidx/media/issues/2541).
- Known passthrough pitfall on TV boxes: when the device advertises AC3/E-AC3, ExoPlayer "sends the audio raw over HDMI, without decoding it. On these boxes, the audio clock gets stuck in passthrough mode, and the video gets stuck with it" — mitigation is a PCM-only `AudioSink` for affected content — [TV Dev Lab (video, anecdotal)](https://www.youtube.com/watch?v=FyyYwqVIT60).
- Fire TV guidance for 4K tunnel mode: enable tunneling end-to-end, support it in the video renderer, report it via `RendererCapabilities`, and plumb the `AudioTrack` session id from renderers — [Amazon Fire TV docs](https://developer.amazon.com/docs/fire-tv/4k-tunnel-mode-playback).

### Inferences
- At 50 s max buffer and a 210 MB cap, a 60–80 Mbit/s 4K remux fills the *byte* cap in ~21–28 s of media, so ExoPlayer will stop buffering well before the 50 s time target. Effective resilience for remuxes is therefore governed by `DEFAULT_MAX_BUFFER_SIZE`, not `maxBufferMs` — and raising `maxBufferMs` alone changes nothing.
- 1 s to start playback is aggressive for a cold debrid link (provider 302 + TLS + first byte can exceed it); the observable "spinner then instant start" behaviour is the player waiting on the network, not on the buffer threshold.
- Because `DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS = false`, ExoPlayer may stall on a low-bandwidth link rather than exceed the byte budget — for direct HTTP debrid links with variable throughput this is the documented cause of mid-playback rebuffers (inference).
- The local-playback profile does **not** apply to LAN HTTP URLs (it is scheme-gated), so a local server gets the conservative network profile — an easy tuning mistake.
- Tunneling's audio-renderer requirement makes it a poor fit for audio-passthrough-disabled or audio-less streams; and because tunneling hands A/V sync to the platform, it removes the app's ability to compensate for a stuck audio clock — the two documented issues compound.

### Gaps
- No published media3 guidance specific to high-bitrate remux over HTTP; no measured TTFF or rebuffer data for such files.
- No documented `LoadControl` tuning from any of the named projects (AIOStreams delegates playback to Stremio/the OS player; the AIOStreams app's player settings were not examined).
- No first-party statement on `setAllowChunklessPreparation`/seek behaviour for MKV over HTTP, or on range-request requirements for seeking in remux files.

---

## Prefetch / preload: warming caches without burning quotas

### Takeaway
Every prefetch in AIOStreams is **rate-limited by construction**: at most 2 streams opened per pre-cache, once per episode per day; preload at most once per title per hour. Prefetch is always a *background* activity started after the response is ready.

### Cited Findings
- Ordering guarantee: "Next-episode pre-caching and stream preloading start in the background **once the response is ready**" — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- **Pre-cache Next Episode** (off by default): after opening an episode, fetch the next episode's results in the background ("into the next season when it knows the episode count") and open the selector's picks so the service starts downloading. "**At most 2 are opened** either way, **once per episode a day**." During that fetch, Exclude Uncached, Groups and Dynamic are turned off — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Default selector for pre-cache "picks uncached results only when there are no cached ones" — i.e. don't burn a download slot when a cached copy exists — same doc.
- **Preload Streams**: opens the selector's picks "in the background, once your list is ready, so playback starts faster"; default selector picks the **first two**; "Each title is preloaded **at most once an hour**" — same doc.
- Resolve-on-open for Jellyfin apps (on by default) is a third, cheaper prefetch layer: metadata/stream list only, no download — same doc.
- Player-side prefetch exists too: `DEFAULT_TARGET_BUFFER_BYTES_FOR_PRELOAD = 144144000` and a `shouldContinuePreloading(...)` hook on `LoadControl` — [DefaultLoadControl reference](https://developer.android.com/reference/androidx/media3/exoplayer/DefaultLoadControl).

### Inferences
- The 2-per-episode / 1-per-hour caps are calibrated against the Real-Debrid constraint set: each opened uncached result costs a torrent slot and an add call (20 s spacing measured), so unbounded prefetch would exhaust slots and trip 429s. Prefetch budget is therefore expressed in *account actions*, not bytes.
- Restricting pre-cache to cached-first is the highest-value rule: warming an uncached torrent costs provider work and may never be watched, while opening a cached torrent costs one request.
- Prefetching exactly one episode ahead (not N) matches how binge-watching actually consumes content and keeps the window inside the 1-week library TTL.
- Because preload is "once an hour per title", the practical failure mode is a user who opens the same show twice in an hour and gets no warm start on the second attempt — a deliberate trade, since re-preloading would double provider calls for no new information.

### Gaps
- No published battery/thermal data for prefetch on Android TV; the "battery" half of this question is unaddressed by every project examined (TV devices are mains-powered, so the trade-off is likely irrelevant — inference, unverified).
- No evidence of prefetching *debrid cache status* ahead of a browse session (e.g. warming the next episode's availability while the user is still in the catalog) beyond the resolve-on-open behaviour.
- No numbers on preload hit rate (how often the preloaded pick is actually the one played).

---

## Measured performance: published latency numbers

### Takeaway
There is **no rigorous public benchmark** of the search→play path. The only quantitative user-reported figure is an ~8 s → ~3 s improvement from reordering addons; everything else is bounded by documented timeouts rather than measured.

### Cited Findings
- Anecdotal: moving Torrentio "from position three to position one dropped the average time to my first quality stream from about **8 seconds to under 3**" — [IPTVWire](https://iptvwire.org/stremio-addon-priority-order). Single-tester, promotional context; label anecdotal.
- Structural bound (documented, not measured): with the default strategy the wait equals the slowest addon's timeout, default **7 s**, instance range **1–50 s** — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).
- Structural bound: cache-and-play adds up to **2 min** of polling (10 s interval; 2 s/90 s for Usenet paths) before playback can start — same doc.
- Structural bound: parallel failover is capped at **30 s** total, with a **1 s** backup delay and **2 s** preferred-item grace — same doc.
- Provider throughput bound: **250 req/min** (RD), with a measured **20 s** minimum spacing between adds on one account — [DMM notes](https://notes.debridmediamanager.com/providers/realdebrid); [r/RealDebrid](https://www.reddit.com/r/RealDebrid/comments/1rwadox/question_about_rate_limiting).
- Indirect evidence that cached playback is near-instant while uncached is not: with debrid, "Start time … Seconds for cached files"; without, "Depends on the number of seeders" — [Stremio Guide comparison](https://www.stremioguide.com/en/addons/torrentio-real-debrid) (secondary/promotional).
- AIOStreams provides the instrumentation needed for real measurement (per-addon timing in Stats and in statistic streams) but publishes no aggregates — [AIOStreams Configure Options](https://docs.aiostreams.viren070.me/configuration/options).

### Inferences
- A realistic budget for a well-tuned setup, assembled from documented bounds: ~0.3–1 s metadata, ≤7 s addon fan-out (typically dominated by one slow indexer), ~0.2–1 s batched cache check, ~0.5–2 s resolve, then player start. The 8 s→3 s anecdote is consistent with removing one slow addon from the critical path rather than with any player-side optimisation.
- Because everything is bounded by timeouts rather than measured distributions, the highest-leverage measurement any project could add is a p50/p95 per-addon timer — which AIOStreams has, and which no project publishes.

### Gaps
- **No published time-to-first-frame, resolve-latency or cache-check-latency benchmarks** from AIOStreams, StremThru, Vidi, Nuvio, Flixclusive, Sora, Torrentio or any Kodi addon. This is the largest evidence gap in this research.
- No A/B data on whether cached-first sorting actually reduces TTFF versus resolution-first.
- No data on 403/410 incidence rates or how often failover actually rescues a play.

---

## Cross-cutting observations (for the report writer)

- **Two schools of design.** *Deferred resolution* (AIOStreams, StremThru): the addon hands out its own URL and resolves at play time, which buys refreshability, failover chains, request coalescing and IP-consistency, at the cost of one extra hop and a server that must be up. *Eager resolution* (typical Torrentio-plus-debrid and direct-link addons): the provider link is generated at list time, which is faster to first byte but cannot survive expiry, 403 or a changed client IP.
- **Budgets, not optimisations.** Nearly every number found is a *cap* (7 s addon, 2 s RemuxDB, 30 s resolve lock, 2 min cache-and-play, 3 failover attempts, 500 hashes, 2 preloads) rather than a measured optimum. The engineering is about bounding the tail, not shaving the median.
- **Caching is layered and each layer has a different TTL semantics**: hashes (instant-availability TTL), playback links (link TTL), negative link (60 s), failures (failure cache), library (1 week, 10 min staleness). Confusing these layers is the most likely source of both rate-limit storms and stale "cached" badges.
- **Correctness gates beat heuristics at the end of the pipeline**: the final episode-match veto in file selection is the one place where these systems refuse to guess.
