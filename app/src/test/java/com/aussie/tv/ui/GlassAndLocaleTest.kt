package com.aussie.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class GlassAndLocaleTest {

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
