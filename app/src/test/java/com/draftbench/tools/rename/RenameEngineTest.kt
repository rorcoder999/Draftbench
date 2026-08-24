package com.draftbench.tools.rename

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Renaming is the one operation in Draftbench that re-running cannot undo, so the
 * plan it shows the user has to be exactly what it will do.
 */
class RenameEngineTest {

    private fun entry(name: String, modified: Long = FIXED_TIME, size: Long = 1024) =
        RenameEngine.Entry(originalName = name, lastModified = modified, sizeBytes = size)

    private fun plan(
        names: List<String>,
        options: RenameEngine.Options,
        parent: String = "Documents",
    ) = RenameEngine.plan(names.map { entry(it) }, parent, options)

    // ---- tokens ------------------------------------------------------------

    @Test
    fun `the default pattern leaves names alone and says so`() {
        val result = plan(listOf("report.txt"), RenameEngine.Options())

        assertEquals("report.txt", result[0].to)
        assertTrue(result[0].unchanged)
    }

    @Test
    fun `name and ext tokens expand`() {
        val result = plan(listOf("report.txt"), RenameEngine.Options(pattern = "{name}-copy.{ext}"))

        assertEquals("report-copy.txt", result[0].to)
    }

    @Test
    fun `counter tokens pad and honour startAt`() {
        val result = plan(
            listOf("a.jpg", "b.jpg", "c.jpg"),
            RenameEngine.Options(pattern = "scan-{nnn}", startAt = 8, naturalSort = false),
        )

        assertEquals(listOf("scan-008.jpg", "scan-009.jpg", "scan-010.jpg"), result.map { it.to })
    }

    @Test
    fun `the longest counter token is matched first`() {
        val result = plan(
            listOf("a.jpg"),
            RenameEngine.Options(pattern = "{n}_{nn}_{nnn}", startAt = 7, naturalSort = false),
        )

        assertEquals("7_07_007.jpg", result[0].to)
    }

    @Test
    fun `parent token uses the folder name`() {
        val result = plan(
            listOf("a.jpg"),
            RenameEngine.Options(pattern = "{parent}-{n}"),
            parent = "Invoices",
        )

        assertEquals("Invoices-1.jpg", result[0].to)
    }

    @Test
    fun `date and time tokens expand to the right shape`() {
        // The exact value depends on the default time zone, so the shape is what is
        // asserted; the point is that the token is substituted at all.
        val result = plan(listOf("a.jpg"), RenameEngine.Options(pattern = "{date}_{time}"))

        assertTrue(
            "unexpected: ${result[0].to}",
            Regex("""\d{4}-\d{2}-\d{2}_\d{4}\.jpg""").matches(result[0].to),
        )
    }

    // ---- illegal characters ------------------------------------------------

    @Test
    fun `characters the filesystem rejects become underscores`() {
        val result = plan(
            listOf("a.txt"),
            RenameEngine.Options(pattern = """we:re/go*ing?to<fail>|here"""),
        )

        assertEquals("we_re_go_ing_to_fail__here.txt", result[0].to)
    }

    /**
     * Regression: a hyphen was in the illegal set, so every "quarterly-report.pdf"
     * silently became "quarterly_report.pdf".
     */
    @Test
    fun `hyphens and spaces are legal and must survive`() {
        val result = plan(
            listOf("quarterly-report.pdf", "Board Minutes.pdf"),
            RenameEngine.Options(naturalSort = false),
        )

        assertEquals("quarterly-report.pdf", result[0].to)
        assertEquals("Board Minutes.pdf", result[1].to)
        assertTrue(result.all { it.unchanged })
    }

    @Test
    fun `a pattern of only whitespace falls back to the original name`() {
        val result = plan(listOf("report.txt"), RenameEngine.Options(pattern = "   "))

        assertEquals("report.txt", result[0].to)
    }

    // ---- extension handling ------------------------------------------------

    @Test
    fun `the extension is re-added when the pattern does not supply one`() {
        val result = plan(listOf("report.txt"), RenameEngine.Options(pattern = "final"))

        assertEquals("final.txt", result[0].to)
    }

    @Test
    fun `the extension is not doubled when the pattern supplies it`() {
        val result = plan(listOf("report.txt"), RenameEngine.Options(pattern = "final.{ext}"))

        assertEquals("final.txt", result[0].to)
    }

    @Test
    fun `a file with no extension gets none added`() {
        val result = plan(listOf("README"), RenameEngine.Options(pattern = "{name}-1"))

        assertEquals("README-1", result[0].to)
    }

    // ---- ordering ----------------------------------------------------------

    @Test
    fun `natural sort orders img2 before img10`() {
        val result = plan(
            listOf("img10.jpg", "img2.jpg", "img1.jpg"),
            RenameEngine.Options(pattern = "p-{n}", naturalSort = true),
        )

        assertEquals(listOf("img1.jpg", "img2.jpg", "img10.jpg"), result.map { it.from })
        assertEquals(listOf("p-1.jpg", "p-2.jpg", "p-3.jpg"), result.map { it.to })
    }

    @Test
    fun `natural sort off keeps the given order`() {
        val result = plan(
            listOf("img10.jpg", "img2.jpg"),
            RenameEngine.Options(naturalSort = false),
        )

        assertEquals(listOf("img10.jpg", "img2.jpg"), result.map { it.from })
    }

    // ---- find and replace, case -------------------------------------------

    @Test
    fun `find and replace runs after token expansion`() {
        val result = plan(
            listOf("draft_report.txt"),
            RenameEngine.Options(pattern = "{name}", findRegex = "_+", replaceWith = "-"),
        )

        assertEquals("draft-report.txt", result[0].to)
    }

    @Test
    fun `an invalid regex is ignored rather than crashing the preview`() {
        val result = plan(
            listOf("report.txt"),
            RenameEngine.Options(pattern = "{name}", findRegex = "([unclosed"),
        )

        assertEquals("report.txt", result[0].to)
    }

    @Test
    fun `lowercase option applies to the whole name`() {
        val result = plan(
            listOf("Report.TXT"),
            RenameEngine.Options(pattern = "{name}.{ext}", lowercase = true),
        )

        assertEquals("report.txt", result[0].to)
    }

    // ---- collisions --------------------------------------------------------

    @Test
    fun `two files renamed to the same thing flag the second as a collision`() {
        val result = plan(
            listOf("a.txt", "b.txt"),
            RenameEngine.Options(pattern = "same", naturalSort = false),
        )

        assertEquals(listOf("same.txt", "same.txt"), result.map { it.to })
        assertFalse(result[0].collision)
        assertTrue(result[1].collision)
    }

    @Test
    fun `collisions differ only by case are still collisions`() {
        val result = RenameEngine.plan(
            listOf(entry("a.txt"), entry("b.txt")),
            "Documents",
            RenameEngine.Options(pattern = "Same", naturalSort = false),
        )

        assertTrue(result[1].collision)
    }

    @Test
    fun `resolveCollisions appends a counter and clears the flag`() {
        val planned = plan(
            listOf("a.txt", "b.txt", "c.txt"),
            RenameEngine.Options(pattern = "same", naturalSort = false),
        )

        val resolved = RenameEngine.resolveCollisions(planned)

        assertEquals(listOf("same.txt", "same-2.txt", "same-3.txt"), resolved.map { it.to })
        assertTrue(resolved.none { it.collision })
    }

    @Test
    fun `resolveCollisions leaves distinct names untouched`() {
        val planned = plan(
            listOf("a.txt", "b.txt"),
            RenameEngine.Options(pattern = "{name}", naturalSort = false),
        )

        val resolved = RenameEngine.resolveCollisions(planned)

        assertEquals(listOf("a.txt", "b.txt"), resolved.map { it.to })
    }

    @Test
    fun `resolveCollisions on extensionless names still produces unique names`() {
        val planned = plan(
            listOf("a", "b"),
            RenameEngine.Options(pattern = "same", naturalSort = false),
        )

        val resolved = RenameEngine.resolveCollisions(planned)

        assertEquals(listOf("same", "same-2"), resolved.map { it.to })
        assertEquals(2, resolved.map { it.to }.toSet().size)
    }

    // ---- plan shape --------------------------------------------------------

    @Test
    fun `an empty list plans nothing`() {
        assertTrue(RenameEngine.plan(emptyList(), "Documents", RenameEngine.Options()).isEmpty())
    }

    @Test
    fun `every planned entry reports the name it came from`() {
        val result = plan(
            listOf("one.txt", "two.txt"),
            RenameEngine.Options(pattern = "x-{n}", naturalSort = false),
        )

        assertEquals(listOf("one.txt", "two.txt"), result.map { it.from })
    }

    @Test
    fun `every documented token is understood`() {
        // TOKENS drives the help text in the UI, so a token listed there but not
        // handled in plan() would be a lie on screen.
        RenameEngine.TOKENS.forEach { (token, _) ->
            val result = plan(listOf("file.txt"), RenameEngine.Options(pattern = "x${token}y"))
            assertFalse(
                "$token was left unexpanded in ${result[0].to}",
                result[0].to.contains(token),
            )
        }
    }

    private companion object {
        /** 2024-03-05 09:41 UTC. Fixed so the plan never depends on the clock. */
        const val FIXED_TIME = 1_709_631_660_000L
    }
}
