# Audit IDs

Code comments carry short codes such as `(H16)` or `(V1)`. Each one points at a numbered finding
from the full audit of 12 December 2026, which read every Kotlin file and found 176 items. The
audit file itself is retired (git history keeps it); this page says, in one line, what each
surviving code meant and what changed to fix it.

The audit read every Kotlin file, the manifest and the resources, and ran the tests and lint, on
**12 December 2026**. It found **176** items. The letters are severity:

| Letter | Meaning | Count in the audit |
|---|---|---|
| `C` | Critical: data loss, a crash, or a broken product | 13 |
| `H` | High: a feature that does not work as the viewer expects | 59 |
| `M` | Medium: a fault with a narrow trigger or a small cost | 67 |
| `L` | Low: polish, a leak, or a slow path | 30 |
| `V` | To check on the device: reasoned from the code, needs a remote in hand | 7 |

The audit also marks two kinds of finding: **(ext)** means the trigger depends on a third-party
response that was not seen live, and **(device)** means the fault is reasoned but not watched.

The tables below cover every code still cited in the source, including the Medium codes.

## High

| ID | What was found | What changed |
|---|---|---|
| `H6` | A failed Real-Debrid resolve deleted whatever `addMagnet` returned, including the viewer's own torrent and including a cancellation | Only a torrent this app added is deleted; an existing library item is never touched |
| `H9` | Scrobble identity was the first title-search hit, by name, with no year or type, so progress could land on the wrong film | The closest name wins, and the release year breaks remake ties |
| `H12` | Cloud-library file click had no double-click guard, capped packs at 14 files by size, took "up next" as the next-smallest file, and gave every file with no TMDB id one resume key | A second click cannot open another stream, "up next" is the next-biggest file, and each file has its own resume key |
| `H13` | Two rows could share a key while a page loaded, which crashes a lazy list | Rows are keyed so a shared id cannot repeat |
| `H14` | Playlist and cloud favourites and recents were saved but never shown, because My List and Continue Watching kept TMDB ids only | Playlist and cloud titles sit beside the TMDB ones on both pages |
| `H15` | Browsing another season relabelled the button "Resume S4E1", and a finished finale never advanced to the next season | Resume follows the season being watched, and a finished finale rolls over to the next one |
| `H16` | StreamFinder trapped the D-pad in the search box, raced overlapping searches, replaced the whole result list after one failed pick, dropped the episode on a by-name series search, drew nothing over a running player, and was opened by no screen | Down leaves the field, a new search cancels the one in flight, the list stays with the error above it, the sheet draws over the picture, and On Demand and Home both open it |
| `H17` | Actor pages capped the page at 420 dp, leaving 0 to 50 dp for the poster grid, and Awards and Media had nothing focusable | The height cap is gone, and both lists are `Focusable`, so the remote scrolls them |
| `H18` | Cinema sent negative TMDB ids to Trakt and Simkl, added a show to Continue Watching before playback started, collided resume keys for titles with no IMDb id, and Back skipped a section | Negative ids resolve to null, a title is recorded only once playback is on its way, each file keeps its own key, and Back returns to the page it came from |
| `H53` | A team name with no long word matched every row in the table | Matching uses the long words of the name, so a short prefix cannot match everything |
| `H55` | A sport picked under Leagues hid every live game under Scores with no way to clear it; the analysis panel could describe a different game; Key Moments printed the score away-home; the shot chart stretched and could crash on a narrow canvas | The filter chips always appear so the filter can be cleared, the desk describes the game in the hero, Key Moments reads home first, and the chart stops at its minimum box |
| `H57` | Radar pressed while loading opened later by itself; the place search trapped the remote, popped the keyboard on every focus, raced itself and swallowed cancellation | Radar opens only on a current tap, Down leaves the field, a finished request can never land over a newer one, and focus coming back from a button does not reopen the keyboard |
| `H59` | The sport-logo loader kept up to 160 decoded bitmaps for the life of the process | The cache is bounded by kilobytes, not by count |

## Medium

| ID | What was found | What changed |
|---|---|---|
| `M14` | A web-page link or a literal `"null"` link could rank as the best "direct" stream and be tried first | Only magnets, info hashes and genuine media URLs count as direct streams |
| `M15` | Each failed play could leave up to ten uncached downloads in the viewer's Real-Debrid account | Only torrents this app added are removed, and a failed attempt's downloads are cleaned up |
| `M24` | A group tagged `[VIP]`, `[3D]` or `VIP \|` was classed as foreign and dropped | Explicit non-English tags only, so English words like HBO, BBC and War stay kept |
| `M25` | The pager cache ignored the TMDB token and was never evicted | Most-recently-used eviction, and the cache respects the token |
| `M27` | Every rebuffer sent a pause and then a start scrobble to Trakt and Simkl | Only genuine user pause and resume scrobble |
| `M30` | "Background" refresh only ran while the launcher was on screen; leaving it cancelled the loads | The work continues; only the timer that starts them waits for the launcher |
| `M35` | Every visit to a Settings section re-ran 4–9 live account checks with no cache | Leaving a category does not re-spam every external API on the next visit |
| `M40` | One TMDB error pinned "Collections unavailable" above working rows until restart | A failure is only shown while it is the latest word; rows that load afterwards clear it |
| `M41` | Movie Resume ignored the Resume setting and the end-of-film margin | Resume never lands inside the last 10 s of the film |
| `M42` | The "Acting" filter also listed directing and producing credits | Only a cast entry counts as acting |
| `M43` | "+N MORE" was always one too high, and non-match live events rendered as two empty rows | The header counts only the games not on screen; a non-match is one titled line, not two empty ones |
| `M44` | A league page could reuse the previous league's fixtures, and the on-screen Back did not return focus | The league is part of the card-cache key, and Back returns the ring to the hub |
| `M45` | The form fallback was missing, "updated just now" never aged, and lineup colours followed list order | The head-to-head runs like the analyst text, the page keeps a clock so "just now" grows up, and colour follows the club |
| `M47` | The hourly strip kept the old 12/24-hour format until the next forecast | Each hour is relabelled from its own time, so a new dial applies at once |
| `M48` | Sport-art asset scans ran during composition, and a failed crest left an empty box | The scan runs off the composition, and a failed crest draws the club name |
| `M49` | The file dialog showed the previous item's files for a moment | The previous release's files can never show under this title |
| `M53` | YouTube paging could follow a filter chip's continuation token | Filter-chip tokens are never followed on the last page |
| `M56` | HLS playlists got a different user agent from the client that minted them | One matcher covers both query-encoded and HLS path-encoded URLs, so the agent matches |

## Low

| ID | What was found | What changed |
|---|---|---|
| `L12` | The trailer button did nothing when the box had no YouTube app and no browser | The trailer plays in AUSSIE's own player |
| `L15` | Two profiles with the same display name could not both be selected | Duplicate names are disambiguated, so every profile stays selectable by id |
| `L19` | No alarm for a programme that starts within a minute; no notification or exact-alarm permission on Android 12 and 13 | It asks for the permission first and falls back to an inexact alarm; the API 30 box never reaches that path |

## To check on the device

All four of these became code changes, so the check is a confirmation, not a question.

| ID | What was found | What changed |
|---|---|---|
| `V1` | The "focus was lost" safety net was attached to the content column, so with nothing focused a key press might never reach it | It runs from the Activity before Compose, through the window callback |
| `V2` | Back on Home was not handled, so the system finished the launcher and Android restarted it | `BackHandler` holds Back on Home and moves focus to the tab bar |
| `V3` | OK opened the full player a frame before the muted preview released its stream, which can drop one of two connections on a one-connection line | One `Monitors` registry releases the preview and the multiview tiles before the player connects |
| `V4` | Holiday chips were estimated at 540 to 590 dp wide against about 490 dp of room, so the last chip could be clipped | Three chips per row |

## How to use a code

- **The code is the truth.** The audit's line numbers have drifted since 12 December; the citation
  sits on the line that makes the fault impossible, and that line is the record.
- **Cite where the fix lives.** A comment such as `// ... (H16)` should sit on the line that makes
  the fault impossible, so a reader can find the finding.
- **Do not cite a code you have not read.** A code without its finding is noise.
- **When a fix is replaced.** If new code removes the old guard, keep the finding in mind before you
  drop the comment: the audit is the only record of why the guard exists.
- **A new code is not yours to invent.** The numbering is fixed by the audit. A new finding gets a
  plain comment that explains itself.

## Read next

- [testing.md](testing.md) for the tests that guard them
- [AGENTS.md](../AGENTS.md) for the build rules that changed
