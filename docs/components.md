# Shared components

The parts every screen is built from. They live in three files:

- `app/src/main/java/com/aussie/tv/ui/Widgets.kt` — frames, text, focus, buttons, dialogs, art.
- `app/src/main/java/com/aussie/tv/ui/Tiles.kt` — the cards and tiles a shelf draws.
- `app/src/main/java/com/aussie/tv/ui/Chrome.kt` — the top bar and the tab list.

The rule behind them: a screen draws its own content, never its own frame. A focus ring, a dialog
edge, a progress state or a card shape belongs here, so the next screen gets the same one.

## Widgets.kt

### Frames and layout

| Component | What it is | Use it instead of |
|---|---|---|
| `PageFrame(onDismiss) { }` | A full-screen page that slides over the tabs, like a title page | A full-size `Dialog` or a new screen route |
| `Modifier.pagePadding()` | Safe-frame padding for content inside a `PageFrame` | Typing `28.dp` and `16.dp` by hand |
| `DialogFrame(onDismiss, width, scroll, allowOverPlayer, topAligned)` | The one dialog panel: glass edge, capped height, safe margins, hides under the player | A bare `Dialog` or a `Card` with a border |
| `Hairline()` | A 1 dp divider | A `Box` with a height and a colour |
| `FocusReturn(tick, requester)` | Puts focus back after the screen behind was rebuilt | Requesting focus at the top of a composable |

`DialogFrame` already handles the cases that go wrong by hand: it takes 94% of the screen and then
caps at `width`, keeps clear margins on both axes, hides while the player is up unless
`allowOverPlayer` is set, and has `topAligned` for dialogs with a text field, where the TV keyboard
rises from the bottom.

### Text

| Component | What it is |
|---|---|
| `Txt(text, style, maxLines, overflow, align)` | The only text primitive. It shrinks to fit rather than clipping, with a floor of 11 sp, and turns `★ ♥ ♡ ✓ ↺ ⏰ ↓ −` into the real icons |
| `Glyph` and `GlyphIcon(kind, size, tint)` | The Material Symbols Rounded set. `brand = true` keeps an official colour |
| `IconLabel(glyph, text, style, tint)` | A glyph beside a short label |
| `RatingBadge(rating, style)` | Star plus score |
| `Chip(text, colour, glyph)` | A small pill for a status or a provider |

Use `Txt` for every word on screen. A `BasicText` or `Text` call written by hand loses the shrink
floor and the inline icons.

### Focus and buttons

| Component | What it is |
|---|---|
| `Focusable(...) { }` | The focusable surface: ring, 180 ms lift, optional long press (`onLongClick`), click sounds, hover focus, glass fill. `scaleTo` takes a `FocusScale` value |
| `PrimaryButton(text, onClick, glyph)` | The one action a panel wants |
| `GhostButton(text, onClick, glyph)` | A quiet action beside it |
| `BackButton(onClick)` | Arrow plus BACK, so every page leaves the same way |
| `BarActions(actions)` | A screen bar that measures its buttons and moves the rest behind one MORE |
| `SegmentBar(options, selected, icons, onSelect)` | A row of short choices under a screen title |
| `SectionTitle(index, title, trailing)` | The numbered section header with a rule |

If a thing can take focus, wrap it in `Focusable`. Do not build a `clickable` + `border` +
`animateFloatAsState` by hand: that is where focus rings drift apart between screens.

### Dialogs and states

| Component | What it is |
|---|---|
| `MessageDialog(title, message, primary, onPrimary, secondary?)` | A title, a sentence and one or two actions |
| `TextInputDialog(title, hint, initial, onConfirm)` | A field with Save and Cancel, focus handed to DOWN, no keyboard pop |
| `LoadingPanel(title, source, message, onRetry, onBack)` | Nothing for 400 ms, a sweep line to 3 s, then a panel that names the source and offers a way out |
| `EmptyPanel(title, message, action?)` | The empty state with an optional action |

The three-stage `LoadingPanel` exists so a fast load shows nothing at all. A spinner that appears
for 200 ms reads as a flicker.

### Artwork

| Component | What it is |
|---|---|
| `RemoteImage(url, label, fallbackUrl, maxPx)` | An LRU-cached remote image with an initials fallback |
| `ArtPlate()` | The plate behind artwork that has not loaded: theme gradient and one warm light |
| `Backdrop(wallpaper)` | What sits behind every screen: the wallpaper or the theme photograph, with two scrims |
| `teamTint(hex)`, `readable(colour)`, `monogram(name)` | Club colour lifted until it reads, and three-letter crest initials |

A missing image must go through `RemoteImage` or `ArtPlate`. A plain `Image` with no fallback
leaves a hole in the artwork.

## Tiles.kt

| Component | Content | Use it when |
|---|---|---|
| `ChannelLogo(channel)` | The station plate | A logo is needed without a card: the guide column, a tile, a row |
| `ChannelTile(channel, onClick)` | Channel card, 16:9 plate, name and group | A plain station in a grid |
| `LiveChannelCard(channel, now, nowMs, favourite)` | Plate, what is on now, progress, favourite mark | The Live tab, where the guide matters |
| `MovieTile(channel, onClick)` | Plate with a MOVIE chip | A provider's film in the live list |
| `DebridTile(item, onClick)` | Title, size, provider and status | The Debrid library |
| `AppTile(entry, badge, onLongClick)` | App icon, name, badge | The Apps grid |
| `FolderTile(folder, entries, onLongClick)` | 2×2 icon mosaic and a count | An app folder |
| `DayTile(day, isToday)` | One forecast day | The weather strip |

A tile owns its shape, its focus behaviour and its gradients. Build a shelf from these; do not
copy one into a screen and change a corner radius.

## Chrome.kt

| Component | What it is |
|---|---|
| `Tab` enum | The seven tabs, in rail order: `label`, `labelRes`, `index`, `glyph`, `tools` |
| `TopNav(current, clock24, weather, onSelect, onSearch, ...)` | The one header: tabs, clock, weather, search, and MORE for what does not fit |
| `shortWeather(code)` | The one-word weather label the bar shows |

A new tab is an entry in `Tab` plus a branch in `ui/Root.kt`. Nothing else changes: the bar
measures its labels and moves the overflow into MORE on its own.

## When to write a new component

Write one when the thing appears three times or is likely to, and it has behaviour rather than
only shape: focus, a state machine, a cache, a fallback. Put it in the file that matches its job —
a frame in `Widgets.kt`, a card in `Tiles.kt`, a bar in `Chrome.kt` — and add a row to this page.

Do not write one for a single screen's layout. A one-off arrangement of `Row`, `Column` and
`Spacer` belongs in that screen.

## Rules that come with them

- Gaps from `Space`, corners from `Radii`, lifts from `FocusScale`. No literals.
- Colour through `MaterialTheme.colorScheme.*`; no hex.
- Text through `Txt`, with a size from the bands in `DESIGN.md`.
- Strings through `stringResource`, not a literal.
- A component that grows a third state belongs in a shared file, not in the fourth screen that
  copies it.

The visual reasons are in `DESIGN.md`. The Kotlin rules are in `STYLE.md`.

## Read next

- [DESIGN.md](../DESIGN.md) for the values
- [MOOD.md](../MOOD.md) for the feel
- [STYLE.md](../STYLE.md) for the code rules
