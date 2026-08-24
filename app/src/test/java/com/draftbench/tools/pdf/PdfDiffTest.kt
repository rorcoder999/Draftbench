package com.draftbench.tools.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The line diff, with the PDF reading taken out of the way. Everything here is
 * about what the user is told changed — the counts on the summary card and the
 * page numbers on each change row.
 */
class PdfDiffTest {

    private fun lines(vararg text: String, page: Int = 1) =
        text.map { PdfDiff.TextLine(page, it) }

    private fun diff(
        left: List<PdfDiff.TextLine>,
        right: List<PdfDiff.TextLine>,
        ignoreWhitespace: Boolean = false,
        ignoreCase: Boolean = false,
    ) = PdfDiff.diff(left, right, ignoreWhitespace, ignoreCase, left.size, right.size)

    // ---- the easy cases ----------------------------------------------------

    @Test
    fun `identical documents report no changes`() {
        val a = lines("one", "two", "three")

        val report = diff(a, a)

        assertTrue(report.identical)
        assertEquals(0, report.added)
        assertEquals(0, report.removed)
        assertEquals(3, report.unchanged)
        assertEquals(0f, report.changeRatio, 0.0001f)
        assertTrue(report.changes.isEmpty())
    }

    @Test
    fun `two empty documents are identical and do not divide by zero`() {
        val report = diff(emptyList(), emptyList())

        assertTrue(report.identical)
        assertEquals(0f, report.changeRatio, 0.0001f)
        assertFalse(report.leftHasText)
        assertFalse(report.rightHasText)
    }

    @Test
    fun `a document with no extractable text is reported as such`() {
        // This is what a scan looks like: pages, but no text layer. Draftbench has
        // no OCR, so the UI has to say the comparison could not see anything.
        val report = PdfDiff.diff(
            left = emptyList(),
            right = lines("real text"),
            leftPages = 3,
            rightPages = 1,
        )

        assertFalse(report.leftHasText)
        assertTrue(report.rightHasText)
        assertEquals(3, report.leftPages)
    }

    // ---- insertions and deletions -----------------------------------------

    @Test
    fun `an inserted line is counted as added, not as a rewrite`() {
        val report = diff(lines("one", "three"), lines("one", "two", "three"))

        assertEquals(1, report.added)
        assertEquals(0, report.removed)
        assertEquals(2, report.unchanged)
        assertEquals(1, report.changes.size)
        assertEquals(PdfDiff.Kind.ADDED, report.changes[0].kind)
        assertEquals("two", report.changes[0].text)
    }

    @Test
    fun `a deleted line is counted as removed`() {
        val report = diff(lines("one", "two", "three"), lines("one", "three"))

        assertEquals(0, report.added)
        assertEquals(1, report.removed)
        assertEquals(2, report.unchanged)
        assertEquals(PdfDiff.Kind.REMOVED, report.changes[0].kind)
        assertEquals("two", report.changes[0].text)
    }

    @Test
    fun `an edited line shows as one removal and one addition`() {
        val report = diff(lines("intro", "old wording", "outro"), lines("intro", "new wording", "outro"))

        assertEquals(1, report.added)
        assertEquals(1, report.removed)
        assertEquals(2, report.unchanged)
        assertFalse(report.identical)
    }

    @Test
    fun `documents with nothing in common share nothing`() {
        val report = diff(lines("a", "b"), lines("x", "y"))

        assertEquals(2, report.added)
        assertEquals(2, report.removed)
        assertEquals(0, report.unchanged)
        assertEquals(1f, report.changeRatio, 0.0001f)
    }

    @Test
    fun `everything removed leaves an empty right side`() {
        val report = diff(lines("a", "b", "c"), emptyList())

        assertEquals(3, report.removed)
        assertEquals(0, report.added)
        assertEquals(0, report.unchanged)
    }

    @Test
    fun `everything added to an empty left side`() {
        val report = diff(emptyList(), lines("a", "b", "c"))

        assertEquals(3, report.added)
        assertEquals(0, report.removed)
    }

    // ---- normalisation options --------------------------------------------

    @Test
    fun `ignoreWhitespace collapses runs of spaces`() {
        val report = diff(
            lines("Hello    world"),
            lines("Hello world"),
            ignoreWhitespace = true,
        )

        assertTrue(report.identical)
        assertEquals(1, report.unchanged)
    }

    @Test
    fun `whitespace differences count when the option is off`() {
        val report = diff(lines("Hello    world"), lines("Hello world"))

        assertFalse(report.identical)
    }

    @Test
    fun `ignoreCase makes case-only edits invisible`() {
        val report = diff(lines("Hello World"), lines("hello world"), ignoreCase = true)

        assertTrue(report.identical)
    }

    @Test
    fun `case differences count when the option is off`() {
        assertFalse(diff(lines("Hello World"), lines("hello world")).identical)
    }

    @Test
    fun `normalisation affects matching but the reported text stays original`() {
        // The user needs to see the line as it appears in the document, not the
        // lowercased, whitespace-collapsed form the comparison worked on.
        val report = diff(
            lines("Kept line", "REMOVED   LINE"),
            lines("Kept line"),
            ignoreWhitespace = true,
            ignoreCase = true,
        )

        assertEquals(1, report.removed)
        assertEquals("REMOVED   LINE", report.changes[0].text)
    }

    // ---- page attribution --------------------------------------------------

    @Test
    fun `each change carries the page it was found on`() {
        val left = listOf(
            PdfDiff.TextLine(1, "first page line"),
            PdfDiff.TextLine(2, "second page line"),
        )
        val right = listOf(PdfDiff.TextLine(1, "first page line"))

        val report = diff(left, right)

        assertEquals(1, report.changes.size)
        assertEquals(2, report.changes[0].page)
    }

    @Test
    fun `page counts are reported independently of the text`() {
        val report = PdfDiff.diff(
            left = lines("a"),
            right = lines("a"),
            leftPages = 12,
            rightPages = 14,
        )

        assertEquals(12, report.leftPages)
        assertEquals(14, report.rightPages)
        assertTrue(report.identical)
    }

    // ---- ratio and caps ----------------------------------------------------

    @Test
    fun `changeRatio is changed lines over all lines considered`() {
        // one added, one removed, two unchanged -> 2 of 4
        val report = diff(lines("keep", "drop", "same"), lines("keep", "new", "same"))

        assertEquals(0.5f, report.changeRatio, 0.0001f)
    }

    @Test
    fun `the change list is capped but the counts stay exact`() {
        val left = (1..500).map { PdfDiff.TextLine(1, "left line $it") }
        val right = (1..500).map { PdfDiff.TextLine(1, "right line $it") }

        val report = diff(left, right)

        assertEquals(500, report.added)
        assertEquals(500, report.removed)
        assertEquals(400, report.changes.size)
    }

    @Test
    fun `a long identical run does not overflow the short lcs table`() {
        // The table holds run lengths in shorts; this pins the assumption that no
        // run can approach Short.MAX_VALUE at the enforced line cap.
        val a = (1..2000).map { PdfDiff.TextLine(1, "line $it") }

        val report = diff(a, a)

        assertEquals(2000, report.unchanged)
        assertTrue(report.identical)
    }

    @Test
    fun `repeated identical lines are matched one for one`() {
        val report = diff(
            lines("same", "same", "same"),
            lines("same", "same"),
        )

        assertEquals(2, report.unchanged)
        assertEquals(1, report.removed)
        assertEquals(0, report.added)
    }
}
