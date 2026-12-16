# AUSSIE — architecture map

Where code lives, which way the imports point, and how data reaches a screen. Short by design:
build steps are in `AGENTS.md`, values in `DESIGN.md`, code rules in `STYLE.md`.

## The packages

| Package | Files | Holds |
|---|---|---|
| `com.aussie.tv` (root) | 2 | `MainActivity.kt` and `BootReceiver.kt`, the process entry points |
| `data` | 96 | every fetch, parser, cache, preference and phone server |
| `ui` | 44 | the Compose screens and the widgets they share |
| `service` | 1 | `AussieKeyService.kt`, the accessibility key service |
| `screensaver` | 1 | `AussieDreamService.kt` and the shared `DreamBackdropController` |

No injection framework. The data layer is `object` singletons with `suspend` functions; a screen
is given the objects it needs.

## Import rules

Taken from every import in the tree.

| From | Imports | Notes |
|---|---|---|
| `ui` | `data`, Compose, Android | 289 `data` imports; this is the normal direction |
| `data` | Android, coroutines, Java, `org.json`, OkHttp | No Compose UI: no composable, no screen |
| `service` | `data`, `MainActivity` | starts the activity for its settings rows |
| `screensaver` | `data`, `ui` | `DesignArt` for the backdrop |
| root | `data`, `ui` | — |

`data` is allowed two Compose types, and only these:

- **Compose state** in `AppState.kt`, `AppUpdate.kt` and `OnDemand.kt` (`mutableStateOf`,
  `getValue`, `setValue`). This is what lets a screen observe a value without a ViewModel.
- **`ImageBitmap`** in `Apps.kt`, so an icon can be decoded before a screen asks for it.

Two imports point back up, and they are the exceptions:

- `ui/RemoteMapperDialog.kt` → `service/AussieKeyService.kt`, to start and stop the service.
- `ui/ScreensaverOverlay.kt` → `screensaver/DreamBackdropController`, so the in-app overlay and
  the system daydream share one backdrop implementation.

Those two also close a `ui` ↔ `screensaver` cycle. Keep it to these files; a third edge is a sign
the package is in the wrong place.

The rule of thumb: `data` owns anything that touches the network, the disk or an Android service;
`ui` owns anything that draws.

## How data reaches a screen

```
host → Net / Http (retry, mirrors, Secure DNS)
     → domain object (IptvRepository, WeatherRepository, DebridRepository, …)
     → AppState (suspend loader on Dispatchers.IO, result copied into state)
     → screen (reads state.<field>, calls state.<loader>)
```

- **`AppState` is the single owner.** Its own comment: "Single owner of launcher state. Screens
  read these Compose states and call the suspend loaders; nothing else mutates them." It holds 62
  observable values and 66 functions (loaders and actions); 61 of the 62 are `private set`.
- **Every loader has a three-field shape:** `weather`, `weatherLoading`, `weatherError`; the same
  for `iptv`, `debrid`, `free`, `guide` and `collections`, each with a `loadX` function. A screen
  can render "loading", "failed" and "loaded" without inventing a second flag.
- **Wire-up happens once, in `Root.kt`.** It creates the `AppState` in a `remember`, starts the
  first loads in `LaunchedEffect`, then passes `state` and `prefs` down to each screen.
- **Preferences are a separate stream.** `SettingsStore` exposes a `StateFlow<Prefs>` over
  SharedPreferences; `Root` collects it with `collectAsState` and hands `prefs` to the screens.
- **Offline paths sit under `data`:** `CatalogDb` and `CatalogCache` for payloads, and
  `ShelfPagingSource` for the Paging 3 shelves.
- **Playback has its own chain:** a screen calls `state.play(item)` → the stream resolves through
  `StreamResolver` (addon redirect chains) or `ResolvedLinks` (a kept direct link with its
  headers) → the `player` value → `PlayerScreen`.

## Where new code starts

| You are adding | Start here |
|---|---|
| A screen | `ui/<Name>Screen.kt`, a `Tab` entry in `ui/Chrome.kt`, one branch in the `when` in `ui/Root.kt`, strings in `res/values/strings.xml` |
| A data source | `data/<Domain>Repository.kt`, an `object` with `suspend` functions through `Http` on `Dispatchers.IO` |
| A loader for it | a state triplet in `AppState.kt` plus `suspend fun loadX`, called from `Root` or the screen |
| A preference | `Prefs`, `load()` and the `update()` writer in `SettingsStore.kt` |
| A theme colour | nowhere else: `DesignPalette` in `ui/Theme.kt`, mirrored in `data/WebUi.kt` and `res/values/colors.xml` |
| A phone page route | `data/RemoteServer.kt` or `data/SetupServer.kt` |

State that must survive leaving a screen goes to `SettingsStore`, `PlaybackStore` or `CatalogDb`.
State that dies with the screen stays in the composable.

## The palette, three mirrors

There is no theme preference. The fixed palette lives in `DesignPalette`
(`ui/Theme.kt`) and is mirrored in `res/values/colors.xml` (pre-Compose draws)
and `data/WebUi.kt` (the phone pages' CSS variables); `AussieDreamService`
reads `DesignArt` for its backdrop. The reasons are in `DESIGN.md`.

## Traps

- Compose sends key events to a focused subtree only. `RootKeyGate`, set up between `MainActivity`
  and `Root`, recovers a lost focus ring.
- `singleTask`: a reminder, a Watch Next card or a remapped key arrives in `onNewIntent`.
  `takeIntentSignals` is the only reader.
- Back on Home does nothing. AUSSIE is the launcher; finishing would only restart it.
- API 30 has no `RenderEffect` blur. `ui/Glass.kt` pre-blurs a bitmap instead.
- Colour and type live in `ui/Theme.kt` only.

## Read next

- [docs/components.md](docs/components.md) for the shared UI parts
- [docs/data-pipelines.md](docs/data-pipelines.md) for the fetch paths
- [docs/playback.md](docs/playback.md) for the player path
