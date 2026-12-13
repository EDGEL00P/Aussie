package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guide titles from real panels resolve to the right league and fixture. */
class SportsEngineTest {

    private fun read(title: String, subTitle: String = "") =
        SportsEngine.analyze(title, "", subTitle)

    @Test
    fun readsNrlFullNames() {
        val info = read("NRL: Brisbane Broncos v Melbourne Storm")
        assertEquals("nrl", info.leagueKey)
        assertEquals("Brisbane Broncos vs Melbourne Storm", info.teams)
        assertEquals("NRL", info.label)
    }

    @Test
    fun readsNrlNicknames() {
        val info = read("Broncos v Storm")
        assertEquals("nrl", info.leagueKey)
        assertEquals("Brisbane Broncos vs Melbourne Storm", info.teams)
    }

    @Test
    fun readsAflCityAndNickname() {
        assertEquals("afl", read("AFL: Carlton v Collingwood").leagueKey)
        val nicknames = read("Blues v Magpies")
        assertEquals("afl", nicknames.leagueKey)
        assertEquals("Carlton vs Collingwood", nicknames.teams)
    }

    @Test
    fun dashJoinsAShowNameToItsTopicAndMakesNoFixture() {
        // Titles as the guide prints them on Sky Sports Football and ESPN.
        assertNull(read("LaLiga Legends - Diego Pablo Simeone").teams)
        assertNull(read("Bundesliga Weekly - Episode Number 16").teams)
        assertNull(read("LIVE: Next Gen ATP Finals - Day 1").teams)
        assertNull(read("The Ashes: 3rd Test - Day 2").teams)
        assertNull(read("Golf vs. Swimming - Part 1").teams)
        assertNull(read("Bundesliga - Leipzig vs Mainz").teams)
        assertEquals("ashes", read("The Ashes: 3rd Test - Day 2").leagueKey)
        assertEquals("bundesliga", read("Bundesliga - Leipzig vs Mainz").leagueKey)
    }

    @Test
    fun aNamedLeagueKeepsOnlyItsOwnClubs() {
        // The guide title says Wigan Warriors v Hull KR, so the football clubs
        // Wigan Athletic and Hull City must not stand in for them.
        val info = read("Super League: Wigan Warriors v Hull KR")
        assertEquals("super-league", info.leagueKey)
        // Resolves to the Super League rugby clubs, never the football clubs.
        assertEquals("Wigan Warriors vs Hull Kingston Rovers", info.teams)
    }

    @Test
    fun readsRealPanelTitles() {
        // Titles taken from a live panel's guide.
        assertEquals("super-rugby", read("Super Rugby Pacific: Blues v Crusaders").leagueKey)
        assertEquals("Blues vs Crusaders", read("Super Rugby Pacific: Blues v Crusaders").teams)
        assertEquals("nrl", read("Bunnies TV - Rabbitohs v Roosters").leagueKey)
        assertEquals("South Sydney Rabbitohs vs Sydney Roosters", read("Bunnies TV - Rabbitohs v Roosters").teams)
        assertEquals("a-league", read("A-League: Melbourne Victory v Sydney FC").leagueKey)
        assertEquals("nbl", read("NBL: Perth Wildcats v Melbourne United").leagueKey)
        assertEquals("ucl", read("Kick Off - Arsenal v Real Madrid").leagueKey)
        assertEquals("Arsenal vs Real Madrid", read("Kick Off - Arsenal v Real Madrid").teams)
    }

    @Test
    fun readsHyphenatedCompetitions() {
        // "One-Day" and "U-17" as the guide prints them.
        assertEquals("cricket", read("ICC CWC 2023: India vs Australia, 5th Match-One-Day International").sport)
        assertEquals("football", read("FIFA U-17 World Cup Qatar 2025").sport)
    }

    @Test
    fun readsTeamsOutOfTheSubTitle() {
        val info = read("Saturday Footy", "Cronulla-Sutherland Sharks v Penrith Panthers")
        assertEquals("nrl", info.leagueKey)
        assertEquals("Cronulla-Sutherland Sharks vs Penrith Panthers", info.teams)
    }

    @Test
    fun readsSoccerShortNames() {
        val info = read("EPL: Man City v Liverpool")
        assertEquals("epl", info.leagueKey)
        assertEquals("Manchester City vs Liverpool", info.teams)
    }

    @Test
    fun domesticLeagueBeatsTheContinentalList() {
        // Both clubs are in the Champions League list as well as the league.
        assertEquals("epl", read("Arsenal v Chelsea").leagueKey)
        assertEquals("ucl", read("UEFA Champions League: Arsenal v Chelsea").leagueKey)
    }

    @Test
    fun readsUsLeagues() {
        assertEquals("nba", read("NBA: Lakers vs Celtics").leagueKey)
        assertEquals("nfl", read("NFL: Chiefs v Bills").leagueKey)
        assertEquals("mlb", read("MLB: Yankees v Red Sox").leagueKey)
    }

    @Test
    fun readsSuperRugbyClubs() {
        val info = read("Super Rugby: Blues v Crusaders")
        assertEquals("super-rugby", info.leagueKey)
        assertEquals("Blues vs Crusaders", info.teams)
        assertEquals("super-rugby", read("Waratahs v Reds").leagueKey)
        assertEquals("super-rugby", read("Force v Highlanders").leagueKey)
        assertEquals("super-rugby", read("Chiefs v Brumbies").leagueKey)
    }

    @Test
    fun readsPremiershipRugbyClubs() {
        val info = read("Premiership Rugby: Bath v Leicester")
        assertEquals("premiership-rugby", info.leagueKey)
        assertEquals("Bath Rugby vs Leicester Tigers", info.teams)
        assertEquals("premiership-rugby", read("Saracens v Harlequins").leagueKey)
        assertEquals("premiership-rugby", read("Sale v Northampton").leagueKey)
    }

    @Test
    fun readsCricketClubs() {
        assertEquals("bbl", read("BBL: Sydney Sixers v Melbourne Stars").leagueKey)
        assertEquals("ipl", read("IPL: Mumbai Indians v Chennai Super Kings").leagueKey)
    }

    @Test
    fun sameFixtureSpellingsAgree() {
        assertEquals(
            read("Brisbane Broncos v Melbourne Storm").teams,
            read("Broncos v Storm").teams,
        )
        assertEquals(
            read("Manchester City vs Liverpool").teams,
            read("Man City v Liverpool").teams,
        )
    }

    @Test
    fun dropsStudioShows() {
        assertNull(read("AFL 360").sport)
        assertNull(read("NRL 360").sport)
        assertNull(read("SportsCenter").sport)
    }

    @Test
    fun dropsOneWordPlusATimeWord() {
        assertNull(read("NFL Live").sport)
        assertNull(read("NBA Today").sport)
        assertNull(read("Cricket Live").sport)
        assertNull(read("NBA: Live").sport)
    }

    @Test
    fun dropsThePrefixAndQualityForms() {
        assertNull(read("Live: NFL").sport)
        assertNull(read("NFL Live HD").sport)
        assertNull(read("NBA Today FHD").sport)
        assertNull(read("Cricket Live 4K").sport)
        assertNull(read("Today: NBA").sport)
    }

    @Test
    fun keepsEventsThatEndInLive() {
        // One word plus "Live" alone is a show; a named event keeps its place.
        assertEquals("test-cricket", read("Test Match Live").leagueKey)
        assertEquals("the-hundred", read("The Hundred Live").leagueKey)
        assertEquals("f1", read("F1: British Grand Prix Live").leagueKey)
        assertEquals("ufc", read("UFC Fight Night Live").leagueKey)
        assertEquals("nrl", read("NRL: Grand Final Live").leagueKey)
        assertEquals("wimbledon", read("Wimbledon: Men's Final Live").leagueKey)
    }

    @Test
    fun keepsNamedEventsInThePrefixAndQualityForms() {
        assertEquals("test-cricket", read("Live: Test Match").leagueKey)
        assertEquals("the-hundred", read("Live: The Hundred").leagueKey)
        assertEquals("test-cricket", read("Test Match Live HD").leagueKey)
        assertEquals("nrl", read("NRL: Grand Final Live FHD").leagueKey)
    }

    @Test
    fun fixtureBeatsTheShowFilter() {
        val info = read("NFL Live: Chiefs v Bills")
        assertEquals("nfl", info.leagueKey)
        assertEquals("Kansas City Chiefs vs Buffalo Bills", info.teams)
    }

    @Test
    fun roundNameIsNotAFixture() {
        val info = read("NBA - Finals")
        assertNull(info.teams)
    }

    @Test
    fun keepsCupAndTournamentEvents() {
        assertNotNull(read("Wimbledon: Men's Final").sport)
        assertNotNull(read("F1: Australian Grand Prix").sport)
        assertNotNull(read("NRL: Grand Final").sport)
    }

    @Test
    fun dropsReplaysAndPreviews() {
        assertNull(read("Brisbane Broncos v Melbourne Storm: Mini").sport)
        assertNull(read("Arsenal v Chelsea: Pre-Match").sport)
    }

    private val kickOff = 1_700_000_000_000L

    /** A guide programme as the app holds it, ready to lend a fixture its channel. */
    private fun listing(title: String, start: Long, subTitle: String = ""): SportsEngine.Event {
        val info = SportsEngine.analyze(title, "", subTitle)
        val channel = Channel("sky", "Sky Sports Football", "http://panel/live/sky", null, "SPORTS")
        return SportsEngine.Event(
            channel,
            Program(title, "", start, start + 7_200_000L, subTitle),
            info,
        )
    }

    @Test
    fun shortClubFormsStillFindTheChannel() {
        // The guide prints the short name; the score feed sends the full one.
        assertTrue(SportsEngine.sameBroadcast("Manchester City", "Liverpool", kickOff, listing("Man City v Liverpool", kickOff)))
        assertTrue(SportsEngine.sameBroadcast("Manchester United", "Arsenal", kickOff, listing("Man Utd v Arsenal", kickOff)))
        assertTrue(SportsEngine.sameBroadcast("Nottingham Forest", "Chelsea", kickOff, listing("Nott'm Forest v Chelsea", kickOff)))
        assertTrue(SportsEngine.sameBroadcast("Tottenham Hotspur", "Everton", kickOff, listing("Spurs v Everton", kickOff)))
        // A neighbour in the same city is a different club, not a short form.
        assertFalse(SportsEngine.sameBroadcast("Manchester City", "Liverpool", kickOff, listing("Man Utd v Liverpool", kickOff)))
        // Club words alone carry no identity.
        assertFalse(SportsEngine.sameBroadcast("Manchester City", "Liverpool", kickOff, listing("FC United v Liverpool", kickOff)))
    }

    @Test
    fun realGuideRowsFindTheChannel() {
        // Rows as the panel guide prints them.
        assertTrue(
            SportsEngine.sameBroadcast(
                "Leicester City",
                "Sheffield Wednesday",
                kickOff,
                listing("LIVE: EFL League One - Leicester vs Sheffield Wednesday", kickOff),
            ),
        )
        assertTrue(
            SportsEngine.sameBroadcast(
                "Leicester City",
                "Sheffield Wednesday",
                kickOff,
                listing("Sheffield Wednesday v Leicester", kickOff),
            ),
        )
        assertTrue(
            SportsEngine.sameBroadcast(
                "Frosinone",
                "AC Milan",
                kickOff,
                listing("Serie A - Frosinone vs AC Milan", kickOff),
            ),
        )
        // A guide that names only the city is not enough for another club there.
        assertFalse(
            SportsEngine.sameBroadcast(
                "Manchester City",
                "Liverpool",
                kickOff,
                listing("Premier League - Manchester vs Liverpool", kickOff),
            ),
        )
    }

    @Test
    fun aListingMustStartNearKickOff() {
        // A feed can open an hour early, and a delayed copy half an hour late.
        assertTrue(SportsEngine.sameBroadcast("Leeds United", "Everton", kickOff, listing("Leeds v Everton", kickOff - 45 * 60_000L)))
        assertTrue(SportsEngine.sameBroadcast("Leeds United", "Everton", kickOff, listing("Leeds v Everton", kickOff + 20 * 60_000L)))
        // Four hours away is another programme, not this match.
        assertFalse(SportsEngine.sameBroadcast("Leeds United", "Everton", kickOff, listing("Leeds v Everton", kickOff + 4 * 3_600_000L)))
    }

    @Test
    fun aChannelIsChosenOnlyForBothClubsAtKickOff() {
        // The same fixture in the slot it airs: the card can offer that channel.
        assertTrue(SportsEngine.sameBroadcast("Liverpool", "Everton", kickOff, listing("Liverpool v Everton", kickOff)))
        // A guide sub-title carries the fixture when the title is only a show name.
        assertTrue(
            SportsEngine.sameBroadcast(
                "Brisbane Broncos",
                "Melbourne Storm",
                kickOff,
                listing("NRL: Friday Night Football", kickOff, "Brisbane Broncos v Melbourne Storm"),
            ),
        )
        // One club only: a studio show, not the match.
        assertFalse(SportsEngine.sameBroadcast("Liverpool", "Everton", kickOff, listing("Liverpool FC: The Story", kickOff)))
        // Two other clubs on the same channel.
        assertFalse(SportsEngine.sameBroadcast("Liverpool", "Everton", kickOff, listing("Arsenal v Chelsea", kickOff)))
        // Right fixture, six hours away: that slot shows something else.
        assertFalse(
            SportsEngine.sameBroadcast(
                "Liverpool",
                "Everton",
                kickOff,
                listing("Liverpool v Everton", kickOff + 6 * 3_600_000L),
            ),
        )
    }
}
