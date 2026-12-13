# Sports-Feed and Weather HTTP API Contracts

## 1. ESPN Public JSON API (Scoreboard, Summary, Standings)

### Takeaway
Core ESPN scoreboard, status, injury, `lastFiveGames`, and `predictor`/`winprobability` schemas match, but `SportsFeed.kt` has major mismatches in NHL/NBA shot filtering, soccer `keyEvents`, NRL/NBA/conference standings, and AFL rosters.

### Cited Findings
- `SportsFeed.kt:23-24,298,321,324,335` — Assumes `/apis/site/v2/sports/{feed}/scoreboard`, `.../summary?event={id}`, `/apis/v2/sports/{feed}/standings`: **CONFIRMED** HTTP 200 for team leagues (EPL, NBA, NFL, NHL, AFL, NRL) — [ESPN NBA Scoreboard](https://site.api.espn.com/apis/site/v2/sports/basketball/nba/scoreboard), [ESPN EPL Standings](https://site.api.espn.com/apis/v2/sports/soccer/eng.1/standings).
- `SportsFeed.kt:132,483-487,504` — Assumes `status.type.state` in `{"pre","in","post"}`, `shortDetail`/`detail`, `displayClock`: **CONFIRMED** across all tested scoreboards — [ESPN NFL Scoreboard](https://site.api.espn.com/apis/site/v2/sports/football/nfl/scoreboard).
- `SportsFeed.kt:469-560` — Assumes team competitors carry `homeAway`, `score`, `winner`, `form`, `records[0].summary`, `team.displayName`, `team.logo`/`logos[0].href`: **CONFIRMED** on EPL, NBA, NFL, NHL, AFL, NRL — [ESPN EPL Scoreboard](https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/scoreboard).
- `SportsFeed.kt:579-598,627-655` — Assumes `lastFiveGames`/`headToHeadGames` arrays of `{team.displayName, events[{homeTeamScore,awayTeamScore,score,gameResult,gameDate}]}`: **CONFIRMED** (`lastFiveGames` in EPL/NBA/NHL/AFL/NRL; `headToHeadGames` identical in NRL; `opponent.displayName` also exists; building `"$home-$away"` drops `"OT"` from NHL `score`) — [ESPN NRL Summary](https://site.api.espn.com/apis/site/v2/sports/rugby-league/3/summary?event=605100).
- `SportsFeed.kt:833-859` — Assumes `predictor.{homeTeam,awayTeam}.gameProjection` (0..100, draw = `100-home-away`) and `winprobability[].{homeWinPercentage,tiePercentage}` (0..1, optional `awayWinPercentage`): **CONFIRMED** on NBA/NFL (`gameProjection` is numeric string, NFL `42.5`+`57.2` leaves `0.3` tie; `winprobability` omits `awayWinPercentage`) — [ESPN NBA Summary](https://site.api.espn.com/apis/site/v2/sports/basketball/nba/summary?event=401910090), [ESPN NFL Summary](https://site.api.espn.com/apis/site/v2/sports/football/nfl/summary?event=401873119); **UNVERIFIED** for soccer (absent on tested EPL/La Liga events).
- `SportsFeed.kt:861-901` — Assumes `scoringPlays[]` or `plays[]` with `team.abbreviation`, `clock.displayValue`, `period`, `homeScore`/`awayScore`, `text`: **MISMATCH**. Soccer omits `scoringPlays`/`plays` and uses `keyEvents[]` (`scoringPlay`, `team.displayName`, `clock.displayValue`, `period.number`, `text`); NBA/NHL `plays[].team` has only `id` (no `abbreviation`); NFL full plays live in `drives.previous[].plays[]` — [ESPN EPL Summary](https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/summary?event=401879206), [ESPN NBA Post Summary](https://site.api.espn.com/apis/site/v2/sports/basketball/nba/summary?event=401937107), [ESPN NFL Post Summary](https://site.api.espn.com/apis/site/v2/sports/football/nfl/summary?event=401873109). **Correction**: Parse `keyEvents[]` for soccer, map `plays[].team.id` via `match.{home,away}.id`, and fall back to `drives.previous[].plays[]`.
- `SportsFeed.kt:979-1003` — Assumes `shootingPlay` or `type.text.contains("Shot")` marks shots with `coordinate.{x,y}`: **MISMATCH**. In NHL, `shootingPlay` is `true` on all 319/319 plays, including hits, faceoffs, giveaways, stoppages, and penalties with real rink coordinates; in NBA, `"Shot Clock Turnover"` has `shootingPlay:false` + valid coordinates so `contains("Shot")` plots turnovers as shots; soccer uses `keyEvents[].fieldPositionX/Y` — [ESPN NHL Summary](https://site.api.espn.com/apis/site/v2/sports/hockey/nhl/summary?event=401892894), [ESPN NBA Post Summary](https://site.api.espn.com/apis/site/v2/sports/basketball/nba/summary?event=401937107), [ESPN EPL Summary](https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/summary?event=401879206). **Correction**: Remove `contains("Shot")` for NBA (use `shootingPlay` only); for NHL require `type.abbreviation` in `{"goal","shot-on-goal","shot-missed","shot-blocked"}`; for soccer read `keyEvents` `fieldPositionX`/`fieldPositionY`.
- `SportsFeed.kt:693-720` — Assumes `injuries[].{team.displayName, injuries[{athlete, status, details.type}]}`: **CONFIRMED** — [ESPN NBA Summary](https://site.api.espn.com/apis/site/v2/sports/basketball/nba/summary?event=401910090).
- `SportsFeed.kt:926-977` — Assumes `rosters[].{homeAway, formation, roster[{athlete, position, starter}]}` and `boxscore.players` fallback: **CONFIRMED** for soccer (`formation`, `starter`) and NBA/NFL/NHL `boxscore.players` (`headshot.href`), **MISMATCH** for AFL (`rosters[]` uses `playerPositions`, not `roster`) — [ESPN EPL Summary](https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/summary?event=401879206), [ESPN AFL Summary](https://site.api.espn.com/apis/site/v2/sports/australian-football/afl/summary?event=1133712). **Correction**: Parse `playerPositions` when `roster` is absent.
- `SportsFeed.kt:722-780` & `SportsAnalyst.kt:71` — Assumes standings stats `wins`/`losses`/`ties`/`draws`/`points`/`pointDifferential` and flat `rank`/`playoffSeed`: **MISMATCH**. NRL and Super Rugby use `gamesWon`, `gamesLost`, `gamesDrawn`, `pointsDifference` (leaving W/D/L null and using average `differential`); NBA exposes `points=-7.5` (not table points); NBA/NFL/NHL return two conference `children[]` each seeded `1..15/16`, so flattening duplicates ranks — [ESPN NRL Standings](https://site.api.espn.com/apis/v2/sports/rugby-league/3/standings), [ESPN NBA Standings](https://site.api.espn.com/apis/v2/sports/basketball/nba/standings). **Correction**: Map `gamesWon`/`gamesLost`/`gamesDrawn`/`pointsDifference`, ignore `points` on win-pct leagues, and preserve conference groups (`children[].name`).

### Inferences
- `SportsFeed.kt`'s NHL shot chart is currently dominated by hits, faceoffs, and stoppages plotted as missed shots.

### Gaps
- Soccer `predictor`/`winprobability` schemas were absent on all tested EPL/La Liga events (**UNVERIFIED**).

## 2. ESPN Athlete Sports (F1, Golf, Tennis, MMA)

### Takeaway
Athlete competitions set `competitor.type="athlete"` with `athlete` instead of `team`, lack `homeAway` in multi-entrant/bout sports, and do not support `/summary?event=`.

### Cited Findings
- `SportsFeed.kt:335,468-561` — Assumes all feeds reduce to 2 `Team`s (`home`/`away` or `fallback[0..1]`), integer `score`, and working `/summary?event=`: **MISMATCH**. F1 (`racing/f1`: 5 sessions, 22 drivers, no `homeAway`/`score`), PGA (`golf/pga`: 161 golfers, no `homeAway`, string score `"-8"`/`"E"`), ATP (`tennis/atp`: `groupings[].competitions[]`, `homeAway`, set `linescores[]`, no `score`), and UFC (`mma/ufc`: 13 bouts, no `homeAway`/`score`, `records[0].summary`) all emit `competitor.type="athlete"` + `athlete` (no `team`); `/summary?event=` returns HTTP 404/400 on all four for both `event.id` and `comp.id` — [ESPN F1](https://site.api.espn.com/apis/site/v2/sports/racing/f1/scoreboard), [ESPN PGA](https://site.api.espn.com/apis/site/v2/sports/golf/pga/scoreboard), [ESPN ATP](https://site.api.espn.com/apis/site/v2/sports/tennis/atp/scoreboard), [ESPN UFC](https://site.api.espn.com/apis/site/v2/sports/mma/ufc/scoreboard). **Correction**: Distinguish athlete sports by `competitor.type == "athlete"` (and field events by `competitors.length > 2`), model leaderboards separately, parse golf `"E"`/`linescores`, and skip `/summary` on F1/golf/tennis/MMA.

### Inferences
- F1 and PGA scoreboards currently fabricate fake two-competitor `"home vs away"` matchups from the first two entrants.

### Gaps
- None.

## 3. TheSportsDB

### Takeaway
The badge field `strBadge` and 30 req/min rate limit are confirmed, but free key `123` truncates team search and league events to 1 item and tables to 5 rows.

### Cited Findings
- `SportLogos.kt:91,145,164,169-191` — Assumes `searchteams.php?t=` with key `123` allows 30 req/min, exposes `strBadge`, and returns multiple teams to filter by `strSport`: **MISMATCH** (partial). `strBadge`, 30 req/min (HTTP 429), and NRL `strSport="Rugby"` are **CONFIRMED**, but docs and live calls cap `searchteams.php` on key `123` at `Free Limit: 1` (e.g. `Collingwood` returns only Netball, hiding AFL) — [TheSportsDB Docs](https://www.thesportsdb.com/documentation), [Live Collingwood](https://www.thesportsdb.com/api/v1/json/123/searchteams.php?t=Collingwood). **Correction**: Require a user/premium key or pass sport-specific names / rely on ESPN logos.
- `SportsFeed.kt:186-188,368-463` — Assumes `eventsnextleague.php`, `eventspastleague.php`, and `lookuptable.php` on key `123` return full schedules and standings: **MISMATCH**. Field names (`strBadge`, `strHomeTeamBadge`, `intRank`, etc.) are **CONFIRMED**, but key `123` limits `eventsnextleague`/`eventspastleague` to 1 event each and `lookuptable` to 5 rows — [TheSportsDB Docs](https://www.thesportsdb.com/documentation), [Live Table 4689](https://www.thesportsdb.com/api/v1/json/123/lookuptable.php?l=4689&s=2026). **Correction**: Require a paid key or drop the free `123` K-League board.

### Inferences
- Multi-team sport-filtering in `SportLogos.kt` cannot recover when a non-matching sport ranks #1 under key `123`.

### Gaps
- None.

## 4. Open-Meteo (Forecast, WMO Codes, Geocoding)

### Takeaway
Forecast parameters, units, and error format are confirmed, but WMO code `97` is missing and Open-Meteo geocoding does not resolve Australian postcodes.

### Cited Findings
- `Weather.kt:40-131` — Assumes `/v1/forecast` params (`current`, `hourly`, `daily`, `timezone=auto`, `forecast_days=7`, `forecast_hours=12`, `wind_speed_unit=kmh`), `current.time`, `is_day`, `cm`/`mm` units, HTTP 400 errors: **CONFIRMED** (`hourly` returns 12 entries from current hour; `daily` returns 7; errors return HTTP 400 `{"error":true,"reason":...}`; free limits 600/min, 5k/hr, 10k/day, 300k/mo, >10 vars counted fractionally; CC BY 4.0) — [Open-Meteo Docs](https://open-meteo.com/en/docs), [Open-Meteo Pricing](https://open-meteo.com/en/pricing).
- `Models.kt:403-434` (`Chrome.kt:75-79`) — Assumes WMO codes exclude `97` and maps `77` to `"Light snow"`: **MISMATCH**. Open-Meteo documents code `97` (`"Heavy thunderstorm"`) for non-ICON/UKMO models and `77` as `"Snow grains"` — [Open-Meteo Docs](https://open-meteo.com/en/docs). **Correction**: Handle `97` as `"Storm"`/`"STORM"` alongside `95, 96, 99` (and optionally label `77` `"Snow grains"`).
- `Weather.kt:255-294` — Assumes `/v1/search` returns `name`, `admin1`, `country`, `timezone` and supports accents and postcodes: **MISMATCH** (partial). Fields (`country_code`, `postcodes` also returned) and diacritic-insensitive search (`Zürich`->`Zurich`) are **CONFIRMED**, but Australian postcodes (`2000`, `3000`) return 0 AU results even with `countryCode=AU`; without `countryCode`, `2000` returns Washington D.C. and Antwerp — [Geocoding Docs](https://open-meteo.com/en/docs/geocoding-api), [Live AU 2000](https://geocoding-api.open-meteo.com/v1/search?name=2000&count=5&language=en&format=json&countryCode=AU). **Correction**: Do not promise AU postcode lookup via Open-Meteo; add optional `countryCode` and rank `postcodes` if retaining US/EU postcode search.

### Inferences
- Because `Weather.kt` requests 17 variables, each forecast counts as >1 fractional call against the 10k/day free quota.

### Gaps
- None.

## 5. Rain Radar (RainViewer and BOM)

### Takeaway
RainViewer's root `host`, 10-minute `past` frames, zoom-7 cap, and Universal Blue scheme (`2`) are confirmed, but `nowcast` was discontinued on Jan 1, 2026; BOM has no usable public tile API.

### Cited Findings
- `Weather.kt:310-337`, `WeatherRadar.kt:83,145-193` — Assumes `weather-maps.json` root `host` supplies tile host (`https://tilecache.rainviewer.com`), `radar.past` has 2h/10-min frames, tile URL `{host}{path}/512/{z}/{x}/{y}/2/1_1.png`, max zoom `7`: **CONFIRMED** (13 frames at 600s step, scheme `2` only, 100 req/IP/min, attribution mandatory) — [RainViewer API](https://www.rainviewer.com/api/weather-maps-api.html), [Transition FAQ](https://www.rainviewer.com/api/transition-faq.html), [Live JSON](https://api.rainviewer.com/public/weather-maps.json).
- `Weather.kt:297-298,305-306,335`, `WeatherRadar.kt:218` — Assumes `radar.nowcast` supplies forecast frames: **MISMATCH**. Discontinued Jan 1, 2026; live JSON returns `"nowcast":[]` — [Transition FAQ](https://www.rainviewer.com/api/transition-faq.html), [Live JSON](https://api.rainviewer.com/public/weather-maps.json). **Correction**: Remove `read("nowcast", ...)` and `"FORECAST"` UI label.
- BOM public radar tile source evaluation: **MISMATCH / NOT PUBLICLY USABLE**. BOM provides no public `{z}/{x}/{y}` radar tile API (`api.weather.bom.gov.au` returns HTTP 403); public radar is only per-site fixed-projection PNGs via anonymous FTP (`ftp://ftp.bom.gov.au/anon/gen/radar/`, personal use only, no redistribution), and BOM's copyright terms forbid automated website scraping without a Registered User agreement — [BOM Data Feeds](https://reg.bom.gov.au/catalogue/data-feeds.shtml), [BOM FTP](https://reg.bom.gov.au/catalogue/anon-ftp.shtml), [BOM Copyright](https://reg.bom.gov.au/other/copyright.shtml).

### Inferences
- RainViewer (`radar.past` only) remains the only keyless global tile overlay usable in `WeatherRadar.kt` without a BOM Registered User agreement.

### Gaps
- None.
