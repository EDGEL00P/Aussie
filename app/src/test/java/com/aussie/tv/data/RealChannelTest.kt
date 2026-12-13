package com.aussie.tv.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

class RealChannelTest {

    private fun ch(name: String, group: String = "AM | USA SPORTS") =
        Channel(id = name, name = name, url = "http://x/$name", logo = null, group = group)

    /** 9 Dec 2026, 18:00 local. */
    private val now = Calendar.getInstance().apply { clear(); set(2026, 11, 9, 18, 0) }.timeInMillis

    private fun real(name: String, group: String = "AM | USA SPORTS") =
        ChannelHygiene.isRealChannel(ch(name, group), now)

    @Test fun headerRowsAreDropped() {
        assertFalse(real("✦●✦USA| FLO SPORTS ✦●✦ "))
        assertFalse(real("UK|  ✦●✦ KIDS HD✦●✦ "))
        assertFalse(real("##### SPORTS #####"))
        assertFalse(real("-----"))
    }

    @Test fun emptySlotsAreDropped() {
        assertFalse(real("US| MILB 02 [EVENT ONLY]"))
        assertFalse(real("UK| SOLID SPORT 1 [EVENT ONLY]"))
        assertFalse(real("US| NFL 04 - NO EVENT"))
    }

    @Test fun finishedEventsAreDropped() {
        assertFalse(real("US| VICTORY+ 001 [THSCA Game of the Week : Frisco at Melissa (2026-09-25 19:55:00)]"))
        assertFalse(real("US| OHL FIXTURES 00 [Round 4 - Game 1: OSH @ LDN | UPCOMING | Thu May 8th 7:00PM]"))
        assertFalse(real("US| ESPN+ 001 [Football: Good Morning Football (2026-12-08 08:00:00)]"))
    }

    @Test fun currentAndUpcomingEventsStay() {
        assertTrue(real("US| MLS LIVE 01 [New England vs. Charlotte (2026-12-12 18:25:00)]"))
        assertTrue(real("US| MAX PPV 02 [Ice Hockey: Oilers at Wild @ Dec 9 19:30 PM]"))
        assertTrue(real("US| NBA LIVE 03 [Celtics vs Knicks @ Jan 3 7:00 PM]"))
    }

    @Test fun otherLanguagesInEnglishGroupsAreDropped() {
        assertFalse(real("CA| INDIGO PPV (FR)"))
        assertFalse(real("US| (LATIN) VIX+ DEPORTES"))
        assertFalse(real("CA| (GR) ANT1 SD", "AM | CANADA OTHERS"))
        assertFalse(real("CA| (PH) GMA PINOY TV", "AM | CANADA GENERAL"))
        assertTrue(real("CA| (EN) INDIGO PPV", "AM | CANADA GENERAL"))
        assertFalse(real("CA| AMITV HD", "AM | CANADA FRANÇAIS"))
        assertFalse(real("UK| GEO TV SD", "EU | UK INDIA CHANNELS"))
        assertFalse(real("US| MLS LIVE 02 [New England vs. Charlotte (Spanish) (2026-12-12 18:25:05)]"))
    }

    @Test fun realChannelsStay() {
        assertTrue(real("US| ESPN 1 HD"))
        assertTrue(real("US| CW 02 (KWGN) DENVER"))
        assertTrue(real("UK| BBC 1 HD", "EU | UK GENERAL "))
        assertTrue(real("AU| ESPN 1 HD", "AS | AUSTRALIA"))
        assertTrue(real("US| NBC SPORTS BAY AREA HD"))
        assertTrue(real("US| INDIANA PACERS TV"))
    }

    @Test fun backupCopiesMergeIntoOneChannel() {
        val tidy = ChannelHygiene.tidy(listOf(ch("US| ESPN 1 HD"), ch("US| ESPN 1 HD [BK]")))
        assertEquals(1, tidy.size)
        assertEquals("ESPN 1", tidy[0].name)
        assertEquals(1, tidy[0].variants.size)
    }

    @Test fun untaggedForeignGroupDroppedOnWorldwideList() {
        val list = listOf(
            ch("US| ESPN 1 HD"), ch("US| FOX NEWS HD"), ch("UK| BBC 1 HD", "EU | UK GENERAL"),
            ch("TR| TRT 1 HD", "EU | TURK"), ch("ATR HD", "EU | UKRAINE"), ch("ESPRESO TV", "EU | UKRAINE"),
        )
        val panel = (1..300).map { ch("US| LOCAL $it") } + list
        val kept = ChannelHygiene.englishMarket(panel).map { it.name }.filterNot { it.startsWith("US| LOCAL") }
        assertEquals(listOf("US| ESPN 1 HD", "US| FOX NEWS HD", "UK| BBC 1 HD"), kept)
        // A small hand-made list keeps untagged Latin-script channels.
        assertEquals(5, ChannelHygiene.englishMarket(list).size)
    }

    /** Channel section of an XMLTV file (stops at the first programme). */
    private fun guideChannels(file: File, source: String, rank: Int): List<EpgMatch.Entry> {
        val raw = file.inputStream().let { if (file.name.endsWith(".gz")) java.util.zip.GZIPInputStream(it) else it }
        val head = StringBuilder()
        raw.bufferedReader().use { r ->
            while (true) {
                val line = r.readLine() ?: break
                if (line.contains("<programme")) break
                head.append(line).append('\n')
            }
        }
        return Regex("<channel id=\"([^\"]*)\"[^>]*>([\\s\\S]*?)</channel>").findAll(head).map { m ->
            val names = Regex("<display-name[^>]*>([^<]*)<").findAll(m.groupValues[2])
                .map { it.groupValues[1].replace("&amp;", "&") }.toList()
            EpgMatch.Entry(m.groupValues[1], (listOf(m.groupValues[1]) + names).distinct(), source, rank)
        }.toList()
    }

    private fun matchReport(tidy: List<Channel>, panelDir: File, extDir: File) {
        val sources = listOf(
            Triple("xtream", File(panelDir, "guide.xml"), null),
            Triple("free-uk", File(extDir, "epgshare01.online_epgshare01_epg_ripper_UK1.xml.gz"), "uk"),
            Triple("free-ie", File(extDir, "epgshare01.online_epgshare01_epg_ripper_IE1.xml.gz"), "ie"),
            Triple("free-us", File(extDir, "epgshare01.online_epgshare01_epg_ripper_US2.xml.gz"), "us"),
            Triple("free-ca", File(extDir, "epgshare01.online_epgshare01_epg_ripper_CA2.xml.gz"), "ca"),
            Triple("free-au-fta", File(extDir, "i.mjh.nz_au_all_epg.xml.gz"), "au"),
            Triple("free-au", File(extDir, "epgshare01.online_epgshare01_epg_ripper_AU1.xml.gz"), "au"),
            Triple("free-nz-fta", File(extDir, "i.mjh.nz_nz_epg.xml.gz"), "nz"),
            Triple("free-nz", File(extDir, "epgshare01.online_epgshare01_epg_ripper_NZ1.xml.gz"), "nz"),
            Triple("free-us-locals", File(extDir, "epgshare01.online_epgshare01_epg_ripper_US_LOCALS1.xml.gz"), "us"),
        ).filter { it.second.exists() }
        val market = sources.associate { it.first to it.third }
        val catalogue = sources.flatMapIndexed { rank, (label, file, _) -> guideChannels(file, label, rank) }
        val started = System.currentTimeMillis()
        val matches = EpgRepository.preciseMatch(tidy, catalogue) { market[it.source] }
        val took = System.currentTimeMillis() - started
        val linear = tidy.filterNot { it.name.contains('[') }
        val byType = matches.values.groupingBy { "${it.source}/${it.type}" }.eachCount().toSortedMap()
        val report = buildString {
            appendLine("catalogue=${catalogue.size} channels=${tidy.size} linear=${linear.size} matched=${matches.size} ms=$took")
            byType.forEach { (k, v) -> appendLine("  $k $v") }
            appendLine("-- non-id matches")
            matches.values.filter { it.type != "id" }.sortedBy { it.channelName }
                .forEach { appendLine("   ${it.channelName}  ->  ${it.epgId} [${it.source} ${it.type} ${it.score}]") }
            appendLine("-- linear without guide")
            linear.filter { it.id !in matches }.forEach { appendLine("   ${it.market ?: "?"} ${it.name} | ${it.group}") }
        }
        File(panelDir, "match.txt").writeText(report)
        println(report.lineSequence().take(14).joinToString("\n"))
    }

    /**
     * Optional: run the filters over a real panel dump.
     * -Dpanel.dir=<dir with cats.json and live.json>; writes kept.txt there.
     */
    @Test fun panelDump() {
        val dir = System.getenv("PANEL_DIR")?.let(::File) ?: return
        val cats = JSONArray(File(dir, "cats.json").readText()).let { a ->
            (0 until a.length()).associate { a.getJSONObject(it).let { c -> c.optString("category_id") to c.optString("category_name") } }
        }
        val live = JSONArray(File(dir, "live.json").readText()).let { a ->
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Channel(
                    id = "x:" + o.optString("stream_id"), name = o.optString("name"), url = "",
                    logo = null, group = cats[o.optString("category_id")] ?: "Live",
                    epgId = o.optString("epg_channel_id").ifBlank { null },
                )
            }
        }
        val real = ChannelHygiene.realChannels(live)
        val english = ChannelHygiene.englishMarket(real)
        val tidy = ChannelHygiene.tidy(english)
        val report = buildString {
            appendLine("raw=${live.size} real=${real.size} english=${english.size} rows=${tidy.size}")
            tidy.groupBy { it.group }.forEach { (g, list) ->
                appendLine("== $g (${list.size})")
                list.forEach { appendLine("   ${it.name}${if (it.variants.isNotEmpty()) "  +${it.variants.size}" else ""}") }
            }
        }
        File(dir, "kept.txt").writeText(report)
        System.getenv("EXT_DIR")?.let { matchReport(tidy, dir, File(it)) }
        File(dir, "kept.tsv").writeText(
            tidy.joinToString("\n") { c ->
                listOf(c.name, c.group, c.epgId.orEmpty(), c.variants.mapNotNull { it.epgId }.distinct().joinToString(","))
                    .joinToString("\t")
            }
        )
        println(report.lineSequence().first())
    }
}
