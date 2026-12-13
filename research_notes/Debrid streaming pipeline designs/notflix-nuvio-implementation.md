# Notflix / NuvioTV debrid implementation (source read)

Repo: https://github.com/DaoeZ/notflix, cloned at commit `e700c4a` (main), GPL-3.0.
Notflix is a UI fork of NuvioTV + NuvioMobile. The debrid engine is Nuvio's, under
`app/src/main/java/com/nuvio/tv/core/debrid/`. Findings below come from reading that
tree, not from the README.

## Provider model

`DebridProvider.kt` defines providers by capability flags rather than per-provider
branches:

- `ClientResolve` – the addon names a service and gives a hash/magnet; the client
  resolves it (RD, TB, PM).
- `LocalTorrentCacheCheck` – provider exposes a batch hash cache check (TB `checkcached`,
  PM `cache/check`). RD does **not**.
- `LocalTorrentResolve` – client runs its own torrent engine against the provider.
- `CloudLibrary` – provider library can be browsed.

Registry: TorBox and Premiumize have all four capabilities and are UI-visible; Real-Debrid
is `visibleInUi = false` and has only `ClientResolve` (their UI has moved RD to a
"legacy/basic" path because instant-availability is gone). Auth is `ApiKey` or
`DeviceCode` per provider.

`DebridSettings.kt`: `activeResolverCredential`, `canResolvePlayableLinks`,
`instantPlaybackPreparationLimit: Int = 0` — background preparation is **off by default**
and opt-in.

## One resolver, three stages

`DirectDebridResolver.kt` (286 lines) is the single entry point:

1. `shouldResolveToPlayableStream` — false when settings lack a key, when the stream
   already has a URL, or when the stream's `clientResolve.service` is not the active
   provider.
2. Per-stream cache key = provider id + API-key fingerprint + hash/magnet + fileIdx +
   filename + season + episode. Resolved URLs are cached in memory for
   `DIRECT_DEBRID_RESOLVE_CACHE_TTL_MS = 15 min`.
3. In-flight dedupe: a `Mutex` guards `inFlightResolves: Map<String, Deferred<...>>`, so
   the same stream pressed twice (or preloaded and pressed) makes one network call. The
   owner starts the `Deferred`, joiners await it, and cleanup runs `NonCancellable` so a
   cancelled screen cannot leave a stale entry.

Provider resolvers are thin and sequential:

- **TorBox** (`TorboxDirectDebridResolver.kt`): `createtorrent` with
  `add_only_if_cached=true` and `allow_zip=false`; `getTorrent(bypass_cache=true)`;
  `requestdl(... zip_link=false, redirect=false, append_name=false)`.
  HTTP 409 from create → `NotCached`. Logs each leg's latency.
- **Real-Debrid** (`RealDebridDirectDebridResolver.kt`): `addMagnet` → `torrents/info`
  → `selectFiles` (single file id) → `torrents/info` → first link only if
  `status == "downloaded"` → `unrestrict/link`. No polling loop at all: if the torrent is
  not already downloaded it returns `Stale` and the UI falls back to the next source.
  The torrent is deleted in a `finally` when resolution failed, so probes do not litter
  the account.
- **Premiumize** (`PremiumizeDirectDebridResolver.kt`): a single `directdownload`
  call, then file selection from the returned `content[]`; `status=error` with
  "cache"/"not found" → `NotCached`.

Result type `DirectDebridResolveResult` is a small sealed class: `Success`,
`MissingApiKey`, `NotCached`, `Stale`, `Error`. `Stale` is the generic "try the next
source", which keeps the UI dumb.

## Background preparation (the interesting part)

`DirectDebridStreamPreparer.kt`:

- Runs over the stream list, keeps only streams that are direct-debrid or
  cached-local-torrent **and have no URL yet**, dedupes by a composite `preparationKey`.
- Order: (1) the stream `StreamAutoPlaySelector` would pick, (2) regex matches when
  autoplay mode is `REGEX_MATCH`, (3) everything else, up to the user limit.
- For each candidate: return the in-memory cached URL if one exists, otherwise resolve,
  and push the result back into the UI list via `replacePreparedStream` (which preserves
  addon name/logo/badges).
- Local budget: **6 background prepares/minute and 30/hour**, tracked with two
  `ArrayDeque<Long>` windows behind a `Mutex`. When the budget is gone it stops cleanly
  instead of hammering the provider.

This is the "instant playback" model: resolve a small number of likely picks in the
background so pressing Play is instant, but never more than a fixed request budget.

## Cache availability

`LocalDebridAvailabilityService.kt`:

- Only providers with `LocalTorrentCacheCheck` are queried; RD is skipped.
- On search results it first marks every hash `CHECKING`, then does one batch check and
  writes `CACHED` / `NOT_CACHED`, plus `cachedName` / `cachedSize`. A failed check writes
  `UNKNOWN`, never a false negative.
- `FINAL_CACHE_STATES = {CACHED, NOT_CACHED}` — final states are never overwritten by a
  later pass, so the badge cannot flicker.
- `LocalDebridService` normalises hashes (trim/lowercase/distinct) and uses
  `torrents/checkcached` for TB and `api/cache/check` (magnet strings) for PM.

The model carries `StreamDebridCacheStatus(providerId, providerName, state, cachedName,
cachedSize)`, so the badge is per-provider rather than a boolean.

## Link reuse

`data/local/StreamLinkCacheDataStore.kt` — per-profile DataStore entry keyed by
`SHA-256(contentKey)`, storing URL, stream name, headers, cachedAt, filename, videoHash,
videoSize, infoHash, fileIdx, sources, bingeGroup, contentLanguage, year, audioDelay.

- Default TTL **168 h (7 days)**, clamped 1..168 h
  (`PlayerSettingsDataStore.streamReuseLastLinkCacheHours`, default 168).
- An entry with an empty URL but an `infoHash` is still valid: the torrent is re-resolved
  on play, which is how P2P picks are reused without keeping a dead URL.
- Expired/corrupt entries are deleted on read.

## Autoplay and next episode

`core/player/StreamAutoPlaySelector.kt` supports `MANUAL`, `REGEX_MATCH` and
`PRIORITY_LIST`. A priority rule is `(addonName?, quality?, cachedOnly)`, evaluated in
order; binge-group continuity overrides the mode entirely; each stream is classified
once (quality, cached, audio languages) before the rules run. "Not cached" is detected
from labels (`download|descargar|uncached|not cached|⬇|⏳|📥`), not from a protocol field.

`ExternalPlaybackTracker.kt` prefetches the next episode: 3 attempts, 5 s apart, and it
waits up to 1 s for a prefetch before returning. Prefetch failures are logged, never
fatal.

## Other observed choices

- Local torrent engine is a first-class path: before opening the player it preloads the
  first **5 MiB** and waits up to **60 s**, so playback starts on buffered bytes rather
  than a cold swarm.
- Many debrid UI strings are templated (`DebridStreamTemplateEngine`, 385 lines) with
  user-editable templates; stream badges/filters are separate pure Kotlin
  (`StreamBadgeRules`, `DirectDebridStreamFilter`).
- Player is ExoPlayer or mpv; the repo also vendors libdovi (DV7) and an FFmpeg
  downmix decoder. None of that is debrid-specific.

## Contrast with Aussie today

- Aussie always polls RD `torrents/info` until downloaded; Nuvio assumes cached and
  bails to the next source instead. Polling is more forgiving for a cold torrent but
  costs seconds on a miss.
- Aussie checks TorBox cache on search but not Premiumize; the capability model above is
  a cleaner way to express that.
- Aussie keeps resolved URLs for 15 min fresh / 6 h max; Nuvio reuses for 7 days and
  re-resolves P2P entries from the hash.
- Aussie resolves only on Play; Nuvio can pre-resolve the autoplay pick and a couple of
  ranked alternatives under a hard request budget.
- Aussie has no in-flight dedupe for the same stream; double-press can add the same
  magnet twice (the Nuvio mutex/Deferred pattern fixes that).
- Nuvio's RD "delete on failure" is worth copying: a probe that cannot play should not
  stay in the account.

Licensing: Notflix/Nuvio are GPL-3.0. Reimplementing the ideas is fine; copying code into
a non-GPL app is not.
