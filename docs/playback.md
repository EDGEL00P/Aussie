# Playback

One screen asks to play, one request object travels to a player, and one ExoPlayer shows it. The
platform's media session and the external-player handoff both hang off that same request. This page
follows the path in order.

Files: `data/AppState.kt`, `data/PlayerMedia3.kt`, `data/MediaSessionBridge.kt`,
`data/ExternalPlayerBridge.kt`, `ui/PlayerScreen.kt`, `ui/Root.kt`, `MainActivity.kt`.

## 1. A screen asks to play

A screen builds a `PlayRequest` and calls `state.play(request, upcoming)`.

```kotlin
// Root.kt: a channel tile was opened
state.play(channel.toPlayRequest())

// CinemaScreen.kt: a resolved file
state.play(request, upcoming)
```

`PlayRequest` carries the address, headers, title, subtitle, art URL, `mediaKey`, `progressKey`,
`startPositionMs`, and the flags `isLive` and `transient`.

`progressKey` and every per-title store use one format, built by `MediaKeys` in
`data/MediaModel.kt`: `imdb:tt0133093` when an IMDb id is known, else `tmdb:movie:603` or
`tmdb:tv:1399`, and an episode adds `:S1E2`. The kind is always `movie` or `tv`. Do not build a key
by hand; call `MediaKeys.forTitle`.

Before this format existed, resolved plays were keyed `tmdb:<id>:S<n>E<n>` (no kind) and media refs
`imdb:<type>:<tt…>`. Pre-ME2 rows are NOT migrated: the old key carries no kind, so rewriting it
would need a TMDB lookup per row and could still guess wrong. Accepted cost: resume positions and
watched flags stored under the old format are orphaned once, on the update that introduced ME2.
New rows land on the new format and never move again.

`AppState.play()` is the only door. It does four things:

1. **Resolves a Stalker command.** A channel from a portal carries a command, not an address. If the
   URL starts with `Stalker.MARK`, `play()` resolves it on a scope and calls itself again with the
   real link. A failed resolve sets `playerNotice` when a player is open, else `iptvError`.
2. **Records the live channel** in the zap store, for the last-channel and previous-channel keys.
3. **Closes the wall.** `multiviewOpen = false`, and the source list closes.
4. **Sets the request.** `queue = upcoming`, then `player = request`.

`player` is `mutableStateOf<PlayRequest?>` on `AppState` (`AppState.kt:180`). That is the whole handoff to the
UI: `Root.kt:664` renders `PlayerScreen(request = …)` whenever it is not null. `playNext()` sets it
to the next queued request instead.

Before this point, a source becomes a request in one of three ways: `AppState.playSourceAt()` walks a
source list, `AppState.playDebrid()` asks `DebridRepository`, and `AppState.playCatalog()` ranks and
retries. Each of the three builds its own `PlayRequest`, and each resolves through one shared step:
`StreamResolver.resolve` follows addon redirect chains once and rejects provider error clips
(`AppState.kt:1875`), while a debrid torrent's kept link comes from `ResolvedLinks`. There is no
other resolver.

## 2. `PlayerScreen` builds the player

`PlayerScreen` builds the player once, in `remember { }`, because everything else in the composable
observes it:

- **`Monitors.releaseAll()` first.** The Live preview and the multiview tiles drop their muted
  connections before the full player opens its own. On a one-connection line, two streams in the
  same frame can stop playback (audit `V3`).
- **`MediaSessionBridge.takeMinimized(request)` second.** This reclaims a player that was sent to the
  mini-player, but only when the URL and the progress key both match. Any other parked player is
  stopped.
- **`createPlayer(...)` last**, when neither of those returned a player.

`createPlayer` sets:

| Part | What it does |
|---|---|
| Source factory | OkHttp through `Http`, so the player and the app share one client, one DNS-over-HTTPS setting and one cache |
| Renderers | `FrameRateProbe` (real fps and HDR from decoder output), `SubtitleDelayRenderer` (±10 s), `AudioDelaySink` (±5 s) |
| Load control | `OnDemandLoadControl` around a `DefaultLoadControl` (section 3) |
| Audio | Attributes for film, `handleAudioBecomingNoisy`, and volume 0 when muted |
| Video | The URL plus a MIME hint; a separate audio URL is merged with `MergingMediaSource` |
| Start | `request.startPositionMs`, and never for live |

`MkvSeekHeadFixDataSource` wraps the upstream. It repairs the 60-odd ffmpeg/Lavf MKVs whose first
SeekHead chains to a second one at end of file that names the Cues, which is why those files could
not seek before.

## 3. BufferBudget and the load control

`BufferBudget` (in `data/PlayerMedia3.kt`) decides one thing: how many bytes this box may hold.

- **Small device:** `isLowRamDevice`, or `totalMem` under 2.5 GB. The answer is cached.
- **`apply(context, builder, bytes, alwaysCap)`** sets `targetBufferBytes` only for a small device,
  or when `alwaysCap` is true. Muted players (preview, tiles) always pass `alwaysCap = true`.
- **The caps:** `MAIN_PLAYER_BYTES` is 64 MB, `TEXTURE_PLAYER_BYTES` is 32 MB.
- **`onDemandBytes(context)`** is the extra buffer for a big box: 0 on a small device, else
  `min(256 MB, maxMemory / 2)`, and 0 when that is not above media3's own 144 MB default.

`PlayerScreen` sets the times, then wraps them:

| Setting | On demand | Muted |
|---|---|---|
| Minimum buffer | 90 s | 5 s |
| Maximum buffer | 120 s | 15 s |
| Buffer before play | 500 ms | 500 ms |
| Buffer after a rebuffer | 500 ms | 500 ms |

`OnDemandLoadControl` then adds the start rule on top:

- **On demand:** do not start until 5 s is buffered, or 10 s after a rebuffer. That stops a 4K remux
  starting, stuttering and stopping again within a second.
- **Live:** use `liveReserveUs`, which is 0 in `PlayerScreen`, so the fast 500 ms zap start stands.
- **The escape hatch:** when the time rule says no, loading continues while the allocator is under
  `onDemandBytes` and the buffer is under 90 s. Without it a low-RAM box could wait for a buffer it
  has no room to hold.

## 4. The media session

`MediaSessionBridge` owns one platform `MediaSession` named `AussiePlayerSession`, made on the first
attach.

- **`attach(context, player, request, onNext, onStop)`** (`PlayerScreen.kt:1048`) binds the player and
  the request, publishes metadata, and calls `refreshState()`.
- **Metadata** is the title, the subtitle, the art URI and, for a film, the duration. It is rebuilt
  only when the key changes, so a per-second tick does not republish it.
- **`refreshState()`** maps the player to `PlaybackState`: buffering, ended as stopped, playing, or
  paused. It also publishes `nowPlaying: StateFlow<NowPlaying?>`. The TopNav mini-player pill, the
  in-app mini player and `AussieDreamService` read it.
- **The buttons the system may send:** play, pause, play/pause, stop, seek, fast forward and rewind
  by 10 s, and skip to next. Stop closes the player. Seek is ignored on a live request.
- **On dispose**, the player is detached and released, unless it is parked. A parked player keeps its
  connection and its listener, and `parkMinimized(player, request, onCleanup)`
  (`PlayerScreen.kt:1945`) saves the position when the viewer finally stops it.

## 5. The external-player handoff

Options stores `externalPlayerPkg`, or leaves it blank to ask Android every time.

`openExternalPlayer()` in `PlayerScreen` does this:

1. Pause the built-in player, so both do not stream at once.
2. Call `ExternalPlayerBridge.open(activity, request, positionMs, packageName)`. The position is 0 for
   live.
3. If it started, call `onClose()`. If no app can take the link, show "No external video player app
   found." and stay.

`ExternalPlayerBridge` builds the intent for each app:

| Extra | Who gets it |
|---|---|
| `title`, and `forcename` | Every player but VLC gets `forcename` too |
| `headers` | Flattened key/value `String[]`, the shape MX Player reads |
| `position` | A `Long` for VLC, an `Int` for the rest |
| `startfrom` | Vimu, MX and Just Player, same value as `position` |
| `return_result = true` | Every player, so the app is told how the film ended |

Two launch paths:

- **VLC.** `VideoPlayerActivity` is single-task and finishes on task launch, so it starts in its own
  task with `NEW_TASK or CLEAR_TASK`, and no pending state is kept. A result can never arrive, so
  storing one would leak the Activity.
- **Everything else.** `startActivityForResult` with `PLAY_REQUEST = 4714`.
  `MainActivity.onActivityResult` forwards it to `ExternalPlayerBridge.onActivityResult`, which reads
  the extras defensively (an external Parcelable can throw `BadParcelableException`), then parses the
  outcome: Vimu reports code 1 for finished and 4 for an error, and the rest send `end_by`.

The callback then decides the ending:

- **Finished, or at 90% or more:** mark watched, clear the position, remove the Watch Next entry,
  send a "stop" scrobble at 100%.
- **Past 5 s:** save the position, publish Watch Next progress, send a "pause" scrobble.
- **Live or transient:** nothing is saved and nothing is scrobbled.

## 6. Rules for new code

- Do not build an `ExoPlayer` by hand in a screen. Go through `PlayerScreen`, or add the option to
  `createPlayer`.
- Do not add a second HTTP client. The data source must stay on `Http`.
- Never block a frame on a seek, a scrobble or a save. `PlayerScreen` owns ticks and a scope for
  those.
- Live has no seek, no resume and no up-next. Check `isLive` before you add any of them.
- A `PlayRequest` URL can carry a credential. Do not log it, and do not paste it into a report.
- Tests: `CoreBuildFixesTest` covers the browser extras, the FPS probe, the seek ladder and the
  picture fit. `PlayerMedia3Test` covers the `BufferBudget` caps, the `OnDemandLoadControl`
  reserves and the `MkvSeekHeadFixDataSource` patch. A real stream still needs a box.

## Read next

- [secrets.md](secrets.md) before you log or paste a link
- [components.md](components.md) for the player controls
- [testing.md](testing.md) for the tests that cover it
