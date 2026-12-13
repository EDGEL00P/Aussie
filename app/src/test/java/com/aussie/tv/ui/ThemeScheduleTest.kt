package com.aussie.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ThemeScheduleTest {

    private fun auto(y: Int, m: Int, d: Int) = Presets.automatic(LocalDate.of(y, m, d))

    @Test
    fun queenslandLongWeekendMondays() {
        assertEquals(LocalDate.of(2027, 5, 3), Presets.firstMonday(2027, 5))
        assertEquals(LocalDate.of(2027, 10, 4), Presets.firstMonday(2027, 10))
        assertEquals(LocalDate.of(2026, 5, 4), Presets.firstMonday(2026, 5))
    }

    @Test
    fun holidaysRunTheirLeadUpWeek() {
        assertEquals(ThemePreset.Christmas, auto(2026, 12, 9))
        assertEquals(ThemePreset.Christmas, auto(2026, 12, 26))
        assertEquals(ThemePreset.NewYear, auto(2026, 12, 31))
        assertEquals(ThemePreset.NewYear, auto(2027, 1, 2))
        assertEquals(ThemePreset.AustraliaDay, auto(2027, 1, 26))
        assertEquals(ThemePreset.Easter, auto(2027, 3, 21)) // Palm Sunday
        assertEquals(ThemePreset.Easter, auto(2027, 3, 29)) // Easter Monday
        assertEquals(ThemePreset.Anzac, auto(2027, 4, 25))
        assertEquals(ThemePreset.LabourDay, auto(2027, 4, 27))
        assertEquals(ThemePreset.LabourDay, auto(2027, 5, 3))
        assertEquals(ThemePreset.KingsBirthday, auto(2027, 10, 4))
        assertEquals(ThemePreset.Halloween, auto(2027, 10, 31))
    }

    @Test
    fun surfSeasonsFillTheGaps() {
        assertEquals(ThemePreset.Summer, auto(2027, 2, 10))
        assertEquals(ThemePreset.Autumn, auto(2027, 4, 5))
        assertEquals(ThemePreset.Winter, auto(2027, 7, 15))
        assertEquals(ThemePreset.Spring, auto(2027, 9, 10))
        assertEquals(ThemePreset.Spring, auto(2027, 11, 15))
    }

    @Test
    fun anzacDayBeatsEasterWhenTheyCollide() {
        // Easter Sunday 2038 is 25 April.
        assertEquals(ThemePreset.Anzac, auto(2038, 4, 25))
        assertEquals(ThemePreset.Easter, auto(2038, 4, 24))
        assertEquals(ThemePreset.Easter, auto(2038, 4, 26))
    }

    @Test
    fun manualChoiceAndOldKeysResolve() {
        assertEquals(ThemePreset.Halloween, Presets.resolve("halloween", LocalDate.of(2027, 7, 1)))
        // Removed themes (Underworld, Backyard) fall back to Auto.
        assertEquals(ThemePreset.Winter, Presets.resolve("underworld", LocalDate.of(2027, 7, 1)))
    }
}
