package com.draftbench.tools.office

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a minimal but valid DOCX.
 *
 * A DOCX is a ZIP of XML parts, so producing one needs no library at all — just
 * the four parts Word insists on and correct escaping. Used by feature 10.
 */
object DocxWriter {

    enum class Style(val id: String?) {
        BODY(null),
        H1("Heading1"),
        H2("Heading2"),
        H3("Heading3"),
    }

    data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false)

    sealed interface Element {
        data class Paragraph(val runs: List<Run>, val style: Style = Style.BODY) : Element
        data object PageBreak : Element
    }

    fun write(elements: List<Element>, output: OutputStream, title: String?) {
        ZipOutputStream(output).use { zip ->
            zip.putEntry("[Content_Types].xml", CONTENT_TYPES)
            zip.putEntry("_rels/.rels", ROOT_RELS)
            zip.putEntry("docProps/core.xml", coreProperties(title))
            zip.putEntry("word/_rels/document.xml.rels", DOCUMENT_RELS)
            zip.putEntry("word/styles.xml", STYLES)
            zip.putEntry("word/document.xml", document(elements))
        }
    }

    private fun ZipOutputStream.putEntry(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun document(elements: List<Element>): String = buildString {
        append(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""",
        )
        elements.forEach { element ->
            when (element) {
                is Element.PageBreak ->
                    append("""<w:p><w:r><w:br w:type="page"/></w:r></w:p>""")

                is Element.Paragraph -> {
                    append("<w:p>")
                    element.style.id?.let {
                        append("""<w:pPr><w:pStyle w:val="$it"/></w:pPr>""")
                    }
                    element.runs.forEach { run ->
                        append("<w:r>")
                        if (run.bold || run.italic) {
                            append("<w:rPr>")
                            if (run.bold) append("<w:b/>")
                            if (run.italic) append("<w:i/>")
                            append("</w:rPr>")
                        }
                        // xml:space="preserve" or Word eats leading and trailing spaces.
                        append("""<w:t xml:space="preserve">${escape(run.text)}</w:t>""")
                        append("</w:r>")
                    }
                    append("</w:p>")
                }
            }
        }
        append("</w:body></w:document>")
    }

    /**
     * Escapes XML and drops characters XML 1.0 forbids outright. A stray control
     * byte from a PDF's text layer makes the whole document unopenable.
     */
    fun escape(text: String): String = buildString {
        text.forEach { ch ->
            when {
                ch == '&' -> append("&amp;")
                ch == '<' -> append("&lt;")
                ch == '>' -> append("&gt;")
                ch == '"' -> append("&quot;")
                ch == '\'' -> append("&apos;")
                ch == '\t' || ch == '\n' || ch == '\r' -> append(' ')
                ch.code < 0x20 -> Unit
                ch.code in 0xD800..0xDFFF -> Unit // lone surrogate
                ch.code == 0xFFFE || ch.code == 0xFFFF -> Unit
                else -> append(ch)
            }
        }
    }

    private fun coreProperties(title: String?): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>${escape(title ?: "")}</dc:title><dc:creator>Draftbench</dc:creator></cp:coreProperties>"""

    private const val CONTENT_TYPES =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>"""

    private const val ROOT_RELS =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>"""

    private const val DOCUMENT_RELS =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>"""

    /** Heading styles carry outlineLvl so Word can build a navigation pane and TOC. */
    private const val STYLES =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:pPr><w:outlineLvl w:val="0"/><w:spacing w:before="240" w:after="120"/></w:pPr><w:rPr><w:b/><w:sz w:val="40"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:pPr><w:outlineLvl w:val="1"/><w:spacing w:before="200" w:after="100"/></w:pPr><w:rPr><w:b/><w:sz w:val="32"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:pPr><w:outlineLvl w:val="2"/><w:spacing w:before="160" w:after="80"/></w:pPr><w:rPr><w:b/><w:sz w:val="26"/></w:rPr></w:style></w:styles>"""
}
