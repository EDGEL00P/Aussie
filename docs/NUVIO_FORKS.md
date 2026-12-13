# Nuvio forks — what is worth taking for AUSSIE

Checked 2026-12-09. Upstream is `NuvioMedia/NuvioTV` (795 forks, default
branch `dev`). All listed forks are GPL-3.0: use them as a reference, do not
copy code into AUSSIE unless the project accepts the GPL.

## The useful forks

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

## Rules worth adopting, in order

### 1. Reuse a resolved link, with a real expiry check (Arc)

`core/debrid/ResolvedLinkStore.kt` keeps the last direct URL per media key:

- fresh for 15 min, never older than 6 h, at most 200 entries;
- older than 15 min: probe with `Range: bytes=0-0`, 1.5 s timeout, accept
  200/206, else drop it;
- key is the same identity used for resume; "Reuse last link" is a setting.

AUSSIE re-resolves on every resume and does not re-resolve when a CDN link
expires. This store plus a player-error retry covers both.

### 2. Fail over to the next ranked source (Reshaped, Arc)

Both forks keep the ranked list and move to the next entry when playback
fails. Our `playCatalog` picks one source and forgets the rest. `PlayRequest`
already has `fallbackUrl`; a queue of candidates per request is the natural
fit.

### 3. Stricter file pick (Arc)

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

### 4. All debrid accounts at once (Arc)

Arc tries Real-Debrid, AllDebrid, TorBox and Premiumize together and moves an
uncached pick to the next service. AUSSIE picks RD when both keys exist and
never tries TB. A per-request provider chain (RD → TB, or all configured)
would use the second key that users already paid for.

### 5. Live TV channel hygiene (NuvioPlusIPTV)

The fork's Live TV layer has:

- a channel-name editor that strips `USA:`, `HD`, `FHD`, `24/7` and similar
  (including `USA ESPN` when the playlist repeats it);
- grouping of duplicate channels (same channel at several qualities), with a
  picker to choose the copy;
- adaptive live buffer (20 s cushion by playing slightly slower) and
  auto-reconnect after a frozen stream.

Our `IptvRepository` keeps every copy and every raw name. Dedupe + name
cleanup is local, testable and does not need new APIs.

### 6. Bound source fan-out (Lite)

Lite caps addon queries at 3 on low-RAM devices and 8 elsewhere. Our
`streamsForQuery` starts one coroutine per addon, per RSS feed and per index
(about 10–12 at once), plus Prowlarr. A semaphore of 4–6 costs nothing and
protects the Shield during a search.

### 7. TVDB episode order, with a key (ReSeq)

ReSeq uses TheTVDB v4 per profile: login with the key, list available orders
(default/aired, DVD, absolute, alternate), and the chosen S/E is the number
sent to addons. Tracking is mapped separately by episode identity.

We store `tvdbKey` and show it in Options, but no code calls TVDB. Anime and
DVD-ordered shows are where this matters. This is a feature, not a bug fix.

### 8. YouTube engine (Nuvio One)

Nuvio One vendors MediaServiceCore (the SmartTube engine) and plays through a
small loopback server so ExoPlayer gets a DASH manifest. Our NewPipe extractor
is fragile. This is a large swap; treat it as a separate project.

### 9. Launcher-side rows (NuvioPlusIPTV / Nuvio One)

Both expose Live Now, favourite channels and recently watched rows to the
system launcher (Google TV / Projectivy) with wide, tall or square cards.
AUSSIE is the launcher itself, so this matters only if the app also wants
preview channels on the stock launcher.

## What not to take

- TorrServer / in-process P2P engines: we already resolve through debrid.
- Watch party, profiles, cloud sync, VPN: outside AUSSIE's scope.
- Plex/Jellyfin/Emby servers: no library server on this device.
- A second player engine (MPV): Media3 already handles the Shield's formats.

## Sources

- Fork API data and file trees: `api.github.com/repos/...`
- Arc file selection: `app/src/main/java/com/nuvio/tv/core/debrid/DebridFileSelection.kt`
- Arc link cache: `app/src/main/java/com/nuvio/tv/core/debrid/ResolvedLinkStore.kt`
- ReSeq README: TVDB order and tracking behaviour
- NuvioPlusIPTV README: Live TV, channel management, adaptive buffer
- Nuvio One README: MediaServiceCore loopback, baseline profile
