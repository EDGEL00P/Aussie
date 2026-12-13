package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every guide id attribute a playlist may carry, and the keyless free-TV pick. */
class GuideKeysTest {

    private fun keys(line: String): List<String> {
        val display = line.substringAfterLast(',').trim()
        val tvgName = Regex("tvg-name=\"([^\"]*)\"").find(line)?.groupValues?.get(1).orEmpty()
        return IptvRepository.guideKeys(line, display, tvgName)
    }

    @Test
    fun tvgIdComesFirst() {
        assertEquals(listOf("abc.au"), keys("""#EXTINF:-1 tvg-id="abc.au" tvg-name="ABC",ABC"""))
    }

    @Test
    fun channelIdIsReadWhenTvgIdIsMissing() {
        assertEquals(listOf("mjh-seven-bri"), keys("""#EXTINF:-1 channel-id="mjh-seven-bri",Seven"""))
    }

    @Test
    fun aJunkTvgIdKeepsTheRealChannelIdAsAnAlias() {
        assertEquals(
            listOf("12345", "mjh-nine-syd"),
            keys("""#EXTINF:-1 tvg-id="12345" channel-id="mjh-nine-syd",Nine"""),
        )
    }

    @Test
    fun otherIdAttributesAreRead() {
        assertEquals(listOf("sbs.au"), keys("""#EXTINF:-1 tvg-epgid="sbs.au",SBS"""))
        assertEquals(listOf("ten.au"), keys("""#EXTINF:-1 epg-id="ten.au",10"""))
    }

    @Test
    fun duplicateIdsCollapse() {
        // i.mjh.nz sends the same value in channel-id and tvg-id.
        assertEquals(
            listOf("mjh-seven-bri"),
            keys("""#EXTINF:-1 channel-id="mjh-seven-bri" tvg-id="mjh-seven-bri" tvg-chno="71",Seven"""),
        )
    }

    @Test
    fun tvgNameIsAGuideKeyInBothSpellings() {
        assertEquals(
            listOf("BBC_One_HD", "BBC One HD"),
            keys("""#EXTINF:-1 tvg-name="BBC_One_HD" group-title="UK",UK: BBC ONE FHD"""),
        )
    }

    @Test
    fun tvgNameEqualToTheDisplayNameAddsNothing() {
        assertEquals(emptyList<String>(), keys("""#EXTINF:-1 tvg-name="Seven",Seven"""))
    }

    @Test
    fun parsedChannelCarriesIdAndAliases() {
        val data = IptvRepository.parseM3u(
            """
            #EXTM3U x-tvg-url="https://i.mjh.nz/au/Brisbane/epg.xml.gz"
            #EXTINF:-1 tvg-id="0" channel-id="mjh-seven-bri" tvg-name="Seven_Brisbane" group-title="Brisbane",Seven
            #EXTVLCOPT:http-user-agent=otg/1.5.1
            https://i.mjh.nz/.r/seven-bri.m3u8
            """.trimIndent(),
            "test",
        )
        val channel = data.channels.single()
        assertEquals("0", channel.epgId)
        assertEquals(listOf("mjh-seven-bri", "Seven_Brisbane", "Seven Brisbane"), channel.epgAliases)
        assertEquals("otg/1.5.1", channel.headers["User-Agent"])
        assertEquals("https://i.mjh.nz/au/Brisbane/epg.xml.gz", data.epgUrl)
    }

    // ---- free-to-air region ----

    @Test
    fun capitalsGetTheirOwnPlaylist() {
        assertEquals("https://i.mjh.nz/au/Brisbane/raw-tv.m3u8", FreeTv.playlistFor("Brisbane Queensland"))
        assertEquals("https://i.mjh.nz/au/Sydney/raw-tv.m3u8", FreeTv.playlistFor("sydney"))
        assertEquals("https://i.mjh.nz/au/Hobart/raw-tv.m3u8", FreeTv.playlistFor("Hobart, Tasmania"))
    }

    @Test
    fun newZealandAndUnknownPlaces() {
        assertEquals("https://i.mjh.nz/nz/raw-tv.m3u8", FreeTv.playlistFor("Auckland"))
        assertEquals("https://i.mjh.nz/au/all/raw-tv.m3u8", FreeTv.playlistFor("Toowoomba"))
        assertEquals("https://i.mjh.nz/au/all/raw-tv.m3u8", FreeTv.playlistFor(null))
    }

    @Test
    fun freeTvOnlyStandsInForAMissingPlaylist() {
        assertTrue(Prefs().usesFreeTv)
        assertTrue(Prefs().hasIptv)
        val own = Prefs(m3uUrl = "http://panel/list.m3u")
        assertTrue(own.hasOwnIptv && !own.usesFreeTv)
        assertTrue(!Prefs(freeTv = false).hasIptv)
    }
}
