# Docs index

Read this first, then open the one file that matches the job. Each line says when you want it.

## Root files

| File | Read it when |
|---|---|
| `AGENTS.md` | You start a session. Build commands, the device, and the hard boundaries |
| `ARCHITECTURE.md` | You add a screen, a data source or a package, or move code between them |
| `DESIGN.md` | You change anything visual: colour, type, spacing, shape |
| `STYLE.md` | You write Kotlin or add a resource |
| `MOOD.md` | You write copy, or need to know how the app should feel |
| `Features.md` | You want the feature inventory, or the decision already taken for a block of the app |
| `README.md` | You want the product description and setup steps for a viewer |

## `docs/`

| File | Read it when |
|---|---|
| `docs/components.md` | You are about to build UI. The shared frames, tiles and buttons, and when not to write a new one |
| `docs/testing.md` | You change logic, run the tests, or need to know what only the TV can check |
| `docs/secrets.md` | You add or touch a key, a token or a login, and need to know where it lives and what must never carry it |
| `docs/playback.md` | You change how a title reaches the screen: the player, the buffer budgets, the media session or the external-player handoff |
| `docs/DATA_PIPELINES.md` | You touch a fetch path. Audit of the data wiring, dated 2026-12-09 |
| `docs/FREE_SOURCES.md` | You add or repair a keyless source. Every host was checked live, dated 2026-12-09 |
| `docs/STREAMING_RESEARCH.md` | You change how a stream is found, resolved or played |
| `docs/PLATFORM_RESEARCH.md` | You design a feature and want to see how other TV platforms solved it |
| `docs/FULL_AUDIT.md` | You are hunting a known bug. The full text of every finding, with file and line |
| `docs/audit-ids.md` | You see a code such as `(H16)` or `(V1)` in a comment and want to know what it meant |
| `docs/DP_SPACE_AUDIT.md` | You touch spacing. It counts every dp, and says which rhythm the tree uses |
| `docs/REAL_ESTATE_AUDIT.md` | You change a dialog or a screen's frame budget |
| `docs/NUVIO_FORKS.md` | You want to borrow an idea from a Nuvio fork. GPL: reference only, do not copy |

## Research, not rules

`reports/` and `research_notes/` hold long, sourced research: external API contracts and the debrid
streaming pipeline designs. They are dated, they are not instructions, and they may describe a
vendor as it was on the day of the check. Use them to understand a decision, not to overrule the
code.

## Pick a path

| Job | Order |
|---|---|
| A new screen | `AGENTS.md` → `ARCHITECTURE.md` → `docs/components.md` → `DESIGN.md` → `STYLE.md` |
| A visual change | `DESIGN.md` → `MOOD.md` → `docs/components.md` |
| A new data source | `ARCHITECTURE.md` → `docs/DATA_PIPELINES.md` → `docs/testing.md` |
| A fix | `docs/FULL_AUDIT.md` (find the id) → the code → `docs/testing.md` |
| A release | `AGENTS.md` (Commands) → `docs/testing.md` (what to check on the TV) |

## A warning about the dated files

`docs/DATA_PIPELINES.md`, `docs/FREE_SOURCES.md`, `docs/PLATFORM_RESEARCH.md`,
`docs/STREAMING_RESEARCH.md` and `docs/NUVIO_FORKS.md` were checked on 2026-12-09. The three
audits (`docs/FULL_AUDIT.md`, `docs/DP_SPACE_AUDIT.md`, `docs/REAL_ESTATE_AUDIT.md`) are dated 10
to 12 December 2026.
They were true when written, and the code has moved since. Where one of them disagrees with the
source, the source wins; fix the document.
