# Release notes — build 80 (draft)

Draft for the uncommitted work as of 17 Dec 2026: 218 files changed,
+24,399/−8,758 against `d7d7e1d`. Every claim traces to added strings in
`strings.xml`, new or rewritten files, or the tests described in
[docs/testing.md](docs/testing.md).

## Playback

- Audio & subtitle sync panel: adjust timing live during playback —
  subtitles ±250 ms, audio ±50 ms, with resets. The offset persists per
  video, so resume keeps the correction.
- A-B loop: mark a start and end point and loop the span; the end mark is
  validated to come after the start.
- Sleep timer: set minutes, the player closes when it ends so the TV can
  sleep, with a countdown while it runs.
- Chapters read from track metadata are normalized into the seek row.
- Picture-fit control for the video.
- Reworked skip controls and player rows.

## External players

- Hand playback to VLC, Vimu, MX Player or Just Player. Each player gets
  the intent extras it actually understands (VLC's `position`, Vimu/MX/Just
  `startfrom`/`forcename`, MX `headers`), and the result intent is parsed
  back into stop position and completion state so watch-state stays right
  after an external session.

## Live TV & guide

- EPG overrides: point individual channels at a different EPG source.
- Guide, live and broadcast screens reworked, with new EPG decode and
  commit paths covered by tests.
- Channel hygiene improvements with market handling.
- Stalker portals now re-authenticate once when the portal drops the token.
- Live pipeline scheduling hardened: single-flight lanes, rerun gates,
  backoff and refresh scheduling.

## Movies & TV

- Inbound watch-state sync from Trakt and Simkl: watched movies and shows
  (with Trakt's post-July-2026 pagination and `extended=progress`
  handling) and playback positions merge into local progress without
  overwriting newer local state. Inbound only — nothing is pushed out.
  A 5-minute cooldown spaces the syncs.
- Collections wall row with a mosaic size cap and a toggle-off.
- Stream resolution reworked: single-pass redirect pre-resolution with
  `Content-Range` size checks, provider error-clip detection, season-pack
  guards, format badges, and keyless Apple iTunes trailers.
- The saved Stremio addon manifest is reused as the stream template in the
  stream finder.

## Sports

- Spoiler mode: one switch hides scores across the scorebug, home cards,
  results and play-by-play. Hidden cells keep their size and show a
  placeholder, so layouts don't shift.
- Sports screens expanded: league pages with stats sections, live
  sections, start times and last-updated stamps; richer scorebug and home
  score cards.
- Broadcast-network matching maps sports networks onto IPTV channels.

## Home & look

- New Home content: kickers, spotlight, facts and sports rows.
- New splash/banner look. The seasonal and holiday backdrop rotation, the
  photo-art screensaver feed and the theme schedule were removed; the app
  draws one fixed look.
- Inter (variable) and Barlow Semi Condensed replace Anton, Bebas Neue and
  Bitter. Glass surfaces were simplified.
- The forced landscape orientation lock is gone (`resizeableActivity`).

## Phone & web

- The phone pages (remote and setup) are rebuilt on a shared web UI kit:
  one fixed palette as CSS variables, shared fonts, HTML escaping, and the
  POST vetting both servers share. QR + PIN pairing, no phone app.

## Weather

- Rain radar on the weather screen alongside the Open-Meteo conditions and
  7-day forecast.

## Options & accounts

- Options rebuilt as data-driven fields and pairs, with new sections:
  Trakt, Simkl, Stalker, guide & EPG matching, channels, streams, backup &
  restore, import, phone setup, and updates.
- Update check: GitHub releases (EDGEL00P/Aussie), or a custom
  `update.json` address; surfaces "ready to install" in Options.
- Network speed test: measures multi-stream download throughput on the TV.
- Crash notes: the root cause of uncaught crashes is captured into private
  prefs with URLs and secrets redacted, readable in Options > About.
- Backup & restore that never carries secrets.

## Removed

- Seasonal/holiday backdrops and the photo-art pipeline
  (`bg_*.jpg`, `art_photos.tsv`, `PhotoArt.java`).
- Projectivy/Sofadrop wallpaper-provider integration (AIDL, binding and
  manifest intent).
- The Features.md, MOOD.md and older audit documents.
- The Anton, Bebas Neue and Bitter fonts and their licences.

## Localization & tests

- French and German strings held at full parity with base English (787
  keys each, enforced by `GlassAndLocaleTest`).
- 19 new test classes, including tracker-sync pagination and merge guards,
  player controls, both web servers, the collections wall, the spoiler
  mask, rerun gates, A/V sync, EPG commit, and secrets redaction.
  [docs/testing.md](docs/testing.md) has the full map.
