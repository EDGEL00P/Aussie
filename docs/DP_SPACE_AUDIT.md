# dp and space audit — every number the layout spends

Read-only audit of the layout code, 11 December 2026. No UI code was changed and no build
was run. Every figure below comes from `app/src/main/java/com/aussie/tv/ui/*.kt` (35 files,
31 of them with dp literals), counted with `grep` over the source, not from a screenshot.

## What a dp is here

The Shield TV runs the UI at 960 × 540 dp, so 1 dp = 2 px at 1080p. Every dp below is a
layout unit on that grid. The safe frame is `SAFE_SIDE = 48.dp` and `SAFE_TOP = 27.dp`
(`Root.kt:65-66`), applied once in `Root` at 387 and 546.

## The headline numbers

| Measure | Count |
|---|---|
| dp literals in the UI | **1 320** |
| Distinct dp values | **114** |
| Distinct values below 100 dp | 59 |
| Named dp constants (`val X = N.dp`) | **21**, in 8 files |
| Files with dp literals | 31 of 35 |
| `Spacer(Modifier.height(...))` | 194 |
| `Spacer(Modifier.width(...))` | 145 |
| `Arrangement.spacedBy(...)` | 115 |
| `padding(...)` calls | 181 |
| `RoundedCornerShape(N.dp)` | 134 uses, 14 values |
| Glyph sizes | 14 values (9 … 40) |

The whole spacing language is 21 named values. Everything else is typed inline. `Chrome.kt`
is the only file that treats its numbers as a system (`BarPadV`, `TabItemHeight`,
`TabSpace`, `TrackPad`, `TopNavHeight`, `TabBarHeight`); the other 1 200-odd literals are
per-composable choices.

## The distribution

| dp | Uses | dp | Uses | dp | Uses |
|---|---|---|---|---|---|
| 6 | 136 | 16 | 54 | 28 | 16 |
| 10 | 131 | 2 | 49 | 48 | 15 |
| 12 | 107 | 18 | 49 | 0 | 14 |
| 8 | 101 | 1 | 48 | 9 | 13 |
| 4 | 81 | 3 | 46 | 36 | 12 |
| 14 | 79 | 22 | 27 | 26 | 12 |
| 20 | 22 | 5 | 21 | | |
| 56 | 19 | 24 | 19 | | |
| 40 | 17 | | | | |

The top 23 values carry 1 088 of the 1 320 literals (82%). The other 91 distinct values
carry 232 uses: a long tail of one-off heights, widths and cap values.

**Two spacing steps run side by side.** One is even-only: 2, 6, 10, 14, 18, 22. The other
is the 4 dp grid: 4, 8, 12, 16, 20, 24. The first family out-votes the second — 6 (136),
10 (131) and 14 (79) together beat 4 (81) and 8 (101) — so the code has no single rhythm
to round to. Nine of the twenty most used values are not multiples of 4: 6, 10, 14, 2, 18,
1, 3, 22, 5.

**159 literals are odd** (12% of the file set): 1 dp (48 uses), 3 dp (46), 5 dp (21), 9 dp
(13), 7 dp (8), 13 dp (8), 15 dp (9), 11 dp (3). At 2× density these still land on whole
pixels (1 dp = 2 px, 3 dp = 6 px), so they do not blur. They do break any hope of a
4 dp rhythm: a 9 dp gap next to a 10 dp gap is a 2 px difference no designer chose.

## Same element, different number

These are the places where the same visual job is done with different values, taken from
the source line by line.

### Dialog width is scaled, not capped — the one real bug

`DialogFrame` (`Widgets.kt:761-762`) chains two modifiers in this order:

```kotlin
.widthIn(max = width)
.fillMaxWidth(0.94f)
```

`fillMaxWidth` sets the child's width to 94% of whatever max `widthIn` passes in, so the
caller's `width` is multiplied by 0.94 instead of being a ceiling. With a 960 dp screen:

| Called with | Rendered width |
|---|---|
| 520 | 489 |
| 640 | 602 |
| 720 | 677 |
| 780 | 733 |
| 820 | 771 |
| 902 | **848** |
| 980, 1060, 1080, 1100, 1200, 1320 | 902 |

Seventeen call sites ask for a width. Only seven widths come out. The two SEE ALL dialogs
were changed to `902.dp` (`OnDemandHome.kt:218`, `:329`) on the belief that 902 is what
comes out; they render 848. Eight call sites (`StreamFinder` 1080 twice,
`UniversalSearchDialog` 1060, `OnDemand` 1100, `OnDemand`/`OnDemandHome` 1200,
`ActorDetail` 1320, `OptionsScreen` 980) ask for a number the screen cannot produce.
`docs/REAL_ESTATE_AUDIT.md` repeats the 902 figure, so the note and the code agree with
each other and both are 54 dp wide of the render.

The order is the cause. `fillMaxWidth(0.94f).widthIn(max = width)` caps at
`min(width, 902)` and each caller gets what it typed.

### The LIVE sensor dot: five sizes

The same `Glyph.Sensors` "live" mark:

| Size | Where |
|---|---|
| 9 dp | `HomeScreen.kt:711`, `LivePreview.kt:124`, `Tiles.kt:148` |
| 11 dp | `Tiles.kt:98` |
| 12 dp | `HomeScreen.kt:578`, `HomeScores.kt:309`, `SportsScreen.kt:800` |
| 14 dp | `PlayerScreen.kt:1564` |
| 15 dp | `SportsScreen.kt:225`, `:515`, `:912` |

Two cards side by side on Home use 12 dp and 9 dp for the same mark.

### Corners: 14 values, four of them for cards

`0, 1, 2, 3, 4, 5, 6, 8, 10, 12, 14, 18, 20, 22` — 134 uses. 6 dp leads (41) because
`ChannelLogo` defaults to it (`Tiles.kt:47`), but Home cards use 8 dp
(`HomeScreen.kt:75`), a channel tile uses 6 dp, a credit poster 4 dp
(`ActorDetail.kt:189`), and 3 dp is used 15 times for small badges and pills. 1, 5, 14,
18, 20 and 22 appear once or twice each: they are one-off guesses, not a scale.

### Grid gaps

| Grid | Gap | Source |
|---|---|---|
| Live wall, 5 fixed columns | 16 dp | `LiveScreen.kt` |
| Sports, 4 fixed columns | 16 dp | `SportsScreen.kt:281` |
| Apps, 5 fixed columns | 10 dp | `AppsScreen.kt:92` |
| Poster grids | 10 dp | `OnDemandHome.kt:223`, `OnDemand.kt:216`, `ActorDetail.kt:249` |
| Detail lists | 10 / 12 / 16 dp | `OnDemand.kt:361`, `:498` |
| Weather panels | 12 dp | `WeatherScreen.kt:242` |
| Weather radar | 14 dp | `WeatherRadar.kt:144` |

The minimum card size also has no single value: `GridCells.Adaptive` is asked for 120 dp,
126 dp, 150 dp and 180 dp in four places, and `Fixed(4)`/`Fixed(5)` in three more. The
card gap and the card width therefore change from screen to screen without a rule.

### Gaps the viewer can reach with the remote

Focus borders are 1–2 dp (`Widgets.kt:242`). Several focusable rows are separated by less:

| Gap | Where |
|---|---|
| 1 dp | `OptionsScreen.kt:1157`, `:1316`, `:1362`, `:1366` — bordered setting rows |
| 2 dp | `OptionsScreen.kt:402`, `WeatherScreen.kt:405` |
| 3 dp | `AppsScreen.kt:128`, `GuideView.kt:283`, `:506`, `WeatherRadar.kt:325` |

A 1 dp gap between two rows that each draw a 1 dp border leaves 2 px between two 2 px
lines. On focus the two rows read as one block, and the gold ring has no gap to separate it
from the neighbour. `TabSpace = 1.dp` in the nav is the same choice, and there it is
deliberate (one track, one sliding rule) — in a settings list it is not.

### Titles, rows and the gaps under them

Spacer heights next to a heading in four files: 6, 8, 10, 12, 18 dp (`HomeScreen.kt:224`,
`:434`, `:439`; `OnDemandHome.kt:258`, `:355`; `BroadcastScreen.kt:194`, `:272`, `:441`,
`:447`). The gap under a section title is a free choice on every screen, so the same
"title, then its row" construct sits at a different height on Home, On demand and YouTube.

## Where the tokens stop

`Chrome.kt` publishes `TopNavHeight` and `TabBarHeight`, but 56 dp is still typed 19 times.
Only two of those are tab bars (`Chrome.kt:209` defines it); the rest are row frames that
re-type the number (`Widgets.kt:264`, `:368`, `BroadcastScreen.kt:492`,
`UniversalSearchDialog.kt:183`, `WeatherRadar.kt:310`). `RowFrame` height is a de-facto
token that no file owns.

The same holds for the vertical margin in `DialogFrame`: `heightIn(max = screenHeight - 56.dp)`
and `padding(28.dp)` are both inline, so the 28 dp margin is written once and its double is
written as 56.

## Defects, worst first

1. **Dialog width is multiplied, not capped.** `Widgets.kt:762` scales every dialog by 94%
   of its `widthIn` limit, so 902 dp renders 848 dp and 8 of 17 call sites ask for widths
   the screen cannot reach. The SEE ALL "fix" and `docs/REAL_ESTATE_AUDIT.md` both quote 902.
2. **Two spacing steps, no rhythm.** 6/10/14/18/22 against 4/8/12/16/20/24. The six most
   used values (6, 10, 12, 8, 4, 14) are 635 of 1 320 literals, and they cannot all be
   right: 6 dp and 8 dp do the same job in different files.
3. **21 tokens for 1 320 literals.** There is no `Space`, `Radius` or `Icon` scale, so a
   change to the row rhythm means editing 31 files, and nothing stops the next screen from
   inventing 9 dp.
4. **One element, five sizes.** The LIVE sensor mark is 9, 11, 12, 14 and 15 dp, including
   two sizes on the same Home screen.
5. **Four radii for cards** (3, 4, 6, 8 dp) plus six one-off radii (1, 5, 14, 18, 20, 22).
6. **1–3 dp between focusable rows** in Options, Apps, Guide and Weather. Focus rings
   touch, so the viewer cannot tell which row has focus from the gap alone.
7. **339 explicit Spacers** against 115 `spacedBy` calls. Each Spacer is a layout node and
   an unnamed number; `spacedBy` states the gap once per list.
8. **`TabBarHeight` exists but only the tab bar uses it.** Other rows re-type 56 dp, and
   `RowFrame` is 56 in two files with no shared constant.

## Recommendations, in order of gain

1. **Fix the dialog width.** Swap the two modifiers to
   `fillMaxWidth(0.94f).widthIn(max = width)` in `Widgets.kt`, then delete the widths above
   902 or keep them as documentation. That is one line and it gives every dialog the width
   it asks for.
2. **Pick one step and round to it.** The 4 dp grid holds every value the design uses
   except the even-only family, and 6→8, 10→8/12, 14→16, 18→20, 22→24 are all 2 dp moves
   the eye will not notice at 2× density. Keep 1 and 2 dp only for hairlines and borders.
3. **Add three small token objects** next to `SAFE_SIDE` in one file:
   `Space` (4, 8, 12, 16, 24), `Radius` (4, 8, 12), `Icon` (12, 15, 18, 24). Map the 21
   existing constants into them and let new code read the tokens. Do not add a token for a
   value used once.
4. **One LIVE mark size**, chosen from the icon scale, in the shared glyph helper.
5. **Raise focus gaps to 8 dp** where two rows are both focusable, or drop the border on
   the row behind the focus ring. 1 dp is only correct inside the tab track.
6. **Replace height/width Spacers with `Arrangement.spacedBy`** in lists and rows; keep a
   Spacer only where a gap sits between two unrelated groups.
7. **Give `RowFrame` a named height** (56 dp, or put it on the scale) so the two files that
   type it cannot drift.

## What this audit could not check

- No device view and no build. Every number is read from the source. The dialog-width
  finding follows from Compose modifier order (`widthIn` passes a max, `fillMaxWidth`
  takes 94% of it), not from a measurement on the Shield; open one dialog on the device to
  confirm 848 dp.
- System font scale was not tested. Every dp here is layout only; text is in sp and will
  change the real gaps inside cards.
- The 960 × 540 dp grid comes from the 96 px margin comment in `Root.kt` and the "864 dp
  frame" in `Chrome.kt`. If the box runs another density, the dp figures hold and the pixel
  figures do not.
- Colour and type are out of scope; `Palette.kt` holds no dp and was not audited here.

## Read next

- [DESIGN.md](../DESIGN.md) for the grid these numbers follow
- [REAL_ESTATE_AUDIT.md](REAL_ESTATE_AUDIT.md) for the frame budget
- [components.md](components.md) for the parts that own the space
