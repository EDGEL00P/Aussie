# AUSSIE — Feature Inventory & Architecture Review Tracker

> **Scope:** Senior product design and software architecture review of the AUSSIE Android TV launcher, derived directly from the repository (`app/src/main/java/com/aussie/tv/`, `app/build.gradle.kts`, and `docs/`). Visual styling, layout/menu arrangement, and keybinding/hotkey ergonomics are intentionally excluded.
>
> **Status Legend:** `Pending` | `In Review` | `Resolved`
>
> **Decision Hygiene:** Every block separates **Approved Decisions** (explicitly confirmed by the product owner) from **Unresolved Recommendations** (proposed improvements not yet approved or deferred) and **Cross-System Impacts** (downstream effects on other blocks).

---

## Review Roadmap

| Block | Domain | Status |
|---|---|---|
| **Block 1** | Launcher Core, Navigation Architecture & OS Integration | Resolved |
| **Block 2** | Profiles, Storage, Secrets, Settings & Companion Tools | Resolved |
| **Block 3** | Live TV, IPTV, EPG, Catch-Up, Reminders & Multiview | Resolved |
| **Block 4** | On-Demand Catalogs, Metadata, Collections & Trackers | Resolved |
| **Block 5** | Source Discovery, Debrid Resolution & Playback Pipeline | Resolved |
| **Block 6** | YouTube Integration | Resolved |
| **Block 7** | Home Aggregation, Sports Hub, Weather & Universal Search / AI | Resolved |

---

## Block 1 — Launcher Core, Navigation Architecture & OS Integration
**Status:** `Resolved`

### Feature Inventory
1. **Home Role, Boot Recovery & Self-Update** (`MainActivity.kt`, `BootReceiver.kt`, `data/HomeRole.kt`, `data/AppUpdate.kt`, `data/SelfUpdate.kt`)
   - `singleTask` HOME Activity; requests `RoleManager.ROLE_HOME` once per `versionCode`; `BootReceiver` re-launches HOME after boot or `MY_PACKAGE_REPLACED`, re-arms reminder alarms, and attempts to re-enable `AussieKeyService` if `WRITE_SECURE_SETTINGS` was granted.
   - Built-in OTA updater checks GitHub Releases or a custom `update.json`, verifies SHA-256 and signing certificate, and triggers FileProvider APK install.
2. **App Shell, State Ownership & Navigation Model** (`ui/Root.kt`, `ui/Chrome.kt`, `data/AppState.kt`, `data/Reminders.kt#AppSignals`)
   - Single `AppState` (1,892 lines, 62 Compose states, 66 loaders/actions) owns most app data, supplemented by `SettingsStore` (`StateFlow<Prefs>`), screen-instantiated `PlaybackStore`/`OnDemandStore`, and one `OnDemandViewModel` for Paging 3.
   - `AppRoot` manages navigation via `Tab` enum + `AppsPane` (Apps / Weather) + 14 `remember` booleans/seeds and 9 composition-ordered `BackHandler`s; deep links route through `AppSignals`.
3. **Installed Apps Shelf, Folders & Recents Switcher** (`data/Apps.kt`, `data/AppShelf.kt`, `data/RecentApps.kt`, `ui/AppsScreen.kt`, `ui/RecentsDialog.kt`)
   - Discovers Leanback + standard apps, live updates via `LauncherApps.Callback`, pin/folders/rename/hide; Recents uses `UsageStatsManager` and exposes `killBackgroundProcesses` (current behavior is effectively misleading on non-privileged Android 11+).
4. **Global Remote Key Remapping** (`service/AussieKeyService.kt`, `data/RemoteRemapStore.kt`, `ui/RemoteMapperDialog.kt`)
   - Opt-in `AccessibilityService` with gamepad pass-through, protected keys, tap/double/hold mapping, app launch or `MainActivity` command dispatch, and post-update re-enable repair path.
5. **Android TV Watch Next Integration** (`data/WatchNextPublisher.kt`, `MainActivity.kt`, `ui/Root.kt`)
   - Publishes in-progress VOD to Android TV `WatchNextPrograms` with `aussie://play?key=...` deep links.
6. **Screensaver / Ambient Mode & Power Lifecycle** (`screensaver/AussieDreamService.kt`, `ui/ScreensaverOverlay.kt`, `data/SofaBackdrop.kt`, `MainActivity.kt`)
   - `DreamService` view-based backdrop (photos/video + clock/weather + now-playing + drift) and in-app overlay/manual trigger; `SofaBackdrop` via Projectivy provider; `MainActivity` currently sets `FLAG_KEEP_SCREEN_ON` unconditionally.

### Approved Decisions (from user “ok” to Block 1 recommendations)
1. **Power & screensaver lifecycle (Q1):** Remove `FLAG_KEEP_SCREEN_ON` from `MainActivity` (wake only during active media playback). Rely on native Android TV Daydream (`AussieDreamService`) + SHIELD sleep; no duplicate in-app idle timer/setting in this scope. **Also required:** fix `AussieDreamService` video/backdrop networking to use `Http.kt` (and Secure DNS behaviour consistent with app policy) and use a shared `SettingsStore` source of truth (avoid unsynced instance drift).
2. **State & navigation refactor depth (Q2):** Commit to decomposing `AppState` into cohesive domain coordinators under a thin `AppContainer` (e.g. `LiveState`, `OnDemandState`, `TubeState`, `SportsState`, `PlaybackCoordinator`, `LauncherState`) while retiring the single-purpose `OnDemandViewModel`, eliminating duplicate `PlaybackStore`/`OnDemandStore` screen instantiations, and moving `AppShelf` mutation off ad-hoc direct UI writes where feasible. Replace `Root.kt`’s 14 loose flags + 9 implicit `BackHandler` layers with a single typed `Destination`/`OverlayStack` router (pure Kotlin, no DI/Navigation Compose). Keep zero-DI and hand-written navigation ethos.
3. **Weather & Recents boundaries (Q3):** (a) Detach Weather from `AppsPane` into a standalone destination opened from the header/Home weather affordance (and Search/Remap as appropriate), keeping `Apps` for installed apps/folders only. (b) Replace `RecentApps.killBackgroundProcesses` with an “App Info” system settings jump (honest switcher; no implied process killing).
4. **Watch Next & launcher target (Q4):** Treat AUSSIE as an **exclusive full-replacement SHIELD launcher** (stock launcher disabled). **Decision:** retire `WatchNextPublisher` (remove publisher code path, related prefs/toggles, and deep-link handling tied to Watch Next) rather than keep a dead write path.
5. **Remote remapper scope (Q5):** Extend `AussieKeyService`/`RemoteRemapStore` command contract beyond app/tab/overlay shortcuts to include contextual actions (e.g. Last Channel, Switch Profile, Play/Pause) implemented via the unified typed router/command bus; gamepad pass-through and protected-key rules remain unchanged.

### Unresolved Recommendations
- None for Block 1 (all listed recommendations accepted as above). Any follow-on design details (exact coordinator names, router API shape) are implementation choices to be decided during refactor, not product decisions pending owner approval.

### Cross-System Impacts
- **Block 2 (Profiles/Storage/Settings/Companion):** Removing Watch Next retires `aussie_watch_next` usage and related `Prefs.watchNext`; backup/restore (`BackupStore`) currently omits AppShelf/OnDemand/Playback/TubeSubs and must be revisited alongside profile-scoped vs global data decisions and any new router/state persistence needs. `SettingsStore` multi-instance sync concerns remain relevant if screensaver/shared state access patterns change.
- **Block 3 (Live/EPG/Reminders/Multiview):** Typed router must model overlay/player interactions (Guide over video, reminder banner/tune flows) and support contextual remap commands (Last Channel, play/pause) without breaking `RootKeyGate`/focus recovery; power-lifecycle change means playback/Multiview are the only wake-lock owners going forward.
- **Block 4–5 (On-Demand/Catalogs, Playback, Debrid):** `AppState` decomposition and store-instance dedup (`PlaybackStore`/`OnDemandStore`) directly affect resume/progress, detail routing (`finderSeed`/`tmdbSeed`/`shelfSeed`), and StreamFinder→router flows; Watch Next removal eliminates one publisher of in-progress progress signals but does not change internal resume semantics.
- **Block 6 (YouTube):** `TubeState` coordinator extraction and router-driven page stack handling; Weather moved out of `AppsPane` must not break `SearchAction.OpenTab("weather")` behavior (replace with typed destination).
- **Block 7 (Home/Sports/Weather/Search/AI):** Weather becomes a first-class destination (affects Home entry points, header affordance, Search deep links). Home “Add playlist / Need Debrid” affordances must route to typed Settings destinations (not Settings root). `AppSignals` routing and deep-link semantics should be absorbed into the typed router/command layer where practical to reduce stringly entry points.

---

## Block 2 — Profiles, Storage, Secrets, Settings & Companion Tools
**Status:** `Resolved`

### Feature Inventory
1. **Multi-Viewer Profiles & LAN Profile Sync** (`data/Profiles.kt`, `data/RemoteServer.kt`) — Per-profile IPTV favourites, zap history, and reminders; JSON bundle export/import and LAN pull over `RemoteServer`. (On-Demand progress/saved items, YouTube subscriptions, and App Shelf remain global.)
2. **Persistence & Caching Layer** (`data/CatalogDb.kt`, `data/CatalogCache.kt`, `data/StoreMigrations.kt`, `data/PlaybackStore.kt`, `data/ResolvedLinks.kt`, 17 `SharedPreferences` files, `epg.db`, `filesDir/imdb_ratings.bin`) — Mixed storage with unused DataStore dependency and mostly dead/write-only `CatalogDb` tables.
3. **Secrets & Credential Security** (`data/SettingsStore.kt`, `data/SecurePrefs.kt`, `data/CrashNote.kt`) — Keystore AES-256-GCM encryption applied only to YouTube refresh token; all other keys/passwords/tokens live in plaintext `"aussie"` SharedPreferences.
4. **Settings Surface & Configuration Taxonomy** (`data/SettingsStore.kt` ~65 `Prefs` fields, `ui/OptionsScreen.kt`) — 8 settings sections, 7-way schema duplication across stores/import/setup, dead keys (`tvdbKey`, `fanartKey`), and opt-in defaults (`scrobbleEnabled = false`).
5. **Phone Companion Web Servers** (`data/SetupServer.kt`, `data/RemoteServer.kt`, `data/RemoteHub.kt`, `data/WebTheme.kt`, `ui/SetupScreen.kt`) — Two separate NanoHTTPD servers (ports 8765 and 8766) with asymmetric security, different lifecycles (composable-scoped vs activity-scoped), and a duplicated 12-theme CSS engine.
6. **Backup/Restore, Drop-File Config & Diagnostics** (`data/BackupStore.kt`, `data/ConfigImport.kt`, `data/ConfigWatch.kt`, `data/ServiceDiscovery.kt`, `data/SpeedTest.kt`, `data/AccountCheck.kt`) — Partial backup (excludes AppShelf, RemoteRemap, OnDemand, Playback, TubeSubs), startup `aussie-config.json` import, `/24` LAN port scanner, Cloudflare speed test, and account health probes.

### Approved Decisions (user accepted recommended defaults)
1. **Profiles (Q1, defer):** No user-visible profile switcher in this phase. Keep existing profile plumbing dormant and documented as deferred; do not expand profile UX/scope now. **Do not** retire profile storage without a migration plan. *(Rationale: single-household SHIELD launcher; switcher/PIN/scoping adds risk without confirmed need.)*
2. **Profile data boundary (Q2):** Current/accepted boundary is device-wide for everything except Live favourites, zap last/previous, and reminders (per-profile today). Debrid/RealDebrid/provider credentials, playlists/Xtream/Stalker/M3U/EPG, app shelf/folders, YouTube subs/auth, playback/resume/progress, general settings, and companion pairing remain device-wide unless a future approved profile feature explicitly re-scopes them with migration.
3. **Persistence consolidation (Q3, A):** Keep the 4-store split but formalize ownership and migration rules; no new storage tech. Ownership target: `SettingsStore` (SharedPreferences `"aussie"`) = small settings/state; `CatalogDb`/`epg.db` (SQLite) = structured catalog/EPG data; `CatalogCache`/files = large rebuildable caches; `SecurePrefs` = secrets. DataStore remains only if a concrete migration marker use is justified; otherwise treat as unused-dependency cleanup candidate.
4. **Secrets migration scope (Q4):** Migrate all credential/API-key/token/password/MAC-bearing values currently classified as secrets (`ConfigImport.SECRET_KEYS`, plus any audit additions) to encrypted storage (`SecurePrefs`/Keystore-backed) with read-through migration and safe fallback behavior modeled on `TubeSession` (no false sign-out/loss on decrypt failure; clear invalid secret only where safe). Non-secret prefs remain plain. Credential-bearing URLs/tokens (M3U/Xtream/Stalker/EPG/update/scraper/Prowlarr/LLM endpoints as applicable) are treated as secrets.
5. **Backup/restore secret policy (Q5):** Backups remain secret-free and public-download safe (`Download/AUSSIE`, `includeSecrets=false` semantics). No encrypted-secret export or secret-toggle in this phase. Restore/import must never blank existing local secrets when a backup omits them; missing-secret fields mean “keep local value.” Backups remain the portability mechanism for settings/profiles only (not a full device-state clone).
6. **Preference schema hygiene (Q6):** Run a one-time schema audit before implementation changes that touch prefs. Deliverable: dead/duplicate-key inventory, canonical owner for each duplicated concept, and migration/retirement notes. Remove only keys proven unused with safe no-op migration; do not rename active keys without an explicit migration path. Candidate duplicates/dead keys from prior map (e.g. `dnsProvider`, `recentSearches`, `iptvGuideUrl` duplication, `tvdbKey`/`fanartKey` dead-path candidates) must be confirmed by code evidence during audit.
7. **Companion/phone-server scope & posture (Q7/Q8, A+B hardening boundary):** Keep companion LAN-only with no cloud dependency. Scope is hardening only: clear lifecycle ownership, consistent auth/PIN/rate-limit behavior, honest backup/restore messaging, and concrete bug fixes. No new companion features. Cleartext HTTP remains for compatibility, but servers run only when explicitly opened/enabled by the user; no background always-on exposure added. Gate or explicitly justify `ServiceDiscovery`/NSD exposure (default: off/explicit opt-in only if retained). UI/docs must state “trusted LAN only.”

### Unresolved Recommendations
- Exact encrypted-store API shape (single `SecurePrefs` blob map vs per-key entries) and migration sequencing are implementation details to settle during Block 2 execution; must preserve current `TubeSession` behavior.
- Backup coverage gap (AppShelf, RemoteRemap, OnDemand, Playback/Resume, TubeSubs excluded) is confirmed but not yet approved for expansion; decide per data-class in a later implementation pass with size/privacy trade-offs.
- `ServiceDiscovery` retention vs removal remains an implementation choice after audit confirms actual callers/UX value; default bias is remove or gate behind explicit opt-in.

### Cross-System Impacts
- **Block 1:** Router/state refactor must route Settings/Weather/Companion entry points via typed destinations (no Settings-root deep-link hacks). Watch Next retirement means backup/schema audit should confirm `watchNext`/related keys are removed or ignored safely.
- **Block 3:** Profile boundary keeps Live favourites/zap/reminders per-profile; any reminder/alarm persistence must respect active profile identity and backup/restore merge rules.
- **Block 4:** Playback/OnDemand resume stores remain device-wide and currently outside backup; store dedup (Block 1) must define canonical ownership before any persistence consolidation.
- **Block 5:** Secret migration touches provider/Debrid/Prowlarr/scraper credentials and credential URLs used by resolver/scraper flows; no logging of URLs/tokens and no behavior change to playback resolution beyond secure read/write path.
- **Block 6:** `TubeSession` encrypted-token path is the reference migration pattern; do not regress sign-in restore/failure handling.
- **Block 7:** Weather location/coords remain treated as sensitive in backup/export (`lat/lon/auto*` already in `SECRET_KEYS`); Weather destination move (Block 1) does not change secret/storage policy.

---

## Block 3 — Live TV, IPTV, EPG, Catch-Up, Reminders & Multiview
**Status:** `Resolved`

### Feature Inventory
1. **IPTV Provider Ingestion & Keyless Fallback** (`data/Iptv.kt`, `data/Stalker.kt`, `data/FreeTv.kt`) — Streaming M3U, split Xtream v2 (live vs catalog), Stalker/Ministra portal crawling + deferred `stk:` link resolution, and keyless AU/NZ FTA fallback via `i.mjh.nz`.
2. **Channel Hygiene & Market Filtering** (`data/ChannelHygiene.kt`, `data/GroupName.kt`) — Hardcoded English-market filter (`us/uk/ca/au/nz/ie`), tag/quality normalization, variant deduplication.
3. **EPG Ingestion, Storage & Matching** (`data/Epg.kt`, `data/EpgDatabase.kt`, `data/EpgExact.kt`, `data/EpgMatch.kt`, `ui/GuideView.kt`) — Streaming XMLTV + 9 free gap-fill guides, Xtream short-EPG fallback, SQLite WAL `epg.db`, deterministic `EpgExact` matcher (~600 L dead fuzzy matcher in `EpgMatch`), manual channel relink, global DST offset, and custom channel logo overrides.
4. **Live Preview, Zapping, Favourites & Catch-Up** (`ui/LiveScreen.kt`, `ui/LivePreview.kt`, `data/Models.kt`) — Muted focus-dwell preview (`Monitors`), last-channel / previous-channel zapping, favourites, Kodi catch-up/timeshift URL templating (no local DVR).
5. **Programme Reminders** (`data/Reminders.kt`, `ui/ReminderBanner.kt`, `ui/Root.kt`) — `AlarmManager` notifications when backgrounded + 15 s foreground polling banner when AUSSIE is active.
6. **Multiview Wall & Connection Governance** (`ui/MultiviewScreen.kt`, `data/SettingsStore.kt#streamLimit`) — 2–4 simultaneous live streams gated by provider connection count or user `streamLimit`.

### Approved Decisions (user: defaults, AUSSIE-specific / no third-party bloat)
1. **Channel market scope (Q1, AUSSIE build):** Default channel hygiene to **AU/NZ-first** (this box’s actual market). Replace the broad hardcoded English-market allowlist with a simple configurable allowlist whose default is AU+NZ only; optional extra markets (UK/US/CA/IE) are explicit opt-ins, not defaults. Never silently drop channels: when filtering applies, expose a visible filtered/hidden count or setting.
2. **EPG time model (Q2):** Keep the existing simple global `epgOffsetHours` correction (as in `Epg.kt`) plus normal XMLTV offset parsing. No auto-DST, no per-channel timezone engine, no third-party time service. Only add a per-source override later if real AU/NZ/provider mismatch is proven.
3. **EPG matching cleanup (Q3):** Retire the dead `EpgMatch` fuzzy matcher after confirming zero runtime callers; keep deterministic `EpgExact` + manual channel relink + custom logo overrides. No fuzzy/AI matching layer.
4. **Catch-up (Q4):** Keep provider-dependent catch-up/timeshift URL templating only (Xtream/Stalker/Kodi-style where the source supports it). No local DVR/recording, no background recording scheduler, no cloud DVR. UI should show catch-up only when the channel/programme actually supports it.
5. **Reminders (Q5):** Keep the existing dual mechanism: `AlarmManager` for backgrounded reminders and in-app banner when AUSSIE is active. Keep reminders profile-scoped (`Profiles.activeId` / per-profile store). No third-party push/notification service. Future router refactor (Block 1) should route reminder tune actions through the typed command/router path without changing reminder semantics.
6. **Multiview (Q6):** Keep Multiview small and SHIELD-safe: hard cap 2–4 streams, default practical limit aligned with provider/user `streamLimit`, enforce `min(provider limit, user streamLimit)`. When blocked, show a plain reason (provider limit / user limit). No 5+ wall, no cloud mixing/service.
7. **Provider/fallback boundaries (Q7):** Keep only the sources this build actually uses: user-configured M3U/Xtream/Stalker and the keyless AU/NZ FTA fallback (`i.mjh.nz`) as a fallback. Stalker deferred `stk:` resolution stays only for configured Stalker portals. Do not silently merge fallback AU/NZ channels into paid/provider results as duplicates; label/fence fallback sources clearly and keep failure states explicit.

### Unresolved Recommendations
- Confirm actual runtime callers of `EpgMatch` before deletion (audit gate; do not delete blindly).
- Confirm where Multiview limit is enforced (UI only vs player/store) and make enforcement single-source if split.
- Decide whether AU/NZ-only default filter needs a one-time migration notice for existing users with non-AU/NZ playlists (implementation detail).

### Cross-System Impacts
- **Block 1:** Reminder tune/banner actions and Multiview entry/exit must map to typed `Destination`/overlay/command router; no new `BackHandler` layers.
- **Block 2:** Reminders remain per-profile and included in backup/profile bundle semantics as already designed; market/EPG filter settings are normal settings (backupable, non-secret).
- **Block 4/5:** No direct catalog/resolver changes; catch-up remains a live-source URL concern, not a debrid/catalog concern.
- **Block 7:** Sports/live-channel matching should respect the AU/NZ-first channel hygiene decision to avoid noisy non-local matches.

---

## Block 4 — On-Demand Catalogs, Metadata, Collections & Trackers
**Status:** `Resolved`

### Feature Inventory
1. **Catalog & Collection Engines** (`data/TmdbShelves.kt`, `data/OdCollections.kt`, `data/Collections.kt`, `data/Catalog.kt`, `data/FreeCatalog.kt`, `data/OnDemand.kt`, `data/ShelfPaging.kt`, `data/ShelfRemoteMediator.kt`, `ui/OnDemandViewModel.kt`, `ui/CinemaScreen.kt`, `ui/OnDemandHome.kt`) — Overlapping shelf/collection models combining TMDB, Cinemeta, MDBList, Stremio catalogs, YTS free movies, and IPTV VOD/series; Paging 3 grid with dead `ShelfRemoteMediator`.
2. **Metadata Enrichment, Ratings & People** (`data/Metadata.kt`, `data/TmdbPeople.kt`, `data/Integrations.kt`, `data/MediaHubUtils.kt#AppleTrailers`, `ui/ActorDetail.kt`) — TMDB v3/v4 enrichment, cast/crew + Wikidata awards, weekly binary IMDb ratings dataset, optional TOP Posters/RPDB rating posters and MDBList charts, keyless Apple trailers.
3. **Media Identity Keys & Watch Progress** (`data/PlaybackStore.kt`, `data/OnDemand.kt#OnDemandStore`, `data/PlaybackMeta.kt`) — Fragmented key schemes (`tm:`, `tmdb:`, `imdb:`), duplicate store instances synced via static version ticks, and disabled cloud-library browse surface.
4. **Tracker Integration & Sync** (`data/Trakt*.kt`, `data/Simkl.kt`, `data/TrackerSync.kt`) — Device-code OAuth with locked token refresh, inbound watched/pause sync, player scrobbling, and unwired outbound manual watched sync.

### Approved Decisions (user: defaults, AUSSIE-specific / no third-party bloat)
1. **Catalog source priority (this build):** Primary on-demand sources are the user’s own configured IPTV/Xtream VOD+Series and TMDB metadata/catalog shelves (user key). Keep existing local progress/continue-watching. Treat extra third-party catalog layers (Cinemeta/Stremio catalog feeds/MDBList catalog feeds/YTS/free-catalog feeds) as optional/non-default integrations: keep only where already wired and useful, do not expand them, and prefer disabling/hiding unconfigured sources over noisy mixed-source shelves.
2. **Metadata/enrichment scope:** TMDB is the canonical metadata source. Keep lightweight local/keyless enrichments that already work (IMDb ratings dataset, Apple trailers). Optional third-party enrichments (TOP Posters/RPDB/MDBList charts/PublicMetaDB awards lookups beyond current value) stay opt-in and must not block core browse/play flows when absent.
3. **Identity/progress ownership:** Unify media identity to one canonical key scheme (TMDB/IMDB-based as available; stable mapping for IPTV VOD/series IDs) and one owner for progress state. Remove duplicate screen-instantiated `PlaybackStore`/`OnDemandStore` instances and static version-tick syncing as part of Block 1 `AppContainer`/coordinator refactor. No cloud progress sync beyond explicitly configured tracker sync.
4. **Trackers:** Trakt/Simkl remain optional, user-configured only, default off. Keep inbound watched/pause sync and player scrobble only when enabled/configured; do not surface or claim outbound/manual sync that is not actually wired. Token refresh failures must degrade clearly without breaking local playback.
5. **Dead/overlapping code:** Retire dead `ShelfRemoteMediator`/unused Paging mediator paths after confirming no runtime use. Keep one Paging/ViewModel path only if it is the real screen path; otherwise fold into the Block 1 coordinator model.

### Unresolved Recommendations
- Exact canonical media-key format/migration (existing `tm:`/`tmdb:`/`imdb:` data) needs a small migration plan and tests before code change.
- Which optional catalog sources remain enabled by default for existing installs requires a compatibility check (avoid emptying Cinema home).

### Cross-System Impacts
- **Block 1:** Store dedup and coordinator ownership are required before further Cinema/on-demand feature work.
- **Block 2:** Progress/resume stores are device-wide and currently outside backup; any backup-scope change needs explicit decision.
- **Block 5:** Canonical IDs feed source resolution and debrid cache keys; migration must preserve resolve/cache hits where possible.
- **Block 6:** YouTube progress/history is separate; do not merge into TMDB/IMDb media identity.
- **Block 7:** Home continue-watching and universal search depend on the canonical progress/media identity.

---

## Block 5 — Source Discovery, Debrid Resolution & Playback Pipeline
**Status:** `Resolved`

### Feature Inventory
1. **Source Fan-Out & Ranking** (`data/ScraperRepository.kt`, `data/FreeSources.kt`, `ui/StreamFinder.kt`) — Parallel fan-out across Stremio addons (Torrentio, Comet, MediaFusion, custom/AIOStreams), Zilean DMM, StremThru/bitmagnet Torznab, Prowlarr, EZTV/YTS/Nyaa/Archive RSS; RRF fusion + quality scoring.
2. **Debrid Providers & Resolution Architecture** (`data/Debrid.kt`, `data/TorBoxAuth.kt`, `data/ResolvedLinks.kt`, `data/MediaHubUtils.kt`, `data/PlaybackResolver.kt`, `data/MediaModel.kt`, `data/AppState.kt`) — Real-Debrid, TorBox, Premiumize resolution; kept-link cache with `Range` probe; split resolve paths between `AppState` and `StreamFinder`; dead `PlaybackResolver`/`MediaModel`; no single-flight resolve lock or negative cache; TorBox API key embedded in stored URLs.
3. **Media3 Playback Engine & Session Management** (`data/PlayerMedia3.kt`, `data/MediaSessionBridge.kt`, `ui/PlayerScreen.kt`) — Shared OkHttp data source, RAM-tiered `BufferBudget` + `OnDemandLoadControl`, `MkvSeekHeadFixDataSource`, AFR (`FrameRateProbe` + `DisplayModePicker`), optional HDMI passthrough, A/V & subtitle delay sync (static global state), platform `MediaSession` + minimized background playback.
4. **Skip Segments & Up Next** (`data/Integrations.kt#PublicMetaDB`, `data/PlayerMedia3.kt#IntroDb`, `data/AniSkip.kt`, `ui/PlayerScreen.kt`) — Three-tier skip-segment lookup (PublicMetaDB → IntroDB → AniSkip) plus manual skip editing and episode autoplay countdown.
5. **Subtitles & External Player Handoff** (`data/ExternalPlayerBridge.kt`, `ui/PlayerScreen.kt`) — Embedded subtitles only (no OpenSubtitles/Stremio addon subtitle fetch); external handoff to VLC, Vimu, MX Player, Just Player with `onActivityResult` progress capture.

### Approved Decisions (user: defaults, AUSSIE-specific / no third-party bloat)
1. **Source fan-out (this build):** Keep the existing scraper/debrid-source set only as user-configured tools; do not add new scraper ecosystems/services. Prefer the user’s configured Debrid+addon/indexer path (e.g. Torrentio/AIOStreams/Prowlarr) over public/free scrapers when both return candidates. Free/public RSS/indexer sources remain secondary and must not block or slow the primary configured path.
2. **Debrid/resolution architecture:** Consolidate to one resolve path (retire split `AppState` vs `StreamFinder` resolver logic and dead `PlaybackResolver`/`MediaModel`). Keep Real-Debrid/TorBox/Premiumize support. Add single-flight resolve dedupe and a short negative-cache for failed resolves. Never embed provider API keys in stored/playback URLs; pass auth via headers/provider calls. Keep `ResolvedLinks` cache with existing probe semantics.
3. **Playback engine:** Keep Media3/ExoPlayer on the shared `Http.kt` client/data-source stack, existing SHIELD-safe buffer policy, `MkvSeekHeadFixDataSource`, AFR, and optional HDMI passthrough. No alternate player engine. Fix A/V and subtitle delay ownership to be per-player/session (not static/global shared state).
4. **Skip segments / Up Next:** Keep skip segments as best-effort, opt-in, non-blocking metadata (PublicMetaDB/IntroDB/AniSkip/manual). Playback starts regardless of skip lookup success. No third-party account requirement. Up Next/autoplay remains local player behavior.
5. **Subtitles / external player:** Keep embedded subtitle support only for now; no OpenSubtitles/subtitle-account integrations. Keep external player handoff (VLC/Vimu/MX/Just Player) as-is.

### Unresolved Recommendations
- Negative-cache TTL and single-flight scope need implementation-time values/tests (small, local).
- TorBox key-in-URL migration needs a compatibility read path for already-saved links.
- Confirm whether any “free source” is required for AU/NZ users with no Debrid; default assumption is Debrid-first but do not break existing configured free paths.

### Cross-System Impacts
- **Block 1:** Playback ownership/wake-lock stays the only wake owner; resolver/player actions route through typed router/commands.
- **Block 2:** Provider keys/tokens/credential URLs move under SecurePrefs migration; logs/crash notes must continue redacting URLs/tokens.
- **Block 4:** Canonical media IDs and deduped playback/progress stores feed resume and resolver cache keys.
- **Block 7:** Universal search/play actions must use the single resolver/playback path.

---

## Block 6 — YouTube Integration
**Status:** `Resolved`

### Feature Inventory
1. **Extraction, Stream Rewriting & Anti-Bot Resilience** (`data/YouTube.kt`, `data/TubeHttp.kt`, `data/TubePoToken.kt`, `data/TubeErrors.kt`) — NewPipeExtractor v0.27.1 + custom `googlevideo.com` OkHttp interceptor + optional external `bgutil` PO-token server.
2. **Authentication & Subscription Feeds** (`data/TubeAuth.kt`, `data/TubeSession.kt`, `data/TubeAccount.kt`, `data/TubeSubs.kt`) — Runtime regex scraping of `youtube.com/tv` and `base.js` for OAuth client credentials, device-code sign-in, encrypted refresh token, `TVHTML5` InnerTube subscriptions merged with local Atom RSS feeds.
3. **Navigation Stack & Failure Fallback** (`data/AppState.kt`, `ui/BroadcastScreen.kt`) — 600-line YouTube browse/history/scroll stack embedded inside `AppState`, with fallback to external YouTube app on stream failure.

### Approved Decisions (user: defaults, AUSSIE-specific / no third-party bloat)
1. **YouTube scope (this build):** Keep YouTube as a built-in browse/play surface for signed-in/local feed use on the SHIELD. No new third-party YouTube services, accounts, analytics, or cloud proxies. Optional PO-token server support remains only as an advanced user-configured escape hatch; default path is no external PO-token service.
2. **Auth/session:** Keep device-code sign-in and encrypted refresh-token storage (`SecurePrefs` pattern) as-is. No alternative auth systems. Credential/client-ID scraping remains isolated and failure-tolerant; failures must surface a clear retry/fallback state, not crash or wipe valid tokens.
3. **State/navigation:** Extract the embedded YouTube browse/history/scroll stack out of `AppState` into a `TubeState`/coordinator under the Block 1 container/router model. Preserve existing back-stack behavior.
4. **Failure fallback:** Keep external YouTube app fallback on unrecoverable stream extraction/playback failure. Do not add extra in-app fallback services.

### Unresolved Recommendations
- Validate NewPipeExtractor upgrade cadence/risk separately; no auto-update mechanism.
- Confirm local Atom RSS subscription merge still adds value versus InnerTube-only; remove only after evidence.

### Cross-System Impacts
- **Block 1:** `TubeState` extraction and typed router/back-stack integration.
- **Block 2:** Secret migration follows `TubeSession` reference; no plaintext token regressions.
- **Block 5:** Playback uses shared Media3 path where applicable; external-app fallback remains explicit.
- **Block 7:** Universal search YouTube results/feed entry points route through typed destinations.

---

## Block 7 — Home Aggregation, Sports Hub, Weather & Universal Search / AI
**Status:** `Resolved`

### Feature Inventory
1. **Home Screen Aggregation & Discovery Loop** (`ui/HomeScreen.kt`, `ui/Root.kt`) — Aggregates pinned apps, continue watching, analyst desk, live/upcoming sports, favourite/on-now channels, free movies, reminders, and onboarding cards; independent loaders and category deep-link modal.
2. **Sports Hub & Live Scorebug** (`data/Sports*.kt`, `data/SportTeams.kt`, `data/SportLogos.kt`, `ui/SportsScreen.kt`, `ui/SportsDetail.kt`, `ui/HomeScores.kt`, `ui/Scorebug.kt`) — 5,842-line data subsystem (static team alias tables, Naive Bayes classifier, ESPN feeds, network-to-channel matcher, betting/form analyst) plus live scorebug overlay polling every 30 s.
3. **Weather & Precipitation Radar** (`data/Weather.kt`, `ui/WeatherScreen.kt`, `ui/WeatherRadar.kt`) — Keyless Open-Meteo 7-day/12-hour forecast, IP+timezone auto-location, city search, and RainViewer historical radar tile cache implemented inside `ui/`.
4. **Universal Search & Optional AI Answer** (`data/UniversalSearch.kt`, `data/SearchText.kt`, `data/Integrations.kt`, `ui/UniversalSearchDialog.kt`) — RRF search across apps, IPTV, EPG, TMDB/Cinemeta, weather, and actions (Debrid library branch disabled), plus optional LLM + fastCRW web-grounded "AI Answer".

### Approved Decisions (user: defaults, AUSSIE-specific / no third-party bloat)
1. **Home aggregation (this build):** Home shows only local/configured-source content: pinned apps, continue watching, live/EPG now-next, favourites/reminders, sports from configured sports feeds, and on-demand shelves from configured sources. No promotional/third-party content cards, no accounts/services required beyond what the user configured.
2. **Sports hub:** Keep the existing AU/NZ-useful sports hub and scorebug as a local feature over the current ESPN feed implementation; no new sports/betting data providers. Any betting/form/analyst output remains local/informational and must not depend on external betting accounts or paid APIs. Scorebug polling remains simple and bounded (current ~30s) and only while relevant playback/surface is active.
3. **Weather:** Keep keyless Open-Meteo forecast and RainViewer radar as-is (no paid weather API). Weather is a first-class destination (Block 1), not an Apps pane sub-tab. Location/coords remain device-local/sensitive and excluded from public backups per Block 2.
4. **Universal search / AI:** Core search is local-first: apps, IPTV channels, EPG, TMDB/catalog items already in scope, weather action, and settings/navigation actions. Optional LLM/AI answer and web-grounded lookup (`fastCRW`/LLM) are strictly opt-in, default off, and must never block or delay normal search results. No cloud dependency for baseline search. Disabled/dead Debrid-library search branch stays out until intentionally implemented.

### Unresolved Recommendations
- Sports subsystem size/complexity (5.8k-line area) needs a later code audit for dead paths and test coverage; no behavior change in this review pass.
- Weather radar tile cache lives in `ui/`; move to data layer during implementation refactor for architecture consistency.

### Cross-System Impacts
- **Block 1:** Weather destination routing, typed search actions, and Home deep links all move to typed router/commands.
- **Block 2:** AI/LLM/fastCRW keys/URLs follow secret-migration and backup-redaction rules; weather coords remain secret-class in exports.
- **Block 3:** Home/Sports/EPG surfaces depend on AU/NZ-first channel hygiene and reminder/profile rules.
- **Block 4/5:** Continue-watching/search/play use canonical media IDs and the single resolver/playback path.
- **Block 6:** YouTube search/feed entries remain separated by source and route through `TubeState`.
