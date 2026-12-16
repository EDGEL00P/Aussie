# Debrid streaming: how movies and series actually play

Research date: 2026-12-09. All flows below were checked against vendor docs and
open-source builds. Sources are linked per section. This document compares the
industry pipeline with what AUSSIE does today and lists what to copy.

---

## 1. The canonical pipeline

Every mature debrid client does the same five steps. The names differ; the order
does not.

```
catalog -> meta -> selection -> sources -> resolve -> play -> next
```

### 1.1 Catalog and identity

- Catalogs come from Cinemeta (Stremio), TMDB, or Trakt. Every item carries an
  IMDb id. That id is the only key that crosses addon boundaries.
- A series episode has a **video id**, not just a title id:
  `tt3107288:1:1` = series, season 1, episode 1
  ([Stremio advanced usage](https://stremio.github.io/stremio-addon-sdk/advanced.html)).
- The client must keep four fields per title: imdb id, type, season, episode.
  Without season and episode the stream request is wrong, so every downstream
  file pick is a guess.

### 1.2 Sources

A source is a Stremio addon: `GET /stream/{movie|series}/{videoId}.json`
([protocol](https://stremio.github.io/stremio-addon-sdk/protocol.html)).
Each stream object carries exactly one of:

| Field | Meaning |
|---|---|
| `url` | A direct playable link, or an addon resolver link that 302s to one |
| `infoHash` + `fileIdx` | A torrent, plus the index of the wanted file |
| `nzbUrl` / `rarUrls` / … | Usenet or archive |

`fileIdx` is the index of the video file inside the torrent. If it is absent,
the client picks the **largest file**
([stream object](https://stremio.github.io/stremio-addon-sdk/api/responses/stream.html)).

`behaviorHints` carries the truth the client needs: `filename` (the exact file
inside a pack), `videoSize`, and often `service`, `cached`, `seeders`
([AIOStreams protocol reference](https://github.com/Viren070/AIOStreams/blob/main/packages/docs/content/docs/reference/addon-protocol/streams.mdx)).

Practical shapes seen in the wild:

```
Torrentio   /resolve/{service}/{key}/{hash}/{cache}/{fileIdx}/{filename}
Comet       /{config}/playback/{hash}/{fileIdx|n}/…
MediaFusion /streaming_provider/{secret}/{playback}/{hash}[/…]
TorBox      a path segment with base64 JSON {infoHash, fileIdx}
```
([ether, links.go](https://github.com/braedonsaunders/ether/blob/main/internal/stremio/links.go))

Two factories are common:

1. **Addon resolves.** The client opens the addon URL and gets a CDN link.
   Easy, but the key lives in the addon config, and every addon has its own
   resolver URL shape.
2. **Client resolves.** The addon returns bare hashes; the client calls the
   debrid API itself. One key works for every addon, and the client can control
   file selection, failover and cleanup. NuvioTV, POV, Bambi, ZPlay and Ether
   all do this.

### 1.3 Source ranking and de-duplication

Ranking is a sort, not a filter, and it runs before any network mutation:

- Drop CAM/TS rips, non-video files, and releases above the TV's decoder limit.
- Group duplicates by `infohash:fileIdx`, then by release fingerprint
  (filename + size). AIOStreams dedupes by filename/hash/fingerprint before
  sorting. Ether dedupes by hash and by release identity.
- Order by cached first, then resolution, then source quality (REMUX > BluRay >
  WEB-DL > WEBRip > HDTV), then seeders/size, then title relevance.
- Keep the whole list after ranking. It is the failover queue.

### 1.4 Debrid resolve (the one state-mutating step)

Real-Debrid (base `https://api.real-debrid.com/rest/1.0`, Bearer token):

1. `POST /torrents/addMagnet` form `magnet` → **201** with `{id, uri}`.
2. `GET /torrents/info/{id}` → `status`, `files[{id,path,bytes,selected}]`,
   `links[]`, `progress`, `seeders`.
3. `POST /torrents/selectFiles/{id}` form `files=all` or `files=1,3,7` → **204**.
4. Poll `info` until `status=downloaded` and `links` is not empty.
5. `POST /unrestrict/link` form `link=<links[i]>` → `{download, filename, filesize, …}`.
6. `DELETE /torrents/delete/{id}` when the probe failed or is stale.

Status values: `magnet_error, magnet_conversion, waiting_files_selection, queued,
downloading, downloaded, error, virus, compressing, uploading, dead`
([RD API](https://api.real-debrid.com/)).

Hard facts that change the design:

- **Real-Debrid has no cache check.** `/torrents/instantAvailability` is gone
  (disabled November 2024). Native cache truth can only come from adding the
  magnet and polling its status. Ether: "a torrent counts as cached when it
  reaches downloaded within a short poll window after its file is selected"
  ([realdebrid.go](https://github.com/braedonsaunders/ether/blob/main/internal/debrid/realdebrid.go)).
- **A cached season pack must be selected as a pack.** Selecting one episode of
  a pack that RD holds as a whole counts as a new download and the torrent
  stalls in `queued`. Select every video file, then read the `links` entry that
  matches the wanted episode
  ([ether issue #262, realdebrid_pack_test.go](https://github.com/braedonsaunders/ether/blob/main/internal/debrid/realdebrid_pack_test.go)).
- **`links` maps to selected `files` in order, non-video files included.** That
  order is observed, not documented. Index by position over selected files,
  never over a filtered video list.
- **Limits are real.** RD allows 250 requests per minute; every 429 counts
  against it. Torrent errors carry numeric codes: 35 infringing file, 33 torrent
  already active, 34 too many requests, 23 traffic exhausted
  ([RD API](https://api.real-debrid.com/)). Ether paces accounts, honours
  `Retry-After`, and removes infringing files instead of retrying them.

TorBox (base `https://api.torbox.app/v1/api`):

- `POST /torrents/createtorrent` (multipart, `magnet` or `file`, optional
  `add_only_if_cached`, `seed`, `as_queued`).
- `GET /torrents/mylist?id={id}` — the list is cached for 600 s unless
  `bypass_cache=true`.
- `GET|POST /torrents/checkcached` with `hash` list (GET ~100 per call, POST
  nearly unlimited) — **TorBox does have a real cache check.**
- `GET /torrents/requestdl?token=…&torrent_id=…&file_id=…&redirect=true` — the
  permalink form is correct because it 307s to a fresh CDN link; the link itself
  is valid for 3 hours from generation.
- Rates: 300/min per token; 60 uncached `createtorrent` per hour; 429 with
  `Retry-After`
  ([TorBox torrents docs](https://api-docs.torbox.app/docs/torrents),
  [checkcached](https://api-docs.torbox.app/operations/get_torrent_cached_availability)).

### 1.5 File selection inside a torrent

The single most visible bug in simple clients is "played the biggest file of the
pack". NuvioTV's rule is the reference implementation
([DebridFileSelection.kt](https://github.com/NuvioMedia/NuvioTV/blob/dev/app/src/main/java/com/nuvio/tv/core/debrid/DebridFileSelection.kt)):

1. Exact path, then path suffix, then basename from `behaviorHints.filename`.
2. Release/folder name without extension.
3. `S{season}E{episode}` or `{season}x{episode}` in the basename.
4. The addon's `fileIdx`.
5. The largest video file.

Return null if the hint or episode pattern matched ambiguously. A wrong episode
is worse than a failed pick.

### 1.6 Playback and aftercare

- Media3/ExoPlayer with the debrid URL as-is; send the debrid User-Agent when
  the CDN wants one.
- Debrid links expire (TorBox: 3 h from generation; RD: undocumented). Players
  therefore **re-resolve on a player error** and keep the source list in memory.
- Keep the source list one Back away behind auto-play (POV, Nuvio). Auto-play
  first cached source; manual mode is a sorted list with quality, size, cache
  and provider badges.
- Next episode: re-run sources for `tt:S:E+1`, not a new catalog search.
- Report failures upstream: mark a release broken so it sorts last next time
  (Bambi's "broken sources" list), and delete the probe torrent from the account.

### 1.7 Two working strategies for cache

| Provider | Cache truth | Cost |
|---|---|---|
| TorBox | `checkcached` by hash, before any add | 1 request per 100 hashes |
| Real-Debrid | add + poll, or trust the addon's cached flag | mutates account, burns rate limit |

Clients that must not mutate state (Ether before play) probe only the top few
candidates and delete the misses. Clients that must feel instant (POV) try the
first 3 RD links in order and play the first cached one.

---

## 2. Comparable builds

| Build | License / stack | Catalogs | Sources | Debrid | Distinctive idea |
|---|---|---|---|---|---|
| [NuvioTV](https://github.com/NuvioMedia/NuvioTV) | GPL-3.0, Kotlin/Compose TV, Media3 | Addons + TMDB/TVDB | Installed Stremio addons | RD, TorBox, Premiumize, EasyDebrid, direct API | File picker order (hint → episode → fileIdx → largest); auto-play modes incl. regex and timeout; reuse last link |
| [POV / Cameo](https://github.com/MM-482/pov-android-tv) | GPL-3.0, Kotlin/Compose, Media3 + LibVLC | Cinemeta, TMDB | User addons | 6 services, own keys | "3 links on RD, 7 on others, play the first cached one"; dual player; per-service ordering |
| [Bambi](https://github.com/grodri99/bambi) | GPL-3.0, Kotlin/Compose TV | TMDB | Torrentio, Peerflix, TPB/Knaben/Nyaa, Comet, AIOStreams | RD on-device, others via Torrentio | Season packs play the right episode; shared cached marker; broken-source memory; backs off when RD asks for calm; Shield DV profile 7 |
| [ZPlay](https://github.com/tzero86/ZPlay) | GPL-3.0, Flutter | Stremio addons | Addons + scrapers as plugins | RD / TorBox optional | Dual engine: Media3 SurfaceView for 4K, libmpv for torrents/HDR; isolated scraper plugins |
| [Ether](https://github.com/braedonsaunders/ether) | GPL-3.0, Go server | TMDB over Plex protocol | Torznab, Usenet, addons | 6 services, native HTTPS | Probes only top candidates, deletes misses, paces accounts, honest `Retry-After`; mid-stream failover |
| [AIOStreams](https://github.com/Viren070/AIOStreams) | AGPL-3.0, Node/TS | Addons | 80+ addons + indexers | Key entered once, applied to all | Dedupe + filter + sort + format once; one manifest for everything |
| [DMM](https://github.com/debridmediamanager/debrid-media-manager) | AGPL-3.0, Next.js | TMDB/OMDb | Hashlists | 6 services | Library curation; refuses a partial selection that would re-download a cached pack |
| [Cinebox](https://github.com/dexsper/cinebox) | GPL-3.0, Rust + egui | TMDB via DoH | Jackett/Prowlarr | None, TorrServer | Release-name parsing as the UI filter; SQLite catalog cache |
| [Stremio](https://github.com/Stremio/stremio-core) | core MIT | Addons | Addons | Via addons | The addon protocol itself; Up Next |

What is worth copying, in order of value for a Shield TV app:

1. **Addon protocol as the contract** — `infoHash`, `fileIdx`, `behaviorHints.filename`,
   `tt:S:E` ids. Everything else follows from it.
2. **NuvioTV's file picker** — small, testable, provider-agnostic (path/infoHash in,
   one file out).
3. **Ether's resolve discipline** — poll the torrent, not the account; delete
   misses; pace and back off; treat infringing files as permanent failures.
4. **POV's failover** — try a few top links in order and stop at the first that
   plays, with the list still open.
5. **Bambi's memory** — broken release list, and one cached flag shared by all
   scrapers for the same hash.
6. **AIOStreams' dedupe and sort** — one ranked list, not one list per addon.

What not to copy: a server component on a TV, a second player engine for a
Shield that already decodes 4K HDR/DV in Media3, or a torrent engine on the
device (adds swarm exposure and storage, and we already resolve through debrid).

---

## 3. What AUSSIE does today

| Step | Where | Behaviour |
|---|---|---|
| Catalog | `Catalog.kt` | Cinemeta top movies/series; `CatalogTitle.id` is the IMDb id; type is `movie`/`series` |
| Selection | `CinemaScreen.kt` | Title card, plus SEASON and EPISODE steppers for a series. Play calls `AppState.playCatalog(prefs, title, season, episode)` |
| Sources | `ScraperRepository.kt` | Addons + DMM/Zilean + Torznab + EZTV/YTS/RSS; a series asks for `tt…:S:E` via `streamsForEpisode`. `ScrapedStream` keeps `infoHash`, `fileIdx`, `filename`, `sizeBytes` |
| Pick | `AppState.playCatalog` | Filter CAM/non-English and releases that name another episode, prefer `cached`, max resolution → quality → single-episode release → relevance; one source only |
| Resolve | `Debrid.kt` `resolveMagnet` | `addMagnet`, read `info`, select every video file of a pack (or the hinted file), poll `GET /torrents/info/{id}` every 3 s, `pickPackFile`, `unrestrict` |
| Play | `PlayerScreen.kt` | Media3, resume, Trakt, AniSkip, skip segments, no source list, no re-resolve |
| Library | `CinemaScreen.kt` | Debrid library tiles and a file picker (`files()` + `play()`) |

### Gaps, in the order they hurt

Items 1–4 are fixed as of 2026-12-09. They stay here as the reason for the design.

1. **Series are not episodes.** (Fixed: `streamsForEpisode` asks for `tt…:S:E`, and the
   detail sheet has season and episode steppers.) `streamsForQuery(prefs, id, "series")` requests
   `tt…`, not `tt…:S:E`. There is no season/episode model. A series therefore
   resolves a whole-show or pack source and plays the largest file. Resume keys
   are `imdb:tt…`, so every episode would share one position.
2. **`files=all` on Real-Debrid** starts the entire pack. With a cached pack it
   still needs all video files selected, but the correct call is
   `selectFiles` with video ids from `info`, then match the episode.
   (Fixed: `rdResolve` selects every video file for an episode request, or the
   hinted file for a film.)
3. **The addon's `fileIdx` and `behaviorHints.filename` are dropped.**
   `fetchAddon` reads `infoHash` and `url` only. The two fields that pick the
   right file are discarded. (Fixed: both are kept on `ScrapedStream` and passed
   to `pickPackFile`.)
4. **Polling the library, not the torrent.** Each 1.5 s tick fetches up to 200
   library items. RD allows 250 requests/min; one resolve can spend most of it,
   with no 429 handling and no `Retry-After`. (Fixed: one `info` call every 3 s,
   at most six ticks, then a clear "not cached" message.)
5. **Addon resolver URLs are thrown away.** `playCatalog` keeps only entries
   with a hash, so `[RD+]` streams that already point at a resolver CDN link are
   filtered out.
6. **Every play adds a torrent and never removes it.** Failed or unused probes
   stay in the account, so the library fills with duplicates.
7. **No failover.** One chosen source, no next-on-failure, no re-resolve when a
   CDN link expires or returns 403.
8. **Cache is a guess.** `cached` comes from DMM rows, seeders or addon flags.
   TorBox `checkcached` exists and is not used; RD truth needs add-and-poll.
9. **TorBox permalink puts the API key in the URL** (`requestdl?token=…`). It is
   correct for freshness but easy to leak through logs.
10. **No subtitle fetch** (OpenSubtitles/Stremio subtitles), so embedded tracks
    are the only option.

---

## 4. Target pipeline for AUSSIE

Keep the existing shape. Add identity and discipline, not a new subsystem.

```
Cinemeta/TMDB -> CatalogTitle(imdb, type, season?, episode?)
  -> Sources.forEpisode(prefs, imdb, season, episode)      // tt:S:E
  -> rank + dedupe by infohash:fileIdx                     // reuse SearchText
  -> Resolve(provider, hash, fileIdx, filename, season, episode)
       RD:  info -> select video ids -> poll info -> links[i] -> unrestrict
       TB:  checkcached -> createtorrent (cached only) -> requestdl permalink
  -> pick file: filename hint -> SxxExx -> fileIdx -> largest
  -> PlayRequest(mediaKey="imdb:tt:S:E") + source list as failover queue
  -> on error: re-resolve next source, then report the release as broken
```

Concrete changes, smallest first:

1. `ScrapedStream`: add `fileIdx: Int?`, `filename: String?`, `sizeBytes: Long?`,
   `service: String?`. Read them in `fetchAddon` from `fileIdx` and
   `behaviorHints`.
2. `ScraperRepository.streamsForEpisode(prefs, imdb, type, season, episode)`:
   append `:$season:$episode` for series. Keep the old title path for search.
3. `Debrid.kt`: replace `files=all` with info → video ids → `selectFiles`;
   add `pickFile(files, filename, season, episode, fileIdx)` with NuvioTV's
   order; keep the positional `links` rule.
4. `resolveMagnet`: poll `GET /torrents/info/{id}` every 5 s, not the library;
   stop after ~60 s; delete the probe on failure; surface 429/35/33 as typed
   errors.
5. `CatalogTitle` + `CinemaScreen`: season and episode picker for series;
   `PlayRequest.mediaKey = "imdb:tt…:S:E"`; next-episode queue using the same
   `queue`/`playNext` already in `AppState`.
6. Failover: `playCatalog` returns the ranked list with the request; the player
   asks for the next entry on `ERROR_CODE_IO_BAD_HTTP_STATUS` or 403.
7. TorBox: one `checkcached` call per source query (batch hashes), and hide or
   sort uncached links last.
8. Broken-release memory in `PlaybackStore` (`bad:<infohash:fileIdx>`), read by
   the ranker.

Priority if time is short: 1, 2, 3, 4 — series correctness and rate-limit
discipline. Then 6 (failover), then 5 (episode UI), then 7–8.

---

## 5. Sources

- Real-Debrid API: <https://api.real-debrid.com/>
- TorBox torrents: <https://api-docs.torbox.app/docs/torrents>,
  checkcached: <https://api-docs.torbox.app/operations/get_torrent_cached_availability>
- Stremio addon protocol: <https://stremio.github.io/stremio-addon-sdk/protocol.html>,
  stream object: <https://stremio.github.io/stremio-addon-sdk/api/responses/stream.html>,
  ids: <https://stremio.github.io/stremio-addon-sdk/advanced.html>
- NuvioTV file selection: <https://github.com/NuvioMedia/NuvioTV/blob/dev/app/src/main/java/com/nuvio/tv/core/debrid/DebridFileSelection.kt>
- Ether debrid layer: <https://github.com/braedonsaunders/ether/blob/main/internal/debrid/realdebrid.go>,
  pack rule: <https://github.com/braedonsaunders/ether/blob/main/internal/debrid/realdebrid_pack_test.go>
- AIOStreams protocol notes: <https://github.com/Viren070/AIOStreams/blob/main/packages/docs/content/docs/reference/addon-protocol/streams.mdx>
- POV sources and debrid order: <https://github.com/husnainahmedrana/pov-rajput-android-tv>
- Bambi: <https://github.com/grodri99/bambi>
- ZPlay: <https://github.com/tzero86/ZPlay>
- Cinebox: <https://github.com/dexsper/cinebox>
- DMM: <https://github.com/debridmediamanager/debrid-media-manager>
- Stremio core: <https://github.com/Stremio/stremio-core>

## Read next

- [data-pipelines.md](data-pipelines.md) for the code as it stands
- [playback.md](playback.md) for the player path
- [platform-research.md](platform-research.md) for other platforms
