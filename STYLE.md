# AUSSIE — code and resource style

Rules for Kotlin and Android resources. `AGENTS.md` says how to build and run. `DESIGN.md` holds
the visual values. `MOOD.md` holds the look and the voice.

Match the file you edit. There is no formatter in the build (no `.editorconfig`, ktlint or
detekt), so the tree is the style, and the closest file wins.

## Kotlin

- Four spaces. No tabs. Trailing commas in a multi-line argument list or collection.
- Explicit imports, one per line. No wildcard imports.
- `val` unless a value must change. Keep state in the composable that owns it.
- One-line helpers use an expression body: `fun argb(rgb: Int): Color = Color(...)`.
- Small helpers sit next to the thing they serve, and stay `private` until a second screen needs
  them.
- Fixed sets are `enum class` with fields (`ThemePreset`, `PresetKind`, `Tab`, `GlassStyle`).
  Shared values are `object`s (`Ink`, `Space`, `Radii`, `FocusScale`, `TvLayout`, `Overlay`,
  `Presets`, `WebTheme`). Values Compose holds are `@Immutable data class` (`ExtendedRoles`).
- KDoc explains the reason, not the signature. When a rule comes from an audit finding, cite it
  the way `Theme.kt` cites `(L30)`.

## Compose

- A composable that draws UI is PascalCase: `Txt`, `Focusable`, `DialogFrame`, `PrimaryButton`.
  A helper that returns a `TextStyle` is lowercase: `display`, `cond`, `body`, `labelCaps`,
  `digits`.
- `modifier: Modifier = Modifier` is the first optional parameter. Content is the last parameter
  and a trailing lambda.
- Use the shared frames instead of writing a new one: `DialogFrame` for a dialog, `Focusable` for
  anything the remote can land on, `Txt` for text, `PrimaryButton` and `GhostButton` for actions.
  They already handle the focus ring, the dialog width and the ellipsis.
- Focus lift comes from `FocusScale`. Never type a scale value.
- Colour comes from `MaterialTheme.colorScheme.*`, including the extension roles `muted`,
  `success`, `focus` and `accentStrong`. Do not build a second `ColorScheme`.

## Theme and tokens

- `ui/Theme.kt` is the only place a colour, a font or a type scale is defined.
- `data/WebTheme.kt` mirrors it for the phone pages. The fields line up:
  `pal(night, panel, panelHi, accent, accentHi, secondary)` in `Theme.kt` is
  night, panel, panel-hi, accent, accent-strong, secondary in `DESIGN.md`, and web `cream` takes
  the Theme accent, web `accent` takes `accentHi`.
- A new pack is data, not code: add one entry to `ThemePreset` and one to `WebTheme.PRESETS`, with
  the same key and the same values.
- Gaps come from `Space` and `TvLayout`, corners from `Radii`, overlay insets from `Overlay`. A
  raw `.dp` inside a screen is a bug unless it is a 1–2 dp hairline or a fixed size that has no
  token yet.
- Use `java.time` for dates and times. Core library desugaring is on, so it works on API 30.

## API 30

The device is Android 11, `minSdk 30`, `compileSdk 37`.

- No splash-screen API and no predictive back.
- No `RenderEffect` blur (API 31) and no AGSL shader (API 33). `Glass.kt` exists for this reason:
  it pre-blurs the backdrop once at 1/6 scale on a worker thread and caches the bitmap. Do not
  replace it with `RenderEffect`, and do not add one "for newer devices".

## Strings and resources

- Every user-facing string is in `res/values/strings.xml`, named by area: `tab_`, `action_`,
  `apps_`, `tile_`, `settings_`, `remote_`, `recents_`, `mini_player_`. Group each area under an
  XML comment, as the file does now.
- Read a string with `stringResource(R.string.x)`. The `Tab` and `Section` enums carry an English
  label and the matching string id; change both together.
- `colors.xml` holds only the five Summer values that are used before Compose draws. Keep them in
  sync with `ThemePreset.Summer`, and do not add a colour there.
- Fonts are `inter.ttf` (variable) and `barlow_semi_condensed_semibold.ttf`. A new font needs its
  licence in `licenses/`.
- Photos and icons keep their names: `bg_*.jpg` for a pack, `sky_*.jpg` for weather,
  `holiday_*.png` for a holiday icon, vector XML for art this project drew.
- Credits live in `licenses/ART-CREDITS.md`, and `res/raw/art_photos.tsv` is the source of that
  table. Add a photo to the TSV; `scripts/PhotoArt.java` rewrites the markdown.
- Resource names are lowercase_with_underscores. Kotlin names are camelCase.

## Dependencies and I/O

- One OkHttp client serves the app and the player, so Secure DNS covers both. Do not add a second
  HTTP stack.
- Network and disk work runs on `Dispatchers.IO`. Work that can repeat is guarded with `Mutex` or
  `Semaphore`, not with a flag and a sleep.
- Do not add a library for something the platform, Compose or media3 already does.

## Tests and checks

- JUnit 4, in `app/src/test/java/`. The class is named after the unit (`ThemeScheduleTest`) and the
  method after the rule (`holidaysRunTheirLeadUpWeek`).
- `lint { abortOnError = true }` in `app/build.gradle.kts`: a lint error fails the build. Fix the
  cause; do not turn the setting off.
- Build with `scripts/build.ps1`, or the Gradle wrapper with JDK 21. The ambient Java is 11 and
  will fail.

## Do's and Don'ts

Do keep `versionCode` ahead of `versionName`, and bump it before an install you want to keep.

Do keep the manifest contract in `AGENTS.md` intact: `HOME`, `HOME_MAIN` and `LEANBACK_LAUNCHER` on
`MainActivity`, plus `BootReceiver`.

Don't write a hex code, a font family or a type scale outside `Theme.kt` and `WebTheme.kt`.

Don't add a colour to `colors.xml`.

Don't re-implement a focus ring, a dialog frame or a text style that already exists in `Widgets.kt`.

Don't hold a `Context`, an `Activity` or a database handle in a composable or a singleton.

Don't put a key, a token or a password in source or in a log line. Keys stay in private prefs.

## Read next

- [ARCHITECTURE.md](ARCHITECTURE.md) for where code lives
- [docs/testing.md](docs/testing.md) for what to run
- [docs/secrets.md](docs/secrets.md) for keys
