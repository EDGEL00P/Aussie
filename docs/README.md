# Docs index

Read this first, then open the one file that matches the job. Each line says when you want it.

## Root files

| File | Read it when |
|---|---|
| `AGENTS.md` | You start a session. Build commands, the device, and the hard boundaries |
| `ARCHITECTURE.md` | You add a screen, a data source or a package, or move code between them |
| `DESIGN.md` | You change anything visual: colour, type, spacing, shape — or the words on screen |
| `STYLE.md` | You write Kotlin or add a resource |
| `README.md` | You want the product description and setup steps for a viewer |

## `docs/`

| File | Read it when |
|---|---|
| `docs/decisions.md` | You plan work and want the standing product decisions for that area |
| `docs/components.md` | You are about to build UI. The shared frames, tiles and buttons, and when not to write a new one |
| `docs/testing.md` | You change logic, run the tests, or need to know what only the TV can check |
| `docs/secrets.md` | You add or touch a key, a token or a login |
| `docs/playback.md` | You change how a title reaches the screen: the player, the buffer budgets, the media session or the external-player handoff |
| `docs/data-pipelines.md` | You touch a fetch path. Audit of the data wiring, dated 2026-12-09 |
| `docs/free-sources.md` | You add or repair a keyless source. Every host was checked live, dated 2026-12-09 |
| `docs/streaming-research.md` | You change how a stream is found, resolved or played |
| `docs/platform-research.md` | You design a feature and want to see how other TV platforms and forks solved it. GPL: reference only, do not copy |
| `docs/audit-ids.md` | You see a code such as `(H16)` or `(V1)` in a comment and want to know what it meant |

## Research, not rules

`reports/` and `research_notes/` hold long, sourced research: external API contracts and the
debrid streaming pipeline designs. They are dated, they are not instructions, and they may
describe a vendor as it was on the day of the check. Use them to understand a decision, not to
overrule the code.

## Pick a path

| Job | Order |
|---|---|
| A new screen | `AGENTS.md` → `ARCHITECTURE.md` → `docs/components.md` → `DESIGN.md` → `STYLE.md` |
| A visual or copy change | `DESIGN.md` → `docs/components.md` |
| A new data source | `ARCHITECTURE.md` → `docs/data-pipelines.md` → `docs/testing.md` |
| A bug with a code in the comment | `docs/audit-ids.md` → the code → `docs/testing.md` |
| A plan, before code | say "attack this plan" → failure modes → verdict |
| Requirements unclear | say "grill me" → questions with defaults → the turn stops for your answers |
| A diff to audit | say "slop review" and name the range → `STYLE.md`, `ARCHITECTURE.md` |
| Before you say "done" | say "verify this" → `docs/testing.md` → PASS or FAIL with the command and its status |
| Before a break | say "write a handoff" → `handoffs/<date>-<topic>.md` |
| A release | `AGENTS.md` (Commands) → `docs/testing.md` (what to check on the TV) |

## Dated files

`docs/data-pipelines.md`, `docs/free-sources.md`, `docs/streaming-research.md` and
`docs/platform-research.md` were checked on 2026-12-09. They were true when written, and the code
has moved since. Where one of them disagrees with the source, the source wins; fix the document.
