package com.draftbench.tools.texttopdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decoding and format sniffing. Both are pure functions over bytes and strings,
 * so they need no device — which is the point of keeping them out of the screens.
 */
class TextSourceTest {

    private val NUL = 0.toChar()

    // ---- decode ------------------------------------------------------------

    @Test
    fun `utf8 bom is stripped and the guess is confident`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "Hello".toByteArray(Charsets.UTF_8)

        val decoded = TextSource.decode(bytes)

        assertEquals("Hello", decoded.text)
        assertEquals("UTF-8", decoded.charsetName)
        assertTrue(decoded.confident)
    }

    @Test
    fun `plain ascii decodes as utf8`() {
        val decoded = TextSource.decode("Plain text.".toByteArray(Charsets.UTF_8))

        assertEquals("Plain text.", decoded.text)
        assertEquals("UTF-8", decoded.charsetName)
        assertTrue(decoded.confident)
    }

    @Test
    fun `multibyte utf8 survives intact`() {
        val original = "café über 中文"

        val decoded = TextSource.decode(original.toByteArray(Charsets.UTF_8))

        assertEquals(original, decoded.text)
        assertTrue(decoded.confident)
    }

    @Test
    fun `bytes that are not valid utf8 fall back to windows-1252 and say so`() {
        // 0x93 is a continuation byte, so it cannot start a UTF-8 sequence. In
        // windows-1252 it is a curly opening quote, which is exactly how it gets
        // into a text file in the first place.
        val bytes = byteArrayOf(0x41, 0x93.toByte(), 0x42)

        val decoded = TextSource.decode(bytes)

        assertEquals("windows-1252", decoded.charsetName)
        assertFalse(decoded.confident)
        assertEquals(3, decoded.text.length)
    }

    @Test
    fun `utf16le bom is honoured`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "Hi".toByteArray(Charsets.UTF_16LE)

        val decoded = TextSource.decode(bytes)

        assertEquals("Hi", decoded.text)
        assertEquals("UTF-16LE", decoded.charsetName)
        assertTrue(decoded.confident)
    }

    @Test
    fun `utf16be bom is honoured`() {
        val bytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            "Hi".toByteArray(Charsets.UTF_16BE)

        val decoded = TextSource.decode(bytes)

        assertEquals("Hi", decoded.text)
        assertEquals("UTF-16BE", decoded.charsetName)
        assertTrue(decoded.confident)
    }

    /**
     * Regression: NUL is a valid UTF-8 byte, so a strict UTF-8 decode of BOM-less
     * UTF-16 "succeeds" and returns text with a NUL between every letter. The
     * UTF-16 heuristic below it was therefore unreachable for the exact case it
     * exists to catch.
     */
    @Test
    fun `bomless utf16le is detected rather than decoded as nul-riddled utf8`() {
        val bytes = "Hello world".toByteArray(Charsets.UTF_16LE)

        val decoded = TextSource.decode(bytes)

        assertEquals("Hello world", decoded.text)
        assertEquals("UTF-16LE", decoded.charsetName)
        assertFalse("a heuristic guess must not claim confidence", decoded.confident)
        assertFalse(decoded.text.contains(NUL))
    }

    @Test
    fun `bomless utf16be is detected`() {
        val bytes = "Hello world".toByteArray(Charsets.UTF_16BE)

        val decoded = TextSource.decode(bytes)

        assertEquals("Hello world", decoded.text)
        assertEquals("UTF-16BE", decoded.charsetName)
        assertFalse(decoded.confident)
    }

    @Test
    fun `empty input does not throw`() {
        val decoded = TextSource.decode(ByteArray(0))

        assertEquals("", decoded.text)
    }

    // ---- detectFormat ------------------------------------------------------

    @Test
    fun `extension wins over content`() {
        // Markdown-looking content, but the user named it .txt. Believe the name.
        assertEquals(
            SourceFormat.PLAIN,
            TextSource.detectFormat("notes.txt", "# Heading\n\n- a\n- b"),
        )
        assertEquals(SourceFormat.MARKDOWN, TextSource.detectFormat("notes.md", "nothing markdown here"))
        assertEquals(SourceFormat.HTML, TextSource.detectFormat("page.HTM", "nothing html here"))
        assertEquals(SourceFormat.CSV, TextSource.detectFormat("data.tsv", "a\tb"))
    }

    @Test
    fun `markdown is sniffed from two or more signals`() {
        assertEquals(
            SourceFormat.MARKDOWN,
            TextSource.detectFormat(null, "# Title\n\n- one\n- two\n"),
        )
    }

    @Test
    fun `a single markdown signal is not enough`() {
        assertEquals(SourceFormat.PLAIN, TextSource.detectFormat(null, "- just one bullet"))
    }

    @Test
    fun `html is sniffed from tags`() {
        assertEquals(
            SourceFormat.HTML,
            TextSource.detectFormat(null, "<html><body><p>hi</p></body></html>"),
        )
    }

    @Test
    fun `rtf is sniffed from its signature`() {
        assertEquals(SourceFormat.RTF, TextSource.detectFormat(null, "{\\rtf1\\ansi Hello}"))
    }

    @Test
    fun `email needs two headers not one`() {
        assertEquals(
            SourceFormat.EML,
            TextSource.detectFormat(null, "From: a@b.com\nSubject: Hi\n\nBody text."),
        )
        assertEquals(
            SourceFormat.PLAIN,
            TextSource.detectFormat(null, "Subject: a line that merely looks like a header"),
        )
    }

    // ---- detectPackageFormat -----------------------------------------------

    @Test
    fun `package format is taken from the extension without reading bytes`() {
        assertEquals(SourceFormat.DOCX, TextSource.detectPackageFormat("report.docx", ByteArray(0)))
        assertEquals(SourceFormat.XLSX, TextSource.detectPackageFormat("book.XLSM", ByteArray(0)))
        assertEquals(SourceFormat.ODT, TextSource.detectPackageFormat("notes.odt", ByteArray(0)))
    }

    @Test
    fun `non-zip bytes with no useful extension are not a package`() {
        assertNull(TextSource.detectPackageFormat("data.bin", "not a zip at all".toByteArray()))
        assertNull(TextSource.detectPackageFormat(null, "plain text".toByteArray()))
    }

    @Test
    fun `zip contents identify the format when the extension does not`() {
        val docx = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "word/document.xml".toByteArray()
        val pptx = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "ppt/presentation.xml".toByteArray()
        val xlsx = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "xl/workbook.xml".toByteArray()

        assertEquals(SourceFormat.DOCX, TextSource.detectPackageFormat(null, docx))
        assertEquals(SourceFormat.PPTX, TextSource.detectPackageFormat(null, pptx))
        assertEquals(SourceFormat.XLSX, TextSource.detectPackageFormat(null, xlsx))
    }

    @Test
    fun `only zip formats report themselves as packages`() {
        assertTrue(SourceFormat.DOCX.isPackage)
        assertTrue(SourceFormat.ODT.isPackage)
        assertTrue(SourceFormat.XLSX.isPackage)
        assertTrue(SourceFormat.PPTX.isPackage)
        assertFalse(SourceFormat.PLAIN.isPackage)
        assertFalse(SourceFormat.MARKDOWN.isPackage)
        assertFalse(SourceFormat.EML.isPackage)
    }
}
