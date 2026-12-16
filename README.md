# AUSSIE

An Android TV launcher (tested on SHIELD TV Pro, Android 11 / API 30). It puts your own
IPTV, Debrid library, YouTube, weather and installed apps on one screen.

The look is one fixed dark theme built on Apple's dark-mode system colours:
white type on true black with a single system-blue accent.
Art sources and licences are in `licenses/ART-CREDITS.md`.

## Features

- **Live TV** — your M3U, Xtream or Stalker portal: a guide, favourites,
  catch-up where the provider gives it, reminders, and a 2–4 stream multiview.
- **Movies & TV** — your Debrid library (Real-Debrid, TorBox, Premiumize) plus
  TMDB shelves, resume, trailers, and an episode-aware Up Next.
- **Find streams** — the zero-config indexer over Stremio addons, Zilean DMM,
  Torznab, Prowlarr and public RSS. A saved addon manifest URL is reused as the
  stream template. See `docs/free-sources.md` for the verified keyless hosts.
- **YouTube** — home, search, channels, playlists and full-screen playback
  (NewPipe extractor, no sign-in needed).
- **Weather** — Open-Meteo conditions and a 7-day forecast, city search, and a
  rain radar.
- **Sports** — live scores, a scorebug over the game, league pages and an
  analyst desk, on the feeds you configure.
- **Apps** — every launchable TV app on the device, with folders and recents.
- **Phone remote** — a web page served by the TV: D-pad, OK, Back, Home, play,
  volume. Scan the QR on the Options screen and type the PIN. No phone app, no
  pairing.
- **Options** — playlist, Xtream, Debrid and metadata keys, home setup, backup
  and restore.

## Build

Requires JDK 21 (machine-wide, Eclipse Temurin) and the Android SDK (platform
37.1, build-tools 36.0.0+).

```powershell
.\scripts\build.ps1            # debug build
.\scripts\build.ps1 -Install   # build, install, set as home
```

The JDK is picked up from `C:\Program Files\Eclipse Adoptium\`, and the Android
SDK is at `%LOCALAPPDATA%\Android\Sdk`. `local.properties` points there.

Manual build:

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Doc check

After a fresh clone, enable the hook once. It runs `scripts/check-docs.ps1` before each commit
and stops a commit that links to a doc file which is missing or not in git.

```bash
git config core.hooksPath .githooks
```

## Plug and play

A fresh install needs no login or setup. It loads a public catalogue (YTS),
enriches it with TMDB metadata when a key exists, and shows a "free movies"
row on Home with genre, rating and artwork. A saved Real-Debrid or TorBox key
plays each tile; without one, the row points at Options.

## Use

1. Open **Options** and add an M3U URL or an Xtream host, user and password.
2. Add a Real-Debrid or TorBox key for the Movies & TV library.
3. Set the weather city on the Weather screen.
4. Press **Set as home**, then choose AUSSIE as the home app.
5. Remote: D-pad moves, centre selects, Back returns or exits.

## Guide data

- Xtream: `player_api.php?action=get_short_epg` for each channel.
- M3U: the `url-tvg` XMLTV address in the playlist header. Parsing is streamed
  and limited to a four-hour window.

## Notes

- IPTV and Debrid content comes from the accounts you add. You are responsible
  for what you stream.
- Keys are stored in the app's private preferences on this device.
- Cleartext HTTP is enabled because many IPTV panels only serve HTTP.
- Weather data comes from Open-Meteo. No API key is needed.

## Fonts

Inter (variable) and Barlow Semi Condensed are used under the SIL Open Font License 1.1.
The files are `app/src/main/res/font/inter.ttf` and
`app/src/main/res/font/barlow_semi_condensed_semibold.ttf`, and `Theme.kt` loads them.
Licence texts are in `licenses/OFL-Inter.txt` and `licenses/OFL-BarlowSemiCondensed.txt`.

## Read next

- [AGENTS.md](AGENTS.md) for the build and the device
- [DESIGN.md](DESIGN.md) for the look
- [docs/README.md](docs/README.md) for every other document
