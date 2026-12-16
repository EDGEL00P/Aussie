---
version: alpha
name: AUSSIE
description: Android TV launcher for a SHIELD. A dark room, white ink on black, one white accent — the fixed AUSSIE look.
omitted:
  - section: motion
    reason: The only motion is the focus lift, a scale token (see Elevation); durations are set per composable, not by a token.
  - section: components
    reason: Component shapes are built in Widgets.kt and Tiles.kt from the shared tokens below.
colors:
  ink: "#F5F5F7"
  ink-secondary: "#EBEBF5"
  ink-muted: "rgba(235, 235, 245, 0.45)"
  ink-on-accent: "#000000"
  focus: "#FFFFFF"
  success: "#32D74B"
  danger: "#FF453A"
  border: "rgba(255, 255, 255, 0.08)"
  border-strong: "rgba(255, 255, 255, 0.20)"
  palette:
    night: "#000000"
    panel: "#0D0D0D"
    panel-hi: "#1A1A1A"
    accent: "#F5F5F7"
    accent-strong: "#F5F5F7"
    secondary: "#8A8A8A"
    glow: "#FFFFFF"
typography:
  display-large:
    fontFamily: Inter
    fontSize: 114px
    fontWeight: 700
    lineHeight: 1.12
  headline-large:
    fontFamily: Inter
    fontSize: 64px
    fontWeight: 700
    lineHeight: 1.12
  body:
    fontFamily: Inter
    fontSize: 48px
    fontWeight: 400
    lineHeight: 1.38
  label-caps:
    fontFamily: Inter
    fontSize: 24px
    fontWeight: 600
    lineHeight: 1.3
  channel:
    fontFamily: Barlow Semi Condensed
    fontSize: 32px
    fontWeight: 600
    lineHeight: 1.18
spacing:
  base: 4dp
  xxs: 4dp
  xs: 8dp
  sm: 10dp
  md: 14dp
  lg: 20dp
  xl: 28dp
  xxl: 36dp
  section: 24dp
  gutter: 16dp
  row-gap: 22dp
  safe-h: 28dp
  safe-v: 16dp
  top-nav: 40dp
  tab-bar: 36dp
  hairline: 1dp
rounded:
  xs: 4dp
  sm: 8dp
  md: 12dp
  lg: 16dp
  xl: 20dp
  pill: 999dp
---

## Overview

AUSSIE is a launcher for a television in a dark room, read from about three metres away. It is a surf shop, not a dashboard: the screens sit on true black, and the type is the only thing that glows.

Two halves share one look. The TV half is Compose (`app/src/main/java/com/aussie/tv/ui/`). The phone half is the remote and setup pages the TV serves (`data/WebUi.kt`). Both read the same fixed palette, the same type scale and the same shapes.

`ui/Theme.kt` is the source of truth for values. This file records them and the reasons for them,
and ends with the voice rules.

## Colors

### The palette

One fixed look. The values are Apple's documented dark-mode system colours (Human Interface Guidelines): the grounds are true black and the two system greys, the accent is systemBlue, the saturated accent is systemIndigo, the muted tone is systemGray.

| Token | Job |
|---|---|
| night | the ground of the whole screen |
| panel | one step up: a list, a bar, a dialog |
| panel-hi | the step above that: a pressed row, a raised sheet, an input |
| accent | systemBlue — a filled button, a chip, the clock |
| accent-strong | systemIndigo — emphasis, a gradient end |
| secondary | systemGray — the muted tone for copy that matters less |
| glow | the one bloom colour on the phone pages |

Both accents are saturated system colours, so `ink-on-accent` is black: on systemBlue it is the highest-contrast pairing (5.7:1, against 3.7:1 for white), the same choice Material makes when it computes on-primary. `accent-strong` never fills a control; it marks the live item or closes a gradient, where its indigo reads clearly against the blue.

The ground stays: one true black behind the whole interface, and the ink never changes over it.

### The ink does not move

`ink`, `ink-secondary`, `ink-muted`, `focus`, `success`, `danger` and the two borders are set once in `Ink` and used by every screen. None of them change; the look is one fixed system.

This is the rule that keeps the app legible. The ink is identical over every surface, so nothing needs a second contrast pass. Near-white, not pure white: pure white glares in a dark room, and `#F5F5F7` holds up on anything the app can draw.

### Slot mapping

One palette feeds Material 3, so a Material component and a hand-written one agree:

| Palette field | M3 slot |
|---|---|
| night | background, surfaceDim, surfaceContainerLowest |
| panel | surface, surfaceContainer |
| panel-hi | surfaceVariant, surfaceContainerHigh |
| accent | primary, surfaceTint |
| accent-strong | inversePrimary, tertiary |
| secondary | secondary |

`success`, `danger`, `muted` and `accent-strong` have no M3 slot, so they are served through `ExtendedRoles` and read as `MaterialTheme.colorScheme.success` and friends. The reason: a new Material component must read the same palette as the old ones without the caller passing colours by hand.

Green means confirmed — a stream is cached, a key is valid. Red means failure and nothing else. The accent is never a status colour.

## Typography

Inter carries every word. Barlow Semi Condensed carries what ticks: channel names, the clock, the score. A narrow face fits more characters in a fixed row, and `digits()` asks for tabular figures so the clock does not jitter as the seconds change.

Sizes are sp in the code; the px values above are the pixel size at 1080p, where 1 dp = 2 px and 1 sp = 1 dp at the default font scale.

`display()` sets at 0.88 of the size asked for and `cond()` at 0.98. The reason is a font swap: Inter sets larger than the faces it replaced and Barlow narrower, so the scales compensate and a screen does not re-flow. Line heights are 1.12 for display and 1.18 for condensed, so a two-line title stays tight.

`body()` takes a size, and the screens use four bands. The 24 sp default is the top one and belongs to shelf and hero copy. Prose inside a panel steps down to 18–20 sp, dense rows and grid meta sit at 14–17 sp, and captions and metadata at 11–13 sp.

The reason is room, not taste. At three metres 24 sp is the comfortable size for copy that carries a screen. Inside a panel the same words compete with the artwork and a title, so they take one band less rather than push the panel wider. A caption is a label, not a paragraph: muted, one line, and never below 11 sp, which is the point where the lounge stops being able to read it.

Headlines get weight from size and black weight only — no thin strokes, no decorative faces. Thin strokes disappear on a television.

## Layout

The panel runs at 960 × 540 dp.

### The 4 dp grid

The base unit is 4 dp. At 1080p, 1 dp is 2 px, so one step of the grid is 8 px on the glass — small enough to look deliberate, large enough to be seen.

A new gap, inset or size comes from the grid: 4, 8, 12, 16, 20, 24, 28, 36. Two exceptions only:

- **1 and 2 dp** for hairlines: a border, a divider, the focus ring.
- **A fixed element size** such as a 40 dp bar or a 56 dp row, where a token already exists.

A spacing audit of 11 December 2026 measured the tree at 1 320 dp literals, 114 distinct values, and two rhythms running side by side — the even family 2, 6, 10, 14, 18, 22 against the grid. The token object still carries 10, 14 and 22 (the `Space` fields `sm`, `md` and `rowGap`), so the grid is the direction, not a description of every value in the tree. Rounding 6→8, 10→8/12, 14→16, 18→20 and 22→24 moves each value by one step, which the eye does not catch at this density; a 9 dp gap next to a 10 dp gap is a 2 px difference that reads as a mistake.

The reason for one rhythm is not tidiness. Rows that should look equal must measure equal, or the screen looks hand-made in the bad way.

### Frame

`safeH` and `safeV` inset the whole frame. Televisions crop a few percent from the edge, so nothing the remote must reach sits against it. `top-nav` and `tab-bar` set the two bars, and every screen reads them, so the bars cannot drift apart.

Shelves are rows that scroll sideways: a header, then cards, then no visible container — the artwork is the shape. `gutter` sits between cards, `row-gap` between rows, `section` between groups.

Between two rows that can both take focus, the gap is at least 8 dp. A 1 dp gap leaves 2 px between two 2 px focus rings, and the viewer cannot see which row is lit.

`TvLayout` owns the frame. `Overlay` owns every layer that floats over a picture — player chrome, guide, toast — so one overlay lines up with the next and with the frame under it.

## Elevation & Depth

On the TV, depth is a focus ring and a small focus lift. The lift shrinks as the surface gets wider, so a wide row never clips its ring: 1.015 for a full-width row, 1.04 for a chip or tab, 1.05 for a card, 1.06 for a prominent tile.

On the phone pages, depth is glass: a translucent panel over the black, a backdrop blur, a bright 1 px rim and one soft shadow under a sheet. One material, one strength. It never changes the palette, because the palette is the identity.

Nothing casts a large shadow on the TV. A dark room shows every grey box, and true black hides the seams.

## Shapes

Corners are small: 4 dp on badges, 8 dp on cards and tiles, 12 dp on panels, 16–20 dp on sheets. `pill` belongs to a short control only — a chip, a toggle, a status.

The reason is distance. A large radius on a 3 m screen reads as small and soft anyway, and it eats the corner of a small card for no gain. Crisp corners also let two cards sit 6 dp apart without looking rounded into each other.

## Voice & Content Strategy

Plain Australian English, spoken the way a shopkeeper speaks: friendly, short, no performance.
Sentence case for anything that is a sentence. Uppercase and wide tracking for labels, tabs and
buttons, because those are signs, not prose.

Keep sentences short and let the noun do the work. "Watch" is better than "Start watching now".
"Set as home" is better than "Make AUSSIE your default launcher experience".

No exclamation marks. No hype — no "unleash", no "seamless". No technical words in front of the
viewer: a viewer sees a channel and a time, not a stream URL, a codec or a provider's error name.
Numbers are numerals. Times are the way a guide prints them.

Programme names, channel names and titles keep the words the guide gave them. Do not Title Case
them, do not tidy them, do not translate them.

The feel, in words: a surf shop on the Queensland coast, late afternoon, the door still open.
Calm and a little worn; it never shouts and it does not sell. True black sits behind everything,
all year, and the interface is the bright counter over it. Paper for panels, glass for anything
floating. One bright rim and one soft bloom is all the shine the room can take.

## Do's and Don'ts

Do take every colour from `DesignPalette` in `ui/Theme.kt` — there is one fixed theme, and no screen introduces another.

Do take ink from `Ink`, gaps from `Space`, corners from `Radii`.

Do keep the ground visible. A panel is smoked glass, never a solid card pasted on the black.

Do use one size for one repeated mark. The LIVE dot has had five sizes (9, 11, 12, 14, 15 dp) across the app; pick one from the icon scale and use it.

Do put a real token on a repeated number. `56 dp` is typed 19 times for rows the tab bar already names.

Don't write a hex code outside `Theme.kt` and `WebUi.kt`.

Don't add a dp value that is not on the 4 dp grid, unless it is a hairline or an existing fixed size.

Don't put `accent-strong` on two things in one view. It marks the one action or the one live item.

Don't use pure white for body text. `ink` is slightly warm for a reason.

Don't use red or green for decoration.

Don't separate two focusable rows by 1–3 dp.

## Read next

- [docs/decisions.md](docs/decisions.md) for the decisions behind the features
- [STYLE.md](STYLE.md) for the Kotlin and resource rules
- [docs/components.md](docs/components.md) for the parts that already exist
