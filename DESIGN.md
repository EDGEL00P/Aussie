---
version: alpha
name: AUSSIE
description: Android TV launcher for a SHIELD. A retro surf shop at late afternoon — cream ink on a deep seasonal ground, one accent per pack, twelve seasonal palettes.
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
  packs:
    summer:
      night: "#0A1116"
      panel: "#142129"
      panel-hi: "#1F313D"
      accent: "#F5EFE6"
      accent-strong: "#F4A261"
      secondary: "#9EB3BE"
      glow: "#6EA8FE"
    autumn:
      night: "#120D0A"
      panel: "#211813"
      panel-hi: "#32241D"
      accent: "#F7EFE7"
      accent-strong: "#E07A3C"
      secondary: "#B8A394"
      glow: "#D9A05B"
    winter:
      night: "#0A0E14"
      panel: "#131B26"
      panel-hi: "#1E293A"
      accent: "#EEF3F8"
      accent-strong: "#6EA8FE"
      secondary: "#96A7BA"
      glow: "#38BDF8"
    spring:
      night: "#0B110D"
      panel: "#152019"
      panel-hi: "#213127"
      accent: "#F4F6EE"
      accent-strong: "#E5C158"
      secondary: "#9FB2A3"
      glow: "#4ADE80"
    christmas:
      night: "#110B0C"
      panel: "#1E1416"
      panel-hi: "#2E1E21"
      accent: "#F8F2EE"
      accent-strong: "#E25555"
      secondary: "#B29E9F"
      glow: "#32D74B"
    newyear:
      night: "#0B0B12"
      panel: "#161624"
      panel-hi: "#242438"
      accent: "#F6F5FA"
      accent-strong: "#F2C94C"
      secondary: "#A2A2B8"
      glow: "#818CF8"
    australiaday:
      night: "#0A1017"
      panel: "#131E2B"
      panel-hi: "#1E2E42"
      accent: "#F5F3EC"
      accent-strong: "#FFB703"
      secondary: "#99ACBF"
      glow: "#38BDF8"
    easter:
      night: "#0F0D14"
      panel: "#1C1826"
      panel-hi: "#2B253A"
      accent: "#F5F1FA"
      accent-strong: "#C084FC"
      secondary: "#A9A0B8"
      glow: "#F472B6"
    anzac:
      night: "#110B0B"
      panel: "#1E1414"
      panel-hi: "#2E1E1E"
      accent: "#F5EFEA"
      accent-strong: "#E85B48"
      secondary: "#AF9D9B"
      glow: "#D99A45"
    labourday:
      night: "#0B0F12"
      panel: "#151E24"
      panel-hi: "#212E36"
      accent: "#F3F6F8"
      accent-strong: "#38BDF8"
      secondary: "#98A9B4"
      glow: "#60A5FA"
    kingsbirthday:
      night: "#0E0B14"
      panel: "#1A1526"
      panel-hi: "#28213A"
      accent: "#F4F1FA"
      accent-strong: "#A78BFA"
      secondary: "#A59DB8"
      glow: "#818CF8"
    halloween:
      night: "#120C08"
      panel: "#211610"
      panel-hi: "#332218"
      accent: "#F7F1EA"
      accent-strong: "#FF7A1A"
      secondary: "#B5A194"
      glow: "#C084FC"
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

AUSSIE is a launcher for a television in a dark room, read from about three metres away. It is a surf shop, not a dashboard: a photograph of a real Australian place fills the screen, and the interface sits on top of it like a smoked-glass counter over a poster.

Two halves share one look. The TV half is Compose (`app/src/main/java/com/aussie/tv/ui/`). The phone half is the remote and setup pages the TV serves (`data/WebTheme.kt`). Both read the same twelve palettes, the same type scale and the same shapes, so a theme switch lands on the phone at the same time as on the TV.

`ui/Theme.kt` is the source of truth for values. This file records them and the reasons for them. `STYLE.md` records the mood and the voice.

## Colors

### The twelve packs

Four seasons and eight holidays. Each pack carries seven colours:

| Token | Job |
|---|---|
| night | the ground of the whole screen |
| panel | one step up: a list, a bar, a dialog |
| panel-hi | the step above that: a pressed row, a raised sheet, an input |
| accent | the pale fill of the pack — a filled button, a chip, the clock |
| accent-strong | the saturated colour of the pack — emphasis, a gradient end |
| secondary | the muted tone for copy that matters less |
| glow | the one bloom colour on the phone pages |

Seasonal packs take their hue from the photograph: teal-black summer dawn, brown-black autumn leaves, blue-black winter groundswell, green-black canola spring. Holiday packs do the same with their own subject — poppy red for Anzac, pumpkin orange for Halloween, jacaranda violet for the King's Birthday.

The reason for a separate `accent` and `accent-strong` is contrast. `accent` is pale, so black ink sits on it (`ink-on-accent`) and a filled control reads from the couch without a bright mass. `accent-strong` is the saturated colour, so it can mark a live item or close a gradient and still be the brightest thing on a dark screen. If both were the same colour, one job would fail: a pale accent cannot shout, and a saturated accent cannot hold black text.

### The ink does not move

`ink`, `ink-secondary`, `ink-muted`, `focus`, `success`, `danger` and the two borders are set once in `Ink` and used by every pack. Only the seven colours above change with the season.

This is the rule that keeps the app legible. A pack may put any photograph behind the text, so the text must have the same contrast in all twelve. Near-white, not pure white: pure white glares in a dark room, and `#F5F5F7` holds up on a bright beach photo as well as on a night sky.

### Slot mapping

One palette feeds Material 3, so a Material component and a hand-written one agree:

| Pack field | M3 slot |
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

`docs/DP_SPACE_AUDIT.md` measured where the code stands today: 1 320 dp literals, 114 distinct values, and two rhythms running side by side — the even family 2, 6, 10, 14, 18, 22 against the grid. The token object still carries 10, 14 and 22 (the `Space` fields `sm`, `md` and `rowGap`), so the grid is the direction, not a description of every value in the tree. Rounding 6→8, 10→8/12, 14→16, 18→20 and 22→24 moves each value by one step, which the eye does not catch at this density; a 9 dp gap next to a 10 dp gap is a 2 px difference that reads as a mistake.

The reason for one rhythm is not tidiness. Rows that should look equal must measure equal, or the screen looks hand-made in the bad way.

### Frame

`safeH` and `safeV` inset the whole frame. Televisions crop a few percent from the edge, so nothing the remote must reach sits against it. `top-nav` and `tab-bar` set the two bars, and every screen reads them, so the bars cannot drift apart.

Shelves are rows that scroll sideways: a header, then cards, then no visible container — the artwork is the shape. `gutter` sits between cards, `row-gap` between rows, `section` between groups.

Between two rows that can both take focus, the gap is at least 8 dp. A 1 dp gap leaves 2 px between two 2 px focus rings, and the viewer cannot see which row is lit.

`TvLayout` owns the frame. `Overlay` owns every layer that floats over a picture — player chrome, guide, toast — so one overlay lines up with the next and with the frame under it.

## Elevation & Depth

On the TV, depth is a focus ring and a small focus lift. The lift shrinks as the surface gets wider, so a wide row never clips its ring: 1.015 for a full-width row, 1.04 for a chip or tab, 1.05 for a card, 1.06 for a prominent tile.

On the phone pages, depth is glass: a translucent panel over the artwork, a backdrop blur, a bright 1 px rim and one soft shadow under a sheet. The four materials — frosted, crystal, OLED, solid — change opacity, blur and rim strength. They never change the palette, because the pack is the identity and the material is only how much of the picture the viewer keeps.

Nothing casts a large shadow on the TV. A dark room shows every grey box, and the photograph behind is the light source.

## Shapes

Corners are small: 4 dp on badges, 8 dp on cards and tiles, 12 dp on panels, 16–20 dp on sheets. `pill` belongs to a short control only — a chip, a toggle, a status.

The reason is distance. A large radius on a 3 m screen reads as small and soft anyway, and it eats the corner of the photograph for no gain. Crisp corners also let two cards sit 6 dp apart without looking rounded into each other.

## Voice & Content Strategy

Short labels in plain Australian English. Sentence case for prose, uppercase with wide tracking for labels, tabs and buttons. Tone and word rules are in `STYLE.md`; this file does not repeat them.

## Do's and Don'ts

Do read the pack from `LocalThemePreset` and let one theme switch reach every screen at once.

Do take ink from `Ink`, gaps from `Space`, corners from `Radii`.

Do keep the photograph visible. A panel is smoked glass, never a solid card over the art.

Do use one size for one repeated mark. The LIVE dot has had five sizes (9, 11, 12, 14, 15 dp) across the app; pick one from the icon scale and use it.

Do put a real token on a repeated number. `56 dp` is typed 19 times for rows the tab bar already names.

Don't write a hex code outside `Theme.kt` and `WebTheme.kt`.

Don't add a dp value that is not on the 4 dp grid, unless it is a hairline or an existing fixed size.

Don't put `accent-strong` on two things in one view. It marks the one action or the one live item.

Don't use pure white for body text. `ink` is slightly warm for a reason.

Don't use red or green for decoration.

Don't separate two focusable rows by 1–3 dp.

## Read next

- [MOOD.md](MOOD.md) for the same ideas in words
- [STYLE.md](STYLE.md) for the Kotlin and resource rules
- [docs/components.md](docs/components.md) for the parts that already exist
