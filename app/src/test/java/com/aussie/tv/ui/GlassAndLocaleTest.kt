package com.aussie.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class GlassAndLocaleTest {

    @Test
    fun stackBlurSmoothsStepEdgeAndPreservesAlpha() {
        val w = 16
        val h = 16
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            if (x < w / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        BlurredBackdropCache.stackBlurArgb(pixels, w, h, radius = 3)

        // Boundary pixel must now be smoothed between 0 and 255, with alpha 0xFF intact.
        val centerPx = pixels[(h / 2) * w + (w / 2)]
        val alpha = (centerPx ushr 24) and 0xFF
        val red = (centerPx ushr 16) and 0xFF
        assertEquals(0xFF, alpha)
        assertTrue("Expected smoothed mid-tone red, got $red", red in 60..220)
    }

    @Test
    fun glassStyleParsesWithSafeDefault() {
        assertEquals(GlassStyle.Off, GlassStyle.fromKey("off"))
        assertEquals(GlassStyle.Crystal, GlassStyle.fromKey("CRYSTAL"))
        assertEquals(GlassStyle.Oled, GlassStyle.fromKey("oled"))
        assertEquals(GlassStyle.Frosted, GlassStyle.fromKey("unknown"))
        assertEquals(GlassStyle.Frosted, GlassStyle.fromKey(null))
    }

    @Test
    fun allStarterLocalesMatchBaseStringsKeys() {
        val resRoot = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val baseKeys = readStringKeys(File(resRoot, "values/strings.xml"))
        assertTrue("Base strings.xml should contain core keys", baseKeys.size >= 50)

        val locales = listOf("values-es", "values-fr", "values-de", "values-pt", "values-ja")
        for (dir in locales) {
            val file = File(resRoot, "$dir/strings.xml")
            assertTrue("Missing locale file $dir/strings.xml", file.isFile)
            val keys = readStringKeys(file)
            assertEquals("Key mismatch in $dir/strings.xml", baseKeys, keys)
        }
    }

    private fun readStringKeys(file: File): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val keys = LinkedHashSet<String>(nodes.length)
        for (i in 0 until nodes.length) {
            val name = nodes.item(i).attributes?.getNamedItem("name")?.nodeValue
            if (!name.isNullOrBlank()) keys.add(name)
        }
        return keys
    }
}
