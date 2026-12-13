# Open-source debrid-backed media clients: end-to-end client pipeline designs

Method note: findings below come from reading the actual source trees/files on GitHub (raw file fetches, December 2026), plus repo READMEs. GitHub's search API was unreliable/rate-limited during this session, so projects that could not be located by exact repo path are reported as gaps rather than guessed at. All claims are tied to file paths; where I only saw a README claim I say so.

## Per-project architecture, resolver layer, where debrid calls live, and ranking

### Takeaway
The strongest reference designs separate four concerns cleanly: (1) a *provider registry* (which debrid services exist, which is active), (2) a *resolver* that turns a `magnet + file hint` into a playable URL, (3) a *selector* that picks one file inside a pack, and (4) a *ranker/autoplay policy* that lives outside the resolver. Nuvio TV is the most complete modern Kotlin/Compose example; Seren is the most explicit Python/Kodi example; Harbor is the only one that puts ranking in a separate native core (Rust) with a TS fallback.

### Cited Findings

**Nuvio TV (Android TV, Kotlin + Compose for TV + media3/libmpv) — active**
- Debrid layer is a dedicated package, `app/src/main/java/com/nuvio/tv/core/debrid/`, containing per-service resolvers: `RealDebridDirectDebridResolver.kt`, `PremiumizeDirectDebridResolver.kt`, plus a TorBox resolver injected into `DirectDebridResolver.kt` — [DirectDebridResolver.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/debrid/DirectDebridResolver.kt).
- Provider identity is data, not code: `DebridProvider.kt` defines `object DebridProviders` with string IDs `"torbox"`, `"premiumize"`, `"realdebrid"`, a `DebridProviderCapability` enum, `DebridProviderAuthMethod`, and helpers `all()`, `visible()`, `byId()`, `configuredServices()`, `configuredResolverServices()`, `preferredResolverService()`, and `instantName(id) = "${displayName} Instant"` — [DebridProvider.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/debrid/DebridProvider.kt). The `"… Instant"` naming convention is how cached-vs-uncached is surfaced in the stream list.
- Debrid calls live entirely in the resolver classes, not in the player. Real-Debrid path: `api.selectFiles(...)` then `api.unrestrictLink(authorization, link)`, with the download URL taken from `unrestrict.body()?.download`, plus `filename` and `filesize` used to backfill metadata — [RealDebridDirectDebridResolver.kt L47-L69](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/debrid/RealDebridDirectDebridResolver.kt).
- Resolvers return a sealed result rather than throwing: `DirectDebridResolveResult.Success / MissingApiKey / NotCached / Stale / Error` (`DirectDebridResolver.kt` L267-L273), and a separate playable wrapper `DirectDebridPlayableResult` (L267+).
- Gating logic is centralised in `shouldResolveToPlayableStream()` (L119): it refuses to resolve unless `settings.canResolvePlayableLinks`, the stream `isDirectDebrid()`, it has no already-resolved URL, and the stream's `clientResolve.service` equals the *active* resolver provider with a non-blank key. This is a clean "one active debrid resolver" policy rather than resolving with every configured account.
- Ranking/selection lives in `core/player/StreamAutoPlaySelector.kt` (`orderAddonStreams`, `selectAutoPlayStream`, `selectBingeGroupMatch`, `selectEarlyBingeGroupMatch`, `isPlayable`), with `StreamAutoPlaySource.INSTALLED_ADDONS_ONLY` vs `ENABLED_PLUGINS_ONLY` filters and an explicit comment that *binge-group matching takes priority over mode and source filters, even in MANUAL mode* — [StreamAutoPlaySelector.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/player/StreamAutoPlaySelector.kt).
- Provider ordering for plugin-provided sources is its own module, `core/plugin/PluginProviderPriority.kt`; stream badges/labels are a separate rules engine: `core/streams/StreamBadgeRules.kt`, `StreamBadgePresentation.kt`, `StreamBadgeSettings.kt`, `DebridStreamFormatter.kt`, `DebridStreamTemplateEngine.kt`.
- Nuvio also bridges CloudStream extensions in-process (`app/src/full/java/com/nuvio/tv/core/plugin/cloudstream/ExternalExtensionLoader.kt`, `ExternalExtractorRegistry.kt`), i.e. its "aggregation" layer is Stremio addons + CloudStream plugins.

**Flixclusive (Android, Kotlin + Compose + media3) — active (548★)**
- Architecture is multi-module: `app-mobile`, `core/common`, `core/database`, `core/datastore`, `core/presentation/player`, plus a *provider plugin* system documented in the sibling repos `flixclusiveorg/flix-providers`, `flixclusiveorg/core-stubs`, `flixclusiveorg/provider-docs` — [repo](https://github.com/flixclusiveorg/Flixclusive).
- Provider link results are cached as DB entities rather than resolved on demand: `CachedMediaLink` is a sealed interface with `url`, `label`, `description`, `customHeaders`, `isDead`, `providerId`, `ownerId`, `mediaId`, `episodeNumber`, `seasonNumber`, `createdAt`, `updatedAt` — [CachedMediaLink.kt](https://github.com/flixclusiveorg/Flixclusive/blob/main/core/database/src/main/kotlin/com/flixclusive/core/database/entity/provider/CachedMediaLink.kt).
- Seasonal/pack bookkeeping is modelled explicitly: `EpisodeLinks(number, count, lastUpdated)` and a parallel `SeasonLinks` — [EpisodeLinks.kt](https://github.com/flixclusiveorg/Flixclusive/blob/main/core/database/src/main/kotlin/com/flixclusive/core/database/entity/provider/EpisodeLinks.kt).
- Provider installation state is persisted (`InstalledProviderDao`, `InstalledRepositoryDao`, `InstalledProvider.kt`, `InstalledRepository.kt`) — i.e. providers are *installed packages*, not hardcoded scrapers.

**Seren (Kodi, Python 3) — active**
- Resolver layer: `resources/lib/modules/resolver/torrent_resolvers/` with `base_resolver.py` (`class TorrentResolverBase`), `real_debrid.py` (`class RealDebridResolver(TorrentResolverBase)`), `premiumize.py`, `all_debrid.py` — [base_resolver.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/resolver/torrent_resolvers/base_resolver.py), [real_debrid.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/resolver/torrent_resolvers/real_debrid.py).
- Debrid HTTP calls are in `resources/lib/debrid/{real_debrid,premiumize,all_debrid}.py`, separate from the resolver logic that decides *which* file to unrestrict — a clean split worth copying.
- Source gathering: `resources/lib/modules/getSources.py`, `class Sources`, with four independent `ThreadPool`s (`torrent_threads`, `hoster_threads`, `adaptive_threads`, `direct_threads`) and a `self.canceled` flag (L49-L54) — [getSources.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/getSources.py).
- Ranking: `resources/lib/modules/source_sorter.py`, `class SourceSorter`, with `quality_priorities = {"4K": 3, "1080p": 2, "720p": 1, "SD": 0}` (L37), resolution/size/HDR/DV filters (`filter_sources`) — [source_sorter.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/source_sorter.py).
- UI: `resources/lib/modules/sourceSelect.py` + `resources/lib/gui/windows/base_window.py`; playback: `resources/lib/modules/player.py`, `class Player` (`play_source(stream_link, item_information, resume_time)`).

**Umbrella (Kodi, Python) — active**
- Umbrella is a *coordinator* addon that ships no scrapers; it requires an external provider module (CocoScrapers) and authorised debrid accounts. Official source of truth is the repo site `https://github.com/umbrellaplug/umbrellaplug.github.io`, which carries the packaged addon under `matrix/plugin.video.umbrella/` and a `repository.umbrella-x.x.x.zip` — [umbrellaplug.github.io](https://github.com/umbrellaplug/umbrellaplug.github.io).
- The install model (repo zip → addon) and the "no results without at least one authorised provider" behaviour are documented in its README and mirrored in DeepWiki's installation page — [DeepWiki: Installation and Setup](https://deepwiki.com/umbrellaplug/umbrellaplug.github.io/1.1-installation-and-setup).

**Harbor (desktop; Tauri 2 + React/TS + Rust core) — repository now unreachable**
- README (as indexed) describes a **four-stage stream pipeline — trust, score, rank** — implemented twice: natively in the pure-Rust crate `harbor-core` (used by the Tauri shell), with the TypeScript implementation used for parsing, the browser build, and as fallback when a native call fails. Sidecars include `stremio-server` and `yt-dlp`; player is native libmpv with hls.js/mpegts.js for live — [harborstremio/harbor README](https://raw.githubusercontent.com/harborstremio/harbor/main/README.md) (now returns 404; text obtained via search index), [DeepWiki mirror](https://deepwiki.com/harborstremio/harbor).
- Both `harborstremio/harbor` and `Harborofficial/Harbor` returned 404 from the GitHub API on 2026-12-11, while forks (`9000000/harbor`, `twineapp/harbor`, `crazyrabbit0/harbor`) still exist. Treat Harbor as "design documented, canonical repo unavailable".

**Stremio (web/desktop; JS/React) — active**
- Stream aggregation is per-addon and fault-tolerant by construction: `StreamsList` takes `streamsResources`, keeps only resources whose `content.type === 'Ready'`, and renders distinct empty states for "No addons were requested for streams!" vs "No streams were found!" — [StreamsList.js](https://github.com/Stremio/stremio-web/blob/master/src/routes/MetaDetails/StreamsList/StreamsList.js).
- Playback handoff is a *stream object* carried through routing, not a URL string: `usePlayer` builds `{ stream: player.selected.stream, stream_resource_request: { base: addon.transportUrl, resource: 'stream', ... } }` and deep-links it via `deepLinking.serializeStream(urlParams.stream)` — [usePlayer.js](https://github.com/Stremio/stremio-web/blob/master/src/routes/Player/usePlayer.js) L18-L95.
- `selectVideoImplementation.js` branches on `typeof stream.url === 'string'` — plain URL streams go to the HTML5/video path; everything else (infoHash/fileIdx) is delegated to the streaming server — [selectVideoImplementation.js](https://github.com/Stremio/stremio-web/blob/master/src/routes/Player/Video/selectVideoImplementation.js).

**Streamyfin (Jellyfin client, Expo/TypeScript) — active (5.4k★)**
- No debrid resolver module exists in the tree; the streaming path is Jellyfin-centric (`app/(auth)/player/direct-player.tsx`, `components/video-player/*`). Debrid-style behaviour is not implemented in-client — [streamyfin/streamyfin](https://github.com/streamyfin/streamyfin).

### Inferences
- The recurring, reusable decomposition is: **registry → resolver (per service) → file selector → ranker → playback adapter**, with the resolver returning a *typed outcome* (`NotCached`, `Stale`, `MissingApiKey`) instead of an exception or a null URL. Nuvio's sealed results and Seren's resolver/base-class split are two expressions of the same idea.
- "Instant"/"cached" is treated as *presentation metadata* (Nuvio `instantName`, `StreamDebridCacheStatus`) rather than as a filter inside the resolver — the resolver is asked to resolve, the UI decides whether to show it as cached.
- Harbor's dual Rust/TS implementation implies ranking heuristics are the most performance- and correctness-sensitive part of the pipeline (it is the piece worth porting to native).

### Gaps
- **Vidi**, **Sora (React Native)**, **Twine**, **Mica**: could not be located on GitHub by name search (GitHub repo search returned 0 results for these names; the search API then rate-limited). No verifiable file paths, so no architectural claims are made here. This is a real gap for the report; someone with the app APKs or Discord links would need to supply repo URLs.
- **POV** (`kodifitzwell/*` paths probed) and **The Crew** repos were not found at the paths tried; **Fen Light** is no longer in `jurialmunkey`'s public repo list (see "dead/archived" section).
- Harbor's canonical repo is gone; only the README text and DeepWiki survive, so line-level specifics (stage weights, timeouts) are unavailable.

## Failure handling: multiple providers, fallback, expired links, not-cached, spinners, cancellation, cross-episode cache

### Takeaway
Mature clients treat resolution as an idempotent, deduplicated, TTL-cached operation with a typed failure taxonomy, and they cancel by *scope* (screen/back) rather than by cancelling individual HTTP calls. Cached-but-expired links are re-resolved transparently; genuinely uncached torrents are surfaced as a distinct state, not as an error.

### Cited Findings
- **Single-flight de-duplication + TTL cache (Nuvio):** `DirectDebridResolver` keeps `resolvedCache: MutableMap<String, CachedDirectDebridResolve>` and `inFlightResolves: MutableMap<String, Deferred<...>>` behind a `Mutex`; concurrent callers for the same cache key await the same `Deferred` and the non-owner cancels its own lazy coroutine. TTL constant: `DIRECT_DEBRID_RESOLVE_CACHE_TTL_MS = 15L * 60L * 1000L` (L260) — [DirectDebridResolver.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/debrid/DirectDebridResolver.kt).
- **Reuse across episodes:** the cache key is derived from the stream plus season/episode (`Stream.directDebridResolveCacheKey(season, episode)`, L161), and `cachedPlayableStream()` (L96) returns an already-resolved URL without network I/O — the mechanism that makes "next episode" instant when the same pack/torrent is reused.
- **Expired / stale links:** `DirectDebridResolveResult.Stale` is returned when the stream is no longer a direct-debrid candidate, and `RealDebridDirectDebridResolver` returns `Stale` if `unrestrictLink` fails (L61) — i.e. "the URL we held is dead, re-resolve" is an explicit state.
- **Not-cached is a first-class state:** `NotCached` is returned when the torrent isn't in the account, and `LocalDebridAvailabilityService` pre-annotates the list: `markChecking(groups)` sets `StreamDebridCacheState.CHECKING`, then `annotateCachedAvailability()` batches hashes and calls `localDebridService.checkCached(account, hashes)`, skipping streams already in `FINAL_CACHE_STATES` — [LocalDebridAvailabilityService.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/debrid/LocalDebridAvailabilityService.kt).
- **Partial failure tolerance (Stremio):** one failing addon produces an `Err` resource that is filtered out, while the rest still render; the list distinguishes "no addons requested" from "no streams found" — [StreamsList.js](https://github.com/Stremio/stremio-web/blob/master/src/routes/MetaDetails/StreamsList/StreamsList.js).
- **Timeouts are user settings, not constants (Seren):** `getSources.py` reads `general.timeout` into `self.timeout` (L99, logged L126) and the "preemptive" resolution knobs `preem.enabled`, `preem.waitfor.cloudfiles`, `preem.cloudfiles`, `preem.adaptiveSources`, `preem.directSources`, `preem.type`, `preem.limit`, and `preem` resolution set (L106-L114).
- **Cancellation (Seren):** `self.canceled` (L49) plus four separate thread pools means backing out of the source-select dialog can stop scrape/resolve work without killing the app; `resources/lib/modules/global_lock.py` and `sync_lock.py` exist to serialise DB/service access.
- **Dead-link marking (Flixclusive):** cached links carry `isDead` and an optional `expiresOn`; `CachedMediaLink.isValid` = `!isDead && (expiresOn == null || expiresOn > System.currentTimeMillis())` — [CachedMediaLink.kt](https://github.com/flixclusiveorg/Flixclusive/blob/main/core/database/src/main/kotlin/com/flixclusive/core/database/entity/provider/CachedMediaLink.kt). This yields the desired behaviour: on play, if `!isValid`, skip the cached link and re-query the provider.
- **Read-error tolerance during playback (Flixclusive):** `LenientDataSource` wraps the upstream `DataSource` and swallows failures, returning `-1` from `read()` instead of throwing (and `getUri()` returns null once failed) — [LenientDataSource.kt](https://github.com/flixclusiveorg/Flixclusive/blob/main/core/presentation/player/src/main/kotlin/com/flixclusive/core/presentation/player/LenientDataSource.kt).

### Inferences
- The cheapest correct design for "expired links" is Flixclusive's: store `expiresOn` at resolve time and validate on read. Nuvio's alternative (15-minute in-memory TTL, re-resolve on `Stale`) is simpler and avoids DB churn but loses the URL across process death.
- Deduplicating in-flight resolves matters specifically because Compose/TV UIs can trigger the same resolution from both a details screen and an autoplay path within the same second.
- Cancellation that is scoped to "user backed out" (Seren's `canceled`, plus Nuvio's `CoroutineScope(SupervisorJob() + Dispatchers.Default)` owned by the resolver, not by the screen) avoids poisoning the cache with partial results.

### Gaps
- No source found that documents an explicit *provider fallback chain at resolve time* (e.g. "try RD, then AD") in these clients; Nuvio's `preferredResolverService()` implies a single preferred service per stream rather than a retry chain.
- Default numeric timeouts: only Seren exposes a user-set timeout; Nuvio's HTTP timeouts live in its Retrofit/OkHttp DI modules, which were not read in this pass.

## Kodi "next episode prefetch"/"resolve next", and season-pack logic

### Takeaway
Kodi addons implement "prefetch" as **pre-emptive scraping + pre-emptive resolving gated by quality/limit settings**, and they handle packs by (a) filtering the file list to playable video extensions, (b) matching the episode with a filename pattern, and (c) falling back to a modal file picker (`pack_select`) only when ambiguity remains.

### Cited Findings
- **Pre-resolve is a setting family, not a hardcoded behaviour:** Seren's `Sources.get_sources()` reads `preem.*` (preemptive) settings — enabled, wait-for-cloudfiles, cloudfiles, adaptive sources, direct sources, type, limit, resolutions (L106-L114) — [getSources.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/getSources.py).
- **Next-episode prefetch:** `resources/lib/modules/player.py` reads `smartPlay.preScrape` into `self.pre_scrape_enabled` (L45), plus `playingnext.time` (`self.playing_next_time`, L46) and `smartplay.playingnextdialog` / `stillwatching` toggles (L42-L43); `smartPlay.py` builds the playlist used for "next episode" — [player.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/player.py), [smartPlay.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/smartPlay.py).
- **Season-pack resolution:** `TorrentResolverBase.resolve_magnet(item_information, torrent, pack_select=False)` stores `self.pack_select` (L19-L34) and then splits into `_multi_pack_resolve()` and `_movie_resolve()`; `_multi_pack_resolve` calls `_sort_and_filter_files()`, then `_user_selection(folder_details)` when `pack_select` is true (L102-L108) — [base_resolver.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/resolver/torrent_resolvers/base_resolver.py).
- **Manual selection UI is a plain Kodi dialog:** `_user_selection` calls `xbmcgui.Dialog().select(...)` and returns `None` on cancel (selection < 0) (L75-L81) — same file.
- **Format edge cases:** `_try_m2ts_resolving(folder_details)` exists specifically for Blu-ray `BDMV/STREAM/*.m2ts` packs, and `_filter_non_playable_files` prunes non-video entries before selection (L72, L116).
- **Debrid-specific file listing:** `RealDebridResolver._get_files_from_check_hash()` and `_get_selected_files(torrent_id)` fetch the torrent's file list, then `resolve_stream_url(file_info)` unrestricts the chosen file; `_do_post_processing()` is the hook for housekeeping after unrestrict (L29-L67) — [real_debrid.py](https://github.com/nixgates/plugin.video.seren/blob/master/resources/lib/modules/resolver/torrent_resolvers/real_debrid.py).
- **Pack/season state is persisted:** `resources/lib/database/torrentCache/`, `providerCache/`, `torrentAssist/` (SQLite-backed modules) — [Seren database package](https://github.com/nixgates/plugin.video.seren/tree/master/resources/lib/database).
- **Provider packages are installable zips** (`resources/lib/modules/providers/install_manager.py`, `service_manager.py`), so "which scrapers exist" is user state, not code.

### Inferences
- The Kodi pattern is two-phase: *scrape all, then resolve lazily on selection*. "Pre-resolve" precomputes the second phase for the top N results (bounded by `preem.limit` and `preem` resolutions) so pressing Play is instant.
- `pack_select` is an elegant escape hatch: automatic matching first, human choice only on ambiguity — the same policy Nuvio encodes by returning `null` when multiple files match.
- Persisting the torrent→file-index mapping (Seren's `torrentCache`/`torrentAssist`) is what makes re-watching an episode or advancing within a pack cheap.

### Gaps
- **Fen Light / Umbrella / POV / The Crew**: I could not open their `sources.py` (Fen Light removed from `jurialmunkey`'s repos; Umbrella's packaged path under `umbrellaplug.github.io/matrix/...` returned 404 for the file I probed; POV/The Crew repos not located). Their designs are widely described as Fen-lineage (fenomscrapers + `sources.py` + `debrid.py`), but I have no verified file evidence, so specifics are omitted rather than asserted.
- No verified source for how any Kodi addon *pre-resolves the next episode in the background while the current one plays* beyond Seren's `smartPlay.preScrape` flag; the actual prefetch call site was not read.

## Android player integration: ExoPlayer/media3, custom DataSources, redirects/headers, buffer tuning

### Takeaway
Both Kotlin clients converge on: **OkHttp-backed `DataSource` for remote (so headers/UA/redirects are handled by OkHttp), `CacheDataSource` with `FLAG_IGNORE_CACHE_ON_ERROR`, and a separate local `DataSource` for `content://`.** Tuning is done by subclassing `DefaultLoadControl`, and TV-specific concerns (DV Profile 7, AFR, external players) get their own small modules.

### Cited Findings
- **Two data sources, deliberately split (Flixclusive):** `AppDataSourceFactory` exposes `val remote: DataSource.Factory` and `val local: DataSource.Factory`; the remote one is `OkHttpDataSource` with `setUserAgent(UserAgentManager.getRandomUserAgent())`, wrapped in `CacheDataSource` with `setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)` and `setUpstreamDataSourceFactory(httpDataSourceFactory)`; `setRequestProperties(Map<String,String>)` exists for per-stream headers — [AppDataSourceFactory.kt](https://github.com/flixclusiveorg/Flixclusive/blob/main/core/presentation/player/src/main/kotlin/com/flixclusive/core/presentation/player/AppDataSourceFactory.kt).
- **Container dispatch:** `MediaSourceManager.createMediaSource()` builds `DashMediaSource`, `HlsMediaSource` or `ProgressiveMediaSource` depending on the stream, and merges subtitles via `MergingMediaSource(video, *subtitleSources)`; for non-remote (`content://`) sources it forces `ProgressiveMediaSource` on `dataSourceFactory.local` because "the remote [OkHttp] one cannot open content://" (comment in code) — [MediaSourceManager.kt](https://github.com/flixclusiveorg/Flixclusive/blob/main/core/presentation/player/src/main/kotlin/com/flixclusive/core/presentation/player/MediaSourceManager.kt).
- **Disk cache:** `PlayerCache` is a singleton around media3 `SimpleCache` in `filesDir/"flixclusive_player"`, choosing `LeastRecentlyUsedCacheEvictor` when a size is set and `NoOpCacheEvictor` when the user selects "no limit" (`NO_LIMIT_PLAYER_CACHE_SIZE`) — [PlayerCache.kt](https://github.com/flixclusiveorg/Flixclusive/blob/main/core/presentation/player/src/main/kotlin/com/flixclusive/core/presentation/player/PlayerCache.kt).
- **Load control tuning (Nuvio):** `BitrateAwareLoadControl` subclasses media3's `DefaultLoadControl` with explicit `minBufferMs`, `maxBufferMs`, `bufferForPlaybackMs`, `bufferForPlaybackAfterRebufferMs`, `backBufferDurationMs`, `retainBackBufferFromKeyframe`, `targetBufferBytes = C.LENGTH_UNSET`, and a `DefaultAllocator(trimOnReset = true, C.DEFAULT_BUFFER_SEGMENT_SIZE, 64)`; its KDoc states it builds with the full budget then *tightens only for confirmed DV7* via override setters — [BitrateAwareLoadControl.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/player/BitrateAwareLoadControl.kt).
- **Dolby Vision handling is a cluster of modules (Nuvio):** `DolbyVisionExtractorsFactory.kt`, `DolbyVisionMatroskaTransformer.kt`, `DoviBridge.kt`, `HevcDvRpuStripper.kt`, `HevcHdr10PlusStripper.kt`, plus `MatroskaAfrProbe.kt` and `FrameRateUtils.kt` for frame-rate switching — [core/player](https://github.com/NuvioMedia/NuvioTV/tree/main/app/src/main/java/com/nuvio/tv/core/player).
- **External player handoff (Nuvio):** `ExternalPlayerLauncher.launch()` fires `Intent(ACTION_VIEW)` with `setDataAndType(Uri.parse(url), "video/*")`, passes `EXTRA_TITLE` and `"forcename"` (documented as Vimu Player), adds `"subs"` and `"subs.enable"` arrays for MX Player/mpv-android/Nova, and attaches subtitle URIs as `ClipData` with `FLAG_GRANT_READ_URI_PERMISSION` — [ExternalPlayerLauncher.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/player/ExternalPlayerLauncher.kt).
- **Resolved-URL metadata merge:** when a debrid URL replaces a magnet, Nuvio merges `StreamBehaviorHints` (`mergeResolvedDebridHints`, L287) so filename/size/bingeGroup survive the swap — [DirectDebridResolver.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/debrid/DirectDebridResolver.kt).
- **Stream quality probing:** `core/network/StreamSpeedTester.kt` and `core/streams/PlaybackAvailability.kt` exist alongside the resolver, i.e. speed/availability testing is decoupled from resolution.

### Inferences
- Redirects and per-stream headers are best delegated to OkHttp (`OkHttpDataSource` follows redirects and lets you set `User-Agent`/`Referer`/`Authorization` per request) rather than hand-rolling a `DataSource` — Flixclusive's random-UA default is specifically an anti-blocking measure for hoster links.
- `FLAG_IGNORE_CACHE_ON_ERROR` is the pragmatic default for debrid: a partially-cached file whose upstream 403s should still play from cache rather than fail.
- Nuvio's "tighten buffers only for DV7" implies DV7 remuxing is bandwidth/CPU expensive; a TV client that skips this will stutter on DV7 remuxes.

### Gaps
- Nuvio's actual buffer *values* (ms) are passed in from DI, not defined in `BitrateAwareLoadControl`; not read.
- No evidence in these repos of `DefaultHttpDataSource` (media3's own) being used — both clients prefer OkHttp; a client that wants zero extra deps would differ.
- Tunneling (`MediaCodecVideoRenderer` tunneling / `DefaultTrackSelector` tunneling params) was not found in either client's player modules in this pass.

## Metadata persistence: SQLite/Room schemas for sources, hashes, cached flags, watch progress

### Takeaway
There are two viable models. **Flixclusive persists resolved links as first-class rows with `expiresOn`/`isDead` flags** (so links survive restarts and can be invalidated), while **Nuvio keeps resolved URLs in memory only (15-min TTL) and persists settings/progress elsewhere**. Kodi addons use plain SQLite modules with per-purpose tables (torrent cache, provider cache, search history).

### Cited Findings
- **Flixclusive Room schema is versioned and committed:** `core/database/schemas/com.flixclusive.core.database.AppDatabase/` contains `2.json` … `22.json`, i.e. 21 migrations of a shipping schema — [schemas dir](https://github.com/flixclusiveorg/Flixclusive/tree/main/core/database/schemas/com.flixclusive.core.database.AppDatabase).
- **Provider/link tables:** `CachedMediaLink` (sealed), `CachedStream`, `CachedSubtitle`, `EpisodeLinks`, `SeasonLinks`, `MediaLinksWithData`, `InstalledProvider`, `InstalledRepository` — [entity/provider](https://github.com/flixclusiveorg/Flixclusive/tree/main/core/database/src/main/kotlin/com/flixclusive/core/database/entity/provider). `CachedStream` extends `CachedMediaLink` and adds `expiresOn`, which drives `isValid`.
- **DAOs:** `CachedMediaLinkDao`, `InstalledProviderDao`, `InstalledRepositoryDao` — [dao/provider](https://github.com/flixclusiveorg/Flixclusive/tree/main/core/database/src/main/kotlin/com/flixclusive/core/database/dao/provider).
- **Watch progress is normalised, not a single blob:** `MovieProgress`, `EpisodeProgress`, `WatchProgress`, `WatchStatus`, plus `…WithMetadata` projections and `MovieProgressDaoTest`/`DownloadDaoTest` instrumented tests — [entity/watched](https://github.com/flixclusiveorg/Flixclusive/tree/main/core/database/src/main/kotlin/com/flixclusive/core/database/entity/watched).
- **Downloads have their own chunked schema:** `DownloadItem`, `DownloadChunk`, `DownloadChunkStatus`, `DownloadPhase`, `DownloadItemState` — resumable downloads are modelled per chunk.
- **Nuvio: no link persistence.** Resolved URLs live in `resolvedCache` in memory with a 15-minute TTL, keyed by a stable fingerprint of the stream (`String.stableFingerprint()`, L275); there is no Room entity for resolved links in the debrid package — [DirectDebridResolver.kt](https://github.com/NuvioMedia/NuvioTV/blob/main/app/src/main/java/com/nuvio/tv/core/debrid/DirectDebridResolver.kt). Settings live in a DataStore-backed `DebridSettingsDataStore` (`DebridSettings`, `apiKeyFor(providerId)`).
- **Kodi/Seren: purpose-built SQLite modules** — `resources/lib/database/torrentCache/`, `providerCache/`, `torrentAssist/`, `searchHistory/`, `premiumizeTransfers/`, `trakt_sync/`, with `mysql_cursor_dict.py` showing optional MySQL backing — [database](https://github.com/nixgates/plugin.video.seren/tree/master/resources/lib/database).
- **Kodi settings cache:** `resources/lib/modules/settings_cache.py` and `settings_helper.py` cache addon settings reads, which matters because Kodi settings access is a JSON-RPC round-trip per read.

### Inferences
- Persisting `expiresOn` (Flixclusive) is strictly more capable than a TTL map: it enables "this link is good until 14:32" UI and avoids re-resolving on every cold start, at the cost of schema migrations.
- Storing one row per (provider, media, season, episode, link) rather than per title is what allows "same pack, next episode" to skip network entirely — `EpisodeLinks(number, count, lastUpdated)` looks built for exactly that.
- Watch-progress tables separated by media type (movie vs episode) avoid nullable-column sprawl and make Trakt/scrobble sync queries trivial.

### Gaps
- No table/column names were read for `CachedStream` beyond `expiresOn` and the inherited `CachedMediaLink` fields; the exact hash/index columns (infoHash, fileIdx) are not confirmed in schema JSON.
- Nuvio's progress persistence (Room vs DataStore vs remote sync) was not traced; `core/sync/ProviderCredentialSyncService.kt` suggests credentials only.

## Project status as of December 2026, and sourcing caveats

### Takeaway
Of the named projects, Nuvio TV, Flixclusive, Seren and Streamyfin are clearly active and inspectable; NuvioStreamsAddon is archived; Fen Light is gone from its author's GitHub; Harbor's canonical repo is 404; Vidi/Sora/Twine/Mica/POV/The Crew could not be verified at all.

### Cited Findings
- **Archived:** `tapframe/NuvioStreamsAddon` — 348★, JavaScript, `archived=true` (Stremio addon for direct HTTP providers, not debrid) — [repo](https://github.com/tapframe/NuvioStreamsAddon).
- **Active, recently pushed:** `NuvioMedia/NuvioTV` (pushed 2026-12-07; Kotlin; bundles `lib-exoplayer-release.aar` and `libmpv`), `flixclusiveorg/Flixclusive` (548★), `nixgates/plugin.video.seren` (master updated), `streamyfin/streamyfin` (5,418★, pushed 2026-12-10).
- **Removed/unavailable:** `jurialmunkey`'s public repo list contains no `plugin.video.fenlight` (or `plugin.video.fen`) — only TMDB Helper, skins, and support modules — so Fen Light cannot be cited from source; `harborstremio/harbor` and `Harborofficial/Harbor` both return 404 while forks remain — [jurialmunkey repos](https://github.com/jurialmunkey?tab=repositories).
- **Umbrella is alive** at `umbrellaplug/umbrellaplug.github.io` (README lists Umbrella 6.8.01, repo 2.2.6, Kodi 19–22) — [repo](https://github.com/umbrellaplug/umbrellaplug.github.io).
- **Nuvio platform split:** `NuvioMedia/NuvioMobile` (Android phone, ~4.4k★) and `NuvioMedia/NuvioTV` (Android TV, ~3.3k★) are separate repos per the awesome-debrid index — [awesome-debrid](https://github.com/debridmediamanager/awesome-debrid).

### Inferences
- The ecosystem's centre of gravity has moved from Kodi addons (2020-2023) to Stremio-addon-compatible native clients (2024-2026): Nuvio, Harbor, Flixclusive and the AIOStreams family all consume the Stremio addon protocol and put debrid resolution in the *client*, not in an addon.
- Projects that keep resolution server-side (AIOStreams, NuvioStreamsAddon) trade client complexity for a shared cache and centralised provider maintenance.

### Gaps
- Repo URLs for Vidi, Sora, Twine, Mica, POV and The Crew remain unknown; recommend obtaining them from the projects' Discords/websites before citing any architecture for them.
- GitHub API rate limiting (60 req/hr unauthenticated, hit mid-session) prevented enumerating the Stremio org and several Kodi orgs; the Stremio **streaming server (`server.js`)** internals (torrent port 11470/12470, `/create`, `/stats.json`, HLS endpoints) could not be read from source in this pass and are therefore not asserted here.
- No release notes or Kodi forum posts from addon authors were retrieved; all Kodi findings are from source, which is stronger for structure but silent on *why* (e.g. why `preem.limit` defaults where it does).
