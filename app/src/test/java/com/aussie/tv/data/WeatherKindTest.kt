package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** The word on a chance chip must name what falls, not always rain. */
class WeatherKindTest {

    @Test
    fun snowCodesReadAsSnow() {
        for (code in listOf(71, 73, 75, 77, 85, 86)) {
            assertEquals("code $code", "SNOW", weatherKind(code))
        }
    }

    @Test
    fun rainAndShowersKeepTheirOwnWords() {
        assertEquals("RAIN", weatherKind(61))
        assertEquals("RAIN", weatherKind(65))
        assertEquals("SHOWERS", weatherKind(80))
        assertEquals("DRIZZLE", weatherKind(51))
        assertEquals("ICE", weatherKind(66))
        assertEquals("STORM", weatherKind(95))
    }

    @Test
    fun dayAmountUsesTheRightUnit() {
        assertEquals("2.4 cm", precipitationText(2.4, 0.0))
        assertEquals("0.3 cm", precipitationText(0.3, 0.0))
        assertEquals("4.5 mm", precipitationText(0.0, 4.5))
        assertEquals("12 mm", precipitationText(0.0, 12.0))
        // Snow wins a mixed day, so the colder number is the one shown.
        assertEquals("1.0 cm", precipitationText(1.0, 3.0))
        assertEquals("", precipitationText(0.0, 0.0))
        assertEquals("", precipitationText(0.01, 0.02))
    }

    @Test
    fun twelveHourDialKeepsTheMinute() {
        assertEquals("5:25 AM", clockText("05:25", false))
        assertEquals("8:41 PM", clockText("20:41", false))
        assertEquals("20:41", clockText("20:41", true))
        assertEquals("--:--", clockText("--:--", false))
    }

    @Test
    fun fairWeatherHasNoWord() {
        for (code in listOf(0, 1, 2, 3, 45, 48)) {
            assertEquals("code $code", "", weatherKind(code))
        }
    }
}
