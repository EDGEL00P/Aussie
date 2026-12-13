package com.aussie.tv.data

/**
 * One entry point for the Sports hub: sports channel detection, the league
 * directory and the live/upcoming roll-up the hub screen renders.
 */
object Sports {

    /** Fixture counts for one league in the loaded guide window. */
    data class LeagueSummary(
        val league: SportsEngine.League,
        val live: Int,
        val upcoming: Int,
        val nextStart: Long?,
    ) {
        val total: Int get() = live + upcoming
        val hasFixtures: Boolean get() = total > 0
    }

    /** Roll-up for one sport, used by the hub's sport tiles. */
    data class SportSummary(
        val key: String,
        val label: String,
        val leagues: Int,
        val live: Int,
        val upcoming: Int,
    ) {
        val total: Int get() = live + upcoming
    }

    /**
     * Detection is text work over the channel name and group; the wall asks
     * for every channel on each recomposition, so the answer is memoised.
     */
    private val SPORT_CHANNEL_CACHE = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun matches(channel: Channel): Boolean {
        val key = channel.name + '\u0000' + channel.group
        SPORT_CHANNEL_CACHE[key]?.let { return it }
        val sports = SportsEngine.isSportsChannel(channel)
        if (SPORT_CHANNEL_CACHE.size > 20_000) SPORT_CHANNEL_CACHE.clear()
        SPORT_CHANNEL_CACHE[key] = sports
        return sports
    }

    fun channels(data: IptvData?): List<Channel> = data?.channels.orEmpty().filter { matches(it) }

    fun movies(data: IptvData?): List<Channel> = data?.movies.orEmpty().filter { matches(it) }

    fun groups(channels: List<Channel>): List<String> =
        channels.map { it.group }.distinct().sorted()

    /** The whole directory grouped by sport, all leagues included. */
    fun directory(): List<Pair<String, List<SportsEngine.League>>> = SportsEngine.leaguesBySport()

    fun league(key: String?): SportsEngine.League? = SportsEngine.league(key)

    /**
     * One row per league in the directory. Leagues with fixtures this week
     * come first so the hub never buries the sport that is actually on.
     */
    fun summaries(
        events: List<SportsEngine.Event>,
        now: Long = System.currentTimeMillis(),
    ): List<LeagueSummary> {
        val byLeague = events.groupBy { it.info.leagueKey }
        return SportsEngine.LEAGUES.map { league ->
            val active = byLeague[league.key].orEmpty().filter { it.program.stop > now }
            val live = active.count { now >= it.program.start && now < it.program.stop }
            val upcoming = active.size - live
            LeagueSummary(
                league = league,
                live = live,
                upcoming = upcoming,
                nextStart = active.filter { it.program.start > now }.minOfOrNull { it.program.start }
                    ?: active.minOfOrNull { it.program.start },
            )
        }.sortedWith(
            compareByDescending<LeagueSummary> { it.live > 0 }
                .thenByDescending { it.live }
                .thenByDescending { it.upcoming }
                .thenBy { it.league.name },
        )
    }

    /** Per-sport counts over the directory, so every sport shows a total. */
    fun sportSummaries(
        events: List<SportsEngine.Event>,
        now: Long = System.currentTimeMillis(),
    ): List<SportSummary> {
        val bySport = events.groupBy { it.info.sportKey }
        return SportsEngine.leaguesBySport().map { (label, leagues) ->
            val sportKey = leagues.first().sportKey
            val active = bySport[sportKey].orEmpty().filter { it.program.stop > now }
            val live = active.count { now >= it.program.start && now < it.program.stop }
            SportSummary(
                key = sportKey,
                label = label,
                leagues = leagues.size,
                live = live,
                upcoming = active.size - live,
            )
        }.sortedWith(
            compareByDescending<SportSummary> { it.live > 0 }
                .thenByDescending { it.live }
                .thenByDescending { it.upcoming }
                .thenBy { it.label },
        )
    }

    /** Matches and events in [events] that belong to one league. */
    fun fixtures(
        events: List<SportsEngine.Event>,
        leagueKey: String,
        now: Long = System.currentTimeMillis(),
    ): List<SportsEngine.Event> = events
        .filter { it.info.leagueKey == leagueKey }
        .sortedWith(
            compareByDescending<SportsEngine.Event> { now >= it.program.start && now < it.program.stop }
                .thenBy { it.program.start },
        )
}
