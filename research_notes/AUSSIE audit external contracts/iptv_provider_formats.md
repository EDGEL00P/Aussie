# AUSSIE IPTV Provider Format Audit

## 1. Xtream Codes API (`Iptv.kt`, `OnDemand.kt`, `Epg.kt`, `Models.kt`)

### Takeaway
Core Xtream endpoints, stream URL shapes, and polymorphic `episodes` handling are sound, but four mismatches affect `exp_date` display, JSON `null` handling in `parseSeriesList`, `get_vod_info` field aliases, and `get_short_epg` timezone/Base64 decoding.

### Cited Findings
- **MISMATCH** `Iptv.kt:304-319,491-509`: Assumes `user_info.exp_date` is human-readable; prints it raw (`"expires $expiry"`). Reference servers/clients emit Unix epoch seconds (or `null`) — [phpXtreamCodes](https://raw.githubusercontent.com/bmg1/phpXtreamCodes/main/player_api.php), [tuliprox](https://raw.githubusercontent.com/euzu/tuliprox/develop/shared/src/model/xtream.rs), [Lumora](https://raw.githubusercontent.com/LumoraPlayer/Lumora/main/app/src/main/java/com/lumora/parser/XtreamClient.kt). **Fix:** Convert numeric `exp_date` epoch seconds to a formatted date; keep `auth`/`status`/`allowed_output_formats`/`server_info.timezone` logic (CONFIRMED).
- **CONFIRMED** `Iptv.kt:372-395`, `Models.kt:109-122`: Live URL `/live/{u}/{p}/{id}.{ext}`, `tv_archive`/`tv_archive_duration` (days), and `/timeshift/{u}/{p}/{minutes}/{yyyy-MM-dd:HH-mm}/{id}.{ts|m3u8}` in `server_info.timezone` match — [pvr.iptvsimple](https://raw.githubusercontent.com/kodi-pvr/pvr.iptvsimple/Omega/src/iptvsimple/data/Channel.cpp), [AerioTV](https://raw.githubusercontent.com/jonzey231/AerioTV-Android/main/app/src/main/java/com/aeriotv/android/core/playback/CatchupUrlBuilder.kt).
- **CONFIRMED** `Iptv.kt:409-432`: `get_vod_streams` fields (`stream_id`, `container_extension`, `category_id`, `added`) and `/movie/{u}/{p}/{id}.{ext}` match — [AerioTV](https://raw.githubusercontent.com/jonzey231/AerioTV-Android/main/app/src/main/java/com/aeriotv/android/core/network/XtreamCodesApi.kt).
- **MISMATCH** `OnDemand.kt:127,131,133,140`: Uses raw Android `JSONObject.optString()`, which yields literal `"null"` for JSON `null` (common on Xtream panels for `series_id`/`name`/`category_id`/`last_modified`) — [tuliprox](https://raw.githubusercontent.com/euzu/tuliprox/develop/shared/src/model/xtream.rs), [AerioTV](https://raw.githubusercontent.com/jonzey231/AerioTV-Android/main/app/src/main/java/com/aeriotv/android/core/network/XtreamCodesApi.kt). **Fix:** Use `strOrNull()`/`str()` from `JsonExt.kt`.
- **CONFIRMED** `OnDemand.kt:206-264`: `get_series_info` handles `episodes` as season-keyed object, nested array-of-arrays, or flat array; parses string/int `season`, `episode_num`, `id`, `container_extension`, `duration_secs`/`duration` — [tuliprox](https://raw.githubusercontent.com/euzu/tuliprox/develop/shared/src/model/xtream.rs), [AerioTV](https://raw.githubusercontent.com/jonzey231/AerioTV-Android/main/app/src/main/java/com/aeriotv/android/core/network/XtreamCodesApi.kt).
- **MISMATCH** `OnDemand.kt:279,286,291`: `get_vod_info` checks `tmdb_id` (not `tmdb`) and `releasedate`/`release_date`/`year` (not `releaseDate`), and aborts if `info` is `[]` — [tuliprox](https://raw.githubusercontent.com/euzu/tuliprox/develop/shared/src/model/xtream.rs), [phpXtreamCodes](https://raw.githubusercontent.com/bmg1/phpXtreamCodes/main/functions.php). **Fix:** Check `tmdb` alias, `releaseDate`, and optional `movie_data` fallback.
- **MISMATCH** `Epg.kt:949-966`: `get_short_epg` parses timezone-less `start`/`end` in `TimeZone.getDefault()` instead of `server_info.timezone`, and Base64-decodes any string blindly — [AerioTV](https://raw.githubusercontent.com/jonzey231/AerioTV-Android/main/app/src/main/java/com/aeriotv/android/core/playback/CatchupUrlBuilder.kt), [Lumora](https://raw.githubusercontent.com/LumoraPlayer/Lumora/main/app/src/main/java/com/lumora/parser/XtreamClient.kt). **Fix:** Apply `server_info.timezone` in `parseXtreamTime` and verify printable UTF-8 before accepting Base64 decode.

### Inferences
- `Models.kt:117` calls `TimeZone.getTimeZone(it)`, which silently falls back to GMT for malformed panel strings like `"UTC+3"`; validating against `TimeZone.getAvailableIDs()` avoids silent hour shifts.

### Gaps
- Exact prevalence statistics for JSON `null` across commercial Xtream/XUI panels are unmeasured; only structural handling in major open-source clients is documented.

## 2. Stalker / Ministra Portal API (`Stalker.kt`)

### Takeaway
Headers and pagination align with Infomir's Stalker middleware, but `create_link` fails on direct-URL channels, `get_profile` ignores `status` and refreshed tokens, and generated `sn`/`device_id` hashes use wrong lengths/algorithms.

### Cited Findings
- **CONFIRMED** `Stalker.kt:39-41,110-121`: MAG200 `User-Agent`, `X-User-Agent: Model: <m>; Link: WiFi`, `Cookie: mac=...; stb_lang=en; timezone=...`, and `Authorization: Bearer <token>` match — [stalker_portal xpcom.common.js](https://raw.githubusercontent.com/lloesche/stalker_portal/master/c/xpcom.common.js), [pvr.stalker HTTPSocket.cpp](https://raw.githubusercontent.com/kodi-pvr/pvr.stalker/Omega/src/stalker/HTTPSocket.cpp), [request.c](https://raw.githubusercontent.com/kodi-pvr/pvr.stalker/Omega/lib/libstalkerclient/request.c).
- **MISMATCH** `Stalker.kt:184-189`: Ignores `get_profile` `js.status` (`0`=ok, `1`=blocked, `2`=requires `do_auth`) and discards any updated `js.token` (OAuth token TTL is 86400s, `watchdog_timeout=120`s, so 10-min cache is safe) — [pvr.stalker SessionManager.cpp](https://raw.githubusercontent.com/kodi-pvr/pvr.stalker/Omega/src/stalker/SessionManager.cpp), [authaccesshandler.class.php](https://raw.githubusercontent.com/lloesche/stalker_portal/master/server/lib/oauth/authaccesshandler.class.php), [config.ini](https://raw.githubusercontent.com/lloesche/stalker_portal/master/server/config.ini), [Lumora](https://raw.githubusercontent.com/LumoraPlayer/Lumora/main/app/src/main/java/com/lumora/data/remote/stalker/StalkerApiService.kt). **Fix:** Reject when `status != 0` and adopt `js.token` if returned.
- **MISMATCH** `Stalker.kt:124-127,198-213`: Derives `sn`, `device_id`, `device_id2`, and `signature` as 32-char SHA-1 with no user override. Reference STB uses 13-char `sn` and supports user-supplied `sn`/`device_id`/`device_id2`; portals with `enable_device_id_validation=true` expect 64-char SHA-256 or box-issued IDs — [pvr.stalker stb.c](https://raw.githubusercontent.com/kodi-pvr/pvr.stalker/Omega/lib/libstalkerclient/stb.c), [config.ini](https://raw.githubusercontent.com/lloesche/stalker_portal/master/server/config.ini), [Lumora](https://raw.githubusercontent.com/LumoraPlayer/Lumora/main/app/src/main/java/com/lumora/data/remote/stalker/StalkerApiService.kt). **Fix:** Use 13-char `sn`, 64-char SHA-256 `device_id`/`device_id2`/`signature`, and optional user overrides.
- **CONFIRMED** `Stalker.kt:247-304,421-489`: `itv` `get_all_channels` / `get_ordered_list` (`genre`, `fav`, `sortby`, `p`, `total_items`) and `vod` `/media/{id}.mpg` + `series` array match — [vod.class.php](https://raw.githubusercontent.com/lloesche/stalker_portal/master/server/lib/vod.class.php), [pvr.stalker ChannelManager.cpp](https://raw.githubusercontent.com/kodi-pvr/pvr.stalker/Omega/src/stalker/ChannelManager.cpp).
- **MISMATCH** `Stalker.kt:343,498-531`: Always calls `create_link` on every live channel. Infomir's `createLink()` returns `{id, cmd, streamer_id, link_id, load, error}` and ONLY accepts `/ch/\d+` commands; direct URLs (`use_http_tmp_link==0 && use_load_balancing==0`) return `error: "nothing_to_play"` — [itv.class.php](https://raw.githubusercontent.com/lloesche/stalker_portal/master/server/lib/itv.class.php), [player.js](https://raw.githubusercontent.com/lloesche/stalker_portal/master/c/player.js), [pvr.stalker ChannelManager.cpp](https://raw.githubusercontent.com/kodi-pvr/pvr.stalker/Omega/src/stalker/ChannelManager.cpp). **Fix:** Skip `create_link` when both flags are 0 and `address(cmd) != null`, or fall back to `address(cmd)` on `create_link` error.

### Inferences
- `Stalker.kt:117` sends unencoded colons in `Cookie: mac=`; some portals expect URL-encoded `mac`/`timezone` as in [stalkerhek](https://raw.githubusercontent.com/erkexzcx/stalkerhek/master/stalker/stalker.go).

### Gaps
- **UNVERIFIED:** `do_play` does not appear in Infomir's open-source Stalker middleware; behavior on proprietary Ministra/fork builds is unverified.

## 3. M3U Playlists (`Iptv.kt`, `Net.kt`, `Models.kt`)

### Takeaway
Attribute quoting and `tvg-id` fallback keys are valid, but M3U catch-up tags are completely unparsed, pipe/`#KODIPROP` headers lack URL-decoding, and `#EXTGRP:` stickiness diverges from Kodi's rules.

### Cited Findings
- **MISMATCH** `Iptv.kt:40-154`, `Models.kt:113-122`: Ignores M3U `catchup`/`catchup-type`, `catchup-source`, `catchup-days`, `catchup-correction`, `timeshift`, `tvg-rec`. Standard modes (`default`, `append`, `shift`/`timeshift`, `flussonic`/`fs`, `xc`, `vod`) use `{utc}`/`${start}` and `{lutc}`/`${now}` in **UTC Unix seconds**, `{duration}`/`{duration:X}` and `{offset:X}` in **seconds ÷ X**, plus `{Y}{m}{d}{H}{M}{S}` — [pvr.iptvsimple README](https://raw.githubusercontent.com/kodi-pvr/pvr.iptvsimple/Omega/README.md), [FFmpegCatchupStream.cpp](https://raw.githubusercontent.com/xbmc/inputstream.ffmpegdirect/Omega/src/stream/FFmpegCatchupStream.cpp). **Fix:** Parse M3U catch-up attributes and expand standard placeholders in `archiveUrl()`.
- **MISMATCH** `Iptv.kt:96-124`, `Net.kt:256-269`: Does not URL-decode pipe (`|User-Agent=...`) or `#KODIPROP:...stream_headers=` values, and drops non-UA/Referer headers in `stream_headers`. Kodi URL-encodes option values — [pvr.iptvsimple StreamUtils.cpp](https://raw.githubusercontent.com/kodi-pvr/pvr.iptvsimple/Omega/src/iptvsimple/utilities/StreamUtils.cpp), [README](https://raw.githubusercontent.com/kodi-pvr/pvr.iptvsimple/Omega/README.md). **Fix:** URL-decode values containing `%XX` and keep arbitrary `stream_headers` keys.
- **MISMATCH** `Iptv.kt:73,89-94`: Keeps `stickyGroup` active after an `#EXTINF` with `group-title` and fails to split `;`-delimited `#EXTGRP:` groups. Kodi resets `#EXTGRP` on `group-title` and splits on `;` — [PlaylistLoader.cpp](https://raw.githubusercontent.com/kodi-pvr/pvr.iptvsimple/Omega/src/iptvsimple/PlaylistLoader.cpp). **Fix:** Clear `stickyGroup` when `group-title` is set and apply `substringBefore(';')` to `#EXTGRP:`.
- **CONFIRMED** `Iptv.kt:211-284`: Quoted/unquoted `#EXTINF` attributes and `tvg-id`/`channel-id`/`tvg-name` (`_`→space) priority match — [pvr.iptvsimple README](https://raw.githubusercontent.com/kodi-pvr/pvr.iptvsimple/Omega/README.md), [i.mjh.nz Brisbane](https://i.mjh.nz/au/Brisbane/raw-tv.m3u8).

### Inferences
- None.

### Gaps
- **UNVERIFIED:** No primary spec or reference implementation defines `c`, `t`, or `play` catch-up query parameter units on Xtream panels (only `utc`/`lutc` in UTC seconds for `shift`, and `/timeshift/` minutes + wall-clock date for `xc`).

## 4. XMLTV Guides (`Epg.kt`, `EpgExact.kt`, `EpgMatch.kt`, `EpgDatabase.kt`)

### Takeaway
Multiple `<display-name>`, optional `stop`, and `xmltv_ns` parsing conform to the DTD, but named timezones, `<channel>` icon priority, and nested `<star-rating><icon>`/`<credits><image>` elements break parsing.

### Cited Findings
- **MISMATCH** `Epg.kt:778-868`: Rejects DTD-valid named timezone offsets (`"200007281733 BST"`, `UTC`, `GMT`), compact `YYYYMMDDhhmmssZ`, and 10-digit `YYYYMMDDhh` (returns `0L`, dropping programmes); omitting timezone as UTC is CONFIRMED — [XMLTV DTD](https://raw.githubusercontent.com/XMLTV/xmltv/master/xmltv.dtd). **Fix:** Normalize trailing `Z`→`+0000`, add `SimpleDateFormat` patterns with `z` for named zones, and support `yyyyMMddHH`.
- **MISMATCH** `Epg.kt:625`: Overwrites `channelIcon` with the **last** `<icon>` instead of keeping the **first** (multiple `<display-name>` canonical-first order is CONFIRMED) — [XMLTV DTD](https://raw.githubusercontent.com/XMLTV/xmltv/master/xmltv.dtd), [pvr.iptvsimple README](https://raw.githubusercontent.com/kodi-pvr/pvr.iptvsimple/Omega/README.md). **Fix:** Add `&& channelIcon == null`.
- **MISMATCH** `Epg.kt:626,706-709`: Guards `progIcon` only with `!inRating`, so `<star-rating><icon>` and `<credits><actor><image>` overwrite the programme poster; `stop` optionality and `xmltv_ns` 0-based `S.E.P` are CONFIRMED — [XMLTV DTD](https://raw.githubusercontent.com/XMLTV/xmltv/master/xmltv.dtd). **Fix:** Track `inStarRating` and `inCredits` and ignore `<icon>`/`<image>` inside them.

### Inferences
- None.

### Gaps
- None.

## 5. Free Built-in Playlists & EPGs (`FreeTv.kt`, `Epg.kt`, `FreeSources.kt`)

### Takeaway
All 19 built-in `i.mjh.nz` and `epgshare01.online` URLs remain live as of December 2026; `FreeSources.kt` holds torrent/Stremio scrapers rather than M3U playlists.

### Cited Findings
- **CONFIRMED** `FreeTv.kt:21-54`: All 10 `https://i.mjh.nz/au/{all,Sydney,Melbourne,Brisbane,Perth,Adelaide,Darwin,Hobart,Canberra}/raw-tv.m3u8` and `https://i.mjh.nz/nz/raw-tv.m3u8` returned HTTP `200` on 2026-12-13 (modified 2026-12-12) — [i.mjh.nz Brisbane](https://i.mjh.nz/au/Brisbane/raw-tv.m3u8).
- **CONFIRMED** `Epg.kt:395-416`: Both `i.mjh.nz` EPG `.xml.gz` feeds and all 7 `epgshare01.online/epgshare01/epg_ripper_{UK1,IE1,US2,CA2,AU1,NZ1,US_LOCALS1}.xml.gz` feeds returned HTTP `200` on 2026-12-13 — [epgshare01 UK1](https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz).

### Inferences
- None.

### Gaps
- None (`FreeSources.kt` has no IPTV M3U URLs).

## 6. Proxy Identification (`/list.m3u`, `/guide.xml`, Port `8124`)

### Takeaway
No well-known public IPTV proxy defaults to port `8124` or serves the exact pair `/list.m3u` + `/guide.xml`.

### Cited Findings
- **UNVERIFIED** (no match among major tools): Default ports and routes are: xTeVe/Threadfin `:34400` `/m3u/xteve.m3u` `/xmltv/xteve.xml` — [xTeVe docs](https://raw.githubusercontent.com/xteve-project/xTeVe-Documentation/master/en/configuration.md), [Threadfin](https://raw.githubusercontent.com/Threadfin/Threadfin/main/README.md); Dispatcharr `/output/m3u` `/output/epg` — [Dispatcharr](https://raw.githubusercontent.com/Dispatcharr/Dispatcharr/main/apps/output/urls.py); StreamMaster `:7095` — [StreamMaster](https://raw.githubusercontent.com/carlreid/StreamMaster/main/README.md); iptv-proxy `:8080` `/iptv.m3u` — [iptv-proxy](https://raw.githubusercontent.com/pierre-emmanuelJ/iptv-proxy/master/README.md); m3u-stream-merger-proxy `:8080` `/playlist.m3u` `/epg.xml` — [merger](https://raw.githubusercontent.com/sonroyaalmerol/m3u-stream-merger-proxy/main/README.md); Cabernet `:6077` `/channels.m3u` — [Cabernet](https://raw.githubusercontent.com/cabernetwork/cabernet/master/README.md); Tunarr `:8000` — [Tunarr](https://raw.githubusercontent.com/chrisbenincasa/tunarr/main/README.md); tuliprox `:8901` — [tuliprox](https://raw.githubusercontent.com/euzu/tuliprox/develop/README.md); stalkerhek `/iptv` — [stalkerhek](https://raw.githubusercontent.com/erkexzcx/stalkerhek/master/hls/hls.go).

### Inferences
- AUSSIE's own `DebugSeed.kt:14` uses `http://10.0.2.2:8123/list.m3u` and `RealChannelTest.kt:106` uses `guide.xml`, suggesting port `8124` + `/list.m3u` + `/guide.xml` is likely a custom/local test or private proxy rather than a mainstream tool default.

### Gaps
- **UNVERIFIED:** No public documentation links port `8124` with `/list.m3u` and `/guide.xml`.
