# AGENTS.md

## Project Overview

AUSSIE is an Android TV launcher (the home app) for a SHIELD TV on Android 11 / API 30 at
`192.168.8.242:5555` (LAN) or `172.20.10.4:5555` (hotspot). It puts the viewer's own IPTV, Debrid library, YouTube, weather and installed
apps on one screen, with one fixed theme: OLED minimal — pure black ground, near-white ink, white accent. Kotlin and Compose, one module, one Activity.
The "phone app" is a web page the TV serves, not an Android app. Hard constraints: API 30, a
960 × 540 dp panel read from three metres, and user-supplied keys that must stay private.

## Tech Stack

- **Language:** Kotlin. Modern idioms: `object` singletons, `enum class` with fields, `data class`,
  expression bodies.
- **UI:** Jetpack Compose. Material 3 is used for its theming subsystems only (`ColorScheme`,
  `Typography`, `Shapes`); every component is drawn by hand in `ui/Widgets.kt`. One XML layout
  survives: `res/layout/live_preview_player.xml`. Do not add another.
- **Architecture:** single module, packages `ui/`, `data/`, `service/`, `screensaver/`. Not MVVM:
  `data/AppState.kt` is the single state owner, and screens read its values. One ViewModel exists
  (`ui/OnDemandViewModel.kt`).
- **DI:** none. No Hilt, no Koin. `object` singletons and constructor parameters.
- **Async:** coroutines. `SettingsStore` exposes `StateFlow<Prefs>`; `AppState` exposes Compose
  `mutableStateOf` values with `private set`.
- **Navigation:** hand-written. A `Tab` enum in `ui/Chrome.kt` and a `when` in `ui/Root.kt`. No
  Navigation Compose, no Navigation 3.
- **Networking:** OkHttp, with DNS over HTTPS. `data/Http.kt` is the one client; the player shares
  it. `org.json` for parsing. NewPipeExtractor for YouTube. No Retrofit.
- **Storage:** SharedPreferences `"aussie"` via `SettingsStore`; `CatalogDb` (manual
  `SQLiteOpenHelper`); `CatalogCache` for JSON; DataStore for migration markers; `SecurePrefs` for
  encrypted tokens.
- **Player:** media3 1.11.1 (ExoPlayer) with the OkHttp data source.
- **Build:** AGP 9.5.3, Gradle 9.6, build runs on the JDK `JAVA_HOME` points at (currently JDK
  25; a Temurin 21 is also installed), JVM target 17, core library desugaring on.
- **SDK:** `minSdk 30`, `targetSdk 37`, `compileSdk 37.1`.

## Commands (from the repo root)

```powershell
.\scripts\build.ps1              # debug APK
.\scripts\build.ps1 -Install     # build, install, set as home
.\scripts\build.ps1 -Release     # release APK
```

Manual build. Gradle uses whatever `JAVA_HOME` points at — currently `C:\Program Files\Java\jdk-25.0.2`;
a Temurin 21 also sits under `C:\Program Files\Eclipse Adoptium\`.

- Unit tests: `.\gradlew.bat :app:testDebugUnitTest`
- One class or method: `.\gradlew.bat :app:testDebugUnitTest --tests "*OdCollectionsScheduleTest*"`
- Live smoke tests: add `-Paussie.live=true` (see `docs/testing.md`)
- Lint: `.\gradlew.bat :app:lintDebug`. `abortOnError = true`, so a lint error fails the build.
- PowerShell scripts: `$ErrorActionPreference = 'Stop'` by default; build lists with `List[T]`,
  never `$array += $item` in a loop; for long paths prefix `\\?\`, and write redirected logs as
  UTF-8 (`| Out-File -Encoding utf8`) so Gradle output survives the console codepage.
- Formatting: none is configured. No ktlint, no detekt, no `.editorconfig`. Match the file.
- Doc links: `.\scripts\check-docs.ps1` fails on a link to a file that is missing or not in git. It also
  runs as `pre-commit` from `.githooks/`; a fresh clone enables it once with
  `git config core.hooksPath .githooks`.

If Gradle fails with `Unable to delete directory ...\.gradle\caches\9.6.0\transforms`, kill stray
`java` processes, clear `%USERPROFILE%\.gradle\caches\9.6.0\transforms`, and rebuild with
`--no-daemon`.

### Device

- `adb connect 192.168.8.242:5555` (LAN) or `adb connect 172.20.10.4:5555` (hotspot), then
  `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
- The home role is held by `com.aussie.tv`. Google's launcher is `disabled-user`.
- If home blanks: `adb shell pm enable com.google.android.tvlauncher`, then relaunch.

## Project Structure

```
app/src/main/java/com/aussie/tv/
├── MainActivity.kt        the Activity: home role, key gate, intent signals
├── BootReceiver.kt        re-asserts home after boot or update
├── data/                  96 files: fetch, parse, cache, prefs, phone servers
├── ui/                    44 files: Root, screens, shared widgets, Theme.kt
├── service/               AussieKeyService.kt (accessibility key remap)
└── screensaver/           AussieDreamService.kt (daydream)
app/src/test/java/com/aussie/tv/    58 test files, 407 @Test methods
app/src/main/res/                   font/ (2 files), drawable-nodpi/ (photos)
```

Screens are `ui/<Name>Screen.kt`. Each tab's screen is chosen in one `when` in `ui/Root.kt`. Data
lives in `data/` as `<Domain>Repository` objects.

## Design

- `DESIGN.md` holds the values: colour, type, the 4 dp grid, shapes. Read it before UI work.
- `STYLE.md` holds the Kotlin and resource rules. Read it before you write code.
- `ARCHITECTURE.md` holds where code lives: the packages, the import rules, the data flow, and
  where a new screen or a new data source starts.
- `docs/decisions.md` holds the standing product decisions. Read it before planning work in an area.
- `docs/testing.md` holds what the tests cover, how to run them, and what still needs the TV.

## Coding Rules

- New UI is Compose. Do not add an XML layout or a `View`-based screen.
- Expose state as `StateFlow` (prefs) or a `private set` Compose state (`AppState`). Hoist state
  out of composables; do not hold a `Context` or a database handle in one.
- Prefer `sealed` types for a fixed set of outcomes; `enum class` for a fixed list with fields.
- Colour, type and shape come from `MaterialTheme` and the tokens in `ui/Theme.kt`. No hex, no raw
  font, no new type scale in a screen.
- Use the shared widgets: `Txt`, `Focusable`, `DialogFrame`, `PrimaryButton`, `GhostButton`.
- Every user-facing string goes in `res/values/strings.xml`, under its area comment.
- Composables have no `@Preview` in this project. Do not add one unless you also add the source
  set it needs.
- Full code and resource rules: `STYLE.md`.

## Boundaries

### Always

- Read the doc under **Design** that covers what you are about to change.
- Run the tests that cover the change (`docs/testing.md`), and build before you install.
- Bump `versionCode` in `app/build.gradle.kts` before an install you intend to keep.

### Ask first

- Adding a third-party dependency.
- Changing the manifest contract: `HOME`, `HOME_MAIN`, `LEANBACK_LAUNCHER`, `singleTask`,
  `stateNotNeeded`, `excludeFromRecents`, or `BootReceiver`.
- Touching playback: `PlayerMedia3.kt`, `MediaSessionBridge`.

### Never

- Put a key, token or password in source, a log line or a test. Debrid and IPTV keys are
  user-supplied and stay in private prefs.
- Add a hex code outside `ui/Theme.kt` and `data/WebUi.kt`.
- Turn off `lint { abortOnError = true }`, or weaken an assertion to make a test pass.
- Add a second HTTP client; `Http.kt` must cover the app and the player.
- Disable cleartext HTTP; many IPTV panels serve HTTP only.

## Additional Guidance

- `scripts/build.ps1` — build, install, set as home.
- `README.md` — the user-facing description and setup.
- **Skills**: opt-in only. Load a skill when the user names it (`@skill-id`) or the request matches its narrow trigger (file format, accessibility, skill authoring). Workflow/process skills are hidden from the model; do not load them unprompted.
- **Agent gate**: `opencode.jsonc` and `.opencode/plugins/gate.ts` enforce the Boundaries above at the tool boundary. "Never" rules deny the edit (repeating the exact same edit once is allowed, and stays flagged in the audit log); "Ask first" rules prompt for a human; edits far outside the session's working area get one scope nudge. Runtime state lives in `.opencode/state/` (gitignored). Set `AUSSIE_GATE=off` to disable the plugin half.

Handoff notes, `/context` and cache expiry: see `~/.claude/rules/workflow.md`.
