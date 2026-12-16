package com.aussie.tv.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The collections wall is a mosaic of artwork tiles, one per collection, so no
 * row may outgrow [CollectionsRepository.ROW_CAP] and no row key may collide:
 * Trakt numbers movies and shows in separate sequences, and a duplicate key
 * inside a LazyRow or grid crashes the tab.
 */
class CollectionsRowTest {

    private fun item(key: String, n: Int) = DebridItem(
        key = key,
        provider = "rd",
        title = "Release $n",
        bytes = 1_000L,
        status = "downloaded",
    )

    @Test
    fun libraryRowCapsAtTheWallSize() = runBlocking {
        val debrid = (0 until 50).map { n -> item("db:$n", n) }
        val rows = CollectionsRepository.build(Prefs(), debrid, null)
        val cloud = rows.single { it.key == "cloud" }
        assertEquals(CollectionsRepository.ROW_CAP, cloud.items.size)
        // The preview keeps the head of the list: keys stay the cloud ids.
        assertEquals("db:0", cloud.items.first().id)
        assertEquals("db:${CollectionsRepository.ROW_CAP - 1}", cloud.items.last().id)
    }

    @Test
    fun cloudItemsRouteOnBothTabsAsOneType() = runBlocking {
        val rows = CollectionsRepository.build(Prefs(), listOf(item("db:1", 1)), null)
        val cloud = rows.single { it.key == "cloud" }
        assertTrue(cloud.items.all { it.mediaType == "cloud" })
    }

    @Test
    fun traktIdsStayUniqueAcrossMovieAndShowNumbering() {
        // Trakt movie #42 and Trakt show #42 are different titles; the row key
        // must not collapse them or the LazyRow crashes on the duplicate key.
        val movie = TraktItem("42", "Same Number", 2024, "movie").toCollectionItem()
        val show = TraktItem("42", "Same Number", 2024, "show").toCollectionItem()
        assertNotEquals(movie.id, show.id)
        assertEquals("movie:42", movie.id)
        assertEquals("show:42", show.id)
    }

    @Test
    fun disabledToggleBuildsNothing() = runBlocking {
        val rows = CollectionsRepository.build(Prefs(collectionsEnabled = false), listOf(item("db:1", 1)), null)
        assertEquals(0, rows.size)
    }
}
