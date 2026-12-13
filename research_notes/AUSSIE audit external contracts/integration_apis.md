# External Integration APIs Reference (Dec 2026)

Dense Kotlin/OkHttp + `org.json` reference for five external HTTP APIs. Every claim cites official docs/OpenAPI specs, live probes, or [AIOMetadata](https://github.com/cedya77/aiometadata).

---

## 1. RPDB (Rating Poster Database)

- **Host & docs:** `rpdb.net` does not resolve (NXDOMAIN); the live service is [ratingposterdb.com](https://ratingposterdb.com/), API base `https://api.ratingposterdb.com` ([RPDB API docs](https://rpdb.apidoc.io/)).
- **Endpoint:** `GET https://api.ratingposterdb.com/{apiKey}/{idType}/{posterType}/{mediaId}.jpg` ([docs](https://rpdb.apidoc.io/)).
- **Auth:** `apiKey` in the first path segment; free Tier 0 key `t0-free-rpdb` supports only `poster-default` (`GET /{apiKey}/isValid` -> `200 {"valid":true}`) ([docs](https://rpdb.apidoc.io/), [parseProps.js](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/parseProps.js)). Paid tiers (`t1-`..`t4-`) add `poster-certs|mc|rt` and `textless-*`.
- **Source & IDs:** `idType` = `imdb`, `tmdb`, or `tvdb`. IMDb: `tt0111161`; TMDB requires type prefix `movie-278` or `series-1399` ([docs](https://rpdb.apidoc.io/)). **TMDB series with season: UNVERIFIED / unsupported** — undocumented in [docs](https://rpdb.apidoc.io/), unused in [parseProps.js](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/parseProps.js), and live requests for `series-1399-s1.jpg` returned `404 Not found` while `/season-1.jpg` and `?season=1` returned `403`.
- **Query params:** `?fallback=true` returns an unrated poster if ratings are missing ([docs](https://rpdb.apidoc.io/)). `?lang={code}` (ISO 639-1 plus `pt-PT|BR`, `es-ES|MX`, `zh-CN|HK|SG|TW`) is **Tier 1+ only**; passing `lang` with `t0-free-rpdb` returns `403` `API Key is Invalid` ([docs](https://rpdb.apidoc.io/), [parseProps.js](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/parseProps.js)).
- **Unknown ID & response:** Unknown IDs return `404 text/plain` (`Not found`) even with `?fallback=true` (live probe on `tt0000000000.jpg` / `movie-999999999.jpg`). Success: `200 image/jpeg` (raw JPEG bytes).
- **App call:** `GET https://api.ratingposterdb.com/{key}/imdb/poster-default/{imdbId}.jpg?fallback=true` (or `tmdb/poster-default/movie-{id}.jpg` / `series-{id}.jpg`; omit `lang` on `t0-` keys).

---

## 2. TOP Posters

- **Host & docs:** `https://api.top-posters.com` ([OpenAPI 3.1 v1.7.2](https://api.top-posters.com/openapi.json), [API page](https://top-posters.com/api)).
- **Endpoints:**
  - Poster: `GET /{api_key}/{id_type}/poster/{media_id}.jpg`
  - Episode thumbnail: `GET /{api_key}/{id_type}/thumbnail/{media_id}/S{season}E{episode}.jpg` — **`.jpg` is required**; omitting `.jpg` returns `404 {"detail":"Not Found"}` ([OpenAPI](https://api.top-posters.com/openapi.json), live probe).
- **Auth:** `api_key` (`TP-...`) as first path segment; verify with `GET /auth/verify/{api_key}` ([OpenAPI](https://api.top-posters.com/openapi.json)).
- **IDs:** `id_type` = `imdb`, `tmdb`, `tvdb`, `trakt`, `mal`, `kitsu`, `anilist`, `anidb`. TMDB **is accepted** with required prefix `movie-{id}` or `series-{id}`, plus `-s{N}` for a single season (e.g., `series-1399-s2`) ([OpenAPI](https://api.top-posters.com/openapi.json)).
- **Params & languages:** v1.7.2 [OpenAPI](https://api.top-posters.com/openapi.json) moves language/style into Dashboard settings and omits `?lang=` (though legacy `?lang={iso639_1}` used in [parseProps.js](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/parseProps.js) is tolerated without error). [FAQ](https://top-posters.com/faq) states "35+ artwork languages (Pro/Premium)", but the full language enum is **UNVERIFIED** (not public in OpenAPI). Documented query params: `fallback_url`, `user_agent`, `device_id`, `trend`, `badges`, `blur` (thumbnails).
- **Unknown ID & response:** `404 application/json` (`{"detail":"..."}`), or `307` redirect to `fallback_url` when `?fallback_url=` is set (covers 401/404/429/500) ([OpenAPI](https://api.top-posters.com/openapi.json)). Success: `200 image/jpeg`.
- **App call:** `GET https://api.top-posters.com/{tpKey}/tmdb/poster/movie-{tmdbId}.jpg?fallback_url={encodedFallback}` (or `imdb/poster/{imdbId}.jpg`; thumbnails: `.../imdb/thumbnail/{imdbId}/S{s}E{e}.jpg?fallback_url=...`).

---

## 3. MDBList

- **Host & docs:** `https://api.mdblist.com` ([Docs](https://docs.mdblist.com/docs/api), [OpenAPI JSON](https://api.mdblist.com/schema/?format=json), [mdbList.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/mdbList.ts)).
- **Auth:** Query `?apikey={key}` or `Authorization: Bearer {oauth_token}`. Free tier: 1,000 req/day and 1,000 reads/5 min ([OpenAPI](https://api.mdblist.com/schema/?format=json)).
- **Endpoints:** Discovery: `GET /lists/official` (`?mediatype=movie|show`), `GET /lists/top` (`limit`, `offset`), `GET /lists/{listid}`. Items: `GET /lists/{listid}/items`, `GET /lists/official/{official_slug}/items`, or `GET /lists/{username}/{listname}/items` ([OpenAPI](https://api.mdblist.com/schema/?format=json)).
- **Params & paging:** Preferred cursor paging: `?cursor={next_cursor}&limit={1..1000}` (default 100; read `pagination.next_cursor` or `X-Next-Cursor` and `X-Has-More`). Deprecated `offset` still works with `X-Total-Items`. Filters/extras: `mediatype=movie|show`, `unified=true` (flat array), `sort=rank|score|imdbrating|...`, `order=asc|desc` (`asc` = natural highest-first/rank order), `lang`, `append_to_response=poster,ratings` (or `genres,description,ratings_all`) ([OpenAPI](https://api.mdblist.com/schema/?format=json), [mdbList.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/mdbList.ts)).
- **Item fields & top lists:** Base fields: `id` (TMDB int, also `ids.tmdb`), `imdb_id`, `tvdb_id`, `title`, `rank`, `rank_change`, `mediatype`, `release_year`. Exact key shape added by `append_to_response=poster,ratings` (e.g. `poster` URL vs `score`/`ratings` array) is **UNVERIFIED** (not expanded in schema). Official slugs: `anticipated`, `justwatch-streaming-charts`, `most-watched`, `most-watched-week`, `moviemeter`, `popular`, `trending` ([OpenAPI](https://api.mdblist.com/schema/?format=json)). Community Top 100/250 lists exist by user/slug (e.g. `snoak/imdb-top-250-movies`, [toplists](https://mdblist.com/toplists/)), but fixed numeric IDs are **UNVERIFIED** (discovery requires authenticated `/lists/top`).
- **Trimmed response (`GET /lists/{listid}/items`):**
```json
{"movies":[{"id":917496,"rank":1,"title":"Beetlejuice Beetlejuice","imdb_id":"tt2049403","ids":{"tmdb":917496,"imdb":"tt2049403"},"mediatype":"movie","release_year":2024}],"shows":[],"pagination":{}}
```
- **App call:** `GET https://api.mdblist.com/lists/official/popular/items?apikey={key}&mediatype=movie&limit=50&append_to_response=poster,ratings`

---

## 4. fastCRW

- **What it is:** Open-source (AGPL-3.0, Rust) managed Firecrawl-compatible web search/scrape/crawl API for AI agents ([fastcrw.com](https://fastcrw.com/), [GitHub](https://github.com/fastcrw/crw), [OpenAPI v0.55.4](https://docs.fastcrw.com/openapi.json)). Search costs 2 credits/query (1,000 free lifetime credits).
- **Endpoint:** `POST https://api.fastcrw.com/v1/search` (`GET /v1/capabilities` validates a key at 0 credits) ([OpenAPI](https://docs.fastcrw.com/openapi.json), [fastcrw.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/webSearch/fastcrw.ts)).
- **Auth:** `Authorization: Bearer crw_live_...`, `Content-Type: application/json` ([OpenAPI](https://docs.fastcrw.com/openapi.json), [http.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/webSearch/http.ts)).
- **Body params:** `query` (required, 1–2000 chars), `limit` (1–20, default 5), optional `lang` (`"en"`), `tbs` (`qdr:h|d|w|m|y`), `sources` (`["web"|"news"|"images"]`), `includeDomains`/`excludeDomains` (max 10), `scrapeOptions` (omit for fast snippets) ([OpenAPI](https://docs.fastcrw.com/openapi.json)).
- **Response fields:** Hosted flat search returns `data[]` (`data.web[]` when `sources` set; self-hosted wraps `data.results[]`). Each item: `title`, `url`, `snippet`, `description` (alias of `snippet`), `position`, optional `score`, `category`, `markdown` ([OpenAPI](https://docs.fastcrw.com/openapi.json), [fixture](https://github.com/fastcrw/crw/blob/main/conformance/fixtures/firecrawl_v2/search_basic.json)). Errors: `401` auth, `402` `insufficient_credits`, `429` rate limit, `503` search disabled ([fastcrw.com](https://fastcrw.com/), [fastcrw.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/webSearch/fastcrw.ts)).
- **Trimmed response:**
```json
{"success":true,"data":[{"url":"https://www.firecrawl.dev/","title":"Firecrawl","snippet":"The web context API for AI agents.","description":"The web context API for AI agents.","position":1}]}
```
- **App call:** `POST https://api.fastcrw.com/v1/search` (`Authorization: Bearer crw_live_...`) with `{"query":"...","limit":5}`.

---

## 5. PublicMetaDB

- **What it is:** PocketBase-backed community movie/TV database for crowdsourced **ratings, skip timestamps (intro/credits/recap/preview), highlights, cross-DB ID mappings, anime seasons, watch/resume sync, lists, and picks** ([publicmetadb.com](https://publicmetadb.com/), SPA docs bundle [`index-CcxwSX9L.js`](https://publicmetadb.com/assets/index-CcxwSX9L.js), [publicmetadbUtils.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/publicmetadbUtils.ts)).
- **Scope mismatch for artwork/metadata:** PublicMetaDB exposes **no public film/series artwork or core metadata endpoint** — its internal TMDB proxy (`POST /api/tmdb-metadata`) returns `403 {"error":"Forbidden: Internal endpoint"}` (live probe), and all 62 `/api/external/*` endpoints operate on community annotations/tracking keyed by `tmdb_id` (callers fetch posters/synopses from TMDB directly).
- **Auth:** `Authorization: Bearer pm-...` on `https://publicmetadb.com/api/external/*` (unauthenticated returns `401`). Exact rate-limit quotas for `pm-` keys are **UNVERIFIED** (handle `429` + `Retry-After` per [publicmetadbUtils.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/utils/publicmetadbUtils.ts)). Note: PocketBase collection `GET https://api.publicmetadb.com/api/collections/ratings/records` allows unauthenticated reads ([publicMetaDb.ts](https://github.com/cedya77/aiometadata/blob/dev/addon/lib/ratingProviders/publicMetaDb.ts)).
- **Key lookup endpoints (`https://publicmetadb.com`):**
  - IMDb → TMDB: `GET /api/external/mappings/lookup?id_type=imdb&id_value=tt0944947` -> `{"results":[{"tmdb_id":1399,"media_type":"tv"}],"total":1}`
  - Forward IDs: `GET /api/external/mappings?tmdb_id=1399&media_type=tv`
  - Ratings: `GET /api/external/ratings?tmdb_id=550&media_type=movie` (episodes: `/api/external/episode-ratings`, `/batch`)
  - Skip markers: `GET /api/external/skips?tmdb_id=1399&media_type=tv&season=1&episode=1` (`intro_start_ms`, `intro_end_ms`, `credits_*`, `recap_*`, `preview_*`)
  - Highlights: `GET /api/external/highlights?tmdb_id=1399&media_type=tv&season=1&episode=9`
- **Trimmed response (`GET /api/external/ratings?tmdb_id=550&media_type=movie`):**
```json
{"items":[{"id":"rating123","tmdb_id":550,"media_type":"movie","label":"Overall","score":85,"contributor":"janedoe","created":"2024-03-10T08:15:00Z"}],"total":1,"average":85}
```
- **App call:** Resolve IMDb via `GET https://publicmetadb.com/api/external/mappings/lookup?id_type=imdb&id_value={imdbId}` (if needed), then `GET https://publicmetadb.com/api/external/ratings?tmdb_id={tmdbId}&media_type=movie|tv` (or `/api/external/skips?...` for player skip buttons) with `Authorization: Bearer pm-...`.
