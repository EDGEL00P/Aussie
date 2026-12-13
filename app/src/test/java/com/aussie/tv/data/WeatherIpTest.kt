package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Response shapes captured live 2026-12-09. */
class WeatherIpTest {

    @Test
    fun readsIpwhoIs() {
        val place = WeatherRepository.parseIpPlace(
            """{"ip":"2404:e80::1","success":true,"country":"Australia","region":"Queensland",
               "city":"Brisbane","latitude":-27.4698,"longitude":153.0251}"""
        )!!
        assertEquals("Brisbane", place.name)
        assertEquals("Queensland", place.region)
        assertEquals(-27.4698, place.latitude, 1e-6)
    }

    @Test
    fun readsFreeIpApi() {
        val place = WeatherRepository.parseIpPlace(
            """{"ipVersion":6,"latitude":-27.4705,"longitude":153.026,"countryName":"Australia",
               "cityName":"Brisbane","regionName":"Queensland"}"""
        )!!
        assertEquals("Brisbane", place.name)
        assertEquals("Queensland", place.region)
    }

    @Test
    fun readsIpapiCo() {
        val place = WeatherRepository.parseIpPlace(
            """{"city":"Perth","region":"Western Australia","latitude":-31.95,"longitude":115.86}"""
        )!!
        assertEquals("Perth", place.name)
    }

    @Test
    fun rejectsErrorsChallengesAndNullIsland() {
        assertNull(WeatherRepository.parseIpPlace("""<!DOCTYPE html><title>Just a moment...</title>"""))
        assertNull(WeatherRepository.parseIpPlace("""{"success":false,"message":"Reserved range"}"""))
        assertNull(WeatherRepository.parseIpPlace("""{"error":true,"reason":"RateLimited"}"""))
        assertNull(WeatherRepository.parseIpPlace("""{"city":"","latitude":0,"longitude":0}"""))
    }

    @Test
    fun consensusAveragesTheCityMostHostsName() {
        val place = WeatherRepository.consensus(
            listOf(
                WeatherRepository.Place("Brisbane", "Queensland", -27.4698, 153.0251),
                WeatherRepository.Place("Brisbane", "Queensland", -27.4800, 153.0300),
                WeatherRepository.Place("Ipswich", "Queensland", -27.6100, 152.7600),
            )
        )!!
        assertEquals("Brisbane", place.name)
        assertEquals(-27.4749, place.latitude, 1e-6)
        assertEquals(153.02755, place.longitude, 1e-6)
    }

    @Test
    fun aRegionOnlyAnswerIsNotRenamedSydney() {
        val place = WeatherRepository.parseIpPlace(
            """{"latitude":-27.47,"longitude":153.02,"regionName":"Queensland"}"""
        )!!
        assertEquals("Queensland", place.name)
    }

    @Test
    fun mirrorListsPutTheNewestHostFirst() {
        val yts = FreeSources.withQuery(FreeSources.YTS_MIRRORS, "limit=1")
        assertEquals("https://movies-api.accel.li/api/v2/list_movies.json?limit=1", yts.first())
        assertEquals("https://eztvx.to/api/get-torrents", FreeSources.EZTV_MIRRORS.first())
    }
}
