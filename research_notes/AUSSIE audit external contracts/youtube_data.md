# YouTube Data Contracts Audit

`TubeLiveProbe.kt` is absent from `com.aussie.tv`; 17 contracts were audited across the 8 existing files.

## InnerTube Endpoints, Clients, Headers & PO Token Placement

### Takeaway
NewPipeExtractor v0.27.1 extraction (`VISIONOS` + `WEB`) matches AUSSIE, but `TubeAccount` sends TV OAuth tokens on a stale `ANDROID` client, and `?pot=` misapplies Web PO tokens to `VISIONOS`/HLS.

### Cited Findings
- `YouTube.kt:140,319-325` | NewPipeExtractor v0.27.1 `VISIONOS` streams, `WEB` metadata/next, no-op `PoTokenProvider`. **CONFIRMED**: posts `youtubei.googleapis.com/youtubei/v1/player` (`VISIONOS`, `101`, `1.04`, `X-Goog-Api-Format-Version: 2`, `visitorData` via `/visitor_id`) and `www.youtube.com/youtubei/v1/player|next` (`WEB`, `1`); `setPoTokenProvider` is a no-op — [YoutubeStreamExtractor](https://raw.githubusercontent.com/TeamNewPipe/NewPipeExtractor/v0.27.1/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/extractors/YoutubeStreamExtractor.java), [YoutubeStreamHelper](https://raw.githubusercontent.com/TeamNewPipe/NewPipeExtractor/v0.27.1/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/YoutubeStreamHelper.java).
- `YouTube.kt:362,368-387,607-614` | Appends external `?pot=` to `VISIONOS` progressive and HLS URLs. **MISMATCH**: PO tokens are platform-locked (Web BotGuard fails on Apple/Android); `web`/`mweb`/`web_music`/`web_creator`/`tv_simply`/`android`/`android_vr`/`ios` enforce GVS/Player POT while `visionos` does not; `/player` takes body `serviceIntegrityDimensions.poToken` + `context.client.visitorData` + `X-Goog-Visitor-Id`; HLS uses path `/pot/<token>` before `/(file|playlist)/index.m3u8`, not `?pot=` — [PO Token Guide](https://github.com/yt-dlp/yt-dlp/wiki/PO-Token-Guide), [_base.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py), [_video.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_video.py). **Fix**: Drop `?pot=` on `VISIONOS`/HLS; for WebPO clients send `serviceIntegrityDimensions.poToken` + `visitorData` on `/player` and `/pot/<token>` in HLS paths.
- `TubeAccount.kt:11,19-38,78-88` | TV OAuth Bearer on `ANDROID` (`20.10.38`, header `3`), body `"prettyPrint":false`, no `visitorData`/`X-Goog-Visitor-Id`. **MISMATCH**: SmartTube restricts TV OAuth (`isAuthSupported`) to `TVHTML5` (header `7`, `Referer: https://www.youtube.com/tv`); `20.10.38` is stale (`21.26.364`); `prettyPrint=false` is query-only; `visitorData` + `X-Goog-Visitor-Id` track sessions — [AppClient.kt](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/common/helpers/AppClient.kt), [BrowseApi.kt](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/browse/v2/BrowseApi.kt), [_base.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py). **Fix**: Use `TVHTML5` (`7`), remove body `"prettyPrint"`, send `visitorData` + `X-Goog-Visitor-Id`.
- `TubeAccount.kt:24-33` | Hardcoded `SUBSCRIBE_PARAMS="EgIIAhgA"` / `UNSUBSCRIBE_PARAMS="CgIIAhgA"` on `subscription/subscribe|unsubscribe`. **UNVERIFIED**: Endpoints/`channelIds` confirmed, but SmartTube forwards endpoint `params` or `""` — [ActionsApiHelper](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/actions/ActionsApiHelper.java).

### Inferences
- None.

### Gaps
- Authenticated `browse` POT enforcement (not sent by yt-dlp/NewPipeExtractor); validity of hardcoded `EgIIAhgA`/`CgIIAhgA`.

## PO Token Provider HTTP Contract

### Takeaway
`TubePoToken.HttpProvider` mismatches `bgutil-ytdlp-pot-provider` on method, endpoint, port, and body schema, and mistakes single-word 200 errors for tokens.

### Cited Findings
- `TubePoToken.kt:26-32`, `OptionsScreen.kt:110` | `GET <url>?videoId=<id>&type=gvs` (hint `:8080/token`). **MISMATCH**: `bgutil` runs on `:4416`, 400s on `GET /`, uses `GET /ping`, and mints via `POST /get_pot` (`Content-Type: application/json`, 415 else) with `{"content_binding":"<videoId|visitorData|dataSyncId>"}` (`visitor_data`/`data_sync_id` 400). Session GVS binds to `visitorData`/`dataSyncId`; video-bound GVS/player/subs bind to `videoId` — [bgutil main.ts](https://raw.githubusercontent.com/Brainicism/bgutil-ytdlp-pot-provider/master/server/src/main.ts), [pot/utils.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/pot/utils.py). **Fix**: Default `:4416`, `POST /get_pot` JSON with `content_binding`.
- `TubePoToken.kt:35-44` | Ignores `expiresAt`; accepts HTTP 200 single-word text `<2048` chars not starting with `{`/`<`/`[`. **MISMATCH**: `bgutil` returns `{"poToken","contentBinding","expiresAt"}` (6h TTL); plain-text fallback accepts `"error"`/`"null"` — [session_manager.ts](https://raw.githubusercontent.com/Brainicism/bgutil-ytdlp-pot-provider/master/server/src/session_manager.ts), [getpot_bgutil_http.py](https://raw.githubusercontent.com/Brainicism/bgutil-ytdlp-pot-provider/master/plugin/yt_dlp_plugins/extractor/getpot_bgutil_http.py). **Fix**: Require JSON `poToken` (no `error`), validate base64url, cache until `expiresAt`.

### Inferences
- None.

### Gaps
- None.

## TV Sign-In, Refresh & Sign-Out

### Takeaway
`TubeAuth` scrapes `/tv` HTML instead of `base-js`, omits 3 terminal errors, skips server-side revocation, and form-encodes bodies where TV clients send JSON.

### Cited Findings
- `TubeAuth.kt:43-67` | Scrapes `clientId` + `clientSecret|u` from `/tv` HTML. **MISMATCH**: SmartTube and YouTube.js fetch `<script id="base-js" src="...">` (`m=base`) from `/tv` and extract the **first** `clientId:"...apps.googleusercontent.com",<key>:"<secret>"` (minified key `[$\w]+`; later matches 401) — [AppInfo.java](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/app/models/AppInfo.java), [ClientData.java](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/app/models/ClientData.java), [OAuth2.ts](https://raw.githubusercontent.com/LuanRT/YouTube.js/main/src/core/OAuth2.ts), [Constants.ts](https://raw.githubusercontent.com/LuanRT/YouTube.js/main/src/utils/Constants.ts). **Fix**: Fetch `base-js` and match first `clientId` + `[$\w]+` secret.
- `TubeAuth.kt:20-25,84-112,141-149,196-220` | Endpoints `/o/oauth2/device/code|token`, TV scopes, `http://oauth.net/grant_type/device/1.0`, `code`, `refresh_token`, and response fields are **CONFIRMED**; form-encoding + `device_model` is **UNVERIFIED**: SmartTube (`model_name`) and YouTube.js (`device_model`) POST JSON to `youtube.com/o/oauth2/*`, while form-encoding is for `oauth2.googleapis.com` (`device_code`, `urn:ietf:params:oauth:grant-type:device_code`) — [AuthApi.java](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/auth/V2/AuthApi.java), [AuthApiHelper.java](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/auth/V2/AuthApiHelper.java), [Google OAuth2 Docs](https://developers.google.com/identity/protocols/oauth2/limited-input-device). **Fix**: POST `application/json`.
- `TubeAuth.kt:133,152-180` | Polling terminal set omits `unsupported_grant_type`, `admin_policy_enforced`, `org_internal`. **MISMATCH** — [Google OAuth2 Docs](https://developers.google.com/identity/protocols/oauth2/limited-input-device). **Fix**: Add all three to `TERMINAL`.
- `TubeSession.kt:106-111` | Sign-out clears local prefs only. **MISMATCH**: Leaves refresh token active; revoke via `POST https://www.youtube.com/o/oauth2/revoke?token=<token>` (or `oauth2.googleapis.com/revoke`) — [OAuth2.ts](https://raw.githubusercontent.com/LuanRT/YouTube.js/main/src/core/OAuth2.ts), [Google OAuth2 Docs](https://developers.google.com/identity/protocols/oauth2/limited-input-device). **Fix**: Best-effort revoke on sign-out.

### Inferences
- None.

### Gaps
- Whether `youtube.com/o/oauth2/*` accepts `application/x-www-form-urlencoded` requires live verification.

## Account & Subscription Feeds and Live Indicators

### Takeaway
`FEsubscriptions` and RSS URLs are valid, but `TubeAccount` misses modern item renderers, continuation paths, and thumbnail-overlay live badges.

### Cited Findings
- `TubeAccount.kt:54-64,207-251` | `FEsubscriptions`/`continuation` (**CONFIRMED**), but reads only `continuationCommand.token` & `nextContinuationData.continuation` without updating `visitorData`. **MISMATCH**: Misses `reloadContinuationData.continuation` & `continuationItemViewModel`, and needs updated `responseContext.visitorData` across pages to avoid loops — [BrowseApiHelper.kt](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/browse/v2/BrowseApiHelper.kt), [_base.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py), [_tab.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_tab.py). **Fix**: Parse both continuation paths and propagate `visitorData`.
- `TubeAccount.kt:106-126` | Parses only `videoRenderer`/`gridVideoRenderer`. **MISMATCH**: Browse feeds also return `lockupViewModel` and (TV) `tileRenderer` — [CommonItems.kt](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/common/models/gen/CommonItems.kt), [_tab.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_tab.py). **Fix**: Add `lockupViewModel` and `tileRenderer` parsers.
- `TubeAccount.kt:137-143` | Checks live only via `badges[].metadataBadgeRenderer` (`BADGE_STYLE_TYPE_LIVE_NOW` or `"LIVE"`) or `"watching"`. **MISMATCH**: Misses `thumbnailOverlays[].thumbnailOverlayTimeStatusRenderer.style=="LIVE"`, `label=="LIVE NOW"`, and `lockupViewModel` `thumbnailBadgeViewModel.badgeStyle=="THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE"` — [StreamInfoItemExtractor](https://raw.githubusercontent.com/TeamNewPipe/NewPipeExtractor/v0.27.1/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/extractors/YoutubeStreamInfoItemExtractor.java), [LockupExtractor](https://raw.githubusercontent.com/TeamNewPipe/NewPipeExtractor/v0.27.1/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/extractors/YoutubeStreamInfoItemLockupExtractor.java), [_tab.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_tab.py). **Fix**: Check all three indicator locations.
- `TubeSubs.kt:115,183-193` | `https://www.youtube.com/feeds/videos.xml?channel_id=<id>`. **CONFIRMED** — [YoutubeParsingHelper](https://raw.githubusercontent.com/TeamNewPipe/NewPipeExtractor/v0.27.1/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/YoutubeParsingHelper.java).

### Inferences
- None.

### Gaps
- `TubeLiveProbe.kt` does not exist.

## Stream URLs, Parameters & Redirect Handling

### Takeaway
NewPipe playback shaping matches upstream, but `StreamInterceptor` leaks headers across cross-origin redirects, breaks 307/308 method preservation, and uses a loose host suffix check.

### Cited Findings
- `TubeHttp.kt:18-19,35-78`, `YouTube.kt:647-650`, `TubeErrors.kt:20-48` | Firefox 153 UA, `POST x\0` on `/videoplayback`, `rn`, VisionOS/Web headers, HTTP 429→`ReCaptchaException`. **CONFIRMED** — [DownloaderImpl](https://raw.githubusercontent.com/TeamNewPipe/NewPipe/dev/app/src/main/java/org/schabi/newpipe/DownloaderImpl.java), [YoutubeHttpDataSource](https://raw.githubusercontent.com/TeamNewPipe/NewPipe/dev/app/src/main/java/org/schabi/newpipe/player/datasource/YoutubeHttpDataSource.java).
- `YouTube.kt:330-414` | Expiry & `n` param: Googlevideo/HLS URLs carry `[?&/]expire[=/](\d+)` minus `[?&/]met[=/](\d+)` (~6h); NewPipeExtractor deobfuscates `n` on `formats`/`adaptiveFormats`, and `VISIONOS` needs no JS player. **CONFIRMED** (reactive 401/403/410 re-resolve handles expiry) — [YouTubeMediaItemFormatInfo](https://raw.githubusercontent.com/yuliskov/MediaServiceCore/master/youtubeapi/src/main/java/com/liskovsoft/youtubeapi/service/data/YouTubeMediaItemFormatInfo.java), [YoutubeJavaScriptPlayerManager](https://raw.githubusercontent.com/TeamNewPipe/NewPipeExtractor/v0.27.1/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/YoutubeJavaScriptPlayerManager.java), [_base.py](https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py).
- `TubeHttp.kt:28-33,47,80-95` | Manual redirects (`current.newBuilder().url(nextUrl).get()`, 5 hops, `host.endsWith("googlevideo.com")`). **MISMATCH**: OkHttp's `RetryAndFollowUpInterceptor` strips `Authorization` cross-origin, keeps 307/308 method, allows 20 hops. `StreamInterceptor` leaks `Authorization`/`Cookie`/`Origin`/`Referer`/`Sec-Fetch-*` cross-origin, turns 307/308 non-playback POSTs into GET, caps at 5, and matches spoofed hosts (`evilgooglevideo.com`) — [OkHttp RetryAndFollowUpInterceptor](https://raw.githubusercontent.com/square/okhttp/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/internal/http/RetryAndFollowUpInterceptor.kt). **Fix**: Require `host=="googlevideo.com"||endsWith(".googlevideo.com")`, strip `Authorization`/`Cookie` (and `Origin`/`Referer`/`Sec-Fetch-*` off `googlevideo.com`) on origin change, keep 307/308 method, cap at 20.

### Inferences
- `PlayerScreen.kt:128-132` limits `TubeHttp.playerClient` to `yt:` keys with only `User-Agent` (`YouTube.kt:408`), avoiding `Authorization` leakage today, but unsafe if auth/cookies are added or redirects exit `googlevideo.com`.

### Gaps
- None.
