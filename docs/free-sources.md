# Free, no-login sources — verified 2026-12-09

All hosts below were checked live from this machine. No login, no signup, no
API key. `com.aussie.tv` bakes these in, so **Cinema → find streams** works with
zero setup.

## Addon protocol (the reusable part)

```
manifest URL = https://host/{config}/manifest.json
base URL     = https://host/{config}/
stream URL   = https://host/{config}/stream/{movie|series}/{tt-id}.json
```

Config lives in the **first path segment**. Save one manifest URL and every
request is derived from it — `FreeSources.fromManifestUrl()` does exactly this.
`ScraperRepository` runs saved templates beside the free hosts below. A free
host you have already configured is skipped, so one add-on is never queried
twice.

## Stream addons — plug and play

| Addon | Stream endpoint | Live check |
|---|---|---|
| Torrentio | `https://torrentio.strem.fun/stream/{type}/{id}.json` | 200, 500 streams for `tt1375666`, no config |
| Comet | `https://comet.feels.legal/stream/{type}/{id}.json` | 200, ~1800 streams, no config |
| Comet (Midnight) | `https://cometfortheweebs.midnightignite.me/stream/{type}/{id}.json` | 200, ~1767 streams |
| MediaFusion (Midnight) | `https://mediafusionfortheweebs.midnightignite.me/stream/{type}/{id}.json` | 200, 25 streams, P2P allowed |

**Do not use as no-key defaults:**

- `comet.elfhosted.com` — default config returns HTTP 403 (debrid required).
- `mediafusion.elfhosted.com` — default config returns `{streams:[]}` (debrid only).
- `aiostreams.elfhosted.com` — manifest is public but `configurationRequired: true`;
  use a saved manifest URL from a public AIOStreams instance (Viren, Omni, Yeb,
  ForTheWeak, Kuu) if you want the wrapper. Stable manifest:
  `https://aiostreams.elfhosted.com/stremio/manifest.json` (v2.38.1).
- `torrentio.strem.fun` itself is rate-limited in 2026 — wrap it or keep it as
  one source among several, never the only one.

## DMM hashes / cached torrent indexes

ElfHosted **decommissioned its public Zilean instance on 1 Jan 2026**
(`zilean.elfhosted.com` now 404s every API route). The working replacements:

| Purpose | Endpoint | Auth | Live check |
|---|---|---|---|
| Zilean DMM search | `POST https://zileanfortheweebs.midnightignite.me/dmm/search` body `{"queryText":"oppenheimer"}` | none | 200, returns `raw_title`, `info_hash`, `imdb_id` |
| Zilean DMM by id | `GET https://zileanfortheweebs.midnightignite.me/dmm/filtered?imdbId=tt15398776` | none | 200, 200 results |
| Zilean Torznab | `https://zileanfortheweebs.midnightignite.me/torznab/api?t=search&q=…` | none | 200, RSS XML |
| StremThru Torznab | `https://stremthrufortheweebs.midnightignite.me/v0/torznab/api?t=search&q=…&o=json` | none | 200, JSON with magnet links (DMM + StremThru cache + DHT) |
| bitmagnet Torznab | `https://bitmagnetfortheweebs.midnightignite.me/torznab/api?t=search&q=…` | none | 200, RSS XML |

`debridmediamanager.com/api/torznab` is **not** free — it needs a paid
sponsor key from gatekeeper. The DMM hashlist corpus itself is public at
`https://github.com/debridmediamanager/hashlists` (lz-string compressed in the
page fragment), but there is no public search API over it — Zilean/StremThru
is the search layer.

## Public indexer APIs (the Prowlarr stand-in)

Prowlarr itself has no public instance — it is a self-hosted indexer manager.
These key-free APIs cover the indexer role:

| API | Endpoint | Notes |
|---|---|---|
| EZTV | `https://eztv.re/api/get-torrents?imdb_id=tt…` | 200, `hash`, `filename`, no key |
| YTS | `https://yts.am/api/v2/list_movies.json?query_term=tt…` | 200, works by IMDb id or title; `yts.mx` DNS fails here |
| Nyaa | `https://nyaa.si/?f=0&c=0_0&q=…` | 200 HTML; usable as a fallback, not wired in yet |

## Public RSS tracker feeds (no login) — verified 2026-12-09

| Feed | URL | Live check |
|---|---|---|
| Nyaa (magnet RSS) | `https://nyaa.net/feed/magnet?q={q}` | 200, 50 items, 50 magnets |
| Nyaa.si | `https://nyaa.si/?page=rss&q={q}&c=0_0&f=0` | 200, 75 items; hashes in `nyaa:infoHash` |
| EZTV | `https://eztv.re/ezrss.xml` | 200, 30 items, 30 magnets |
| showRSS | `https://showrss.info/show/{id}.rss` | 200, 50 items (per-show id needed) |
| Internet Archive | `https://archive.org/advancedsearch.php?q={q}&output=rss&rows=20` | 200, RSS items |
| Zilean Torznab | `https://zileanfortheweebs.midnightignite.me/torznab/api?t=search&q={q}` | 200, RSS XML |
| StremThru Torznab | `https://stremthrufortheweebs.midnightignite.me/v0/torznab/api?t=search&q={q}&o=json` | 200, JSON |
| bitmagnet Torznab | `https://bitmagnetfortheweebs.midnightignite.me/torznab/api?t=search&q={q}` | 200, RSS XML |

Dead/blocked: `1337x.to/rsssearch` (403), `torrentgalaxy.to` (DNS), `api.1337x.co` (TLS).

## What experts actually do for debrid-cache streaming

1. **Search a hash index first** — AIOStreams built-in Zilean, StremThru Torznab,
   DMM hashlists, DHT/bitmagnet. Searching only checks hashes; it never adds a
   torrent to a debrid account and starts no seeding obligation.
2. **Cache check** — a cached hash means the debrid provider already holds the
   release; the result becomes a plain HTTPS URL, so the TV never joins a swarm.
   Real-Debrid removed its public instant-availability endpoint, so the cache
   map is crowdsourced (DMM `Available` rows) and exposed via Zilean/StremThru.
3. **Playback is the only add** — an uncached magnet is sent to the debrid API
   only when pressed; that is the one moment a swarm fetch can start.
4. **One aggregator** — AIOStreams wraps Comet, MediaFusion, Torrentio, its
   built-in engines and Zilean, then dedupes, filters, sorts and formats every
   stream once. One debrid key and one manifest URL apply to all wrapped addons.
5. **Proxying** — MediaFlow Proxy / StremThru / AIOStreams built-in proxy is
   used when a debrid account restricts simultaneous IPs.

This app implements steps 1–3 directly, zero-config: direct HTTP streams are
ranked first, DMM-cached magnets second, plain P2P last. Step 4 is optional via
a saved AIOStreams manifest URL. Step 5 is not needed on a single Shield.

## Real system setup — what Plex / Jellyfin / Stremio / Netflix-style apps do

Research summary (2026):

- **Plex / Jellyfin / Emby** are client–server. The server scans libraries,
  scrapes metadata from TMDB / TheTVDB, stores it in a local SQLite database,
  fetches posters/backdrops/logos, maintains genre rows, tracks watch state and
  transcodes. Jellyfin keeps it free and local; Plex adds cloud accounts and a
  paid pass. Stereotypical library layout: Movies, TV Shows, Genres, Recently
  Added, Continue Watching.
- **Stremio** is the opposite: no server, add-ons supply catalog/meta/stream
  resources. One add-on can aggregate dozens of sources (AIOStreams), and the
  client keeps library, watched state and "Up Next" autoplay.
- **Streaming platforms** (Netflix-style) autoplay the first featured title,
  show rich artwork, genres, ratings and synopsis, then roll straight into the
  next episode. Their "system setup" is really: catalog → metadata → player →
  autoplay queue.
- ** genre classification** is a first-class field, not a label: a title is
  filed under every genre and appears in every matching row. Ratings, release
  date, runtime, cast, poster and backdrop come from the metadata provider.

What this app now does:

- `FreeCatalog` reads the public YTS catalogue (magnets), and, when a TMDB key
  exists, enriches every title via `MetadataRepository`: poster, backdrop,
  overview, genres, release year, vote average and IMDb id. YTS genres are
  mapped onto the shared genre buckets by `FreeCatalog.classify`.
- Home loads the catalogue when the row first shows. Nothing autoplays: the
  launcher stays on Home until the viewer picks a title.
- Home shows a **free movies** row with genre and rating lines. A tile calls
  `AppState.playDebrid`, which resolves the magnet through the saved
  Real-Debrid or TorBox key, then opens the player with artwork and IDs so
  Trakt scrobbling and AniSkip work. Without a key, the row points at Options.
- `Cinema → find streams` remains the power path: addon streams, DMM hashes,
  Torznab, public torrent APIs and RSS feeds are fused by title relevance and
  availability.

## Caveats

- Public instances are shared and rate-limited; treat them as best-effort.
- Torrent/P2P results expose the device IP. A debrid key or VPN is the user's
  responsibility. No keys are hardcoded or stored by this build.
- Availability of community hosts changes — re-run the checks above if streams
  suddenly stop.

## Read next

- [data-pipelines.md](data-pipelines.md) for how the fetch is wired
- [secrets.md](secrets.md) for the keys this build does not need
- [streaming-research.md](streaming-research.md) for resolving a stream
