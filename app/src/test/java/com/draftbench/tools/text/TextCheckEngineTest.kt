package com.draftbench.tools.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The writing checker promises a specific, limited set of findings. These tests
 * pin both halves of that promise: that it catches what it claims to catch, and
 * that it does not fire on the cases it deliberately allows.
 */
class TextCheckEngineTest {

    private fun rules(text: String, typography: Boolean = true): List<String> =
        TextCheckEngine.check(text, typography).findings.map { it.rule }

    private fun findingsFor(text: String, rule: String, typography: Boolean = true) =
        TextCheckEngine.check(text, typography).findings.filter { it.rule == rule }

    // ---- repeated words ----------------------------------------------------

    @Test
    fun `a doubled word is reported with the word as the fix`() {
        val found = findingsFor("This is is a test.", "Repeated word")

        assertEquals(1, found.size)
        assertEquals(TextCheckEngine.Severity.PROBLEM, found[0].severity)
        assertEquals("is", found[0].suggestion)
        assertTrue(found[0].excerpt.isNotEmpty())
    }

    @Test
    fun `a doubled word across a line break is still doubled`() {
        assertEquals(1, findingsFor("the sentence ends\nends here.", "Repeated word").size)
    }

    @Test
    fun `doubling is case insensitive`() {
        assertEquals(1, findingsFor("The the cat sat.", "Repeated word").size)
    }

    @Test
    fun `words that legitimately double are left alone`() {
        // "had had" and "that that" are grammatical; flagging them trains the user
        // to ignore the checker.
        assertTrue(findingsFor("I had had enough of that that day.", "Repeated word").isEmpty())
    }

    // ---- misspellings ------------------------------------------------------

    @Test
    fun `a curated misspelling is corrected`() {
        val found = findingsFor("I recieve the report.", "Likely misspelling")

        assertEquals(1, found.size)
        assertEquals("receive", found[0].suggestion)
        assertEquals(TextCheckEngine.Severity.PROBLEM, found[0].severity)
    }

    @Test
    fun `the correction keeps the case of the original`() {
        assertEquals("The", findingsFor("Teh start.", "Likely misspelling")[0].suggestion)
        assertEquals("THE", findingsFor("TEH START.", "Likely misspelling")[0].suggestion)
        assertEquals("the", findingsFor("A teh here.", "Likely misspelling")[0].suggestion)
    }

    @Test
    fun `correctly spelled text produces no misspelling findings`() {
        assertTrue(findingsFor("The report was received and separated.", "Likely misspelling").isEmpty())
    }

    // ---- punctuation -------------------------------------------------------

    @Test
    fun `a space before punctuation is reported`() {
        val found = findingsFor("Hello , world.", "Space before punctuation")

        assertEquals(1, found.size)
        assertEquals(TextCheckEngine.Severity.TYPOGRAPHY, found[0].severity)
    }

    @Test
    fun `repeated punctuation is reported`() {
        val found = findingsFor("Wait,, then go.", "Repeated punctuation")

        assertEquals(1, found.size)
        assertEquals(",", found[0].suggestion)
    }

    @Test
    fun `an ellipsis is not repeated punctuation`() {
        assertTrue(findingsFor("Well... maybe.", "Repeated punctuation").isEmpty())
    }

    @Test
    fun `a lowercase sentence start is style not a problem`() {
        val found = findingsFor("One sentence. two sentences.", "Sentence not capitalised")

        assertEquals(1, found.size)
        assertEquals(TextCheckEngine.Severity.STYLE, found[0].severity)
        assertEquals("T", found[0].suggestion)
    }

    @Test
    fun `a double space is reported once per run`() {
        val found = findingsFor("One  two   three.", "Double space")

        assertEquals(2, found.size)
    }

    // ---- balance -----------------------------------------------------------

    @Test
    fun `unbalanced brackets are reported`() {
        assertEquals(1, findingsFor("A sentence with (an unclosed bracket.", "Unbalanced brackets").size)
        assertEquals(1, findingsFor("A sentence with [two [opens].", "Unbalanced brackets").size)
    }

    @Test
    fun `balanced brackets are silent`() {
        assertTrue(findingsFor("A sentence (with a note) and [another].", "Unbalanced brackets").isEmpty())
    }

    @Test
    fun `an odd number of straight quotes is reported`() {
        assertEquals(1, findingsFor("He said \"hello and left.", "Unbalanced quotes").size)
        assertTrue(findingsFor("He said \"hello\" and left.", "Unbalanced quotes").isEmpty())
    }

    // ---- sentence length ---------------------------------------------------

    @Test
    fun `a very long sentence is flagged as style`() {
        val long = "word ".repeat(50) + "end."

        val found = findingsFor(long, "Very long sentence")

        assertEquals(1, found.size)
        assertEquals(TextCheckEngine.Severity.STYLE, found[0].severity)
    }

    @Test
    fun `an ordinary sentence is not flagged for length`() {
        assertTrue(findingsFor("A short and perfectly ordinary sentence.", "Very long sentence").isEmpty())
    }

    // ---- typography --------------------------------------------------------

    @Test
    fun `mixing straight and curly quotes is reported`() {
        val text = "He said \"hi\" and “bye”."

        assertTrue(rules(text).contains("Mixed quotation marks"))
    }

    @Test
    fun `mixing hyphens and dashes is reported`() {
        val text = "One - two and three — four."

        assertTrue(rules(text).contains("Mixed dashes"))
    }

    @Test
    fun `trailing whitespace is reported`() {
        assertEquals(1, findingsFor("line one   \nline two", "Trailing whitespace").size)
    }

    @Test
    fun `turning typography off suppresses only the typography pass`() {
        val text = "He said \"hi\" and “bye”. This is is wrong."

        val without = rules(text, typography = false)

        assertFalse(without.contains("Mixed quotation marks"))
        assertTrue("real problems must still be reported", without.contains("Repeated word"))
    }

    // ---- report totals -----------------------------------------------------

    @Test
    fun `words and sentences are counted`() {
        val report = TextCheckEngine.check("One two three. Four five six.")

        assertEquals(6, report.words)
        assertEquals(2, report.sentences)
        assertEquals(3, report.averageSentenceWords)
    }

    @Test
    fun `reading time is never reported as zero minutes`() {
        assertEquals(1, TextCheckEngine.check("Three short words.").readingMinutes)
    }

    @Test
    fun `reading time scales with length`() {
        val report = TextCheckEngine.check("word ".repeat(2200))

        assertEquals(10, report.readingMinutes)
    }

    @Test
    fun `empty text does not divide by zero`() {
        val report = TextCheckEngine.check("")

        assertEquals(0, report.words)
        assertEquals(1, report.sentences)
        assertEquals(0, report.averageSentenceWords)
        assertTrue(report.findings.isEmpty())
    }

    @Test
    fun `findings come back in document order`() {
        val text = "Teh start. This is is wrong , here.  Done."

        val offsets = TextCheckEngine.check(text).findings.map { it.offset }

        assertEquals(offsets.sorted(), offsets)
    }

    @Test
    fun `every finding carries the rule and message the UI shows`() {
        TextCheckEngine.check("Teh report is is recieved , now.").findings.forEach {
            assertTrue(it.rule.isNotBlank())
            assertTrue(it.message.isNotBlank())
            assertNotNull(it.severity)
        }
    }
}
