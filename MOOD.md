---
name: "AUSSIE — The Underworld"
generator: "written by hand"
description: "A retro Australian surf shop at late afternoon: salt-worn timber, cream paper, one bright board on the wall."
sections:
  - mood-and-personality
  - colors
  - typography
  - surface-and-material
  - shape-language
  - light-and-shadow
  - voice-and-language
  - guardrails
signals:
  mood_personality: "Warm, salt-worn, unhurried. A shop that trusts the weather."
  voice: "Plain Australian English. Short sentences. No hype."
---

## Mood & Personality

A surf shop on the Queensland coast, late afternoon, the door still open. Timber that has gone grey with salt. A hand-lettered price board. Cream paper under a warm lamp. One bright board on the wall, and that is the only loud thing in the room.

The place is calm and a little worn. It is never a nightclub, never a neon sign, never a glass tower. It does not shout at the viewer, and it does not sell. It puts a real photograph of a real beach in front of you and gets out of the way.

Each season and holiday has its own version of the shop — a different beach, a different light, a different single bright thing on the wall. The mood holds; the weather changes.

## Colors

The ground is the colour of the photograph at dusk: near-black with a hint of the local hue. Summer is teal-black, autumn brown-black, winter blue-black. The interface sits on that dark water, not on a white page.

Text is cream, not white — the colour of paper that has been in the sun. Pure white on a dark screen glares, and glare is the one thing this room cannot take.

One accent carries the whole screen. It is warm or clear, never acid: amber, rust, sky, canola gold. It marks the one thing the viewer is meant to press or notice, and it is the only saturated colour in view. A muted second tone stands in for anything that matters less.

Green means confirmed. Red means something failed. Neither is decoration. Exact values live in `DESIGN.md` and are set in `Theme.kt`; do not write a colour anywhere else.

## Typography

The type is broadcast type, the kind a guide channel uses: heavy, simple, and legible from the lounge. Inter for everything read as words. Barlow Semi Condensed for anything that ticks — channel names, the clock, the score — with figures that keep their width so nothing jitters as the seconds change.

Headlines get their weight from size and from black weight, not from colour, not from capitals, not from a thin elegant face. There are no hairlines and no decorative letters. If a title needs to be louder, it gets bigger.

Labels are the price tags of the shop: short, uppercase, widely spaced, small. They name a row or a switch and then stop talking. Prose is sentence case and never smaller than a couch can read.

Type should feel printed on the same paper as everything else, not applied on top of it.

## Surface & Material

Two materials only: paper and glass.

Paper is the flat panel behind a list or a setting — calm, quiet, close to the background so it reads as a surface rather than a card. Glass is the smoked counter over the artwork: translucent, blurred, with a bright rim where the light catches the edge. The photograph must always show through. A solid opaque box on top of a beach photograph is wrong, even when it is easier to read.

The four glass materials — frosted, crystal, OLED, solid — are degrees of the same idea: how much of the picture the viewer keeps, and how much legibility the panel buys back. They change opacity and blur. They never change the palette.

## Shape Language

Small, crisp corners. A tile is a photograph with its corners taken off, not a rounded phone button. Pills belong to short controls only: a chip, a toggle, a status mark. A dialog is a wide, quiet rectangle that does not pretend to be a sheet of paper.

Everything is level and squared to the screen. There is no tilt, no sticker, no badge slapped on at an angle. The shop is neat; the character comes from the photograph and the colour, not from crooked shapes.

## Light & Shadow

The photograph is the light source. The interface adds one bright rim and, on the phone, one soft shadow under a floating sheet. Nothing else glows, and nothing casts a long shadow — on a dark screen a grey box is a smudge.

The accent may have one soft bloom where it meets the background, the way a warm lamp spreads on a wall. One is atmosphere. Two is a gaming keyboard.

## Voice & Language

Plain Australian English, spoken the way a shopkeeper speaks: friendly, short, no performance. Sentence case for anything that is a sentence. Uppercase and wide tracking for labels, tabs and buttons, because those are signs, not prose.

Keep sentences short and let the noun do the work. "Watch" is better than "Start watching now". "Set as home" is better than "Make AUSSIE your default launcher experience".

No exclamation marks. No hype, no "unleash", no "seamless". No technical words in front of the viewer: a viewer sees a channel and a time, not a stream URL, a codec or a provider's error name. Numbers are numerals. Times are the way a guide prints them.

Programme names, channel names and titles keep the words the guide gave them. Do not Title Case them, do not tidy them, do not translate them.

## Guardrails

Never pure white on a dark ground, and never a white page.

Never two accents in one view; the accent marks one thing.

Never hide the photograph behind an opaque panel.

Never use red or green for decoration, only for meaning.

Never invent a colour, a size or a gap. Values come from `DESIGN.md`, and from `Theme.kt` behind it.

Never add a shadow, a bevel or a glow to make a flat element "pop". Depth comes from the glass, the rim and the photograph.

When a new screen needs a look that these rules do not cover, the answer is a decision written into `Theme.kt`, not a one-off value typed into the screen.

## Read next

- [DESIGN.md](DESIGN.md) for the numbers behind these words
- [docs/components.md](docs/components.md) for the parts that carry the mood
- [STYLE.md](STYLE.md) for how the code is written
