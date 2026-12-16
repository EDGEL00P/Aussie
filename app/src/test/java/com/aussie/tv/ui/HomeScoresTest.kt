package com.aussie.tv.ui

import com.aussie.tv.data.Channel
import com.aussie.tv.data.Program
import com.aussie.tv.data.SportsEngine
import com.aussie.tv.data.SportsFeed
import com.aussie.tv.data.SportsNetworks
import com.aussie.tv.data.clock24Default
import com.aussie.tv.data.hhmm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class HomeScoresTest {

    private fun epochOn(year: Int, month: Int, day: Int, hour: Int = 19, minute: Int = 30): Long =
        LocalDate.of(year, month, day)
            .atTime(hour, minute)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun team(name: String, abbr: String = "", score: Int? = null, home: Boolean = true) =
        SportsFeed.Team(
            id = name.lowercase(),
            name = name,
            abbr = abbr,
            logo = null,
            score = score,
            record = null,
            form = emptyList(),
            home = home,
            winner = false,
        )

    private fun fixture(
        leagueKey: String,
        id: String,
        home: String,
        away: String,
        start: Long,
        state: String = "in",
        homeAbbr: String = "",
        awayAbbr: String = "",
        broadcasts: List<String> = emptyList(),
    ): SportsFeed.Fixture {
        val league = SportsEngine.league(leagueKey)
            ?: SportsEngine.League(leagueKey, leagueKey.uppercase(), leagueKey.uppercase(), "tennis", "INT", emptyList())
        return SportsFeed.Fixture(
            league = league,
            match = SportsFeed.Match(
                id = id,
                name = "$home v $away",
                start = start,
                state = state,
                detail = if (state == "in") "Q2" else "",
                venue = null,
                broadcast = broadcasts.firstOrNull(),
                broadcasts = broadcasts,
                home = team(home, homeAbbr, if (state == "pre") null else 118, home = true),
                away = team(away, awayAbbr, if (state == "pre") null else 109, home = false),
                odds = null,
            ),
        )
    }

    private fun channel(id: String, name: String, group: String = "SPORTS", market: String? = null) =
        Channel(id = id, name = name, url = "http://panel/live/$id", logo = null, group = group, market = market)

    /** A guide listing with both clubs in the description but no teams in title/sub-title. */
    private fun descListing(
        ch: Channel,
        title: String,
        desc: String,
        start: Long,
        stop: Long,
        leagueKey: String? = "epl",
        sportKey: String? = "football",
    ): SportsEngine.Event {
        val program = Program(title, desc, start, stop)
        val info = SportsEngine.analyze(program, start).copy(teams = null, leagueKey = leagueKey, sportKey = sportKey)
        return SportsEngine.Event(ch, program, info)
    }

    @Test
    fun titleDateFitsIgnoresMonthPrefixWordsInTeamAndEventNames() {
        val july15 = epochOn(2026, 7, 15)
        assertTrue(titleDateFits("US: MLB 12 Marlins vs Braves", july15))
        assertTrue(titleDateFits("US: MLB 07 Mariners vs Astros", july15))
        assertTrue(titleDateFits("DE: Bundesliga 04 Augsburg vs Bayern", july15))
        assertTrue(titleDateFits("FR: Ligue 1 03 Marseille vs Lyon", july15))
        assertTrue(titleDateFits("US: NCAA 05 Maryland vs Duke", july15))
        assertTrue(titleDateFits("UFC Octagon 1: Main Card", july15))
        assertTrue(titleDateFits("PPV: Feb 30 Exhibition", july15))
    }

    @Test
    fun titleDateFitsAcceptsWithinOneDayAndRejectsStaleDates() {
        val july15 = epochOn(2026, 7, 15)
        assertTrue(titleDateFits("PPV: Jul 15 Lakers vs Celtics", july15))
        assertTrue(titleDateFits("PPV: 16 July Lakers vs Celtics", july15))
        assertTrue(titleDateFits("PPV: 2026-07-14 Lakers vs Celtics", july15))
        assertFalse(titleDateFits("PPV: Oct 12 Lakers vs Celtics", july15))
        assertFalse(titleDateFits("PPV: 12 Oct Lakers vs Celtics", july15))
        assertFalse(titleDateFits("PPV: 12th October Lakers vs Celtics", july15))
        assertFalse(titleDateFits("PPV: 2026-10-12 Lakers vs Celtics", july15))

        // Year boundary: Dec 31 and Jan 1 are within 1 day of each other.
        val dec31 = epochOn(2026, 12, 31)
        assertTrue(titleDateFits("PPV: Jan 1 Bowl Game", dec31))
        val jan1 = epochOn(2027, 1, 1)
        assertTrue(titleDateFits("PPV: 31 Dec Bowl Game", jan1))
    }

    @Test
    fun titleDateFitsDoesNotMistakeKickoffHourOrTwoDigitYearForADate() {
        val july15 = epochOn(2026, 7, 15, 19, 30)
        // "<day> <Month> <HH:MM>" and "<day> <Month> <2-digit year>" are today's slot, not "Jul 19"/"Jul 26".
        assertTrue(titleDateFits("UK: PPV 15 Jul 19:30 Arsenal vs Chelsea", july15))
        assertTrue(titleDateFits("UK: PPV 15 Jul 26 Arsenal vs Chelsea", july15))
        assertTrue(titleDateFits("UK: PPV 15 Jul 2nd Leg Arsenal vs Chelsea", july15))
        // A stale slot stays stale even when followed by its kickoff hour.
        assertFalse(titleDateFits("UK: PPV 12 Oct 15:00 Lakers vs Celtics", july15))
        // An unparseable first date must not short-circuit past a real stale date.
        assertFalse(titleDateFits("PPV: Feb 30 - 12 Oct Lakers vs Celtics", july15))
        assertFalse(titleDateFits("PPV: 2026-13-01 / 2026-10-12 Lakers vs Celtics", july15))
    }

    @Test
    fun channelsNamedPrefersValidCopyWhenStaleAndFreshShareAnId() {
        val now = epochOn(2026, 7, 15, 20, 0)
        val fx = fixture("mlb", "m1", "Miami Marlins", "Atlanta Braves", now, state = "in")
        // Same id, same day: the 4K copy must win regardless of order.
        val channels = listOf(
            channel("dup", "US: MLB 12 Marlins vs Braves SD", "SPORTS"),
            channel("dup", "US: MLB 12 Marlins vs Braves 4K", "SPORTS"),
        )
        val cards = homeScoreCards(listOf(fx), emptyList(), now = now, channels = channels)
        assertEquals(1, cards.size)
        assertEquals("dup", cards[0].channel?.id)
        assertTrue("Sharpest copy of a shared id must lead", cards[0].channel?.name?.contains("4K") == true)

        // A stale copy sharing the id with today's valid copy must not cancel the match.
        val mixed = listOf(
            channel("dup", "PPV: Oct 12 Marlins vs Braves 8K", "SPORTS"),
            channel("dup", "US: MLB 12 Marlins vs Braves HD", "SPORTS"),
        )
        val mixedCards = homeScoreCards(listOf(fx), emptyList(), now = now, channels = mixed)
        assertEquals("Stale sibling with the same id must not drop the match", "dup", mixedCards[0].channel?.id)
        assertTrue(mixedCards[0].channel?.name?.contains("HD") == true)
    }

    @Test
    fun channelsNamedMatchesTwoLetterClubCores() {
        val now = epochOn(2026, 7, 15, 20, 0)
        val fx = fixture("mls", "m2", "DC United", "LA Galaxy", now, state = "in")
        val channels = listOf(channel("dc", "US: MLS DC vs LA Galaxy HD", "SPORTS"))
        val cards = homeScoreCards(listOf(fx), emptyList(), now = now, channels = channels)
        assertEquals("dc", cards[0].channel?.id)
    }

    @Test
    fun descFallbackPicksSharpestCopyDeterministicallyAndDoesNotLeakDuplicateCards() {
        val now = epochOn(2026, 10, 10, 15, 0)
        val fx = fixture("epl", "e1", "Arsenal", "Chelsea", now, state = "in")
        val sdCh = channel("sky-sd", "UK: Sky Sports Premier League SD", "UK SPORTS")
        val uhdCh = channel("sky-4k", "UK: Sky Sports Main Event 4K", "UK SPORTS")
        val desc = "Live Premier League coverage as Arsenal face Chelsea at the Emirates."
        val evSd = descListing(sdCh, "Premier League Live", desc, now - 15 * 60_000L, now + 95 * 60_000L)
        val ev4k = descListing(uhdCh, "Premier League Live", desc, now - 15 * 60_000L, now + 115 * 60_000L)

        val cardsForward = homeScoreCards(listOf(fx), listOf(evSd, ev4k), now = now)
        val cardsReverse = homeScoreCards(listOf(fx), listOf(ev4k, evSd), now = now)

        assertEquals(1, cardsForward.size)
        assertEquals("Event order must not change the card", cardsForward, cardsReverse)
        assertEquals("sky-4k", cardsForward[0].channel?.id)
        assertEquals(listOf("sky-4k", "sky-sd"), cardsForward[0].channelIds)
        // Stop time follows the winning channel's listing, not the input order.
        assertEquals(now + 115 * 60_000L, cardsForward[0].stop)
    }

    @Test
    fun descFallbackMergesWithTitledListingAndRejectsAmbiguousMatch() {
        val now = epochOn(2026, 10, 10, 15, 0)
        val fx = fixture("epl", "e2", "Arsenal", "Chelsea", now, state = "in")
        val sdTitled = channel("sky-sd", "UK: Sky Sports Football SD", "UK SPORTS")
        val uhdDesc = channel("sky-4k", "UK: Sky Sports Main Event 4K", "UK SPORTS")
        val titled = SportsEngine.Event(
            sdTitled,
            Program("Arsenal v Chelsea", "", now, now + 105 * 60_000L),
            SportsEngine.analyze(Program("Arsenal v Chelsea", "", now, now + 105 * 60_000L), now),
        )
        val desc = descListing(uhdDesc, "Premier League Live", "Arsenal face Chelsea at the Emirates.", now, now + 115 * 60_000L)

        val cards = homeScoreCards(listOf(fx), listOf(titled, desc), now = now)
        assertEquals("Titled + desc-only sibling must merge into one card", 1, cards.size)
        assertEquals(listOf("sky-4k", "sky-sd"), cards[0].channelIds)
        assertEquals("sky-4k", cards[0].channel?.id)

        // Two fixtures matching one description: bind to neither.
        val other = fixture("epl", "e3", "Everton", "Fulham", now + 30 * 60_000L, state = "pre")
        val generic = descListing(uhdDesc, "Premier League Live", "Arsenal face Chelsea. Everton v Fulham follows.", now, now + 115 * 60_000L)
        val ambiguous = homeScoreCards(listOf(fx, other), listOf(generic), now = now)
        val arsenalCard = ambiguous.first { it.key == "match:epl:e2" }
        assertNull("Ambiguous description must not lend a channel", arsenalCard.channel)
        // The unused desc-only listing still surfaces on its own.
        assertEquals(1, ambiguous.count { it.key == generic.let { "${it.channel.id}|${it.program.start}" } })
    }

    @Test
    fun descFallbackSurvivesDuplicateChannelIds() {
        val now = epochOn(2026, 10, 10, 15, 0)
        val fx = fixture("epl", "e4", "Arsenal", "Chelsea", now, state = "in")
        val desc = "Live coverage as Arsenal face Chelsea at the Emirates."
        val a = descListing(channel("dup", "UK: Sky Sports Main Event HD", "UK SPORTS"), "Premier League Live", desc, now, now + 105 * 60_000L)
        val b = descListing(channel("dup", "UK: Sky Sports Premier League 4K", "UK SPORTS"), "Premier League Live", desc, now, now + 115 * 60_000L)
        val cards = homeScoreCards(listOf(fx), listOf(a, b), now = now)
        assertEquals("Duplicate ids must not make a unique match look ambiguous", 1, cards.size)
        assertEquals("dup", cards[0].channel?.id)
    }

    @Test
    fun crossSportGuideFallbackDoesNotBindMmaToTennisFixture() {
        val now = epochOn(2026, 8, 20, 21, 0)
        val tennisFx = fixture("atp", "t1", "Ben Smith", "Tom Jones", now, state = "in")
        val mmaCh = channel("ufc-1", "US: UFC PPV 1", "SPORTS")
        val prog = Program("UFC: Smith v Jones", "", now, now + 3 * 3_600_000L)
        val mmaInfo = SportsEngine.analyze(prog, now).copy(leagueKey = "ufc", sportKey = "mma")
        val mmaEvent = SportsEngine.Event(mmaCh, prog, mmaInfo)

        val cards = homeScoreCards(listOf(tennisFx), listOf(mmaEvent), now = now)
        val tennisCard = cards.first { it.key == "match:atp:t1" }
        assertNull("Tennis fixture must not borrow MMA broadcast channel", tennisCard.channel)
    }

    @Test
    fun sportsNetworksSeparatesUsTntFromUkTntSportsAndTenFromBigTenAndEspnSubfeeds() {
        val channels = listOf(
            channel("uk-tnt1", "UK: TNT Sports 1 4K", "UK SPORTS", market = "uk"),
            channel("uk-tnt-s", "UK: TNT Sport 1 HD", "UK SPORTS", market = "uk"),
            channel("us-tnt", "US: TNT FHD", "US SPORTS", market = "us"),
            channel("big10", "US: Big 10 Network HD", "US SPORTS", market = "us"),
            channel("au-10", "AU: 10 Bold HD", "AU TV", market = "au"),
            channel("espn1", "US: ESPN HD", "US SPORTS", market = "us"),
            channel("espn2", "US: ESPN 2 HD", "US SPORTS", market = "us"),
            channel("espn3", "US: ESPN 3 HD", "US SPORTS", market = "us"),
            channel("espn-dep", "US: ESPN Deportes HD", "US SPORTS", market = "us"),
            channel("espn-plus", "US: ESPN Plus HD", "US SPORTS", market = "us"),
        )
        val index = SportsNetworks.Index(channels)

        assertEquals(listOf("us-tnt"), SportsNetworks.matchChannels(listOf("TNT"), index, leagueKey = "nba", limit = 5).map { it.id })
        assertTrue(
            "US TNT must not match UK TNT Sports",
            SportsNetworks.matchChannels(listOf("TNT"), SportsNetworks.Index(listOf(channels[0])), leagueKey = "nba", limit = 5).isEmpty(),
        )
        assertEquals("Ten must not match Big 10 Network", emptyList<String>(), SportsNetworks.matchChannels(listOf("Ten"), index, leagueKey = "afl", limit = 5).map { it.id }.filter { it == "big10" })
        assertEquals(listOf("au-10"), SportsNetworks.matchChannels(listOf("Ten"), index, leagueKey = "afl", limit = 5).map { it.id })
        assertEquals(listOf("espn1"), SportsNetworks.matchChannels(listOf("ESPN"), index, leagueKey = "nba", limit = 5).map { it.id })
    }

    @Test
    fun finishedMatchDoesNotAttachBroadcasterFallbackChannel() {
        val now = epochOn(2026, 10, 10, 22, 0)
        val channels = listOf(channel("espn", "US: ESPN FHD", "US SPORTS", market = "us"))
        val doneFx = fixture("nba", "g1", "Boston Celtics", "Miami Heat", now - 3 * 3_600_000L, state = "post", broadcasts = listOf("ESPN"))
        val liveFx = fixture("nba", "g2", "Los Angeles Lakers", "Denver Nuggets", now, state = "in", broadcasts = listOf("ESPN"))

        val cards = homeScoreCards(listOf(doneFx, liveFx), emptyList(), now = now, channels = channels)
        val doneCard = cards.first { it.key == "match:nba:g1" }
        val liveCard = cards.first { it.key == "match:nba:g2" }

        assertNull("Finished match must not bind live broadcaster fallback", doneCard.channel)
        assertEquals("espn", liveCard.channel?.id)
    }

    @Test
    fun sportTimeRespects12And24HourClockPreference() {
        val sample = epochOn(2026, 10, 10, 19, 30)
        val previous = clock24Default
        try {
            clock24Default = true
            assertEquals("19:30", sportTime(sample))
            assertEquals(hhmm(sample), sportTime(sample))

            clock24Default = false
            assertEquals("7:30 PM", sportTime(sample))
            assertEquals(hhmm(sample), sportTime(sample))
        } finally {
            clock24Default = previous
        }
    }

    @Test
    fun channelIndexCacheKeepsBothPlaylistsWarmAndRebuildsOnNewList() {
        val now = epochOn(2026, 10, 10, 20, 0)
        val fx = fixture("nba", "g3", "Boston Celtics", "Miami Heat", now, state = "in", broadcasts = listOf("ESPN"))
        val playlistA = listOf(channel("espn-a", "US: ESPN HD", "US SPORTS", market = "us"))
        val playlistB = listOf(channel("espn-b", "US: ESPN 4K", "US SPORTS", market = "us"))
        val sportsSubset = listOf(channel("espn-a", "US: ESPN HD", "US SPORTS", market = "us"))

        val first = channelMatchIndexFor(playlistA)
        assertSame("Same list must reuse the index", first, channelMatchIndexFor(playlistA))
        val second = channelMatchIndexFor(playlistB)
        assertNotSame(first, second)
        // Alternating between the two live playlists must not evict either.
        assertSame(first, channelMatchIndexFor(playlistA))
        assertSame(second, channelMatchIndexFor(playlistB))
        assertSame(first, channelMatchIndexFor(playlistA))
        // A third distinct list evicts the least recently used slot (playlistB), keeping playlistA warm.
        val third = channelMatchIndexFor(sportsSubset)
        assertNotSame(first, third)
        assertSame(first, channelMatchIndexFor(playlistA))
        assertSame(third, channelMatchIndexFor(sportsSubset))
        assertNotSame("Evicted playlist must rebuild on next access", second, channelMatchIndexFor(playlistB))

        val viaA = homeScoreCards(listOf(fx), emptyList(), now = now, channels = playlistA)
        val viaB = homeScoreCards(listOf(fx), emptyList(), now = now, channels = playlistB)
        assertEquals("espn-a", viaA[0].channel?.id)
        assertEquals("espn-b", viaB[0].channel?.id)
    }
}
