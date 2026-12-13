# AUSSIE - full-scale bug audit

**Date:** 12 Dec 2026. **Tree:** as it stood at about 10:35. Files were being edited while the audit ran (`AppTheme` became `AuTheme` and `material3` was added halfway through), so a line number may have drifted by a few lines.

**How it was done:** every Kotlin file under `app/src/main/java` (100 files), the manifest, resources, Gradle files and scripts were read line by line, the 38 test files were read, and `:app:testDebugUnitTest` and `:app:lintDebug` were run. Nothing was run on the Shield.

Paths are relative to `app/src/main/java/com/aussie/tv/`. Two markers:

- **(ext)** the finding depends on the documented shape of a third-party response (Xtream, Stalker, Real-Debrid, ESPN, YouTube). The code side is confirmed; the trigger was not observed live.
- **(device)** reasoned from the code and framework behaviour, but needs a remote in hand to confirm.

Count: 176 numbered findings. 13 critical, 59 high, 67 medium, 30 low, 7 to check on the device. Some numbers bundle the same fault at several sites (H1 and H2 most of all).

---

## 0. Build, tests and lint

- The project compiles. The first compile failed with 1,768 errors because it ran in the middle of the `AppTheme` -> `AuTheme` rename; the rerun passed.
- `:app:testDebugUnitTest`: 252 tests, **14 failing**, 13 skipped (the live-network tests, off by default).
- `:app:lintDebug`: 189 findings, none breaking. The useful ones: `MissingPermission` and `NotificationPermission` (`data/Reminders.kt:132,190`), 98 `UnsafeOptInUsageError` (media3 unstable API used without `@OptIn`), `DefaultLocale` (`ui/ActorDetail.kt:302`), `InflateParams` (`ui/LivePreview.kt:99`, `ui/MultiviewScreen.kt:190`).
- The folder is not a git repository, so the source damage in C1 cannot be restored from history. The unit tests are the only record of the intended strings.

The 14 failures:

| Test | Cause |
| --- | --- |
| `AccountCheckTest` (10 tests), `SimklTest.settingsShowNameAndPaidPlan` | C1: `·` became `-` in the health summaries |
| `RealChannelTest.otherLanguagesInEnglishGroupsAreDropped` | C1: accents lost in `ChannelHygiene` |
| `IptvParseTest.parsesTagsRealPlaylistsUse` | group names now drop the region (`"UK | Entertainment"` -> `"Entertainment"`); test or behaviour is out of date |
| `SportsEngineTest.aNamedLeagueKeepsOnlyItsOwnClubs` | guide names are now expanded to full club names (`Hull KR` -> `Hull Kingston Rovers`); test or behaviour is out of date |

---

## 1. Critical

**C1. Source strings were damaged by a bulk edit that was not Unicode-safe.**
- Missing `$` in string templates, `ui/PlayerScreen.kt`:
  - `:1776` the timeline's remaining-time label is the literal text `-{durationLabel(...)}`.
  - `:1391` the speed toast shows `Speed {speedText(it)}x`.
  - `:1299`, `:1312` the Back/Forward labels.
- En and em dashes became repeated hyphens, so `-`-only handling: `ui/HomeScores.kt:224-225`, `ui/Scorebug.kt:259`, `data/ChannelHygiene.kt:51,84,145`, `data/SportsEngine.kt:771,775-776`, `data/GroupName.kt:20`.
- Accents lost in `data/ChannelHygiene.kt:155,163-164,169-170` (`espanol|espanol`, `francais|francais`, `portugu[ee]s`): Espagnol, Francais and Portugues channels are no longer filtered out of English groups.
- Middle dot became a hyphen in `data/AccountCheck.kt:48,50,62,65,71,79,98` (12 failing assertions).
- The same pass left duplicate `import com.aussie.tv.data.attempt` lines: x7 `ui/ActorDetail.kt`, x19 `ui/CinemaScreen.kt`, x16 `ui/OptionsScreen.kt`, x2 `ui/WeatherRadar.kt`.

**C2. The live scorebug never updates.** `ui/Scorebug.kt:61` puts `state.homeFixtures` (refreshed only while Home is on screen) in front of `state.liveFixtures` (the 30-second poll). `ui/HomeScores.kt:86` keeps the first of each match, so every polled score is discarded. Over live video the bug is frozen at the last Home snapshot.

**C3. Radar tiles never reload.** `ui/WeatherRadar.kt:423-442`: `produceState` keeps its old value when its keys change, and the loader only runs while the value is null. The animation freezes on its first frame, the street/satellite switch and zoom show old tiles, and `:440` paints an opaque dark box over the map for every tile that is loading or missing. The same pattern is in `RemoteImage`, `ui/Widgets.kt:612-619`: a changed artwork URL is never fetched (for example after "Change logo").

**C4. Radar zoom crashes the launcher.** `ui/WeatherRadar.kt:74-76,134-136,173-180,408-410`. Tile size is `300.dp * 2^(zoom - 7)`. Four presses of `+` from the default zoom 9 gives 38,400 px, over Compose's 32,766 px limit for a fixed size.

**C5. Ratings table race.** `data/OdCollections.kt:74-76,94-98,123,127-129,144`. Three arrays are swapped one at a time and read without the lock, so a lookup between the swaps throws `ArrayIndexOutOfBoundsException`.

**C6. One failed lookup bans a title for good.** `data/OdCollections.kt:269-274,423-435`. A timed-out or cancelled country lookup is written to `title_countries.tsv` as empty, and the title disappears from On Demand until app data is cleared.

**C7. A bad club alias swallows the "v" separator.** `data/SportTeams.kt:174` (`melbourne v`, used by `:102-124,139-163`). Every "Melbourne v X" title in the AFL, NRL and NBL is read as A-League or dropped, even when the title names the league.

**C8. Native memory leak per gzipped guide.** `data/Epg.kt:532-548` closes the raw stream but never the `GZIPInputStream`, so the inflater is never released.

**C9. Large Xtream panels can run out of memory.** `data/Iptv.kt:296-360`. Live, VOD and series are each loaded whole and all three stay reachable while the later ones download. The live and VOD calls also use a 20-second timeout inside `runCatching`, so a slow panel silently yields an empty list.

**C10. Stalker playback.**
- `data/Stalker.kt:44,477-498`: a rejected cached token is never replaced, so playback fails until the 10-minute cache expires.
- `:355,426,436-443`: episodes that share one season command all get the same URL, so the portal cannot tell which episode was asked for.
- `:478-487`: movies and series whose command has no `/media/` are requested as live TV. **(ext)**

**C11. Guide matcher crash on long numbers.** `data/EpgMatch.kt:179` calls `toInt()` on every number in a channel name; one with 10 or more digits throws.

**C12. Episodes cannot load for shows that are not in TMDB.** `ui/OnDemandHome.kt:683-689,829-844,894-908` always asks TMDB for the season, using a negative placeholder id or with no key. The result is "No episodes are available yet" and no Play or Resume button.

**C13. Cloud-library file names are corrupted before lookup.** `ui/CinemaScreen.kt:390` is `"$item.title ..."`, which prints the whole record instead of the title. Metadata, scrobbling and the resume key are wrong for every file played from the Debrid library.

---

## 2. High

### Cross-cutting

**H1. `runCatching` around suspend code swallows cancellation.** A load that is cancelled keeps running, reports a result, and is often cached as fresh.
- Data: `data/Catalog.kt` (6 sites), `data/OdCollections.kt`, `data/Iptv.kt:263-267,296,326-327,355,357,385-389,435-436`, `data/Stalker.kt:145-151`, `data/Epg.kt:428-453,532-548,588-733,875-882`, `data/SportsFeed.kt:304-305,315-316,323-339,351,369-374,443-445`, `data/YouTube.kt:338`, `data/TubeAuth.kt:61-63,82-92`, `data/TubePoToken.kt:32`, `data/PlaybackMeta.kt:12`, `data/UniversalSearch.kt:153-155`, `data/AppState.kt:1158`.
- UI: `ui/StreamFinder.kt:108,159`, `ui/OnDemand.kt:102-105,253-263`, `ui/CinemaScreen.kt:388`, `ui/WeatherScreen.kt:726`.
- Worst cases: shelves cached empty for the life of the process (`data/OdCollections.kt:236-238,250,333,341,423`); the XMLTV loops never check cancellation, so replacing a guide load waits up to 10 minutes.
- The project already has `attempt {}` for this; these sites do not use it.

**H2. Android's `optString()` returns the text `"null"` for a JSON null.** It is non-blank, so every "is it empty" check passes.
- Sites: `data/OdCollections.kt:352,359-362,364,424`; `data/Catalog.kt:198-200,269,283-286,288`; `data/Iptv.kt:270,301,303,310,312,314,333,335-336,340,342,394,439`; `data/Epg.kt:891-896`; `data/Stalker.kt:171,225,491-492`; `data/SportsFeed.kt:388-464,510,692,806-811,846-849,938`; `data/Weather.kt:213,229-235,261-262`; `data/FreeCatalog.kt:89-94`; `data/TubePoToken.kt:35-39`.
- Damage: Xtream links end in `.null`, a null logo blocks the guide-icon fallback, a null status fails the sign-in check, a null token is sent as the password, a null description is decoded into garbage, a null country drops a title. **(ext)** on how often panels send nulls.

### Player (files read directly)

**H3. Four Settings switches do nothing.** `ui/PlayerScreen.kt:752-760` skips every segment unconditionally, and `:879-894` always counts down to the next episode. "Skip intros", "Skip credits", "Autoplay next episode" and "Skip button time" (`ui/OptionsScreen.kt:894-918`) are stored and never read. The Up Next card has no dismiss control.

**H4. Left and Right on the timeline seek by 1 millisecond.** `ui/PlayerScreen.kt:1279` passes the `-1`/`1` from `:1704-1714` straight to `seekBy` (`:501-507`) instead of the seek step.

**H5. A paused live channel can die without an error.** `ui/PlayerScreen.kt:569-577` ignores errors while paused on a catch-up channel; `:617-630` only recovers after a 60-second pause. If the server drops the stream during a shorter pause, the player stays idle with no message and no recovery. **(ext)**

**H6. Real-Debrid can delete the viewer's own torrent.** `data/Debrid.kt:110-123` deletes whatever `addMagnet` returned when the resolve fails for any reason other than "not cached", including cancellation. Adding a magnet already in the account returns the existing torrent. **(ext)**

**H7. Finishing a film un-marks it as watched, then loops.** `data/PlaybackStore.kt:56-59` writes `watched = false`; `ui/PlayerScreen.kt:723-726` calls it right after `markWatched` on every 250 ms tick for the last 8% of every film. About four SQLite operations a second on the main thread, and the stored state ends as "not watched".

**H8. Live search blocks the main thread.** `ui/LiveScreen.kt:169-180` ranks every channel on each keystroke, with no debounce and no background thread.

**H9. Scrobble identity is the first title-search hit.** `data/PlaybackMeta.kt:12-13` searches by name with no year or type and takes the first result. Progress and scrobbles can land on the wrong film or show.

**H10. Series and movie detail caches never expire.** `data/OnDemand.kt:84-87`. After changing provider in Options, same-numbered shows keep their old episode lists, pointing at the old server.

**H11. The v4 TMDB read token is ignored for shelves.** `data/TmdbShelves.kt:316` checks only `tmdbKey`, so a token-only setup always gets the keyless Cinemeta catalogue.

### On Demand, Cinema, actor pages

**H12. Cloud-library file click.** `ui/CinemaScreen.kt:381-422`: no double-click guard, 14-file cap on packs sorted by size, "up next" is the next-smallest file, and all files with no TMDB id share one resume key.

**H13. Duplicate keys can crash lazy lists.** `ui/OnDemandHome.kt:239,279,502,538-539,902`; `ui/OnDemand.kt:378`.

**H14. Playlist and cloud favourites and recents are saved but never shown.** `ui/OnDemandHome.kt:139-149` filters My List and Continue Watching to TMDB ids only.

**H15. Wrong Resume target.** `ui/OnDemandHome.kt:677-689,829-844,915-930`: browsing another season relabels the button "Resume S4E1", and a finished finale never advances to the next season.

**H16. StreamFinder.** D-pad cannot leave the search box (`ui/StreamFinder.kt:81-84,202-211`); overlapping searches race and one failed pick replaces the whole result list (`:96-131,150-181,235-256`); a series search by name drops the episode (`:98-118`); the dialog renders nothing over a running player (`:316-353`). No screen has a button that opens it (`ui/OnDemandHome.kt:662`, `ui/OnDemand.kt:94,96`).

**H17. Actor pages.** `ui/ActorDetail.kt:106-190` caps the page at 420 dp, leaving 0 to 50 dp for the poster grid; `:314-373` Awards and Media have nothing focusable, so they cannot scroll by remote.

**H18. Cinema navigation.** `ui/CinemaScreen.kt:187-236` sends negative TMDB ids to Trakt and Simkl, adds a show to Continue Watching before playback succeeds, and collides resume keys for titles with no IMDb id; `:148-167,246-250` Back skips a section after visiting from Home.

### Live TV, guide, playlist

**H19. Movies from an M3U playlist are treated as live.** `data/Iptv.kt:76-83,120-132` never sets the kind, so `data/Models.kt:125-127` marks them live: LIVE badge, no duration or resume, and they overwrite the last-channel history.

**H20. Every guide refresh re-downloads everything.** `data/Epg.kt:97,162,170-177` hashes channel names that `data/AppState.kt:449-455` rewrites after the first load.

**H21. Programme filtering is too early.** `data/Epg.kt:185-194,442-444,611-617`: programmes for a channel filed under another market are discarded before the later rescue step, and a file that interleaves channels and programmes loses all but the first channel.

**H22. Real English channels are dropped by the playlist hygiene.** Bracketed league or network tags such as `[NFL]`, `[NBA]`, `[BBC]` (`data/ChannelHygiene.kt:173,202-204`); prefixes such as `US-HD|`, `VIP|`, `EU|` and US state codes (`:15-33,309-322,338-352`); event text that merely starts with a month abbreviation (`:176-178,224-241`).

**H23. `+` is stripped when names are normalised.** `data/ChannelHygiene.kt:119,354-358` merges ESPN+ into ESPN and Paramount+ into Paramount.

**H24. Playlist headers and attributes.** `data/Iptv.kt:50,65-87,95-119,134`: capitalised `User-Agent=`/`Referer=` lines are matched and then read as empty, and headers leak from a skipped entry to the next channel. `:62,71,225-244`: `tvg-logo=""` gives an empty string, not null.

**H25. Guide key collisions.** `data/EpgExact.kt:25-29,50-66,127`: `+1` splits back apart so ITV and ITV+1 share a key; `5USA` collides with Channel 5.

**H26. Provider prefixes are stripped from names.** `data/EpgMatch.kt:76-80,114,146-148` removes `sky`, `nba`, `nfl`, `nhl`, `mlb`, `red`. NFL Network, NBA TV and MLB Network then fail the sports-channel test in `data/SportsEngine.kt:626-627,666,795-805,903-906`.

**H27. Stalker catalogue.** `data/Stalker.kt:219-229,274-286,386-397` fetches everything twice through the "All" category and pages every film and series category one call after another before Live TV appears.

**H28. Guide source choice ignores Stalker and a cleared Xtream password.** `data/Epg.kt:79-80,295-296,493,501-508,869-876`; an upper-case or scheme-less host is then doubled.

### Catalogue, cache, search

**H29. Guide search lists days-old programmes first.** `data/EpgDatabase.kt:355-364` sorts and limits before filtering to the wanted channels.

**H30. See All paging.** `data/ShelfRemoteMediator.kt:23-46` can re-fetch page 1 forever or skip 150 titles, never clears replaced rows, and turns errors into empty pages.

**H31. Grid errors are hidden.** `data/ShelfPaging.kt:25,28,34-36` reports failures as an empty page, so the "couldn't load" message and retry are unreachable and paging stops for good.

**H32. Country cache races.** `data/OdCollections.kt:212-213,405-412,435` reads the flag before the file, and shelves append to the same file concurrently.

**H33. Network layer.** `data/Net.kt:134-149,156-170` can miss cancelling a call, and playlist lines cannot be cancelled at all; `:221-227` reads the gzip signature in one call, so a one-byte first packet defeats detection.

**H34. Search text.** `data/SearchText.kt:60-66,78-87,111-120,270,282` stems "movies" and "series" to non-words, so "action movies" never matches the film intent; `:54,107,284` treats `E.T.`, `S.W.A.T.` and `3.10 to Yuma` as web addresses and hides every other result (`data/UniversalSearch.kt:52-53,249-256`).

**H35. The Adventure rail never appears.** `data/Collections.kt:55,121` sends a TV-only genre id to the movie endpoint.

**H36. Catch-up times shift by the local offset.** `data/Models.kt:116` with `data/Iptv.kt:293`: a missing or null panel timezone becomes GMT.

### YouTube

**H37. Link routing.** `data/YouTube.kt:486-554,569-571`: `@handle plus words`, searches containing "youtube.com", upper-case schemes and channel tab links are handed to the external app instead of searched.

**H38. Live badges in signed-in feeds are never read.** `data/TubeAccount.kt:136-137` reads an array as an object. **(ext)**

**H39. A cancelled sign-in call locks all YouTube calls for 30 seconds.** `data/TubeAuth.kt:61-63,82-92` with `data/TubeSession.kt:71-77`.

**H40. Token handling.** `data/TubeSession.kt:21,51-52,71-77` treats a freshly minted token as expired when the server allows exactly five minutes; `:55-79,82-85,88-101` a sign-out during a refresh leaves the old token active; `:88-96` a failed encryption keeps the previous account's stored token.

**H41. Stream requests lose their hardening on a redirect.** `data/TubeHttp.kt:28-29,43-82`. **(ext)**

**H42. A PO token endpoint error becomes the token.** `data/TubePoToken.kt:35-39` falls back to sending the whole response body.

### Sports

**H43. Empty or broken boards are cached as fresh.** `data/SportsFeed.kt:304-316`; the caches are unsynchronized hash maps (`:275-284,291-317`).

**H44. Win probability.** `data/SportsFeed.kt:768-795`: the main branch is unreachable, and the away and draw figures do not add up.

**H45. The shot chart includes fouls, rebounds and timeouts.** `data/SportsFeed.kt:912-923` computes the "is a shot" flag and never uses it.

**H46. Twelve leagues always come back empty.** `data/SportsFeed.kt:259-271,472-482,508-528` expects two teams; F1, golf, tennis and MMA send athletes. **(ext)**

**H47. Head-to-head is credited to the wrong team.** `data/SportsFeed.kt:547`.

**H48. League name matching.** `data/SportsEngine.kt:209,217,229,348,462-476,636,662,699-700,801`: `NBA League Pass` matches "a league", `Latest Match` matches "test match", `UEFA Cup` matches "fa cup"; `A-League`, `DFB-Pokal` and `Formula-E` never match at all.

**H49. The sport classifier skips most of its own words.** `data/SportsEngine.kt:573-604` stores phrases but scores single words.

**H50. Short-named away clubs miss their channel.** `data/SportsEngine.kt:922-953`.

**H51. Placeholder teams become fixtures.** `data/SportTeams.kt:690-691,1477-1478,2339,2342`: any listing with a country name and "TBD" is listed as a baseball match.

**H52. Accented clubs never match.** `data/SportTeams.kt:61-66,789,796,2186,2189,2278`; the generator script (`scripts/clubs.ps1:491-497`) turns ss, o-slash and ae into spaces.

**H53. A team name with no long word matches every row.** `data/SportsAnalyst.kt:184-197`, `ui/SportsDetail.kt:293-299`, `ui/SportsScreen.kt:1372-1377`.

**H54. A failed badge lookup leaves the team without a crest for a week.** `data/SportLogos.kt:137-155`.

**H55. Sports screens.** A sport picked under Leagues hides all live games under Scores with no way to clear it (`ui/SportsScreen.kt:82,140-147,207-208,226-231,238-255`); the analysis panel can describe a different game from the one above it (`:374-384,425-430`); Key Moments prints the score away-home (`ui/SportsDetail.kt:448`); the shot chart stretches to fit and can crash on a narrow canvas (`:534-563`).

### Weather

**H56. Forecast place.** `data/Weather.kt:35,107,240` labels every manually chosen city "Australia"; `:131-141,162-166` one failed geocoder call aborts every fallback, including the saved city; `:264-265` accepts missing coordinates as NaN, which then breaks every later request.

**H57. Weather dialogs.** `ui/WeatherScreen.kt:152-157,197-199` Radar pressed while loading opens later on its own; `:722-737,753-765` the place search has a D-pad trap, pops the keyboard, races itself and swallows cancellation.

**H58. Radar.** `ui/WeatherRadar.kt:394-414` does not wrap tile indices at the date line; `:417,444-473` up to 160 MB of tiles, an unpruned disk cache and unclosed connections; `:99,138-141` the overlay draws on top of a running player.

**H59. Logo loader leaks.** `ui/SportArt.kt:35,38-59`.

---

## 3. Medium

### Guide, playlist, sources

- M1 `data/EpgDatabase.kt:273-316`: the guide window skips a row at the limit, can report "not truncated" when it is, and orders by channel id instead of the caller's priority.
- M2 `data/EpgDatabase.kt:140,192-218,239`: prepared statements leak on error; display names are joined and split on `|`, which many contain.
- M3 `data/EpgExact.kt:34-35,79-94,125` with `data/Epg.kt:267,407-408`: `(West)`, `(Kids)` and `(WWE)` count as US call signs and trigger the 58 MB locals guide; digital sub-channels collapse together.
- M4 `data/EpgExact.kt:164-174`: the alias pass ignores a key already marked ambiguous.
- M5 `data/EpgMatch.kt:143,152,274-286,348-366,393-401`: an exact id outside the name candidates is missed; `ITV` matches `ITV +1` and `ESPN` matches `ESPN 2`; an unmatched id is still reported as a high-confidence match.
- M6 `data/Epg.kt:809-836,886-930`: two-digit offsets and ISO dates parse wrong; a zero timestamp blocks the fallback.
- M7 `data/Iptv.kt:127-132,172-181`: live channels in groups such as "Sky Cinema" or "24/7 Shows" are moved into Movies.
- M8 `data/ChannelHygiene.kt:125-136`: merging copies drops their extra guide ids and does not order them by quality.
- M9 `data/GroupName.kt:20,24-25,59-81`: `U.S.`, `U.K.` and `AM | USA SPORTS` are not parsed as intended.
- M10 `data/Stalker.kt:55,145-186,206-215,491-492`: one shared error flag, parallel logins, and `error: false` is treated as an error.
- M11 `data/FreeTv.kt:26-49`: Australian suburbs such as Hamilton and Wellington Point get the New Zealand playlist.
- M12 `data/FreeSources.kt:76,81-87`: one RSS feed ignores the search term; a mixed-case or `stremio://` manifest URL is mis-built.
- M13 `data/FreeCatalog.kt:75-78,89-111`: metadata is matched by title instead of the known IMDb id; a missing rating becomes NaN; one bad torrent drops the film.
- M14 `data/ScraperRepository.kt:194-224`: a web-page link or a `"null"` link is ranked as the best "direct" stream and tried first.
- M15 `data/Debrid.kt:184-200,210` with `data/AppState.kt:1498-1515`: each failed play can leave up to ten uncached downloads in the viewer's Real-Debrid account, never cleaned up.

### Catalogue, cache, search

- M16 `data/SearchText.kt:225-240`: a strong name match ranks below an exact group match.
- M17 `data/SearchText.kt:162-166,184-213`: a one-letter query fuzzy-matches every candidate.
- M18 `data/MediaModel.kt:14,155-167`: `tmdb:` and `imdb:` keys are split on the wrong fields.
- M19 `data/UniversalSearch.kt:272-281`: the always-offered actions are lost for a query that normalises to nothing.
- M20 `data/OdCollections.kt:84-89,106-119,132-146`: the ratings download ignores the shared client and cancellation, leaks on a non-gzip reply, and writes its cache in place.
- M21 `data/Format.kt:12,44-45`: guide times keep the startup timezone for the life of the process.
- M22 `data/CatalogCache.kt:16,41-49`: non-atomic writes, key collisions, no size limit.
- M23 `data/Net.kt:181`: a whole error page is buffered to show 240 bytes.
- M24 `data/TmdbShelves.kt:563-583`: a group tagged `[VIP]`, `[3D]` or `VIP |` is classed as foreign.
- M25 `ui/OnDemandViewModel.kt:16-27`: the pager cache ignores the TMDB token and is never evicted.

### Player, app shell

- M26 `ui/PlayerScreen.kt:318-343`: the two-reconnect budget is never refilled, so a long session on a channel that drops regularly ends in "Playback stopped".
- M27 `ui/PlayerScreen.kt:609-613`: every rebuffer sends a pause and then a start scrobble to Trakt and Simkl.
- M28 `ui/PlayerScreen.kt:815-839`: anime skip times are looked up by title for every film and show. A live-action title that shares an anime's name gets the anime's intro cut out. **(ext)**
- M29 `ui/PlayerScreen.kt:716-726`, `data/PlaybackStore.kt:47-67`: playback position is written to SQLite on the main thread every five seconds.
- M30 `ui/Root.kt:286-293`, `data/AppState.kt:220-237`, `data/Pipelines.kt:39-51`: "background" refresh only runs while the launcher is on screen; leaving it cancels the loads.
- M31 `ui/Root.kt:566-583`, `ui/GuideView.kt:286-288`: the guide over live video shows the first five channels only, not the one being watched.
- M32 `ui/AppsScreen.kt:67-69`, `data/AppState.kt:464-472`: the Apps Refresh button does nothing once the list has loaded.
- M33 `data/ConfigImport.kt:15-107`: export and import leave out Stalker, Secure DNS, clock format, stream limit, PO token and update address.
- M34 `data/SettingsStore.kt:168-228`, `data/TraktSession.kt:70`, `data/Simkl.kt:127`: settings are read-modify-written without a lock, including from background threads during a token refresh.
- M35 `ui/OptionsScreen.kt:522-530,703,788-793,823-834,1500-1504`: every visit to a Settings section re-runs 4 to 9 live account checks with no cache.
- M36 `ui/OptionsScreen.kt:347-365,372-391,399-422`, `data/TorBoxAuth.kt:38-48`: a wrong secret or client id is polled until the code expires, then reported as "code expired".
- M37 `MainActivity.kt:62-65`, `data/RemoteHub.kt:26-40`: the phone remote is stopped only when the activity finishes, and holds the activity while it runs.
- M38 `data/SetupServer.kt:17-61`: the phone setup page has no password; anyone on the network can overwrite settings while it is open.
- M39 `ui/SetupScreen.kt:196-214`: the network scan writes the first match's Prowlarr address and API key into Settings without asking.

### On Demand, actor, sports, weather screens

- M40 `ui/OnDemandHome.kt:124-126,214-216`: one TMDB error pins "Collections unavailable" above working rows until restart.
- M41 `ui/OnDemandHome.kt:812-828`: movie Resume ignores the Resume setting and the end-of-film margin.
- M42 `ui/ActorDetail.kt:270-276`: the "Acting" filter also lists directing and producing credits.
- M43 `ui/SportsScreen.kt:420-422,691-701`: "+N MORE" is always one too high; `:712-745` non-match live events render as two empty rows.
- M44 `ui/SportsScreen.kt:219,1205-1215`: a league page can reuse the previous league's fixtures; the on-screen Back does not return focus.
- M45 `ui/SportsDetail.kt:202-203,356-367,483-486`: form fallback missing; "updated just now" never ages; lineup colours follow list order.
- M46 `ui/Scorebug.kt:59-65,86-97`: channels matched only by name get no scorebug; the poller waits two minutes if tuned before the guide loads.
- M47 `ui/WeatherScreen.kt:124-133`: the hourly strip keeps the old 12/24-hour format until the next forecast.
- M48 `ui/SportArt.kt:93-95,113-128,134-137`: asset folder scans run during composition; a failed crest shows an empty box instead of the name.
- M49 `ui/CinemaScreen.kt:353-361`: the file dialog shows the previous item's files for a moment.

### YouTube, sports, weather data

- M50 `data/YouTube.kt:395-402`: bitrate weight lets a 720p stream outrank 1080p. **(ext)**
- M51 `data/YouTube.kt:560-567`: `/live/`, `/embed/` and `/v/` links are dropped.
- M52 `data/YouTube.kt:156-169`: caches never evict.
- M53 `data/TubeAccount.kt:52-63,201-220`: paging can follow a filter chip's token.
- M54 `data/TubeAuth.kt:100,166-171`: the sign-in QR link is not encoded; a denial keeps polling until expiry.
- M55 `data/TubeErrors.kt:20-28`: the rate-limit timestamp is not atomic and uses the wall clock.
- M56 `data/TubeHttp.kt:49,65-77`: HLS playlists get a different user agent from the client that minted them. **(ext)**
- M57 `data/TubeSubs.kt:182,90-128`: a video whose description links a Short is dropped; the feed cache races sign-in state.
- M58 `data/Sports.kt:49-95`: live and upcoming counts ignore the current time.
- M59 `data/SportsFeed.kt:510,590,692,806-811,846-849,938`: raw JSON or the text "null" reaches the screen.
- M60 `data/SportsFeed.kt:671-704`: conference tables are flattened into one list with duplicate ranks.
- M61 `data/SportsEngine.kt:770-776`: a dash inside a club name truncates it (`Paris Saint-Germain` -> `Paris Saint`).
- M62 `data/SportsEngine.kt:844-856,956-962`: men's and women's games with the same clubs merge.
- M63 `data/SportsAnalyst.kt:144-182`: a winner is picked with no data, and "Draw" is predicted in sports without draws.
- M64 `data/SportTeams.kt:39-58,153-157`: Barcelona v Real Madrid resolves to the basketball league.
- M65 `data/SportLogos.kt:137-145,120,157-181`: duplicate lookups, a result thrown away if cancelled during its delay, and an empty name matches any team.
- M66 `data/Weather.kt:286-320,213`: the radar host from the API is ignored, the forecast frames are cut from the wrong end, and a blank first timezone hides the rest.
- M67 `data/Weather.kt:248,272-279`: valid geocoder results are dropped for postcodes and accented names.

---

## 4. Low

- L1 `data/Models.kt:286`: a blank IMDb id gives the key `"imdb:"`, shared by unrelated titles.
- L2 `data/CatalogDb.kt:76-82,94,236-244`: expired links are never pruned; no WAL.
- L3 `data/Stalker.kt:82,94-101`: logo URLs break for portals addressed by `.php`.
- L4 `data/Iptv.kt:225-244`: attribute scan runs into the display name.
- L5 `data/ChannelHygiene.kt:15-33,39-47,343-346`: `AUS`, `CAN`, `NZL`, `IRE` are mapped but never recognised.
- L6 `data/Epg.kt:597-606,92`: a rating badge becomes programme art; a cache-only load still deletes stored sources.
- L7 `ui/GuideView.kt:181`: focus requesters accumulate for the session.
- L8 `data/SportsEngine.kt:215`: duplicate `"super lig"` alias (the accented one is missing).
- L9 `data/SportsAnalyst.kt:116-131,206-215`: doubled separator in the market line; a missing date prints "1 Jan".
- L10 `data/SportLogos.kt:34,80-84`: volleyball has no bundled image.
- L11 `data/Weather.kt:75,90-91,108-112`: temperatures truncate towards zero instead of rounding.
- L12 `ui/OnDemand.kt:208,329`, `ui/OnDemandHome.kt:854`: the trailer button does nothing with no YouTube app or browser.
- L13 `ui/Scorebug.kt:46,51-57,206-216`: the score map recomposes the whole app on every change; its timer runs while disabled; a false "score changed" flash on channel switch.
- L14 `ui/WeatherRadar.kt:251-279,495-496`: play can start with no frames; frame times ignore the clock setting.
- L15 `data/Profiles.kt:67-77`, `ui/OptionsScreen.kt:665-667`: two profiles with the same name cannot both be selected.
- L16 `ui/SetupScreen.kt:106-113`: a busy port 8765 crashes instead of showing a message.
- L17 `ui/PlayerScreen.kt:165`: a track-type constant is passed as a renderer index, so the text renderer is never disabled as intended.
- L18 `data/QrCode.kt:13-15`: about 100,000 single-pixel calls on the main thread per code.
- L19 `data/Reminders.kt:127-134,132,190`: no alarm for a programme starting within a minute; no notification or exact-alarm permission for Android 12 and 13.
- L20 `data/Debrid.kt:592-594`: the TorBox API key is embedded in the stored playback link.
- L21 `data/ResolvedLinks.kt:136-153`: the link check sends no headers, so some CDNs reject it.
- L22 `data/PlaybackMeta.kt:31-40`: episode patterns have no word boundaries (`4x4` reads as season 4 episode 4).
- L23 `data/TmdbShelves.kt:409-416,439-447`: executive producers are listed as directors; logos ignore language.
- L24 `ui/MultiviewScreen.kt:134-136`: Stalker channels show "No signal" on the wall.
- L25 `ui/Widgets.kt:549-577`: artwork loads bypass the shared client, so Secure DNS does not cover them.
- L26 `data/RemoteServer.kt:40`: a four-digit PIN over plain HTTP with no throttling.
- L27 `data/AppUpdate.kt:156-160`: only the first signer is compared, so a rotated key is refused.
- L28 `ui/Theme.kt:436-495`: all twelve themes carry the same palette.
- L29 Dead code: `data/PlaybackResolver.kt`, `data/IntegrationCatalog.kt`, `AppState.playDebrid` and `autoplayDebrid`, the player's skip card and tools sheet.
- L30 `app/build.gradle.kts:19-23,57-60`: the release build is unsigned (so `build.ps1 -Release` cannot be installed), and lint errors are set not to fail the build.

---

## 5. To check on the device

- V1 `ui/Root.kt:392-400`: the "focus was lost" safety net is attached to the content column, not the root. If nothing is focused, key events may never reach it. Press Back out of a YouTube page and then a direction key.
- V2 `ui/Root.kt:298`: Back is not handled on Home, so the system finishes the launcher and it reloads.
- V3 `ui/LiveScreen.kt:144-151`, `ui/LivePreview.kt:59-78`: pressing OK opens the full player a frame before the muted preview releases its stream. On a one-connection line this may cause occasional "Playback stopped".
- V4 `ui/OptionsScreen.kt:1029-1036`: the holiday chips are estimated at 540 to 590 dp wide, against about 490 dp of room with both side panes open. The last chip may be clipped.
- V5 `ui/UniversalSearchDialog.kt:146-155`: the search field has no "leave on Down", the same pattern that traps StreamFinder and the place search.
- V6 `ui/BroadcastScreen.kt:587,811-814`: YouTube result lists use the video id as the key. A repeated video in one listing crashes the list.
- V7 Temperatures render as `24 C` with no degree sign at `ui/Chrome.kt:180`, `ui/HomeScreen.kt:753`, `ui/Tiles.kt:363-364`, `ui/WeatherScreen.kt:265,455,588,605`. Confirm this is intended and not part of C1.

---

## 6. Addendum, 13 December 2026

### External contracts checked against documentation

Each service the app depends on was checked against its official documentation.
Notes: `research_notes/AUSSIE audit external contracts/`. Report: `reports/AUSSIE audit external contracts.md`.

Corrections applied, by area:

- **Android platform:** the lost-focus safety net runs from the activity's window callback (`ui/Root.kt` `RootKeyGate`, `MainActivity.kt`), because Compose delivers no key events to an unfocused tree. Back is consumed on the launcher home.
- **Debrid (`data/Debrid.kt`, `TorBoxAuth.kt`, `ResolvedLinks.kt`):** TorBox sign-in reads `data.access_token`; `createtorrent` sends multipart; TorBox readiness uses `download_finished` and `download_present`; the empty-account 404 is handled; Real-Debrid `compressing` and `uploading` count as not cached (they were deleted as failures); kept links expire before TorBox's three-hour links do; video-only file selection; link-count guard.
- **YouTube (`YouTube.kt`, `Tube*.kt`):** PO token provider speaks the bgutil contract (`POST /get_pot`, JSON `poToken`); a token is attached to Web stream URLs only; account calls use the TV client; the OAuth client is read from the page's base bundle; OAuth bodies are JSON with a form fallback; token revoked on sign-out; more feed item shapes, continuation paths and live indicators; stricter redirect handling.
- **IPTV (`Iptv.kt`, `OnDemand.kt`, `Epg.kt`, `Stalker.kt`, `Models.kt`, `Net.kt`):** Xtream expiry read as epoch; null-safe JSON reads; more vod-info aliases; panel time zone for short listings; Stalker profile status and refreshed token, 13-character serial with SHA-256 device ids, direct-address channels skip `create_link`; Kodi catch-up attributes and placeholders; header values URL-decoded; `#EXTGRP` rules; XMLTV date forms; channel and programme icon rules.
- **Metadata (`Metadata.kt`, `TmdbShelves.kt`, `TmdbPeople.kt`, `FreeSources.kt`):** search keys include the media type; `append_to_response` scoped by type; TV cast from `aggregate_credits` with `created_by` first; image sizes; Cinemeta page step of 50; honest User-Agent for Wikidata; dead YTS mirror removed.
- **Tracking (`TraktAuth.kt`, `TraktScrobbler.kt`, `Simkl.kt`):** Trakt API headers on sign-in requests; current activation URL; no client secret on the device flow; 429 passed up with Retry-After; scrobbles go through the session; stop under 1% skipped and 409 treated as done; Simkl skips refresh without a token, drops the numeric Trakt id, goes through its session, handles 409 and rate limit.
- **Sports and weather (`SportsFeed.kt`, `Weather.kt`, `Models.kt`):** soccer key events and NFL drives parsed; shot chart uses the shooting flag only and hockey's real shot types; AFL `playerPositions`; rugby league table keys; no summary request for athlete sports; free TheSportsDB board dropped; WMO code 97; geocoder postcode ranking; RainViewer forecast frames no longer requested.

Not applied, with reasons, are listed in section 7 of the report.

### Premiumize

Added as a third debrid provider (`data/Debrid.kt`, `AccountCheck.kt`). A torrent Premiumize already has is played from its instant `transfer/directdl` answer, with nothing saved to the cloud. Anything else goes through `transfer/create` and `transfer/list`, and what that creates is removed when it fails. The cloud library is listed from `folder/list`, and `cache/check` backs the cached flags. Provider order is Real-Debrid, TorBox, Premiumize.

### Integrations taken from AIOMetadata's settings

Settings now exist for Premiumize, Google Gemini, OpenRouter, fastCRW, RPDB, TOP Posters, MDBList and PublicMetaDB: storage (`data/SettingsStore.kt`), JSON import and export (`ConfigImport.kt`), the phone setup page (`SetupServer.kt`) and the Options screen.

- Working now: Premiumize (above); OpenRouter and Gemini stand in for the language-model setting when its endpoint and key are blank, with health checks.
- Saved only: fastCRW, RPDB, TOP Posters, MDBList, PublicMetaDB. Each needs its API established before it can be used; the Options screen says so.

### Verification

`assembleDebug`, `lintDebug` and `testDebugUnitTest` pass: lint reports 0 errors (it now fails the build on errors), 262 tests pass. On the Android 14 TV emulator the app installs, starts and walks every tab without a crash.

### Still open

- Sports screens: still a scrolling list of rows, not a dashboard. Needs a layout redesign.
- Getting live TV and the guide on the emulator: the playlist and guide point at port 8124 on the PC, where nothing listens. Copying the Shield's settings needs the Shield to approve this PC once on screen.
- Live checks with real accounts: Premiumize playback, TorBox sign-in, the YouTube TV client, Trakt and Simkl pairing. None could be exercised here.

### Integrations wired in (13 December 2026)

Contracts: `research_notes/AUSSIE audit external contracts/integration_apis.md`. Code: `data/Integrations.kt`, `ui/IntegrationArt.kt`.

- **Rating posters (TOP Posters, RPDB):** every title card's poster passes through one function. TOP Posters is used when both keys are saved, and falls back to the plain poster; RPDB otherwise, with no language because the free key refuses one. A title is addressed by IMDb id where one is known, else by TMDB id with the `movie-`/`series-` prefix both services require.
- **MDBList:** with a key, two official charts (Trending, Most Popular) are added to each On Demand page, just under the shelf that feeds the featured title.
- **PublicMetaDB:** it has no artwork or synopsis; it supplies community intro, recap and credits times, which now reach the player's skip logic ahead of AniSkip.
- **fastCRW, Gemini, OpenRouter:** search shows a short answer from the configured language model above the results, with fastCRW web results as context when that key is saved.
- Each key has a health check in Options, under Streaming, "More integrations".

None of these could be exercised with a live key; five unit tests cover the parsing and the address building.
