package com.draftbench.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The registry drives the home grid, search and the chaining menu, so a mistake
 * here is visible on the first screen of the app.
 */
class ToolRegistryTest {

    private fun idsFor(query: String) = ToolRegistry.search(query).map { it.id }

    // ---- the catalogue itself ----------------------------------------------

    /**
     * The count is asserted rather than derived, so growing the catalogue is a
     * deliberate edit here as well as in the registry. It was 57 in spec v5.3; OCR
     * became 58 when the zero-ML rule was lifted.
     */
    @Test
    fun `the catalogue is 58 tools numbered without gaps`() {
        assertEquals(58, ToolRegistry.tools.size)
        assertEquals((1..58).toList(), ToolRegistry.tools.map { it.number })
    }

    @Test
    fun `ids and titles are unique`() {
        val count = ToolRegistry.tools.size
        assertEquals(count, ToolRegistry.tools.map { it.id }.toSet().size)
        assertEquals(count, ToolRegistry.tools.map { it.title }.toSet().size)
    }

    @Test
    fun `every tool has a route, a title and a blurb`() {
        ToolRegistry.tools.forEach {
            assertTrue(it.id.isNotBlank())
            assertTrue(it.title.isNotBlank())
            assertTrue(it.blurb.isNotBlank())
            assertEquals("tool/${it.id}", it.route)
        }
    }

    @Test
    fun `byId finds every tool and nothing else`() {
        ToolRegistry.tools.forEach { assertNotNull(ToolRegistry.byId(it.id)) }
        assertEquals(null, ToolRegistry.byId("no-such-tool"))
    }

    // ---- search ------------------------------------------------------------

    @Test
    fun `an empty query returns everything`() {
        val count = ToolRegistry.tools.size
        assertEquals(count, ToolRegistry.search("").size)
        assertEquals(count, ToolRegistry.search("   ").size)
    }

    @Test
    fun `search matches the title`() {
        assertTrue(idsFor("watermark").contains("watermark"))
    }

    @Test
    fun `search is case insensitive`() {
        assertEquals(idsFor("WATERMARK"), idsFor("watermark"))
    }

    @Test
    fun `search matches a tool number exactly, not partially`() {
        assertEquals(listOf("pdf-diff"), idsFor("17").filter { it == "pdf-diff" })
        // "1" must not sweep in 10 through 19 by substring.
        assertFalse(idsFor("1").contains("pdf-diff"))
    }

    @Test
    fun `search matches the category name`() {
        assertTrue(idsFor("Image Processing").isNotEmpty())
    }

    /**
     * The reason synonyms exist: none of these words appear in any title or blurb,
     * so each of these searches used to return nothing at all.
     */
    @Test
    fun `common words people actually type find the right tool`() {
        assertTrue("shrink -> compress", idsFor("shrink").contains("compress-pdf"))
        assertTrue("redact -> annotate", idsFor("redact").contains("annotate-image"))
        assertTrue("password -> encrypt", idsFor("password").contains("pdf-encrypt"))
        assertTrue("docx -> word to pdf", idsFor("docx").contains("word-to-pdf"))
        assertTrue("spelling -> grammar", idsFor("spelling").contains("grammar"))
        assertTrue("upscale -> enlarge", idsFor("upscale").contains("enlarge"))
        assertTrue("transparent -> remove bg", idsFor("transparent").contains("remove-bg"))
        assertTrue("favicon -> icon gen", idsFor("favicon").contains("icon-gen"))
        assertTrue("compare -> pdf diff", idsFor("compare").contains("pdf-diff"))
        assertTrue("history -> recent", idsFor("history").contains("recent"))
        assertTrue("text recognition -> ocr", idsFor("recognition").contains("ocr"))
        assertTrue("transcribe -> ocr", idsFor("transcribe").contains("ocr"))
    }

    @Test
    fun `the OCR tool is registered and reachable`() {
        val ocr = ToolRegistry.byId("ocr")
        assertNotNull(ocr)
        assertEquals(58, ocr!!.number)
        assertEquals(ToolStatus.READY, ocr.status)
        assertTrue(idsFor("OCR").contains("ocr"))
    }

    @Test
    fun `both spellings of optimise and colour are understood`() {
        assertTrue(idsFor("optimize").contains("compress-pdf"))
        assertTrue(idsFor("optimise").contains("compress-pdf"))
        assertTrue(idsFor("color").contains("palette"))
        assertTrue(idsFor("colour").contains("palette"))
    }

    @Test
    fun `a query that matches nothing returns nothing`() {
        assertTrue(ToolRegistry.search("zzzznotathing").isEmpty())
    }

    @Test
    fun `search results are always real tools in registry order`() {
        val results = ToolRegistry.search("pdf")
        assertTrue(results.isNotEmpty())
        assertEquals(results.map { it.number }.sorted(), results.map { it.number })
        results.forEach { assertNotNull(ToolRegistry.byId(it.id)) }
    }

    @Test
    fun `every tool is reachable by at least one typed word`() {
        // A tool nobody can find is a tool that does not exist. Its own title is
        // the weakest guarantee of that, so this only checks the floor.
        ToolRegistry.tools.forEach { tool ->
            assertTrue(
                "${tool.id} cannot be found by its own title",
                ToolRegistry.search(tool.title).any { it.id == tool.id },
            )
        }
    }
}
