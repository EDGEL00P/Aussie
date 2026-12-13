package com.aussie.tv.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The viewer's optional services: addresses built and answers read. */
class IntegrationsTest {

    @Test
    fun ratingPostersFollowEachServiceAddressRules() {
        val both = Prefs(topPostersKey = "TP-k", rpdbKey = "t0-free-rpdb")
        // TOP Posters is chosen when both are saved, and falls back to the plain poster.
        assertEquals(
            "https://api.top-posters.com/TP-k/tmdb/poster/movie-278.jpg?fallback_url=https%3A%2F%2Fimg%2Fp.jpg",
            Integrations.ratingPoster(both, "movie", 278L, null, "https://img/p.jpg"),
        )
        // An IMDb id is preferred, and the free RPDB key takes no language.
        assertEquals(
            "https://api.ratingposterdb.com/t0-free-rpdb/imdb/poster-default/tt0111161.jpg?fallback=true",
            Integrations.ratingPoster(Prefs(rpdbKey = "t0-free-rpdb"), "movie", 278L, "tt0111161", null),
        )
        assertEquals(
            "https://api.ratingposterdb.com/t0-free-rpdb/tmdb/poster-default/series-1399.jpg?fallback=true",
            Integrations.ratingPoster(Prefs(rpdbKey = "t0-free-rpdb"), "tv", 1399L, null, null),
        )
        // Nothing saved, or nothing to address a title by.
        assertNull(Integrations.ratingPoster(Prefs(), "movie", 278L, null, null))
        assertNull(Integrations.ratingPoster(Prefs(rpdbKey = "t0-free-rpdb"), "movie", -5L, null, null))
    }

    @Test
    fun mdblistChartBecomesCardsOnceEach() {
        val root = JSONObject(
            """{"movies":[
              {"id":917496,"rank":1,"title":"Beetlejuice Beetlejuice","imdb_id":"tt2049403","poster":"https://img/a.jpg","release_year":2024},
              {"id":2,"rank":2,"title":"Second","ids":{"tmdb":2}},
              {"id":917496,"rank":3,"title":"Repeat"}
            ],"shows":[]}""",
        )
        val cards = Integrations.parseMdblist(root, "movie")
        assertEquals(listOf("Beetlejuice Beetlejuice", "Second"), cards.map { it.title })
        assertEquals(917496L, cards[0].id)
        assertEquals("https://img/a.jpg", cards[0].poster)
        assertEquals("2024", cards[0].year)
        assertNull(cards[1].poster)
    }

    @Test
    fun communitySkipTimesBecomeSegmentsInOrder() {
        val items = JSONArray()
            .put(
                JSONObject().put("intro_start_ms", 5_000).put("intro_end_ms", 65_000)
                    .put("credits_start_ms", 2_500_000).put("credits_end_ms", 2_580_000),
            )
            .put(JSONObject().put("recap_start_ms", 0).put("recap_end_ms", 8_000))
            // A range that ends before it starts is not one.
            .put(JSONObject().put("intro_start_ms", 10).put("intro_end_ms", 5))
        val segments = Integrations.parseSkips(items)
        assertEquals(listOf("recap", "intro", "credits"), segments.map { it.type })
        assertEquals(5_000L, segments[1].startMs)
    }

    @Test
    fun webHitsAreReadFromEitherShape() {
        val flat = Integrations.parseWebHits(
            """{"success":true,"data":[{"url":"https://a.example/","title":"A","snippet":"first"},{"url":"bad"}]}""",
        )
        assertEquals(listOf("A"), flat.map { it.title })
        val bySource = Integrations.parseWebHits(
            """{"data":{"web":[{"url":"https://b.example/","title":"B","description":"second"}]}}""",
        )
        assertEquals("second", bySource.single().snippet)
    }

    @Test
    fun answerIsTheModelsReplyOnly() {
        assertEquals(
            "It is a 1994 film.",
            Integrations.parseAnswer("""{"choices":[{"message":{"role":"assistant","content":" It is a 1994 film. "}}]}"""),
        )
        assertNull(Integrations.parseAnswer("""{"choices":[]}"""))
        assertNull(Integrations.parseAnswer("not json"))
    }
}
