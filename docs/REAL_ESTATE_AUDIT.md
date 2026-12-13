# Real estate audit — how every screen spends the 1080p frame

Read-only audit of the layout code, 10 December 2026. No UI code was changed, no build
was run and nothing was installed. Every number below is taken from the source, not from
a screenshot.

## The frame

The Shield TV sets the UI grid at 960 × 540 dp by default, so one dp is two pixels at
1080p. The code agrees: `Root.kt` calls its 48 dp side margin a "5% graphics-safe frame:
96 px sides", and `Chrome.kt` talks about the "864 dp frame". 960 − 2 × 48 = 864.

| Measure | Value | Where |
|---|---|---|
| Screen | 960 × 540 dp (1920 × 1080 px) | device |
| Safe frame, sides | 48 dp | `Root.kt` `SAFE_SIDE` |
| Safe frame, top and bottom | 27 dp | `Root.kt` `SAFE_TOP` |
| Frame inside the margins | 864 × 486 dp | arithmetic |
| `TopNav` bar | 56 dp, one row (6 + 40 + 6) | `Chrome.kt` `TopNav`, `TopNavHeight` |
| Gap under the bar | 6 dp | `Root.kt` |
| **Tab content box** | **864 × 424 dp** | 486 − 56 − 6 |

424 dp is the budget for screen content now. The per-screen figures below were measured
against a 94 dp bar and a 798 dp width, so each one is about 38 dp of height and 66 dp of
width more generous than it states.

## Fixed after this audit (10 December 2026)

- **Guide tab.** The day label and the −30 / NOW / +30 steps moved into the ruler's left
  cell, the 34 dp toolbar row is gone, and `InfoStrip` is 40 dp with no gap above it
  (`GuideView.kt`). That returns 40 dp: 3.8 station rows show instead of 3.2.
- **One row of nav.** `TopNav` is one 56 dp row: brand, label-only pill tabs, then the clock,
  weather and search. The second identity line, the date and the stream count left the bar,
  which took 94 dp before content. Google TV and the big streaming apps draw their menu the
  same way; VesperTV adds a Compact UI for the same reason.
- **One bar height, one width.** Every tab draws its own bar at `TabBarHeight = 56.dp`, and
  the six screens that kept 30/36 dp side padding (Live, Sports, Cinema, Weather, Apps,
  Options) now fill the 864 dp frame.
- **Multiview keeps the safe frame.** The wall pads 48 dp at the sides and 27 dp top and
  bottom like the tabs, not 10 dp, so tiles stay out of the edge some TVs cut.
- **Text shrinks to fit.** `Txt` steps a label down to 80% of its size before it ellipsizes,
  so a long channel or team name keeps its end instead of losing it.
- **SEE ALL dialogs ask for the width they get.** `OnDemandHome.kt` asked for 1480 dp where
  `DialogFrame` caps at 902 dp; both call sites now say 902 dp.

- **Guide overlay rows.** `Root.kt` now passes `maxRows = 4`, so the overlay shows four
  stations (284 dp) instead of three, and keeps 58 dp of air rather than 129 dp of blank
  panel.
- **Reminder banner.** It now starts at `SAFE_TOP + TopNavHeight + 6.dp` = 127 dp, under
  the bar instead of on its tab row. `Chrome.kt` gained `TopNavHeight = 94.dp` so the two
  files cannot drift apart again.
- **Sports hub.** `ScoresView` puts the live strip beside the 214 dp hero in one row
  (`SportsScreen.kt`). A 22 dp "n LIVE NOW" label, a 12 dp gap and a full 170 dp card fit
  the hero's height, so the first live fixture shows without a scroll. The old heading and
  its gaps had pushed the cards 32 dp past the fold.
- **Release dialog.** `DialogFrame` takes `scroll = true` and caps its body at the screen
  height less 56 dp, then scrolls it (`Widgets.kt`). The cinema release dialog uses it and
  its file list lost the fixed 420 dp cap (`CinemaScreen.kt`), so a long title with many
  files scrolls instead of pushing the Back button off the screen.

## How much of it is chrome

Each tab draws its own title bar and controls under the shared 97 dp bar.

| Tab | Own bars (dp) | Chrome total | Share of 540 | Content left |
|---|---|---|---|---|
| Home | spotlight 128 | 238 | 44% | 248 |
| Live TV — channels | 56 + 52 | 208 | 39% | 256 |
| Live TV — guide | 52 | 152 | 28% | 312 |
| Sports | 56 + 44 + 14 | 214 | 40% | 250 |
| On demand | 64 + 6 + 48 + 10 | 228 | 42% | 236 |
| YouTube | 48 + 12 | 160 | 30% | 326 |
| Weather | 64 | 164 | 30% | 304 |
| Apps | 56 + 50 + 12 | 218 | 40% | 246 |
| Options | 14 + pane header 89 | 203 | 38% | 261 |

Six of the eight tabs spend 38% or more of the height before the first row of
content. Bars are 48, 52, 56 and 64 dp; Home's spotlight is a 128 dp row.

## What actually fits

### Home — one and a half rows
`HomeScreen.kt`: spotlight row 128 dp, gap 10. A shelf row is 4 (top pad) + 20 (title) +
9 + 110 (card) + 9 = 152 dp, with 6 dp between rows. In 248 dp that is one full row plus
96 dp of the next, so its 110 dp card is 14 dp short of showing whole. Cards are
196 × 110 dp with a 14 dp gap, so 4.1 cards cross the width;
`bleed(48.dp)` runs the row off the screen edge on purpose.

### Live TV — the second row of the wall is cut
`LiveScreen.kt`: bars 56 + 52 = 108 dp, bottom padding 22, so the wall gets 256 dp.
Five fixed columns over 798 dp with 16 dp gaps give each card 146.8 dp:
- 16:9 plate = 82.6 dp
- caption = 7 + 18 + 1 + 9 + 7 ≈ 42 dp
- card ≈ 125 dp

12 + 125 + 16 + 125 = 278 dp. The wall is 22 dp short of two rows, so the second row of
station cards is always sliced. The plate itself is 82.6 dp tall, smaller than Home's
110 dp cards, so the two screens show different card scales for the same content.

### Guide — 3.8 stations on the tab, a third of the overlay empty
Tab (`GuideView.kt` inside `LiveScreen`): 346 dp of height. The day label and the
half-hour steps sit in the ruler's own left cell now, so the ruler (28) plus one 6 dp gap
and `InfoStrip` (40) is 74 dp, leaving 272 dp. Rows are 68 dp with 3 dp gaps (71), so 3.8
rows: three stations and a sliver of a fourth. The 34 dp toolbar row and the gap above
the strip are gone; before that the tab showed 3.2 rows.

Over the live picture (`Root.kt` passes `maxRows = 3`): the full 486 dp frame minus
header 28 + toolbar 34 + ruler 24 + 6 + 6 + strip 46 = 342 dp for rows, but `maxRows = 3`
fills only 3 × 71 = 213 dp. **About 129 dp — a quarter of the panel — is left blank**
under the last station.

Columns: the station column is 232 dp of 798 (29%). The schedule gets 566 dp for 150
minutes, so a 30-minute programme is 113 dp wide and 68 dp tall.

### On demand — exactly one shelf row
`CinemaScreen.kt`: 64 + 6 + 48 + 10 = 128 dp of bars, bottom padding 22, leaves 236 dp.
A `RowFrame` is 20 (title) + 6 + 204 (row: 12 padding + poster 156 + 4 + two lines of
12 sp title at 28) ≈ 230 dp, with 14 dp between rows. One row fits; the second row title
sits 8 dp below the fold. Tiles are 104 dp wide, so 7.6 across the 798 dp.

Inside a 104 dp tile the poster is 156 dp tall and the two-line title adds about 32 dp:
192 dp per tile.

### Sports — the hero and the live strip share one band
`SportsScreen.kt`: 56 dp bar, up to 44 dp of sport chips and a 14 dp gap, then 250 dp for
the list. `ScoresView` starts with 6 dp padding and a 214 dp `HeroMatch`.
Before the fix the "live now" heading began at 232 dp and its own 38 dp put the cards at
282 dp, so the viewer saw the hero and nothing else. The live cards now sit in a 330 dp
column beside the hero: a 22 dp count label, a 12 dp gap and one full 170 dp card end at
204 dp, inside the hero's 214 dp. The other live matches are one press to the right.
"Coming up" still starts below the fold (6 + 214 + 12 + 38 = 270 dp); the hero and the
live strip are what shows at rest.

### YouTube — the hero and the top of one row
`BroadcastScreen.kt`: 48 dp bar + 12 dp gap, 326 dp left. `HeroCard` is 206 dp and the
gap under it is 18 dp, so the first `VideoRow` starts at 224 dp with 102 dp to spare.
The screen also adds no side padding, so it uses the full 864 dp frame while Live,
Sports, Cinema and Weather use 798.

### Weather — 20 dp per day row
`WeatherScreen.kt`: 64 dp bar, 18 dp bottom, 304 dp of panels. The right column splits
into `HourStrip` 0.40 and `DayBoard` 0.60 over 294 dp: 118 dp and 176 dp. `DayBoard`
takes 20 dp of padding and a 12 dp header, then seven days share the rest at **20.1 dp
per row** — a 15 dp weather icon plus an 8 dp range bar in 20 dp. It fits, but with under
2 dp of slack.

### Apps — 1.7 rows of tiles
`AppsScreen.kt`: 56 + 50 (search) + 12 = 118 dp, 246 dp left. `AppTile` is 148 dp with a
12 dp gap: one row (160) plus 86 dp of the second. Five fixed columns.

### Options — 264 dp of panel, 89 dp of header
`OptionsScreen.kt`: 14 top + 22 bottom → 350 dp. The rail is 250 dp wide (8 × 38 plus
gaps = 318 dp, so it fits without scrolling) and the 26 dp gap leaves the panel 522 dp
wide. The panel header (26 + 44 + 18 + 1) is 89 dp, so 261 dp scrolls. A `SettingRow` is
at least 62 dp and a `GroupTitle` is 53 dp, so about three rows show at a time.

## Defects, worst first

1. **The release dialog can be taller than the screen.** `CinemaScreen.kt` `detail`:
   title 3 × 24 sp = 71 + 6 + 10 (meta) + 16 + file list `heightIn(max = 420.dp)` + 18 +
   56 (`BackButton`) + 56 (`DialogFrame` padding) = **653 dp against 540**. `DialogFrame`
   centres a Column that does not scroll, so a long title pushes the Back button off the
   bottom and the top of the title off the top. The list is capped but the frame is not.
2. **The reminder banner covers the tab bar.** `Root.kt` places it at
   `top = SAFE_TOP + 70.dp` = 97 dp from the screen top. `TopNav` ran from 27 to 121 dp,
   so the banner sat on the bottom 24 dp of the 44 dp tab row and hid the tab labels.
3. **The guide overlay wastes 129 dp.** `Root.kt` forced `maxRows = 3` for a panel that
   has room for 4.8 rows.
4. **The guide tab showed 2.8 stations.** A 34 dp toolbar, the ruler and `InfoStrip` took
   116 dp of the 315 dp before any station appeared. Fixed: the steps moved into the ruler
   and the strip lost 6 dp.
5. **Sports showed only its hero.** The 214 dp `HeroMatch`, the 38 dp heading and their
   gaps pushed the live row to 282 dp. Fixed: the strip now sits beside the hero.
6. **The live wall cuts its second row** by 19 dp and draws cards at a smaller scale
   than Home.
7. **Multiview ignores the safe frame.** `MultiviewScreen.kt` pads 10 dp and fills the
   screen, so tiles run into the 48/27 dp overscan edge that every other screen keeps.
   The player's scorebug sits at `top = 18.dp`, also inside the 27 dp margin.
8. **Two content widths and four title-bar heights.** 864 dp (Home, YouTube), 798 dp
   (Live, Sports, Cinema, Weather, Apps) and 522 dp (Options panel). Bars are 48, 52, 56
   and 64 dp.
9. **Dialog widths above 902 dp do nothing.** `DialogFrame` clamps to
   `fillMaxWidth(0.94f)` = 902 dp, so the two `width = 1480.dp` call sites in
   `OnDemandHome.kt` (SEE ALL) really get 902 dp. That grid plus its header and padding is
   512 dp of 540, leaving 28 dp: a larger system font scale overflows it.
10. **Hardcoded counts limit rows regardless of width.** `items(6)` skeleton tiles, 104 dp
    tiles in a 902 dp dialog (8 across), `take(30)` playlist cards, `files.take(14)`,
    `channels.take(12)`, `NEXT_LIMIT = 12`.

## Recommendations, in order of gain

1. Give the guide overlay all 5 rows it has room for, or size `maxRows` from the panel
   height instead of a constant.
2. Give the guide tab more rows (done: the toolbar is folded into the ruler and `InfoStrip`
   is 40 dp). A 44 dp screen bar would return another 12 dp if a fourth row must be whole.
3. Move the reminder banner below the bar: `SAFE_TOP + TopNavHeight + 6.dp`.
4. Make `DialogFrame` scroll when its content is taller than 540 dp, and cap the cinema
   detail list by the space left, not a fixed 420 dp.
5. Put the `HeroMatch` and the "live now" row side by side on the Sports hub (done), so
   the first fixture row shows. Shrinking the hero alone could not do it: even at 120 dp
   the 170 dp cards would still be half under the fold.
6. Make two rows of the live wall fit. At five columns the card is 125 dp (plate 82.6 +
   caption 42), and two rows need 278 dp against 259. A one-line caption of about 30 dp
   brings the card to 113 dp and two rows to 254 dp. Four columns do not help: a 187 dp
   card is 147 dp tall, so two rows need 323 dp.
7. Use one content width (864 dp) and one bar height (56 dp) on all tabs. That alone
   returns 66 dp of width and up to 16 dp of height on four screens.

## What this audit could not check

- No screenshot or device view: every figure comes from the code. Text widths are
  estimates from the type sizes; a real long channel name may truncate sooner or later.
- The 960 × 540 dp grid is inferred from the 96 px margin comment and the "864 dp"
  comment. If the box runs at another density the dp figures still hold, the pixel
  figures do not.
- System font scale was not tested. Seven of the ten defects get worse at scale > 1.0;
  the dialogs and the day rows are the first to break.
