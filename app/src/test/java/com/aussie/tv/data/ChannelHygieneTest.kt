package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Names lose prefixes and tags, and copies at several qualities merge. */
class ChannelHygieneTest {

    @Test
    fun stripsCountryPrefixes() {
        assertEquals("ESPN", ChannelHygiene.clean("USA: ESPN"))
        assertEquals("Sky Sports", ChannelHygiene.clean("|UK| Sky Sports"))
        assertEquals("TSN", ChannelHygiene.clean("[CA] TSN"))
        assertEquals("ESPN", ChannelHygiene.clean("US - ESPN"))
    }

    @Test
    fun stripsQualityTags() {
        assertEquals("ESPN", ChannelHygiene.clean("ESPN HD"))
        assertEquals("ESPN", ChannelHygiene.clean("ESPN FHD"))
        assertEquals("ESPN", ChannelHygiene.clean("ESPN 4K"))
        assertEquals("ESPN", ChannelHygiene.clean("ESPN [HD]"))
        assertEquals("ESPN", ChannelHygiene.clean("ESPN 24/7 FHD"))
        assertEquals("BBC One", ChannelHygiene.clean("BBC One (1080p)"))
    }

    @Test
    fun stripsProviderTags() {
        assertEquals("OLYMPICS", ChannelHygiene.clean("VIP OLYMPICS"))
        assertEquals("OLYMPICS", ChannelHygiene.clean("VIP OLYMPICS FHD"))
        assertEquals("ESPN", ChannelHygiene.clean("[BK] ESPN"))
        assertEquals("SKY SPORTS FOOTBALL", ChannelHygiene.clean("BACKUP SKY SPORTS FOOTBALL"))
        // A name made only of a tag keeps the tag rather than going blank.
        assertEquals("VIP", ChannelHygiene.clean("VIP"))
    }

    @Test
    fun keepsRealWords() {
        // "HD" is only a tag as a whole word, and a name is never left blank.
        assertEquals("HDNet Movies", ChannelHygiene.clean("HDNet Movies"))
        assertEquals("HD", ChannelHygiene.clean("HD"))
    }

    @Test
    fun qualityOrderIsExplicit() {
        assertTrue(ChannelHygiene.qualityRank("ESPN 4K") > ChannelHygiene.qualityRank("ESPN FHD"))
        assertTrue(ChannelHygiene.qualityRank("ESPN FHD") > ChannelHygiene.qualityRank("ESPN HD"))
        assertTrue(ChannelHygiene.qualityRank("ESPN HD") > ChannelHygiene.qualityRank("ESPN"))
    }

    @Test
    fun copiesMergeOnTheBestQuality() {
        val merged = ChannelHygiene.tidy(
            listOf(
                channel("USA: ESPN HD", "USA | Sports", "https://panel/1"),
                channel("USA: ESPN FHD", "USA | Sports", "https://panel/2"),
                channel("USA: ESPN 4K", "USA | Sports", "https://panel/3"),
            )
        )
        assertEquals(1, merged.size)
        val espn = merged.single()
        assertEquals("ESPN", espn.name)
        assertEquals("https://panel/3", espn.url)
        assertEquals(6, espn.quality)
        // The other copies follow the primary, best quality first.
        assertEquals(
            listOf("https://panel/2", "https://panel/1"),
            espn.variants.map { it.url },
        )
    }

    @Test
    fun groupCountryScopesAnUnprefixedName() {
        val merged = ChannelHygiene.tidy(
            listOf(
                channel("ESPN HD", "USA | Sports", "https://panel/1"),
                channel("ESPN FHD", "USA | Sports", "https://panel/2"),
            )
        )
        assertEquals(1, merged.size)
        assertEquals("https://panel/2", merged.single().url)
    }

    @Test
    fun differentCountriesStayApart() {
        val merged = ChannelHygiene.tidy(
            listOf(
                channel("USA: ESPN HD", "USA | Sports", "https://panel/us"),
                channel("UK: ESPN HD", "UK | Sports", "https://panel/uk"),
            )
        )
        assertEquals(2, merged.size)
        assertEquals(setOf("ESPN"), merged.map { it.name }.toSet())
    }

    @Test
    fun differentChannelsStayApart() {
        val merged = ChannelHygiene.tidy(
            listOf(
                channel("ESPN HD", "Sports", "https://panel/1"),
                channel("ESPN2 HD", "Sports", "https://panel/2"),
            )
        )
        assertEquals(2, merged.size)
    }

    @Test
    fun firstAppearanceKeepsItsPlace() {
        val merged = ChannelHygiene.tidy(
            listOf(
                channel("ESPN HD", "Sports", "https://panel/1"),
                channel("CNN HD", "News", "https://panel/2"),
                channel("ESPN FHD", "Sports", "https://panel/3"),
            )
        )
        assertEquals(listOf("ESPN", "CNN"), merged.map { it.name })
    }

    @Test
    fun keepsEnglishMarkets() {
        assertTrue(ChannelHygiene.isEnglishMarket(channel("USA: ESPN", "Sports", "u1")))
        assertTrue(ChannelHygiene.isEnglishMarket(channel("|UK| Sky Sports", "Sports", "u2")))
        assertTrue(ChannelHygiene.isEnglishMarket(channel("TSN", "CA | Sports", "u3")))
        assertTrue(ChannelHygiene.isEnglishMarket(channel("League", "AU Sports", "u4")))
        assertTrue(ChannelHygiene.isEnglishMarket(channel("Replay", "NZ", "u5")))
        assertTrue(ChannelHygiene.isEnglishMarket(channel("RTE One", "IE | Entertainment", "u6")))
        // No market marker is not proof of another language.
        assertTrue(ChannelHygiene.isEnglishMarket(channel("Sky Sports F1", "Sports", "u7")))
    }

    @Test
    fun dropsOtherMarkets() {
        assertFalse(ChannelHygiene.isEnglishMarket(channel("ARABIC: MBC 1", "Arabic", "h1")))
        assertFalse(ChannelHygiene.isEnglishMarket(channel("RTL", "DE | Entertainment", "h2")))
        assertFalse(ChannelHygiene.isEnglishMarket(channel("Canal+", "FR: Cinema", "h3")))
        assertFalse(ChannelHygiene.isEnglishMarket(channel("Star Plus", "INDIA | Hindi", "h4")))
        assertFalse(ChannelHygiene.isEnglishMarket(channel("EX-YU: Nova", "Balkan", "h5")))
        // An unscoped name in another script cannot be an English channel.
        assertFalse(ChannelHygiene.isEnglishMarket(channel("قناة الأولى", "News", "h6")))
    }

    @Test
    fun usaAndUsMergeAsOneScope() {
        val merged = ChannelHygiene.tidy(
            listOf(
                channel("USA: ESPN HD", "USA | Sports", "https://panel/1"),
                channel("US: ESPN FHD", "US | Sports", "https://panel/2"),
            )
        )
        assertEquals(1, merged.size)
        assertEquals("https://panel/2", merged.single().url)
    }

    @Test
    fun infersMarketFromTheGuideId() {
        assertTrue(ChannelHygiene.isEnglishMarket(channel("TSN", "Sports", "u8", epgId = "tsn1.ca")))
        assertFalse(ChannelHygiene.isEnglishMarket(channel("RTL", "Entertainment", "h7", epgId = "rtl.de")))
        assertTrue(ChannelHygiene.hasMarket(channel("BBC One", "Entertainment", "u9", epgId = "bbc1.uk")))
    }

    @Test
    fun infersMarketFromTheName() {
        assertTrue(ChannelHygiene.isEnglishMarket(channel("Sky News (UK)", "News", "u10")))
        assertTrue(ChannelHygiene.isEnglishMarket(channel("ESPN US HD", "Sports", "u11")))
        assertFalse(ChannelHygiene.isEnglishMarket(channel("Canal+ (FR)", "Cinema", "h8")))
        assertFalse(ChannelHygiene.isEnglishMarket(channel("ProSieben DE", "Entertainment", "h9")))
    }

    @Test
    fun unresolvedOriginStaysAvailable() {
        val channel = channel("Sky Sports F1", "Sports", "u12")
        assertFalse(ChannelHygiene.hasMarket(channel))
        assertTrue(ChannelHygiene.isEnglishMarket(channel))
    }

    private fun channel(name: String, group: String, url: String, epgId: String? = null) =
        Channel(id = url, name = name, url = url, logo = null, group = group, epgId = epgId)
}
