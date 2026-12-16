# Product decisions

The standing decisions taken with the product owner during the architecture review of December
2026. They are principles, not a feature inventory: the code is the truth of what is implemented,
and `ARCHITECTURE.md` describes how it is built. When new work touches one of these areas, the
decision below is the default until the owner changes it.

## Launcher core

- AUSSIE is an exclusive full-replacement SHIELD launcher; the stock launcher stays disabled.
- One fixed dark theme; there is no theme preference to maintain.
- Wake only for playback: the Activity holds no blanket keep-screen-on flag; the Daydream service
  and the system handle idle.
- Navigation stays hand-written (`Tab` + `when`, no Navigation libraries) and dependency-free.

## Profiles, storage and secrets

- Single-household scope: no profile switcher; profile plumbing stays dormant, not retired.
- Everything is device-wide except Live favourites, zap history and reminders (per-profile).
- Four stores with fixed ownership: `SettingsStore` (settings), `CatalogDb`/`epg.db` (structured
  data), `CatalogCache`/files (rebuildable caches), `SecurePrefs` (secrets). No new storage tech.
- Secrets migrate to `SecurePrefs`; a URL that carries a credential is a secret.
- Backups never carry secrets and stay safe in a public folder; a backup that omits a key must
  never blank the local value.

## Live TV, EPG and reminders

- epg.db keys sources by the SHA-256 of the source URL: the Xtream guide URL
  (username and password in the query) is never stored in plaintext.

- Channel hygiene defaults to AU/NZ-first; extra markets are explicit opt-ins; filtering never
  silently drops channels without a visible count.
- EPG time correction stays a simple global offset plus normal XMLTV parsing; no auto-DST engine.
- Guide matching stays deterministic (`EpgExact` + manual relink); no fuzzy or AI matching layer.
- Catch-up is provider URL templating only; no local or cloud DVR.
- Reminders use `AlarmManager` when backgrounded and an in-app banner when active; they stay
  per-profile; no third-party push.

## On demand and trackers

- The viewer's own IPTV VOD and TMDB shelves are the primary catalogue; extra third-party feeds
  stay optional and non-default.
- TMDB is the canonical metadata source; keyless enrichments (IMDb ratings, Apple trailers) stay
  lightweight; everything else is opt-in and must never block browse or play.
- One canonical media-key scheme and one owner for progress.
- Trakt and Simkl are optional, off by default: inbound sync and scrobbling only when enabled.
  Nothing may claim an outbound sync that is not wired.

## Sources, debrid and playback

- 2026-12-17: this cycle's direct edits to `PlayerMedia3.kt` and
  `MediaSessionBridge.kt` (minimized-player park/take lifecycle, per-session
  `AvSync`, scrub steps, intro DB, sleep timer) were approved by the user in
  session; the ask-first playback boundary is satisfied.

- Keep the configured scraper/debrid path primary; free and public sources stay secondary and must
  never block or slow the configured path.
- One resolve path. `PlaybackResolver` is retired and `StreamResolver` is the single resolve step.
  Never embed a provider API key in a stored or playback URL.
- Media3/ExoPlayer on the shared `Http.kt` stack is the only engine; keep the SHIELD buffer
  policy, the MKV SeekHead patch, AFR and optional HDMI passthrough. A/V and subtitle delay
  ownership is per player session (`AvSync`), never static or global.
- Skip segments are best-effort, opt-in, non-blocking; playback starts regardless of lookup
  success. One toggle (the skip setting) gates every provider lookup; manual ranges stay
  the viewer's own entries. Up Next stays local behaviour.
- Embedded subtitles only; no OpenSubtitles or subtitle accounts. Dialogue subtitles stay
  off unless the viewer opted in or Android's system captions are on (an accessibility
  setting must reach the player); forced-translation subs stay honoured. A pasted
  subtitle URL is a manual act, not an account. Chapters are read from track `Chapter`
  metadata, so they do not depend on subtitle selection. External handoff (VLC, Vimu,
  MX, Just Player) stays as-is.

## YouTube

- Built-in browse and play for signed-in or local feed use; no third-party YouTube services or
  cloud proxies. The PO-token server stays an advanced, user-configured escape hatch.
- Device-code sign-in with the encrypted refresh token; failures degrade to a retry state, never
  a token wipe.
- The external YouTube app remains the fallback when extraction fails.

## Home, sports, weather and search

- Home shows only local and configured-source content: pinned apps, continue watching, live
  now/next, favourites, reminders, sports, and configured on-demand shelves. No promotional cards.
- The sports hub runs on the configured ESPN feeds with the live scorebug; no new providers, and
  the analyst output stays local and informational. Scorebug polling stays bounded (~30 s) and
  only while relevant.
- Weather stays keyless (Open-Meteo, RainViewer); location coordinates are sensitive and never
  exported in a backup.
- Universal search is local-first; the optional LLM/web-grounded answer is opt-in, default off,
  and must never delay normal results.
