# Testing

What the tests cover, how to run them, and what still needs the TV. Code rules are in
`STYLE.md`; the build commands are in `AGENTS.md`.

## The shape of the tree

All tests are plain JVM unit tests:

| Path | Files | What lives there |
|---|---|---|
| `app/src/test/java/com/aussie/tv/data/` | 54 | parsers, pipelines, accounts, guide, sports, playback, tracker sync, the two web servers |
| `app/src/test/java/com/aussie/tv/ui/` | 4 | glass maths, channel logo store, score bug, home scores |

That is 60 files carrying 415 `@Test` methods; parameterized cases bring a plain run to
424 tests, 13 of them skipped: the 12 in `LivePipelineTest` and the one in `TubeLiveProbe`.

There is no `androidTest` source set and no Robolectric. The test classpath holds only JUnit 4
(`junit:junit:4.13.2`) and a real `org.json` (`org.json:json:20240303`), because the `android.jar`
copy that unit tests compile against is a stub. A test therefore proves logic, parsing and
scheduling — not a screen.

## What the tests cover

| Area | Test classes |
|---|---|
| Playlist and EPG parsing | `IptvParseTest`, `EpgKeyTest`, `EpgTitleTest`, `GuideKeysTest`, `ChannelHygieneTest`, `UsLocalsTest`, `CatchupTest`, `RealChannelTest` |
| Guide fill and health | `EpgFillTest`, `EpgHealthTest`, `EpgMatch` paths inside them |
| Debrid and stream sources | `SourceParseTest`, `PackPickerTest`, `TorBoxCacheTest`, `ResolvedLinksTest`, `PlaybackMetaTest` |
| Playback buffers and MKV repair | `PlayerMedia3Test` — the byte caps, the start reserves, and the two-SeekHead MKV patch |
| Network and retries | `NetTest` (retry, 429 `Retry-After`, mirror fallback, cancellation), `RetryTest`, `PipelinesTest` (single-flight lanes, rerun gates, backoff, refresh scheduling), `RerunGateTest` |
| Accounts and tokens | `AccountCheckTest`, `TraktSessionTest`, `SimklTest`, `TubePoTokenTest`, `KeyRemapRuleTest` |
| Tracker sync | `TrackerSyncTest` (pagination guards, merge keys, cooldown-by-injected-clock), `TrackerSyncKeyTest` (key parity with `MediaKeys.forTitle`) |
| Search and ranking | `SearchTextTest`, `JsonExtTest`, `IntegrationsTest` |
| Collections wall | `CollectionsRowTest` — row caps at the mosaic size, Trakt movie/show key uniqueness, toggle-off |
| Sports | `SportsEngineTest` (28 tests), `ScorebugTest` |
| YouTube | `TubeSubsTest`, `TubeInnerTubeSubsTest`, `YouTubeRouteTest`, `TubePoTokenTest` |
| Weather | `WeatherIpTest`, `WeatherKindTest` |
| Web servers | `WebServersTest` — starts `RemoteServer` and `SetupServer` and calls them over real localhost HTTP: HTML and CSS, auth keys, lockout, Stalker form, secret redaction |
| Launcher features | `LauncherFeaturesTest`, `RegressionGuardsTest`, `CoreBuildFixesTest`, `ErrorTextTest`, `ChannelLogoStoreTest` |

`WebServersTest` is the only test that touches a socket by design, and it uses `127.0.0.1`
through NanoHTTPD. Everything else is pure Kotlin.

## How to run them

Gradle runs on whatever `JAVA_HOME` points at (see AGENTS.md); nothing else is picked up
automatically.

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

`scripts/build.ps1` builds the APK and installs it, but it does **not** run the tests. Run the two
commands, or add the test task after a build.

Two Windows faults can stop a run that is otherwise sound:

- **Build cache.** The run can fail while it packs the Kotlin output, with a file-mode error on
  `META-INF`. Add `--no-build-cache` to the command.
- **A foreground run.** The build can stop at once with "Gradle build daemon has been stopped:
  stop command received". Start the same command as a background job instead. It then runs to the
  end.

A single class or method:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*WebServersTest*"
```

Gradle writes the report to `app/build/reports/tests/testDebugUnitTest/index.html`.

`lint { abortOnError = true }` in `app/build.gradle.kts` means an Android lint error also fails the
build. A green test run does not by itself make `assembleDebug` pass.

## The live smoke tests behind `-Paussie.live`

`app/build.gradle.kts` passes the Gradle property `aussie.live` to every unit test JVM as the
system property `aussie.live`. It defaults to `"false"`.

`LivePipelineTest` reads it in `@Before` and calls `assumeTrue`, so with the property off all 12 of
its tests are **skipped**, not failed. That keeps an offline build green. The reason given in the
class comment: "Live smoke test of every keyless pipeline, through the app's own code (Net,
mirrors, retries, parsers) against the real hosts."

Run them when you have a network and want to know whether a public host still answers:

```powershell
.\gradlew.bat :app:testDebugUnitTest -Paussie.live=true --tests "*LivePipelineTest*"
```

What those 12 tests hit:

| Test | Host or service |
|---|---|
| `espnScoreboardsParse` | ESPN scoreboards for AFL, NRL, EPL, NBA, NFL |
| `openMeteoForecastParses` | Open-Meteo, 7-day and hourly |
| `ipLocationAnswers` | the IP-location mirrors |
| `rainViewerFramesAreFreeTier` | RainViewer radar frames |
| `ytsMirrorAnswersAndFreeCatalogFills` | YTS mirrors and the free catalog row |
| `eztvMirrorAnswers` | EZTV mirror |
| `cinemetaCatalogAndEpisodes` | Cinemeta catalog and episodes |
| `sourceSearchFindsStreams` | the find-streams fan-out |
| `xmltvGuideDownloadsAndDecodes` | an XMLTV guide |
| `aniSkipAnswers` | AniSkip |
| `freeToAirTvLoadsWithNoAccount` | the keyless free-to-air list |
| `theSportsDbFreeKey` | TheSportsDB free key |

A live failure means a host changed, a mirror moved, or the network is down. Read the printed
line before you change code.

One more probe is separate: `TubeLiveProbe` runs only when the environment variable
`TUBE_PROBE=1` is set. It initialises NewPipe and extracts two known YouTube videos. It is a
manual probe, not part of the live set.

## What still needs the device

- **Every keyed pipeline.** Xtream, Real-Debrid, TorBox, TMDB and Trakt need the viewer's own
  credentials. `LivePipelineTest` says so in as many words, and the tests cannot supply them.
- **Every Compose screen.** No UI test exists, so a layout, focus or text change is unverified
  until it is on the panel. Install and look.
- **The home role.** `HOME`, `HOME_MAIN` and `LEANBACK_LAUNCHER` on `MainActivity`, plus the
  restore after boot from `BootReceiver`.
- **The remote.** Focus ring recovery through `RootKeyGate`, the Guide and Last-channel keys, and
  the accessibility key remap service.
- **Playback itself.** `PlayerMedia3Test` proves the buffer budget, the load-control reserves and
  the MKV patch on the JVM. Rendering, HLS, audio passthrough and the external-player handoff still
  need the box.
- **The phone pages.** `WebServersTest` proves the routes and the HTML, but how the layout reads
  on a real phone screen needs a real phone on the same Wi-Fi, scanned from the QR code.
- **The screensaver.** `AussieDreamService` runs in the system dream surface, which a unit test
  cannot start.

Install with `scripts/build.ps1 -Install`. Bump `versionCode` first if you want to keep the build.

## Rules for a new test

- JUnit 4, in `app/src/test/java/`, named after the unit (`EpgKeyTest`), with methods that state
  the rule (`numberWordsEqualDigits`).
- Keep it offline. A test that needs a host goes behind the `aussie.live` gate with `assumeTrue`.
- No key, token or personal detail in a test. Use the fixture rows the other tests use.
- Test the rule, not the implementation: assert what the viewer gets, as `PipelinesTest` does for
  "one load in flight".

## Read next

- [AGENTS.md](../AGENTS.md) for the commands
- [STYLE.md](../STYLE.md) for the rules a test must follow
- [secrets.md](secrets.md) for what a test must never hold
