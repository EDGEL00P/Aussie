# Data pipelines — audit and wiring

Checked 2026-12-09 against the code and the vendors' current API docs.

## The pipelines

| Pipeline | Source | Parser | Owner | State |
|---|---|---|---|---|
| Live TV | M3U / Xtream `player_api.php` | `IptvRepository` | `AppState.iptv` | wired |
| Guide | Xtream `get_short_epg`, XMLTV / `.xml.gz` | `EpgRepository`, `EpgMatch` | `AppState.guide` | wired |
| Catalog | Cinemeta top / meta | `CatalogRepository` | `CinemaScreen`, `AppState` | wired |
| Free catalog | YTS list API (mirror list) + optional TMDB | `FreeCatalog` | `AppState.freeTitles` | wired |
| Source search | Stremio addons, Zilean/DMM, StremThru, bitmagnet, EZTV, YTS, RSS, **Prowlarr** | `ScraperRepository` | `AppState.playCatalog` | wired |
| Debrid | Real-Debrid `/torrents`, TorBox `/torrents` | `DebridRepository` | `AppState`, `CinemaScreen` | wired |
| Sports | ESPN site API scoreboard / standings / summary | `SportsFeed` | `AppState.sportBoards` | wired |
| Weather | Open-Meteo forecast / geocoding, RainViewer radar; automatic place from an IP-locator consensus, a zone check and the saved city | `WeatherRepository` | `AppState.weather` | wired |
| Trakt | `api.trakt.tv` watchlist, recommendations, calendar, scrobble | `TraktRepository`, `TraktScrobbler`, `TraktSession` | player (scrobble) | scrobble wired; lists have no screen (see below) |
| YouTube | NewPipe extractor | `YouTubeRepository` | `AppState.tube*` | wired, unchanged |
| Skip times | AniSkip | `AniSkip` | `PlayerScreen` | wired |
| Universal search | local indexes + TMDB | `UniversalSearch` | search dialog | wired |

## Defects fixed in this pass

1. **Addon `fileIdx` was read from `behaviorHints`.** The Stremio stream object
   puts `fileIdx` at the root; `behaviorHints` holds `filename` and `videoSize`.
   Every file hint was lost, so a pack fell back to "largest file".
2. **Torznab hash came from `guid`.** `guid` is a details URL. The hash is the
   `infohash` attribute (or the `magneturl` attribute). Both JSON and XML now
   read the attribute.
3. **Magnet-only streams had no `infoHash`.** RSS and bitmagnet results carry a
   magnet link, so `playCatalog` dropped them with its `infoHash != null` filter.
   The hash is now parsed from `xt=urn:btih:` and magnet-only streams play.
4. **Addon resolver URLs were discarded.** A stream with an HTTP `url` and no
   hash (an AIOStreams/Torrentio resolver) is now a last-resort direct play.
5. **Prowlarr settings did nothing.** The saved URL and key now call
   `GET /api/v1/search` with the `X-Api-Key` header; usenet releases are skipped
   because they cannot play through a debrid torrent API. An IMDb id travels as
   the `{ImdbId:tt…}` operator with `type=movie`, or `type=tvsearch` plus
   `{Season:n} {Episode:m}` for a series, because the endpoint has no id
   parameter.
6. **TorBox cache was guessed.** `POST /torrents/checkcached` (hashes, format
   list) now runs once per search and again before an add. A hash that TorBox
   says is not cached is refused before it touches the account.
7. **Failed probes stayed in the account.** A resolve that fails (fatal status,
   no matching file, bad link) now deletes its own torrent. A release that is
   still downloading is kept, because the UI tells the viewer it will arrive.
8. **Real-Debrid `selected` was read as a boolean only.** The API sends `0`/`1`
   on some responses; `optBoolean` treats an integer as false, which broke the
   `links` position map. Both shapes are accepted now.

## Verified API facts

- Stremio stream object: `infoHash` + root `fileIdx`; `behaviorHints.filename`,
  `videoSize`, `bingeGroup`. Torrentio sends root `fileIdx` and nested
  `filename` — <https://stremio.github.io/stremio-addon-sdk/api/responses/stream.html>
- Torznab: lowercase `infohash` attribute; StremThru JSON is an XML mirror
  (`channel.items[].attr[].@attributes{name,value}`) —
  <https://torznab.github.io/spec-1.3-draft/torznab/Specification-v1.3.html>
- Prowlarr: `ReleaseResource` has `infoHash`, `magnetUrl`, `downloadUrl`,
  `protocol`, `seeders`; search is `GET /api/v1/search`, key in `X-Api-Key` —
  <https://prowlarr.com/docs/api>
- TorBox: `checkcached` takes `hash` (GET) or a `hashes` body (POST); `data` is
  a map keyed by hash or a list of entries. `requestdl` uses the `token` query
  parameter and 307s when `redirect=true`; delete is
  `POST /torrents/controltorrent {"operation":"delete"}` —
  <https://api-docs.torbox.app/docs/torrents>
- Real-Debrid: 250 requests/minute, 429 counts against it; `files[].selected`
  is `0`/`1`; error codes 23 traffic, 33 already active, 34 too many requests,
  35 infringing; delete is `DELETE /torrents/delete/{id}` —
  <https://api.real-debrid.com/>

## Supervision pass (2026-12-09, second audit)

### How the pipelines are driven now

- **Single flight per feed (`Lane`, `Pipelines.kt`).** A forced load (settings
  changed) cancels the load in flight and replaces it; a background refresh
  yields to it. Before, `if (loading) return` dropped the *newest* request:
  editing the Xtream password during a playlist download never loaded the new
  list, and the cancelled old load showed "cancelled" as an error.
- **`attempt {}` instead of `runCatching` in suspend code.** `runCatching`
  swallowed `CancellationException`, so cancelled loaders kept running and
  `loadGuide` stamped itself fresh after a cancel.
- **Loading flags reset in `finally`.** `sportsFeedLoading` stuck at `true`
  when the Sports screen closed mid-poll, so the hub stopped refreshing.
- **Refresh supervisor (`Root.kt` + `FeedHealth`).** While AUSSIE is started,
  `AppState.refreshDue` runs on every return to the launcher and once a
  minute; each feed's `FeedHealth` decides if it is due:

  | Feed | Refresh when good | On failure |
  |---|---|---|
  | Weather | 30 min | backoff 30 s → 15 min |
  | Debrid library | 30 min | same |
  | Guide | 3 h (`EpgRepository.REFRESH_INTERVAL_MS`) | same |
  | Free catalog | 6 h | same |
  | Playlist | never on a timer (200k entries) | same |

- **Network-back retry (`NetworkWatch`).** `registerDefaultNetworkCallback`;
  the first *validated* capability change of a new default network resets
  every failed feed's backoff. A Shield boots before Wi-Fi associates, so
  the first loads used to fail and stay failed.
- **Per-feed settings keys.** Weather reloads only on place changes, Debrid only
  on key changes. Keyed on the whole `Prefs`, a theme switch re-downloaded the
  library.

### Transport (`Net.kt`, `Retry.kt`)

- Calls are cancellable: cancelling the coroutine cancels the OkHttp socket,
  and `Net.lines` stops at the next line.
- GETs retry 408/425/429/5xx and dropped connections up to 3 times (600 ms,
  1.2 s), honouring `Retry-After` up to 8 s. POSTs are never retried. Non-2xx
  throws `HttpStatusException(code, detail, retryAfterMs)`; the message keeps
  the old `HTTP <code> …` form.
- `Net.getAny(mirrors)` tries hosts in order, for APIs that move domain.

### Endpoint changes found live

| Host | Finding | Fix |
|---|---|---|
| YTS | API body says "Base URL moving to movies-api.accel.li"; yts.mx dead since Nov 2025 | `YTS_MIRRORS`: accel.li → yts.pw → yts.am |
| EZTV | eztv.re 301s to eztvx.to | `EZTV_MIRRORS` + RSS on eztvx.to |
| ipapi.co | Cloudflare challenge (403) for keyless clients | `IP_LOCATORS`: ipwho.is → freeipapi → ipapi.co |
| Trakt | Access tokens last 24 h since Mar 2025; refresh was never called and a 401 in the player wiped both tokens | `TraktSession`: refresh on 401, one refresh at a time (refresh tokens are single-use), clear only when Trakt rejects the refresh |
| RainViewer | Free tier since 1 Jan 2026: zoom ≤ 7, scheme 2 only, no nowcast | already compliant; `nowcast` now just comes back empty |
| Jikan | Behind Cloudflare, timed out once | AniSkip lookup already degrades to no skip buttons |

### Checks

- Offline unit tests: `RetryTest`, `PipelinesTest` (lanes, attempt,
  backoff), `TraktSessionTest`, `NetTest` (real local HTTP server: retry,
  429, no POST retry, mirror fallback, socket cancel, streamed cancel),
  `WeatherIpTest`.
- Live smoke test, off by default:
  `.\gradlew.bat :app:testDebugUnitTest "-Paussie.live=true" --tests "com.aussie.tv.data.LivePipelineTest"`
  covers ESPN, Open-Meteo, IP location, RainViewer, YTS + free catalog, EZTV
  API + RSS, Cinemeta, source search, XMLTV download/gzip, AniSkip and
  TheSportsDB. 11/11 passed on 2026-12-09.

### Keyless defaults

- **Free-to-air Live TV (`FreeTv.kt`).** With no M3U or Xtream set, Live TV
  loads i.mjh.nz's playlist of the broadcasters' own free streams for the
  weather city (or IP city): Sydney, Melbourne, Brisbane, Perth, Adelaide,
  Darwin, Hobart, Canberra, NZ, else all-AU. Its `x-tvg-url` brings the guide.
  `Prefs.freeTv` (default on, config key `freeTv`) turns it off; a user
  playlist always wins (`hasOwnIptv`). Live: Brisbane 170 channels, HLS plays.
- Already keyless and on by default: ESPN scores/standings, TheSportsDB,
  Open-Meteo + IP location, RainViewer, YouTube (NewPipe), Cinemeta, free
  XMLTV gap-fill guides, AniSkip.
- Need a key or login, so left for the user: Xtream/M3U panel, Real-Debrid,
  TorBox (free catalog and stream finder play through them), TMDB, Trakt,
  fanart.tv, Prowlarr.

### Guide ids from playlists

The M3U parser keeps every guide key, best first: `tvg-id`, `channel-id`
(TiviMate, i.mjh.nz), `tvg-epgid`, `epg-id`, then `tvg-name` as written and
with `_` read as a space. The first is `epgId`; the rest are
`Channel.epgAliases`. `EpgExact` tries the aliases as ids after `epgId`, then
as names before the channel's own name, which is Kodi IPTV Simple's order
(tvg-id → tvg-name → display name).

### Still open

- Trakt 420 (free-tier list cap) and 426 (VIP only) surface as plain errors.
- Real-Debrid error 35 (`infringing_file`) is more frequent since May 2026's
  filename filtering; it shows as a failed source and the next one is tried.

## Known limits (not changed)

- Real-Debrid has no public cache endpoint. Cache truth for RD comes from the
  addon flag or the DMM/Zilean index; an uncached add is the only real check.
- TheTVDB key and the LLM URL/key are stored and exported but have no consumer.
  They are optional settings, not active pipelines.
- EZTV's RSS feed has no query parameter, so its items are filtered by the
  shared title ranker rather than by the server.
- An addon resolver URL can return HTML instead of video. It is tried last, and
  a player error is shown as-is.

## Read next

- [streaming-research.md](streaming-research.md) for the industry pipeline
- [ARCHITECTURE.md](../ARCHITECTURE.md) for where a new source starts
- [secrets.md](secrets.md) for the keys these paths use
