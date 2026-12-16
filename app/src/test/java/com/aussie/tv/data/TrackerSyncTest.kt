package com.aussie.tv.data

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class TrackerSyncTest {

    @Before
    fun reset() {
        TrackerSync.resetForTest()
    }

    @Test
    fun traktPagesContinuesPastPageOneAndStopsOnShortPage() = runBlocking {
        val page1 = JSONArray((1..250).map { i -> traktMovie(i) }).toString()
        val page2 = JSONArray(listOf(traktMovie(251), traktMovie(252))).toString() // short page
        val seen = mutableListOf<String>()
        val items = TrackerSync.traktPages("/sync/watched/movies") { pathAndQuery ->
            seen += pathAndQuery
            when {
                "page=1" in pathAndQuery -> page1
                "page=2" in pathAndQuery -> page2
                else -> error("unexpected page: $pathAndQuery")
            }
        }
        assertEquals(listOf("/sync/watched/movies?page=1&limit=250", "/sync/watched/movies?page=2&limit=250"), seen)
        assertEquals(252, items.size)
        assertEquals(252, items.last().optJSONObject("movie")?.optJSONObject("ids")?.optInt("tmdb"))
    }

    @Test
    fun traktPagesStopsOnDuplicateFirstItem() = runBlocking {
        val fullPage = JSONArray((1..250).map { i -> traktMovie(i) }).toString() // full page => would continue
        var calls = 0
        val items = TrackerSync.traktPages("/sync/watched/shows", "extended=progress") { _ ->
            calls++
            fullPage // endpoint ignores pagination and returns same page forever
        }
        assertEquals(2, calls) // page 1 read, page 2 detected as duplicate and stopped
        assertEquals(250, items.size)
    }

    @Test
    fun mergeTraktWatchedMoviesMarksTmdbAndImdbKeys() {
        val keys = linkedSetOf<String>()
        val count = TrackerSync.mergeTraktWatchedMovies(
            listOf(
                JSONObject("""{"movie":{"ids":{"tmdb":27205,"imdb":"tt1375666"}}}"""),
                JSONObject("""{"movie":{"ids":{"tmdb":0}}}"""),
            ),
        ) { keys += it }
        assertEquals(2, count)
        assertEquals(listOf("tmdb:movie:27205", "imdb:tt1375666"), keys.toList())
    }

    @Test
    fun mergeTraktWatchedShowsMarksEpisodeKeys() {
        val keys = linkedSetOf<String>()
        val count = TrackerSync.mergeTraktWatchedShows(
            listOf(
                JSONObject(
                    """
                    {"show":{"ids":{"tmdb":1399,"imdb":"tt0944947"}},
                     "seasons":[{"number":1,"episodes":[{"number":1},{"number":2}]},
                                {"number":0,"episodes":[{"number":1}]}]}
                    """.trimIndent(),
                ),
            ),
        ) { keys += it }
        assertEquals(3, count) // season 0 (specials) is included; negative seasons are skipped by code
        assertEquals(
            listOf(
                "tmdb:tv:1399:S1E1", "imdb:tt0944947:S1E1",
                "tmdb:tv:1399:S1E2", "imdb:tt0944947:S1E2",
                "tmdb:tv:1399:S0E1", "imdb:tt0944947:S0E1",
            ),
            keys.toList(),
        )
    }

    @Test
    fun mergeTraktPlaybackMarksPausedFractionAndSkipsBadValues() {
        val saved = mutableListOf<Triple<String, Float, Long>>()
        val count = TrackerSync.mergeTraktPlayback(
            listOf(
                JSONObject("""{"type":"movie","progress":42.5,"updated_at":"2026-07-04T10:00:00.000Z","movie":{"ids":{"tmdb":10,"imdb":"tt0000010"}}}"""),
                JSONObject("""{"type":"episode","progress":50.0,"show":{"ids":{"tmdb":20}},"episode":{"season":3,"number":4}}"""),
                JSONObject("""{"type":"movie","progress":0.5,"movie":{"ids":{"tmdb":99}}}"""), // too low
                JSONObject("""{"type":"movie","progress":99.0,"movie":{"ids":{"tmdb":98}}}"""), // too high
            ),
        ) { key, frac, at -> saved += Triple(key, frac, at) }
        assertEquals(2, count)
        assertEquals("tmdb:movie:10", saved[0].first)
        assertEquals(0.425f, saved[0].second, 0.001f)
        // Trakt's updated_at becomes the merge timestamp the store compares local recency against.
        assertTrue("updated_at must parse to a real epoch ms", saved[0].third > 1_700_000_000_000L)
        assertEquals("imdb:tt0000010", saved[1].first)
        assertEquals("tv:20:S3E4 episode has no timestamp: 0 keeps local-wins", 0L, saved[2].third)
        assertEquals("tmdb:tv:20:S3E4", saved[2].first)
        assertEquals(0.5f, saved[2].second, 0.001f)
    }

    @Test
    fun mergeSimklPayloadsMarkExpectedKeys() {
        val watched = linkedSetOf<String>()
        val paused = mutableListOf<Triple<String, Float, Long>>()

        val movies = TrackerSync.mergeSimklWatchedMovies(
            JSONObject("""{"movies":[{"movie":{"ids":{"tmdb":"603","imdb":"tt0133093"}}}]}"""),
        ) { watched += it }
        val shows = TrackerSync.mergeSimklWatchedShows(
            JSONObject("""{"shows":[{"show":{"ids":{"tmdb":"1399","imdb":"tt0944947"}},"seasons":[{"number":2,"episodes":[{"number":3}]}]}]}"""),
        ) { watched += it }
        val pauses = TrackerSync.mergeSimklPlayback(
            JSONArray("""[{"type":"episode","progress":33.0,"show":{"ids":{"tmdb":"1399"}},"episode":{"season":2,"number":3}}]"""),
        ) { key, frac, at -> paused += Triple(key, frac, at) }

        assertEquals(1, movies)
        assertEquals(1, shows)
        assertEquals(1, pauses)
        assertTrue(watched.contains("tmdb:movie:603"))
        assertTrue(watched.contains("imdb:tt0133093"))
        assertTrue(watched.contains("tmdb:tv:1399:S2E3"))
        assertTrue(watched.contains("imdb:tt0944947:S2E3"))
        assertEquals("tmdb:tv:1399:S2E3", paused.single().first)
        assertEquals(0.33f, paused.single().second, 0.001f)
        assertEquals(0L, paused.single().third) // Simkl's playback list has no timestamps
    }

    @Test
    fun mergeSimklWatchedShowsSkipsNonCompletedStatuses() {
        val watched = linkedSetOf<String>()
        val count = TrackerSync.mergeSimklWatchedShows(
            JSONObject(
                """{"shows":[
                    {"status":"completed","show":{"ids":{"tmdb":"1399"}},"seasons":[{"number":1,"episodes":[{"number":1}]}]},
                    {"status":"plan_to_watch","show":{"ids":{"tmdb":"603"}},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2}]}]},
                    {"status":"on_hold","show":{"ids":{"tmdb":"550"}},"seasons":[{"number":1,"episodes":[{"number":1}]}]}
                ]}""",
            ),
        ) { watched += it }
        assertEquals("only the completed show's episode merges", 1, count)
        assertTrue(watched.contains("tmdb:tv:1399:S1E1"))
        assertFalse("a plan_to_watch show must not become watched", "tmdb:tv:603:S1E1" in watched)
        assertFalse("an on_hold show must not become watched", "tmdb:tv:550:S1E1" in watched)
    }

    @Test
    fun syncIfDueThrowsWhenConfiguredServiceFails() = runBlocking {
        try {
            TrackerSync.syncIfDue(
                hasTrakt = true,
                hasSimkl = false,
                credKey = "1",
                force = true,
                nowMs = { 1_000L },
                runTrakt = { throw java.io.IOException("boom") },
                runSimkl = { TrackerSync.SyncSummary() },
            )
            fail("expected failure")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("Tracker sync failed"))
        }
    }

    @Test
    fun syncIfDueThrowsOnPartialFailureButKeepsSuccessResultValues() = runBlocking {
        try {
            TrackerSync.syncIfDue(
                hasTrakt = true,
                hasSimkl = true,
                credKey = "2",
                force = true,
                nowMs = { 2_000L },
                runTrakt = { TrackerSync.SyncSummary(watchedMovies = 3) },
                runSimkl = { throw java.io.IOException("simkl down") },
            )
            fail("expected partial failure")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("1 service(s)"))
        }
    }

    @Test
    fun syncIfDueReportsSuccessAndThenRespectsCooldown() = runBlocking {
        var traktCalls = 0
        val clock = longArrayOf(10_000L)
        val summary = TrackerSync.syncIfDue(
            hasTrakt = true,
            hasSimkl = false,
            credKey = "3",
            force = false,
            nowMs = { clock[0] },
            runTrakt = { traktCalls++; TrackerSync.SyncSummary(watchedMovies = 1) },
            runSimkl = { TrackerSync.SyncSummary() },
        )
        assertEquals(1, summary.watchedMovies)
        assertEquals(1, traktCalls)

        // within cooldown, same creds -> no call
        clock[0] = 10_000L + 60_000L
        val skipped = TrackerSync.syncIfDue(
            hasTrakt = true,
            hasSimkl = false,
            credKey = "3",
            force = false,
            nowMs = { clock[0] },
            runTrakt = { traktCalls++; TrackerSync.SyncSummary(watchedMovies = 9) },
            runSimkl = { TrackerSync.SyncSummary() },
        )
        assertEquals(0, skipped.watchedMovies)
        assertEquals(1, traktCalls)
    }

    @Test
    fun syncIfDueDoesNotAdvanceCooldownOnFailure() = runBlocking {
        var traktCalls = 0
        val clock = longArrayOf(20_000L)
        try {
            TrackerSync.syncIfDue(
                hasTrakt = true, hasSimkl = false, credKey = "4", force = false, nowMs = { clock[0] },
                runTrakt = { traktCalls++; throw java.io.IOException("nope") },
                runSimkl = { TrackerSync.SyncSummary() },
            )
            fail("expected failure")
        } catch (_: java.io.IOException) {}

        // failure must not arm cooldown; next due call should retry
        clock[0] = 21_000L
        val summary = TrackerSync.syncIfDue(
            hasTrakt = true, hasSimkl = false, credKey = "4", force = false, nowMs = { clock[0] },
            runTrakt = { traktCalls++; TrackerSync.SyncSummary(watchedMovies = 2) },
            runSimkl = { TrackerSync.SyncSummary() },
        )
        assertEquals(2, summary.watchedMovies)
        assertEquals(2, traktCalls)
    }

    private fun traktMovie(tmdb: Int): JSONObject =
        JSONObject().put("movie", JSONObject().put("ids", JSONObject().put("tmdb", tmdb).put("imdb", "tt$tmdb")))
}

