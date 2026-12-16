# How the open-source platforms do it

Research date: 2026-12-09. Every claim below comes from a repo file, a README
quote or a documented endpoint. Where a repo does not do something, it says so.
This replaces the guesses in the earlier notes.

Scope: NuvioTV and its forks, the Stremio core and addon stack (Torrentio,
Comet, MediaFusion, AIOStreams, StremThru), the Android/Go clients (POV, Bambi,
ZPlay, Ether, DMM, Cinebox, Stream), and the metadata platforms (Cinemeta,
TMDB, TheTVDB, TVMaze, AIOMetadata, Nuvio Catalog, Trakt).

---

## 1. NuvioTV: the reference pipeline

`NuvioMedia/NuvioTV` (the old `tapframe/NuvioTV` now redirects here). 60 forks
were listed; the sampled ones did not change the stream pipeline. The exception
is `kernexshadow/NuvioTV`, whose `NntpFallbackPolicy.kt` is credited in Nuvio's
own stream-fallback note (STREAM_FALLBACK.md, at the root of its repo).

### 1.1 Stream search

- `core/.../StreamRepositoryImpl.fetchStreamsFromAllSources` starts one
  coroutine per installed stream addon plus one for plugins, and writes answers
  into an unlimited `Channel`. After each arrival it re-emits the accumulated
  list, so the UI fills progressively.
- Dedupe is per addon by `dedupKey()`: `"$hash:$fileIdx"`, else the URL.
- Requests are cached per `type|id|season|episode` in
  `StreamSearchSessionCache`; a new search passes `forceRefresh`.
- Timeouts (documented on nuvio.tv): search 3 s, other resources 30 s,
  subtitles 10 s. "Nuvio doesn't retry failed requests."

### 1.2 Debrid resolve

`core/debrid/DirectDebridResolver.kt` dispatches by
`stream.clientResolve.service`, keeps a **15-minute resolved-link cache**, and
dedupes in-flight resolves by key.

- **Real-Debrid** (`RealDebridDirectDebridResolver.kt`): `addMagnet` →
  `getTorrentInfo` → file selector → `selectFiles` with **one** file id →
  `getTorrentInfo` → `firstDownloadLink()` (only when
  `status == "downloaded"`) → `unrestrictLink`. There is **no polling loop**: a
  not-ready torrent returns `Stale`. On failure `finally` calls
  `deleteTorrent`.
- **TorBox** (`TorboxDirectDebridResolver.kt`): `createTorrent` with
  `addOnlyIfCached = "true"` and `allowZip = "false"`. HTTP **409 maps to
  `NotCached`**, so an uncached torrent is never added. Then
  `getTorrent(bypassCache = true)` → selector →
  `requestDownloadLink(redirect = false)`.
- **Premiumize** has its own resolver. Local torrents call
  `isCached` first and return `NotCached` without adding.

### 1.3 File inside a pack

`core/debrid/DebridFileSelection.kt`:

1. exact path, path suffix, basename from `resolve.filename`;
2. release name without the video extension;
3. `SxxExx` or `NxM` on the basename;
4. **if a name or an episode pattern existed but did not match exactly one
   file, return null**;
5. `fileIdx`;
6. largest video.

Both `RealDebridFileSelector` and `TorboxFileSelector` call this.

### 1.4 Playback failure

Two mechanisms, both narrower than "try the next source":

- `PlayerRuntimeControllerSourceFallback.kt` →
  `tryFallbackToNextSourceAfterError`. It returns false unless **all** of these
  hold: the failed URL was the auto-selected source, **no first frame has
  rendered**, auto-fallback is on, and attempts are below the configured cap.
  It then loads the shared source list, picks the next candidate with
  `StreamAutoPlaySelector`, resolves and switches. A startup watchdog treats
  "no first frame in N seconds" as a failure.
- Nuvio's stream-fallback note (STREAM_FALLBACK.md) + `StreamFallbackSession.kt`:
  a Usenet-only chain, up to 5 tries, 120 s budget. The note is explicit:
  "Torrent, debrid HTTP, and other streams report their normal failure even with
  the setting enabled."
- `PlayerRuntimeControllerExpiredLinkRefresh.kt`: only when the URL came from
  the reuse-last-link cache or has "likely expiring playback credentials". It
  re-fetches sources with `forceRefresh`, matches the same source by identity
  (`infoHash` +60, name +40, filename +30, `bingeGroup` +20), resolves with
  `forceRefresh = true`, and resumes at the saved position. One refresh per
  failed URL. 401/403/404/410 are classed as permanent for the same URL.

### 1.5 Source list

`StreamSourcesSidePanel.kt` is an **in-player** side panel with addon filter
chips, refresh, and a highlight on the current stream
(`findCurrentStreamIndex`). It is not a Back-only screen.

### 1.6 Cache

`LocalDebridAvailabilityService.kt` marks streams CHECKING, then runs **one
batched `checkCached` per result set** for providers with
`LocalTorrentCacheCheck` (TorBox, Premiumize; Real-Debrid is absent). Unknown
is `UNKNOWN`, not "uncached". Autoplay (`StreamAutoPlaySelector.isPlayable`)
rejects CHECKING, NOT_CACHED and UNKNOWN torrent streams **unless they already
have a direct URL**.

### 1.7 Next episode

`currentSourceStreamsRequest()` builds `type|id|S|E`. For the next video it
searches fresh streams, uses `StreamAutoPlaySelector` with the saved
`bingeGroup` and `FilenameEpisodeMatcher.buildNextFilename`, resolves through
`resolveNextEpisodeStream` → `resolveWithSourceFallback`, and passes
`SourceFallbackHandoff.TriedSources` so fallback continues from those attempts.
Post-play uses `PostPlayMode.AutoPlay` with a countdown.

---

## 2. Stremio ecosystem

### 2.1 Selection in stremio-core

- `streams_update` asks **all** addons and stores answers per addon
  (`src/models/meta_details.rs`). There is **no quality ranking**.
- The only automatic pick is binge/continue: `last_used_stream_update` looks at
  the last 30 videos, matches by `Stream::is_source_match`, then
  `is_binge_match`. `behaviorHints.bingeGroup` is the contract.
- `guess_stream` uses `default_video_id` to pick the episode, not the stream.
- `sort_streams_by_quality_size_localization` exists in
  `stremio-addon-core/stream_select.rs` but is opt-in for some clients.

### 2.2 Playback errors

No verified next-source failover inside Stremio. Issue #790 shows it jumping to
the next episode on a load error, which the reporter calls a bug.

### 2.3 Resolver URLs

| Addon | Playback shape | Resolve behaviour |
|---|---|---|
| Torrentio | `/resolve/{service}/{key}/{hash}/{cache}/{fileIdx}/{filename}` | Creates or finds the torrent, reads info, unrestricts when ready, removes cached availability when downloading, recreates a stale torrent, selects **specific cached file ids**, not the whole pack |
| Comet | `/{b64config}/playback/{hash}/{service_index}/{index}/{season}/{episode}` | Checks a **1-hour** `download_links_cache`, else generates a link, then 302 or mediaflow proxy; uncached index is `n` |
| MediaFusion | `/streaming_provider/{secret}/{stream|playback}/{hash}[/…]` | Opaque secret; same add-to-debrid pattern |

Stream lists put cached results before uncached (`stream.py`: `cached_results`
then `non_cached_results`).

### 2.4 AIOStreams pipeline

Documented order: aggregate addons → tag/filter/blocklist/**dedupe** → Service
Wrap resolve → **sort** → expressions/pin → limits → proxy → format.

- Dedupe keys default to `filename` + `infoHash`; the hash key is
  `hash + fileIdx`; `smartDetect` adds rounded size/bitrate plus
  resolution/quality/tags. Grouping uses DSU. In `single_result` mode the
  survivor is chosen by **service then addon order**, not by sort.
- Sorting splits cached and uncached with separate criteria. **Streams with no
  service count as cached** (`packages/core/src/streams/sorter.ts`).
- "Cached" comes from the debrid service check (Service Wrap), not from addon
  titles.
- Uncached playback waits "every 10 seconds for up to 2 minutes".

AIOStreams' own docs admit the limit of pre-play failover: "It happens when
you press play, while the link is being created. Once a video is playing, it
can't help."

### 2.5 StremThru

MIT. A unified debrid interface ("Store") for 10 services, byte-serving proxy,
optional HTTP proxy, and six addons (List, Store, Wrap, Torz, Newz, Sidekick).
AIOStreams calls its `checkCache`/`getMany` for batched cache reads.

---

## 3. Client comparison

| Client | Auto failover | Same-URL re-resolve | Pack file | Source list | Resume key |
|---|---|---|---|---|---|
| **NuvioTV** | Next ranked source, only before first frame, capped | Only reused/credentialed links, once, by identity | Hint → release → episode → fileIdx → largest | In-player side panel | `type\|id\|S\|E` |
| **POV / Rajput** | `playNextLink` on dead link, skips `PlaybackFallback.failed` | No; Retry opens the same link | Picks a source and file | Streams panel, Back opens it | **Per title**, not per episode |
| **Bambi** | `SourceFailoverController` → `SwitchSource(queueIndex + 1)`, max 8 | Not found | Selects only the target file; reuses a downloaded torrent by hash | Not found | Up Next manager |
| **Ether** (server) | Moves on after an RD infringement refusal | n/a | `selectFiles(pack)` then the chosen file, then delete | n/a | n/a |
| **ZPlay** | Probes ranked sources 4 at a time, 8 s each, 25 s total; never probes torrents | No | n/a | n/a | Episode tracker |
| **Stream** | Up to 3 candidates, then re-query | No | Torrent engine | Error card has `sources` | NextEpisodeOffer at last 10% / 90 s |
| **DMM** | Not a player | n/a | Save Selection keeps a cached pack intact | n/a | n/a |
| **Cinebox** | None (TorrServer) | n/a | `parse_file_episode` handles S01E02, 1x02, Season 2, bare numbers | n/a | n/a |

POV's debrid rule (README): "tries the first links when you play (3 on
Real-Debrid, 7 on the others) and plays the first cached one." It also
"removes newly created cached entries before playback" on TorBox.

ZPlay keeps a **debrid rejection store**: permanent rejections (copyright,
virus, dead torrent) and softer ones with a TTL. Its failure mapper treats
401/403 as "the service rejected your API key", not as a reason to retry the
URL.

Stream's ranker returns **-3000** for a source that failed in the last 5
minutes.

**No client in this list re-resolves the same URL on 403.** Nuvio is the only
one that refreshes an expired link, and only for links it had cached or that
carry expiring credentials. The others skip the source or show the error.

---

## 4. Metadata: what needs no key

- **Cinemeta** is the only keyless full movie + series catalog. Manifest:
  `resources: ["catalog","meta","addon_catalog"]`, `idPrefixes: ["tt"]`, and
  the `top` catalogs declare `search`, `genre`, `skip`.
  - Search: `https://v3-cinemeta.strem.io/catalog/{movie|series}/top/search=<q>.json`
  - Full record: `https://v3-cinemeta.strem.io/meta/{movie|series}/{tt}.json`
  - The payload carries `imdbRating` and, for shows, every episode in `videos`
    with `name`, `season`, **`number`** (not `episode`), `firstAired`,
    `overview`.
- **TVMaze** is keyless for shows: `/lookup/shows?imdb=tt…`,
  `/shows/:id/episodes`. No movies, and the rating is a TVmaze user average.
- **TMDB** needs a key. **TheTVDB** needs a key. **Trakt** needs a client id.
- Nuvio's protocol: addons are asked in user order and "the first valid `meta`
  is used"; catalogs are deduplicated by `id`. Playback addons declare
  `idPrefixes: ["tt"]`, so **the `tt…` id must stay the playable identity**.
- TMDB is joined by external id: `GET /3/find/{id}?external_source=imdb_id`
  returns both `movie_results` and `tv_results`. It is enrichment only; it
  "does not provide media files".
- The Nuvio catalog addon is TMDB-powered with keys built into the instance and
  accepts `tt` and `tmdb:` ids. AIOMetadata aggregates TMDB, TVDB,
  MyAnimeList, AniList, IMDb, TVmaze and MDBList.

Limits: TVMaze 20 calls / 10 s per IP, then 429. TMDB around 40 requests/s,
respect 429. Nuvio timeouts 3/30/10 s and no retries.

**Rule:** keep Cinemeta as the identity, episode list and IMDb rating source.
Add TMDB/TVDB fields on top by external id. Never swap the `tt` id for a TMDB
id unless the addon advertises `tmdb:`.

---

## 5. The shared rules

1. Fetch sources in parallel per addon and show them as they arrive.
2. Dedupe by `hash:fileIdx` (plus filename when the hash is absent).
3. Never guess the cache. Provider truth only, and keep **unknown** separate
   from **not cached**.
4. Batch cache checks: one `checkcached` per result set, not per row.
5. Prefer the provider's own "add only if cached" switch (TorBox
   `addOnlyIfCached`; 409 means not cached).
6. Real-Debrid has no cache endpoint: add, select, and delete the probe if it
   does not play.
7. Select the fewest files that can play. For a cached RD pack that means every
   video file; for a single release, the one file.
8. Pick the file by hint, release name, episode pattern, `fileIdx`, largest —
   and return nothing when the match is ambiguous.
9. Automatic failover is a startup feature: it runs before the first frame and
   stops after N tries (3–8). After playback starts, show the error and the
   list.
10. A 401/403/410 means the URL is finished. Re-resolve by **source identity**
    (Nuvio) or skip; do not replay the same URL.
11. Keep the source list reachable during playback, with the current item
    marked. POV uses Back, Nuvio uses a side panel.
12. Resume is per episode: `type|id|S|E`. A per-title key is a known POV
    weakness.
13. Remember failures: a source that just failed sorts last (Stream: -3000 for
    5 minutes; ZPlay: rejection store with TTL).
14. Metadata: keyless Cinemeta for identity and episodes, keyed TMDB/TVDB on
    top, by external id.

---

## 6. Where AUSSIE stands

Implemented before this research: ranked source list per play, 3-try failover,
one re-resolve on 401/403/410, Back → source list, TorBox batched
`checkcached` per search, pack file picker, per-episode resume keys.

Gaps against the rules above, in priority order:

1. **Failover is too eager.** Ours switches on any player error, at any time.
   Nuvio only does it before the first frame. A mid-show switch is a surprise.
   Fix: auto-fail only before the first frame; after that, show the error card
   with "next source".
2. **Re-resolve re-adds the torrent.** Nuvio keeps a 15-minute resolved-link
   cache and refreshes by source identity; ours calls `addMagnet` again, which
   creates an RD duplicate. Fix: remember the torrent id and CDN URL per source
   and refresh `unrestrict`/`requestdl`, not the add.
3. **No probe cleanup.** Nuvio deletes on failure, Bambi deletes non-kept
   torrents, Ether deletes. Ours leaves every probe in the account.
4. **Two cache calls per play.** We run one batch per search and another per
   play. Nuvio runs one per result set and reuses it.
5. **Autoplay ignores unknown cache.** Nuvio refuses CHECKING/NOT_CACHED/
   UNKNOWN torrents unless there is a direct URL. We pick the best and let it
   fail.
6. **No failure memory.** Repeatedly picking a dead source is allowed. Stream's
   -3000 and ZPlay's rejection store are the pattern.
7. **Metadata**: Cinemeta identity + IMDb rating + episodes is right. TMDB
   enrichment by external id is right. Missing: `number` vs `episode` is
   handled, but the episode list is not yet shown in the detail card.

---

## 7. Sources

- NuvioTV: <https://github.com/NuvioMedia/NuvioTV> (`core/debrid/`,
  `PlayerRuntimeControllerSourceFallback.kt`,
  `PlayerRuntimeControllerExpiredLinkRefresh.kt`, STREAM_FALLBACK.md,
  `StreamSourcesSidePanel.kt`, `LocalDebridAvailabilityService.kt`)
- Nuvio protocol: <https://nuvio.tv/docs/addon-protocol>, FAQ:
  <https://nuvio.tv/faq>
- Stremio core: <https://github.com/Stremio/stremio-core>,
  `stremio-addon-core/stream_select.rs`
- Addon SDK: <https://stremio.github.io/stremio-addon-sdk>
- AIOStreams: <https://github.com/Viren070/AIOStreams>,
  <https://aiostreams.org/configuration/options>
- Torrentio resolver: `torrentio-scraper/addon/crates/addon/src/providers/realdebrid.rs`
- Comet: `comet/api/endpoints/playback.py`, and docs/advanced/03-streaming-and-debrid-flow.md
  in its repo (paths are inside Comet, not this project)
- StremThru: <https://github.com/MunifTanjim/stremthru>
- POV (Rajput fork): <https://github.com/husnainahmedrana/pov-rajput-android-tv>
- Bambi: <https://github.com/grodri99/bambi> (`SourceFailoverController.kt`,
  `ResolveStreamUseCase.kt`, `DebridCacheRepositoryImpl.kt`)
- ZPlay: <https://github.com/tzero86/ZPlay> (`best_source_finder.dart`,
  `debrid_rejection_store.dart`)
- Ether: <https://github.com/braedonsaunders/ether> (`internal/debrid/`)
- DMM: <https://github.com/debridmediamanager/debrid-media-manager>
- Stream: <https://github.com/Daniil-Hirchyts/stream>
- Cinebox: <https://github.com/dexsper/cinebox>
- Cinemeta: <https://v3-cinemeta.strem.io>, official addon index:
  <https://github.com/Stremio/stremio-official-addons>
- TMDB find: <https://developer.themoviedb.org/reference/find-by-id>, rate
  limits: <https://developer.themoviedb.org/docs/rate-limiting>
- TVMaze: <https://www.tvmaze.com/api>
- AIOMetadata: <https://github.com/cedya77/aiometadata>
- Nuvio catalog addon: <https://catalog.nuvio.tv/>

## 8. The forks, rule by rule

Checked 2026-12-09. All listed forks are GPL-3.0: use them as a reference, do
not copy code into AUSSIE unless the project accepts the GPL.

| Fork | What it is | Why it matters here |
|---|---|---|
| [ysosrs123/NuvioTV-Fork](https://github.com/ysosrs123/NuvioTV-Fork) "Nuvio Arc" | Experimental fork: all debrid accounts at once, dead-link skip, resolved-link cache, memory-aware buffer, TRaSH release tiers | Closest match to our debrid pipeline; several small rules we can adopt |
| [homelessbrian/NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) | TiviMate-style guide, channel management, sports hub, catch-up, recordings, multiview | Our Live TV and Sports screens do a subset of this |
| [abbaskip/Nuvio-ReSeq](https://github.com/abbaskip/Nuvio-ReSeq) | TheTVDB v4 episode orders + identity-aware tracking + adapted NuvioPlusIPTV | Shows how to use the TVDB key we store but never call |
| [zoga2o3-ops/Nuvio-One](https://github.com/zoga2o3-ops/Nuvio-One) (seen via [Br0ck25/NuvioTVLauncher](https://github.com/Br0ck25/NuvioTVLauncher)) | Nuvio + IPTV + YouTube (MediaServiceCore) + music + WireGuard | Built-in YouTube without NewPipe; baseline profile and AOT script |
| [DavidVamaiotu/NuvioTV-Reshaped](https://github.com/DavidVamaiotu/NuvioTV-Reshaped) | Subtitles autosync, seek previews, try-another-source on failure, ARC audio handling | "Try the next source" is a direct fit for our one-source player |
| [hackerslash/NuvioTV-Lite](https://github.com/hackerslash/NuvioTV-Lite) | Low-RAM tiering, capped buffer, max 3 addon queries at once | Our finder fires every addon and index at once |
| [ConfidentlyIncorrect/NuvioTV](https://github.com/ConfidentlyIncorrect/NuvioTV) | Live EPG panel on the stream picker, fed by an `epgSchedule` field | Useful if the channel picker should show now/next |
| [Cxsmo-ai/NuvioTV-Custom](https://github.com/Cxsmo-ai/NuvioTV-Custom) | AIOStreams-first fork, native calendar, seek previews | AIOStreams is already an option in our saved-manifest path |

### Reuse a resolved link, with a real expiry check (Arc)

`core/debrid/ResolvedLinkStore.kt` keeps the last direct URL per media key:

- fresh for 15 min, never older than 6 h, at most 200 entries;
- older than 15 min: probe with `Range: bytes=0-0`, 1.5 s timeout, accept
  200/206, else drop it;
- key is the same identity used for resume; "Reuse last link" is a setting.

AUSSIE re-resolves on every resume and does not re-resolve when a CDN link
expires. This store plus a player-error retry covers both.

### Fail over to the next ranked source (Reshaped, Arc)

Both forks keep the ranked list and move to the next entry when playback
fails. Our `playCatalog` picks one source and forgets the rest. `PlayRequest`
already has `fallbackUrl`; a queue of candidates per request is the natural
fit.

### Stricter file pick (Arc)

`core/debrid/DebridFileSelection.kt`:

- tries the addon filename and the raw stream filename, case-sensitive then
  case-insensitive, exact path, path suffix, basename;
- repeats with `" & "` normalised to `" and "` (common release-name mismatch);
- episode pattern: `s0*Ne0*M` or `0*Nx0*M`, single match only;
- **if a filename or episode pattern existed and did not match one file, it
  returns null** — it never falls back to the largest file;
- only with no filename and no S/E does it use `fileIdx`, then the largest.
- video list includes `.ts` and `.m2ts`.

Our picker is close but still falls through on an ambiguous filename. Take
the early-null rule and the ampersand pass.

### All debrid accounts at once (Arc)

Arc tries Real-Debrid, AllDebrid, TorBox and Premiumize together and moves an
uncached pick to the next service. AUSSIE picks RD when both keys exist and
never tries TB. A per-request provider chain (RD → TB, or all configured)
would use the second key that users already paid for.

### Live TV channel hygiene (NuvioPlusIPTV)

The fork's Live TV layer has:

- a channel-name editor that strips `USA:`, `HD`, `FHD`, `24/7` and similar
  (including `USA ESPN` when the playlist repeats it);
- grouping of duplicate channels (same channel at several qualities), with a
  picker to choose the copy;
- adaptive live buffer (20 s cushion by playing slightly slower) and
  auto-reconnect after a frozen stream.

Our `IptvRepository` keeps every copy and every raw name. Dedupe + name
cleanup is local, testable and does not need new APIs.

### Bound source fan-out (Lite)

Lite caps addon queries at 3 on low-RAM devices and 8 elsewhere. Our
`streamsForQuery` starts one coroutine per addon, per RSS feed and per index
(about 10–12 at once), plus Prowlarr. A semaphore of 4–6 costs nothing and
protects the Shield during a search.

### TVDB episode order, with a key (ReSeq)

ReSeq uses TheTVDB v4 per profile: login with the key, list available orders
(default/aired, DVD, absolute, alternate), and the chosen S/E is the number
sent to addons. Tracking is mapped separately by episode identity.

We store `tvdbKey` and show it in Options, but no code calls TVDB. Anime and
DVD-ordered shows are where this matters. This is a feature, not a bug fix.

## Read next

- [streaming-research.md](streaming-research.md) for the playback detail
- [ARCHITECTURE.md](../ARCHITECTURE.md) for how AUSSIE compares
