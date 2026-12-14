# AUSSIE External Metadata API Contracts (TMDB, Cinemeta & Auxiliary)

## 1. TMDB Authentication

### Takeaway
Every TMDB v3 endpoint AUSSIE calls accepts the v4 Read Access Token alone via `Authorization: Bearer`, with no `?api_key=` required.

### Cited Findings
- **`Metadata.kt:43-56`** (`AccountCheck.kt:210-226`): assumes `?api_key=` (`<=40` chars; `AccountCheck` uses `<=60`) or `Authorization: Bearer <token>` works across all v3 endpoints, falling back to `api_key` on 401/403 — **CONFIRMED**. v3 accepts either with identical access; every called OpenAPI spec declares Bearer auth — [Auth](https://developer.themoviedb.org/docs/authentication-application).

### Inferences
- No endpoint requires a v3 key; the `40` vs `60` length split is cosmetic.

### Gaps
- Live Bearer-to-key fallback untested without credentials.

## 2. TMDB Endpoints & Responses

### Takeaway
Core paths and schemas match TMDB v3 OpenAPI specs, with five mismatches in multi-search keys, `append_to_response` namespaces, TV credits, dead `logo_path`, and `tagged_images`.

### Cited Findings
- **`Metadata.kt:60-61`** (`/3/trending/{all|movie|tv}/week?page=&language=en-US`): path, `language`, `results[]` (`media_type` `movie`/`tv`/`person`) **CONFIRMED**; `page` is **UNVERIFIED** (response returns `page`/`total_pages`, but OpenAPI lists only `time_window`, `language`) — [Trending All](https://developer.themoviedb.org/reference/trending-all), [Trending TV](https://developer.themoviedb.org/reference/trending-tv).
- **`Metadata.kt:64-69`, `TmdbShelves.kt:129,228`** (`/3/discover/{movie|tv}`: `sort_by`, `page`, `language`, `include_adult=false`, `with_genres`, `with_original_language=en`) and genre IDs (`TmdbShelves.kt:132-148`) — **CONFIRMED** — [Discover Movie](https://developer.themoviedb.org/reference/discover-movie), [Discover TV](https://developer.themoviedb.org/reference/discover-tv), [Movie Genres](https://developer.themoviedb.org/reference/genre-movie-list), [TV Genres](https://developer.themoviedb.org/reference/genre-tv-list).
- **`Metadata.kt:83-84,167-191`** (`/3/search/multi` params, `media_type` filter) — **CONFIRMED** — [Search Multi](https://developer.themoviedb.org/reference/search-multi). **MISMATCH** `Metadata.kt:93`: `fuseWeighted` keys by `it.id.toString()`, colliding movie/TV ID namespaces; fix: `"${it.mediaType}:${it.id}"`. **MISMATCH** `Metadata.kt:182`: reads `logo_path` from list results (never returned there); fix: drop dead read.
- **`Metadata.kt:99-107`, `PlaybackMeta.kt:16-18`, `FreeCatalog.kt:98`** (`/3/find/{imdbId}?external_source=imdb_id&language=en-US` -> `movie_results`/`tv_results`) — **CONFIRMED** — [Find](https://developer.themoviedb.org/reference/find-by-id).
- **`Metadata.kt:110-126`** (`/3/{movie|tv}/{id}?append_to_response=images,credits,videos,external_ids&language=en-US&include_image_language=en,null`; `PlaybackMeta.kt:30`/`FreeCatalog.kt:101` `int32` IDs) — **CONFIRMED** (`credits`/`videos` unused here) — [Movie](https://developer.themoviedb.org/reference/movie-details), [TV](https://developer.themoviedb.org/reference/tv-series-details), [Images](https://developer.themoviedb.org/reference/movie-images), [Image Langs](https://developer.themoviedb.org/docs/image-languages).
- **`TmdbShelves.kt:276-278`** (`append_to_response=...,release_dates,content_ratings` on both types) — **MISMATCH**: `release_dates` is movie-only, `content_ratings` is TV-only; sub-requests must stay within the namespace. Fix: send only the one matching `card.type` — [Append](https://developer.themoviedb.org/docs/append-to-response), [Release Dates](https://developer.themoviedb.org/reference/movie-release-dates), [Content Ratings](https://developer.themoviedb.org/reference/tv-series-content-ratings).
- **`TmdbShelves.kt:277,287-301,467-478`, `TmdbPeople.kt:189-209`** (TV `credits` for full cast/directors) — **MISMATCH**: `/3/tv/{id}/credits` returns only the **latest season** and omits top-level `created_by[]` (TV `crew` often has no `"Director"`). Fix: use `aggregate_credits` (`roles[]`) for TV cast/collaborators; read `created_by[].name` before `Executive Producer` — [TV Credits](https://developer.themoviedb.org/reference/tv-series-credits), [Aggregate](https://developer.themoviedb.org/reference/tv-series-aggregate-credits).
- **`TmdbShelves.kt:289-306,480-542`** (`videos.results[]` YouTube `Trailer`/`official`, `external_ids.imdb_id`, `runtime`/`episode_run_time`, `seasons[].season_number`, `release_dates`/`content_ratings`) — **CONFIRMED** — [Movie Videos](https://developer.themoviedb.org/reference/movie-videos.md), [TV Videos](https://developer.themoviedb.org/reference/tv-series-videos), [TV External IDs](https://developer.themoviedb.org/reference/tv-series-external-ids).
- **`TmdbShelves.kt:321-336`** (`/3/tv/{id}/season/{n}` `episodes[]`: `episode_number`, `season_number`, `runtime`, `still_path`, `air_date`, `name`, `overview`) — **CONFIRMED** — [Season](https://developer.themoviedb.org/reference/tv-season-details).
- **`Metadata.kt:128-134`** (`/3/genre/{movie|tv}/list?language=en-US`) — **CONFIRMED** — [Languages](https://developer.themoviedb.org/docs/languages).
- **`TmdbPeople.kt:118-150,222-259`** (`/3/person/{id}?append_to_response=combined_credits,external_ids,images`: `cast[].character`, `crew[].job/department`, `episode_count`, `media_type`, `external_ids` `nm*`/`Q*`, `images.profiles`) — **CONFIRMED** — [Person](https://developer.themoviedb.org/reference/person-details), [Combined Credits](https://developer.themoviedb.org/reference/person-combined-credits), [Person External](https://developer.themoviedb.org/reference/person-external-ids), [Person Images](https://developer.themoviedb.org/reference/person-images).
- **`TmdbPeople.kt:161-171`** (`/3/person/{id}/tagged_images?page=1&language=en-US`): endpoint/fields **CONFIRMED**; **MISMATCH** on `language` (OpenAPI defines only `page`). Fix: drop `&language=...` — [Tagged Images](https://developer.themoviedb.org/reference/person-tagged-images).

### Inferences
- Scoping `append_to_response` by `card.type` avoids relying on undocumented tolerance of out-of-namespace entries.

### Gaps
- Live behavior of `page` on `/3/trending/*` and cross-namespace `append_to_response` requires a TMDB key.

## 3. TMDB Rate Limiting, Errors & Image URLs

### Takeaway
Error codes and poster/backdrop/logo sizes match TMDB; still, profile, and tagged image URLs use sizes outside `/3/configuration`.

### Cited Findings
- **`TmdbShelves.kt:371-372`, `Retry.kt:36,58`**: 401 bad/suspended key/token (codes 3,7,10,14,35), 404 missing (6,34), 429 rate limit (~40 req/s; legacy 40/10s removed Dec 2019) — **CONFIRMED** — [Errors](https://developer.themoviedb.org/docs/errors), [Rate Limits](https://developer.themoviedb.org/docs/rate-limiting).
- **`Metadata.kt:20-22`, `TmdbShelves.kt:293,395-396,461,515`, `TmdbPeople.kt:203,242-243`** (`poster` `w342`/`w500`, `backdrop` `w1280`, `logo` `w500`, `profile` `w185`) — **CONFIRMED** — [Config](https://developer.themoviedb.org/reference/configuration-details), [Images](https://developer.themoviedb.org/docs/image-basics).
- **`TmdbShelves.kt:332`** (stills `w500`) — **MISMATCH**: `still_sizes` is `w92/w185/w300/original`. Fix: `w300` or `original` — [Config](https://developer.themoviedb.org/reference/configuration-details).
- **`TmdbPeople.kt:131,256`** (profiles `w500`) — **MISMATCH**: `profile_sizes` is `w45/w185/h632/original`. Fix: `h632` or `w185` — [Config](https://developer.themoviedb.org/reference/configuration-details).
- **`TmdbPeople.kt:166`** (`tagged_images` `w780`) — **MISMATCH**: mixes `image_type: "still"` (`w780` not in `still_sizes`). Fix: `w300`/`original` for stills, `w780` for posters/backdrops — [Tagged](https://developer.themoviedb.org/reference/person-tagged-images).

### Inferences
- Live `HEAD` on `image.tmdb.org` returned 200 for `w500` stills/profiles and `w780` stills, making these latent contract violations rather than immediate 404s.

### Gaps
- None.

## 4. Cinemeta (Stremio) Contracts

### Takeaway
Hosts, manifests, genres, search, `meta.videos[]`, and Metahub artwork are confirmed, but `TmdbShelves.cinemetaPage` miscomputes `skip` (60% overlap) and omits `year`'s required `genre`.

### Cited Findings
- **`TmdbShelves.kt:349,559,583`, `Catalog.kt:58-60`** (`v3-cinemeta.strem.io`, `cinemeta-catalogs.strem.io`, `idPrefixes: ["tt"]`) — **CONFIRMED** — [Cinemeta](https://v3-cinemeta.strem.io/manifest.json), [Catalogs Top](https://cinemeta-catalogs.strem.io/top/manifest.json), [Protocol](https://raw.githubusercontent.com/Stremio/stremio-addon-sdk/master/docs/protocol.md).
- **`Catalog.kt:232,239,246-260`** (`skip=n*50`, `genre&skip`, `country`) — **CONFIRMED**: live endpoints serve 50 items/page with 0 overlap at `skip=50/100` (SDK docs cite 100, live Cinemeta serves 50) — [Catalog Handler](https://raw.githubusercontent.com/Stremio/stremio-addon-sdk/master/docs/api/requests/defineCatalogHandler.md).
- **`TmdbShelves.kt:557`** (`skip=${(page - 1) * 20}`) — **MISMATCH**: live Cinemeta serves 50/page (49 on `imdbRating`); `skip=20` overlaps 30/50 items with `skip=0`. Fix: `skip=${(page - 1) * 50}` — [Live skip=20](https://v3-cinemeta.strem.io/catalog/movie/top/skip=20.json).
- **`TmdbShelves.kt:552`** (`/catalog/{type}/year.json` without `genre`) — **MISMATCH**: manifest marks `genre` (4-digit year) `isRequired: true` (server currently defaults to current year). Fix: pass year as `genre` — [Cinemeta](https://v3-cinemeta.strem.io/manifest.json).
- **`TmdbShelves.kt:132-148`, `Catalog.kt:116,125`** (genres, `search=` `+` encoding, missing `imdbRating` on search) — **CONFIRMED**: genres match manifest; SDK parses extras via `querystring.parse` — [Router](https://raw.githubusercontent.com/Stremio/stremio-addon-sdk/master/src/getRouter.js).
- **`TmdbShelves.kt:348-366,580-604`, `Catalog.kt:184-203,262-294`** (`/meta/{movie|series}/{tt}.json`, `meta.videos[]`, `trailers[].source`, Metahub `/poster/small/`->`/poster/medium/`, `/background/medium/`, `/logo/medium/`) — **CONFIRMED** (`MediaModel.kt` is local only) — [Meta Spec](https://raw.githubusercontent.com/Stremio/stremio-addon-sdk/master/docs/api/responses/meta.md), [Series Meta](https://v3-cinemeta.strem.io/meta/series/tt0944947.json).

### Inferences
- The Stremio addon SDK's meta response schema (meta.md in that repo) marks `genres`/`cast`/`director`/`trailers` for deprecation in favor of `links`/`trailerStreams`, though v3.0.14 returns both.

### Gaps
- `github.com/Stremio/cinemeta` returned 404; verified via live manifests, endpoints, and `Stremio/stremio-addon-sdk`.

## 5. Other APIs Called

### Takeaway
Wikidata queries work but violate Wikimedia's User-Agent policy, YTS mirror `yts.am` fails TLS, and Fanart.tv's response fields remain unverified.

### Cited Findings
- **`Metadata.kt:136-144`** (Fanart.tv `/v3/movies/{tmdbId}?api_key=` -> `hdmovielogo`, `movieposter`): path and `api_key` confirmed (401 without key), but TMDB-ID support and response fields are **UNVERIFIED** (docs 403) — [Fanart](https://webservice.fanart.tv/v3/movies/603).
- **`TmdbPeople.kt:106,280-337`** (Wikidata `wbgetentities` `P166`/`P1411`/`P585`/`P1686`, <=40 IDs vs 50 max) — schema **CONFIRMED** — [Wikidata](https://www.wikidata.org/w/api.php?action=help&modules=wbgetentities). **MISMATCH** (`TmdbPeople.kt:282,301`, `Net.kt:29-31`): spoofed Chrome UA violates Wikimedia policy (403 risk); fix: send descriptive app `User-Agent` with contact — [UA Policy](https://foundation.wikimedia.org/wiki/Policy:Wikimedia_Foundation_User-Agent_Policy).
- **`FreeCatalog.kt:52-96`** (YTS `list_movies.json` on `movies-api.accel.li`/`yts.pw`) — **CONFIRMED** — [YTS Live](https://movies-api.accel.li/api/v2/list_movies.json?limit=2&sort_by=date_added&minimum_rating=6). **MISMATCH** (`FreeSources.kt:64`): `yts.am` fails TLS (`ERR_TLS_CERT_ALTNAME_INVALID`); fix: remove `yts.am`.

### Inferences
- Wikidata currently returns 200 to generic UAs, but browser-spoofing clients risk blocking.

### Gaps
- `fanarttv.docs.apiary.io` and `fanart.tv` returned 403; Fanart.tv schema unverified.
