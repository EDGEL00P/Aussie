# AUSSIE External API Audit: Trakt, Simkl, AniSkip

## Trakt Device Sign-In

### Takeaway
`auth.trakt.tv` endpoints and polling statuses match 2026 docs, but `TraktAuth.kt` omits documented headers, uses a stale fallback URL, sends deprecated `client_secret`, ignores `429` backoff, and `TraktSession.kt` cites an outdated 24h lifetime (now 7d).

### Cited Findings
- `TraktAuth.kt:23,30` — `POST https://auth.trakt.tv/oauth/device/code` (`{"client_id"}`): **CONFIRMED** (`auth.trakt.tv` enforced Feb 1, 2027) — [Auth](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/authentication-oauth.md), [#1031](https://github.com/trakt/trakt-api/discussions/1031).
- `TraktAuth.kt:31,58,105` — Only `Content-Type: application/json`: **MISMATCH**. Docs/OpenAPI require `trakt-api-key` and `trakt-api-version: 2` — [Headers](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/required-headers.md), [OpenAPI](https://developer.trakt.tv/openapi.json). Fix: add both headers.
- `TraktAuth.kt:35-41` — Parses `device_code`, `user_code`, `verification_url`, `expires_in`, `interval` (**CONFIRMED**); fallback `https://trakt.tv/activate`: **MISMATCH** — [API URL](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/api-url.md). Fix: default to `"https://auth.trakt.tv/activate"`.
- `TraktAuth.kt:50-58` — `POST /oauth/device/token` sends `code`, `client_id`, `client_secret`: **MISMATCH** on deprecated/optional `client_secret` — [clientSecret](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/oauth/schema/request/clientSecretSchema.ts). Fix: omit `client_secret` (or when blank).
- `TraktAuth.kt:63-85` — Statuses `200` (`access_token`, `refresh_token`, `token_type`, `expires_in`, `scope`, `created_at`), `400` pending (empty body), `404` invalid (live empty), `409` used, `410` expired, `418` denied, `429` slow_down: **CONFIRMED** — [OAuth](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/oauth/index.ts). **MISMATCH** `:66-70`: swallows `429` without `Retry-After`/interval backoff — [Rate Limits](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/rate-limiting.md). Fix: surface `429`/`retryAfterMs` to slow polling.
- `TraktSession.kt:12` — Assumes 24h access tokens (Mar 2025): **MISMATCH**. Now **7 days**; read `expires_in` — [Auth](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/authentication-oauth.md), [#495](https://github.com/trakt/trakt-api/discussions/495). Fix: update comment/assumption to 7 days.

### Inferences
- Checking `e.code == 400` handles empty pending bodies while `404/409/410/418` terminate polling.

### Gaps
- **UNVERIFIED**: Non-200 bodies for `/oauth/device/token` `409/410/418/429` are undocumented in OpenAPI.

## Trakt Token Refresh

### Takeaway
Refresh endpoint, single-use rotation, mutex, and `400 invalid_grant` handling match; headers/`client_secret` need fixes, and OpenAPI vs. live behavior diverge on `redirect_uri`.

### Cited Findings
- `TraktAuth.kt:93-119`, `TraktSession.kt:13-16,55-76` — `POST https://auth.trakt.tv/oauth/token` (`grant_type: "refresh_token"`), single-use rotating `refresh_token`, mutex on `401`, `400` `{"error":"invalid_grant","error_description":"session not found"}`: **CONFIRMED** — [Auth](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/authentication-oauth.md), [OAuth](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/oauth/index.ts).
- `TraktAuth.kt:96-105` — Sends `client_secret`, omits API headers and `redirect_uri`: **MISMATCH** on deprecated `client_secret` and missing headers ([clientSecret](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/oauth/schema/request/clientSecretSchema.ts), [Headers](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/required-headers.md)). `redirect_uri` is required in [tokenBase](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/oauth/schema/request/tokenBaseSchema.ts) but deprecated in [trakt-java](https://github.com/UweTrottmann/trakt-java/blob/main/src/main/java/com/uwetrottmann/trakt5/entities/AccessTokenRefreshRequest.java) and unneeded on live `auth.trakt.tv` to reach `invalid_grant`. Fix: omit blank `client_secret`, add API headers, match `invalid_grant` on `400`.

### Inferences
- `Mutex` prevents parallel `401`s from burning single-use refresh tokens.

### Gaps
- **UNVERIFIED**: Live valid device-flow refresh without `redirect_uri` (requires live token).

## Trakt Scrobble

### Takeaway
Paths, headers, IDs, and `progress` (`0–100`) match, but `send()` skips `TraktSession.call`, misses `stop` `422`/`409` handling, and uses body shapes absent from 2026 OpenAPI.

### Cited Findings
- `TraktScrobbler.kt:14,74-85`, `Trakt.kt:28-33` — `POST https://api.trakt.tv/scrobble/{start,pause,stop}` with `trakt-api-version: 2`, `trakt-api-key`, `Authorization: Bearer`, `Content-Type: application/json`: **CONFIRMED** — [Scrobble](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/scrobble/index.ts), [Headers](https://github.com/trakt/trakt-api/blob/master/projects/developer/src/lib/guides/required-headers.md). **MISMATCH** `:79-84`: bypasses `TraktSession.call`/`upgrade`, failing `401` after refresh/expiry. Fix: wrap in `TraktSession.call(prefs)`.
- `TraktScrobbler.kt:55-72` — `progress` `0..100` float and `trakt`/`tmdb`/`imdb` IDs: **CONFIRMED** — [idsSchema](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/_internal/request/idsRequestSchema.ts). **MISMATCH** on `stop`: `< 1%` returns `422`, duplicates return `409` — [Scrobble](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/scrobble/index.ts). Fix: skip `stop` `< 1f`; treat `409` as success.
- `TraktScrobbler.kt:61-71` — Sends `movie: {ids}` (no `title`/`year`) and `show: {ids}` + `episode: {season, number}`: **UNVERIFIED** (OpenAPI mismatch). Schemas require `movie.{title,year,ids}` (`FIXME`) and `episode: {ids}` only — [movieSchema](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/scrobble/schema/request/movieScrobbleRequestSchema.ts), [episodeSchema](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/scrobble/schema/request/episodeScrobbleRequestSchema.ts); yet [showCheckin](https://github.com/trakt/trakt-api/blob/master/projects/api/src/contracts/checkin/schema/request/showCheckinRequestSchema.ts) and [#324](https://github.com/trakt/trakt-api/discussions/324) accept `show + episode.{season,number}`, and [#808](https://github.com/trakt/trakt-api/discussions/808) notes OpenAPI gaps. Fix: verify live or include `title`/`year`/episode IDs.

### Inferences
- Skipping `TraktSession.call` breaks scrobbling after any token rotation.

### Gaps
- **UNVERIFIED**: Live `/scrobble/*` acceptance of `show + episode.{season,number}` and title/year-less `movie`.

## Simkl Sign-In, Refresh & Scrobble

### Takeaway
`Simkl.kt` correctly implements **AUTH V2** (RFC 8628 device flow + refresh), not legacy V1 PIN, but `scrobble()` sends unsupported numeric `trakt` ID, skips `Simkl.call`, and ignores `409`/`400 RATE_LIMIT`.

### Cited Findings
- `Simkl.kt:26,37,42-49,167-178` — AUTH V2 `POST https://api.simkl.com/oauth2/device` (`client_id`, `scope=media:read media:write`; returns `device_code`, `user_code`, `verification_uri`, `verification_uri_complete`, `expires_in: 900`, `interval: 5`): **CONFIRMED** (`:26` KDoc typo `api.simkl.org`; requires V2 `client_id` or `401 invalid_client`) — [Device V2](https://api.simkl.org/api-reference/oauth2-device), [AUTH V2](https://api.simkl.org/api-reference/auth-v2). *(Legacy V1 PIN, retiring ~Apr 2027: `GET /oauth/pin` returns `result:"OK"`, `user_code`, `verification_uri`/`verification_url`, `expires_in:900`, `interval:5`; `GET /oauth/pin/{user_code}` returns `{"result":"KO","message":"Authorization pending"}`, `{"result":"OK","access_token"}`, or a new init payload with `device_code` if unknown/expired; 5y token, no refresh — [PIN V1](https://api.simkl.org/api-reference/pin), [Check PIN](https://api.simkl.org/api-reference/simkl/check-pin).)*
- `Simkl.kt:56-76,180-185` — Polls `POST /oauth2/token` (`device_code` grant): `400` `authorization_pending`/`slow_down` (+5s and wait; attempt resets timer)/`expired_token`, `401 invalid_client`, no deny signal: **CONFIRMED** — [Token V2](https://api.simkl.org/api-reference/simkl/oauth2-token), [Errors](https://api.simkl.org/conventions/errors). Verify returned `scope` includes `media:write` — [Scopes](https://api.simkl.org/api-reference/oauth2-scopes).
- `Simkl.kt:78-94,110-137` — Refresh via `POST /oauth2/token` (`refresh_token` grant): 7d access, 180d sliding non-rotating refresh, prior access token invalidated immediately, `400 invalid_grant`/`401 invalid_client`: **CONFIRMED** — [Tokens V2](https://api.simkl.org/api-reference/oauth2-tokens). Minor **MISMATCH** `:118`: refreshes on any `401`, including `user_token_required` (missing token) — [Errors](https://api.simkl.org/conventions/errors). Fix: skip refresh if token blank or `user_token_required`.
- `Simkl.kt:142-212` — Params (`client_id`, `app-name`, `app-version`), `User-Agent`, `Bearer`, `progress` 0–100 (2dp), `show`+`episode.{season,number}`: **CONFIRMED** — [Headers](https://api.simkl.org/conventions/headers), [Scrobble Start](https://api.simkl.org/api-reference/simkl/scrobble-start). Three **MISMATCH**es: (1) `:191` sends numeric `ids.trakt` (unsupported; Simkl only takes `traktslug` string; `traktId`-only items `404 id_err`) — [Media Objects](https://api.simkl.org/conventions/standard-media-objects) — Fix: remove `ids.put("trakt", it)`, require `imdbId`/`tmdbId`; (2) `:148-163` bypasses `Simkl.call(prefs)`, failing `401` after 7d — Fix: wrap in `Simkl.call`; (3) `:156-162` ignores `409 already_watched` (1h `stop` duplicate) and `400 RATE_LIMIT` (20s lock) — [Scrobble Stop](https://api.simkl.org/api-reference/simkl/scrobble-stop) — Fix: treat `409` on `stop` as `true`, handle `400 RATE_LIMIT`.

### Inferences
- Users must supply a Simkl AUTH V2 `client_id`; V1 keys fail with `401 invalid_client`.

### Gaps
- None.

## AniSkip v2

### Takeaway
All `AniSkip.kt` contracts — path, repeated `types`, `episodeLength`, response fields, and `404` on empty — are confirmed by OpenAPI v2.5.1, server code, and live calls.

### Cited Findings
- `AniSkip.kt:19,31-34` — `GET https://api.aniskip.com/v2/skip-times/{malId}/{episode}` with repeated `types=` (`op`,`ed`,`mixed-op`,`mixed-ed`,`recap`) and `episodeLength` (`0` = all; non-zero `±20s`): **CONFIRMED** — [OpenAPI v2](https://api.aniskip.com/openapi-v2.json), [schemas.ts](https://github.com/aniskip/aniskip-api/blob/main/src/common/validation/schemas.ts), [repo.ts](https://github.com/aniskip/aniskip-api/blob/main/src/skip-times/skip-times.repository.ts).
- `AniSkip.kt:40-63` — `found`, `results[].interval.{startTime,endTime}` (sec), `skipType`: **CONFIRMED** — [OpenAPI v2](https://api.aniskip.com/openapi-v2.json).
- `AniSkip.kt:67-70` — Missing times return HTTP `404` (`{"found":false,"results":[],"message":"No skip times found","statusCode":404}`); rate limit **120 req/min** per IP (`x-ratelimit-limit: 120`, `x-ratelimit-reset: 60`): **CONFIRMED** — [controller.ts](https://github.com/aniskip/aniskip-api/blob/main/src/skip-times/v2/skip-times.controller.ts).

### Inferences
- `AniSkip.kt` needs no API contract fixes.

### Gaps
- None.
