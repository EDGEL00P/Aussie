# AUSSIE — THE UNDERWORLD

An Android TV launcher for the SHIELD TV Pro (Android 11). It puts your own
IPTV, Debrid library, YouTube, weather and installed apps on one screen.

The look is a retro surf shop: cream type, burnt amber and the deep teal of
a late swell. Twelve theme packs each carry a real photograph of their own place
and season, and follow the southern-hemisphere seasons and Australian holidays.
Sources and licences are in `licenses/ART-CREDITS.md`.

## Features

- **Home** — full-width artwork, greeting, watch and live shortcuts, now playing.
- **Live TV** — M3U or Xtream channels, station groups, channel grid.
- **Guide** — time-aligned guide from Xtream short EPG or an XMLTV file.
- **Sports** — sports channels detected from the playlist, with a filtered guide.
- **Movies & TV** — Real-Debrid and TorBox libraries, file picker, add magnet.
- **YouTube** — YouTube home, search, channels, playlists and full-screen playback
  (NewPipe extractor, no sign-in).
- **Weather** — Open-Meteo conditions and a 7-day forecast, city search.
- **Apps** — every launchable TV app on the device.
- **Phone remote** — a web page served by the TV: D-pad, OK, Back, Home, play, volume.
  Scan the QR on the Options screen and type the PIN. No phone app, no pairing.
- **Options** — themes, playlist, Xtream, Debrid and metadata keys, home setup.

Themes: Summer, Autumn, Winter, Spring, Christmas, New Year, Australia Day,
Easter, Anzac Day, Labour Day, King's Birthday and Halloween. Auto picks by date.

## Build

Requires JDK 21 and the Android SDK (platform 37.1, build-tools 36.0.0+).

```powershell
.\scripts\build.ps1            # debug build
.\scripts\build.ps1 -Install   # build, install, set as home
```

The toolchain on this machine is at `C:\dev\ShieldTV\CartelTV\.android-sdk`
(JDK at `jdk-21.0.9+10`). `local.properties` points there.

Manual build:

```bash
export JAVA_HOME="C:/dev/ShieldTV/CartelTV/.android-sdk/jdk-21.0.9+10"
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

A fresh install needs no login, key or setup. It loads a direct-HTTP public
catalog (Internet Archive), enriches it with TMDB metadata when a key exists,
and **starts playing the top title automatically**. Home shows a "free movies"
row with genre, rating and artwork; every tile plays instantly.

`Movies & TV → find streams` is the zero-config indexer: Torrentio, Comet,
MediaFusion, Zilean DMM hashes, StremThru/bitmagnet Torznab, Nyaa/EZTV/Archive
RSS, YTS and EZTV APIs. A saved addon manifest URL is reused as the stream
template everywhere. See `docs/FREE_SOURCES.md` for verified hosts and the
debrid-cache architecture notes.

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

Anton, Bebas Neue and Bitter are used under the SIL Open Font License 1.1.
Licence texts are in `licenses/`.
