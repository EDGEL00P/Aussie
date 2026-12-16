package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The holiday calendar: the Holidays section sorts by days until each holiday's
 * next date (wrapping to next year), the nearest holiday inside six weeks also
 * gets a seasonal row near the top, and the genre rail promotes by month.
 * Dates are injected into [Collections.shelves], so the wrap-around is pinned.
 */
class OdCollectionsScheduleTest {

    /** The seasonal top row for a fixed date, or null when none is promoted. */
    private fun seasonal(today: LocalDate) =
        Collections.shelves("movie", today).firstOrNull { it.key.startsWith("movie:season:") }

    @Test
    fun seasonalRowAppearsInsideSixWeeks() {
        // Australia Day (Jan 26) is 11 days out from Jan 15.
        assertEquals("movie:season:australiaday", seasonal(LocalDate.of(2027, 1, 15))?.key)
    }

    @Test
    fun seasonalRowRidesTheFortyTwoDayBoundary() {
        // Christmas (Dec 25) is 43 days out from Nov 12, 42 from Nov 13.
        assertNull(seasonal(LocalDate.of(2027, 11, 12)))
        assertEquals("movie:season:christmas", seasonal(LocalDate.of(2027, 11, 13))?.key)
    }

    @Test
    fun seasonalRowVanishesWhenEveryHolidayIsPastSixWeeks() {
        // From Jul 1 the next date is King's Birthday (Oct 4), 95 days out.
        assertNull(seasonal(LocalDate.of(2027, 7, 1)))
    }

    @Test
    fun holidayRowsSortByWrapAroundDaysUntil() {
        // On Boxing Day the next Christmas is 364 days out; New Year's is 6.
        val rows = Collections.shelves("movie", LocalDate.of(2027, 12, 26))
            .filter { it.section == Collections.HOLIDAY }
        assertEquals("movie:h:newyear", rows.first().key)
        assertEquals("New Year's Movies", rows.first().title)
    }

    @Test
    fun onTheDayCountsZero() {
        val rows = Collections.shelves("movie", LocalDate.of(2027, 12, 25))
            .filter { it.section == Collections.HOLIDAY }
        assertEquals("movie:h:christmas", rows.first().key)
        assertEquals("movie:season:christmas", seasonal(LocalDate.of(2027, 12, 25))?.key)
    }

    @Test
    fun genrePromotionFollowsTheMonth() {
        assertEquals(27, Holiday.promotedGenreId(10))
        assertEquals("Horror season", Holiday.promotedGenreName(10))
        assertEquals(10751, Holiday.promotedGenreId(12))
        assertEquals("Holiday family favourites", Holiday.promotedGenreName(12))
        assertEquals(10749, Holiday.promotedGenreId(2))
        assertEquals("Valentine's", Holiday.promotedGenreName(2))
        assertNull(Holiday.promotedGenreId(7))
        assertEquals("Seasonal", Holiday.promotedGenreName(7))
    }

    @Test
    fun sectionsGroupShelvesInDisplayOrder() {
        val sections = Collections.sections("movie", LocalDate.of(2027, 1, 15))
        assertEquals(
            listOf(
                Collections.TOP,
                Collections.NETWORKS,
                Collections.HOLIDAY,
                Collections.FRANCHISES,
                Collections.GENRES,
                Collections.DECADES,
            ),
            sections.map { it.title },
        )
        assertEquals("movie:trending", sections.first().shelves.first().key)
        val flat = sections.flatMap { it.shelves }
        assertEquals(flat.size, flat.map { it.key }.distinct().size)
        sections.forEach { section ->
            assertTrue(section.title.isNotBlank())
            assertTrue(section.shelves.isNotEmpty())
            section.shelves.forEach { assertEquals(section.title, it.section) }
        }
    }

    @Test
    fun tvSectionsGroupShelvesInDisplayOrder() {
        val sections = Collections.sections("tv", LocalDate.of(2027, 1, 15))
        assertEquals(
            listOf(
                Collections.TOP,
                Collections.NETWORKS,
                Collections.HOLIDAY,
                Collections.FRANCHISES,
                Collections.GENRES,
            ),
            sections.map { it.title },
        )
        assertEquals("tv:trending", sections.first().shelves.first().key)
        val flat = sections.flatMap { it.shelves }
        assertEquals(flat.size, flat.map { it.key }.distinct().size)
        sections.forEach { section ->
            assertTrue(section.title.isNotBlank())
            assertTrue(section.shelves.isNotEmpty())
            section.shelves.forEach { assertEquals(section.title, it.section) }
        }
    }

    @Test
    fun sectionsMatchFlatShelves() {
        val today = LocalDate.of(2027, 8, 1)
        val flat = Collections.shelves("movie", today)
        val sectioned = Collections.sections("movie", today).flatMap { it.shelves }
        assertEquals(flat.map { it.key }, sectioned.map { it.key })
    }
}
