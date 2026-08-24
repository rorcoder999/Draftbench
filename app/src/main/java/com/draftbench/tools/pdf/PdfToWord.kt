package com.draftbench.tools.pdf

import android.content.Context
import android.net.Uri
import com.draftbench.tools.office.DocxWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Feature 10 — PDF → Word.
 *
 * A PDF has no paragraphs, headings or lists. It has glyphs at coordinates. So
 * this is reconstruction, not conversion: line heights are clustered to find the
 * body text size, anything materially larger becomes a heading, and consecutive
 * lines are rejoined into paragraphs by punctuation and capitalisation.
 *
 * The result card reports a confidence figure because those are heuristics, and a
 * heuristic that quietly gets it wrong is worse than one that admits uncertainty.
 */
object PdfToWord {

    data class Options(
        val detectHeadings: Boolean = true,
        val mergeLines: Boolean = true,
        val pageBreaks: Boolean = true,
    )

    data class Result(
        val pages: Int,
        val pagesWithText: Int,
        val paragraphs: Int,
        val headings: Int,
        val bodySizePt: Float,
        val confidence: Int,
    ) {
        val isImageOnly: Boolean get() = pagesWithText == 0 && pages > 0
    }

    private data class Line(
        val text: String,
        val sizePt: Float,
        val bold: Boolean,
        val page: Int,
    )

    /** Captures the font size of every line, which plain text extraction discards. */
    private class SizedStripper : PDFTextStripper() {
        val lines = mutableListOf<Line>()

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            if (text.isBlank() || textPositions.isEmpty()) return
            val size = textPositions.map { it.fontSizeInPt }.filter { it > 0f }.average()
            val bold = textPositions.any { position ->
                runCatching {
                    position.font?.fontDescriptor?.fontName?.contains("bold", ignoreCase = true)
                }.getOrNull() == true
            }
            lines += Line(
                text = text.trim(),
                sizePt = if (size.isNaN()) 0f else size.toFloat(),
                bold = bold,
                page = currentPageNo,
            )
        }
    }

    suspend fun convert(
        context: Context,
        uri: Uri,
        password: String?,
        options: Options,
        title: String?,
        output: OutputStream,
    ): Result = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read that file")

        PDDocument.load(bytes, password ?: "").use { doc ->
            val stripper = SizedStripper().apply {
                sortByPosition = true
                // Keep the reading order the page implies rather than the order the
                // glyphs happen to be stored in.
            }
            stripper.getText(doc)

            val lines = stripper.lines.filter { it.text.isNotBlank() }
            val pagesWithText = lines.map { it.page }.distinct().size

            if (lines.isEmpty()) {
                DocxWriter.write(
                    listOf(
                        DocxWriter.Element.Paragraph(
                            listOf(DocxWriter.Run("This PDF contains no extractable text.")),
                        ),
                    ),
                    output,
                    title,
                )
                return@withContext Result(doc.numberOfPages, 0, 0, 0, 0f, 0)
            }

            val bodySize = bodyTextSize(lines)
            val elements = buildElements(lines, bodySize, options)

            DocxWriter.write(elements, output, title)

            val headings = elements.count {
                it is DocxWriter.Element.Paragraph && it.style != DocxWriter.Style.BODY
            }
            val paragraphs = elements.count { it is DocxWriter.Element.Paragraph }

            Result(
                pages = doc.numberOfPages,
                pagesWithText = pagesWithText,
                paragraphs = paragraphs,
                headings = headings,
                bodySizePt = bodySize,
                confidence = confidence(doc.numberOfPages, pagesWithText, lines.size, bodySize),
            )
        }
    }

    /**
     * The most common size, weighted by how much text is set in it. A document's
     * body text is whatever most of its characters are — not the average size,
     * which a single large title would drag upwards.
     */
    private fun bodyTextSize(lines: List<Line>): Float {
        val weights = mutableMapOf<Int, Int>()
        lines.forEach { line ->
            val bucket = (line.sizePt * 2).toInt() // half-point buckets
            weights[bucket] = (weights[bucket] ?: 0) + line.text.length
        }
        val dominant = weights.maxByOrNull { it.value }?.key ?: return 11f
        return dominant / 2f
    }

    private fun buildElements(
        lines: List<Line>,
        bodySize: Float,
        options: Options,
    ): List<DocxWriter.Element> {
        val out = mutableListOf<DocxWriter.Element>()
        var pending = StringBuilder()
        var pendingBold = false
        var lastPage = lines.first().page

        fun flush() {
            val text = pending.toString().trim()
            pending = StringBuilder()
            if (text.isEmpty()) return
            out += DocxWriter.Element.Paragraph(
                listOf(DocxWriter.Run(text, bold = pendingBold)),
                DocxWriter.Style.BODY,
            )
            pendingBold = false
        }

        lines.forEachIndexed { index, line ->
            if (line.page != lastPage) {
                flush()
                if (options.pageBreaks) out += DocxWriter.Element.PageBreak
                lastPage = line.page
            }

            val style = if (options.detectHeadings) headingStyle(line, bodySize) else DocxWriter.Style.BODY
            if (style != DocxWriter.Style.BODY) {
                flush()
                out += DocxWriter.Element.Paragraph(
                    listOf(DocxWriter.Run(line.text, bold = true)),
                    style,
                )
                return@forEachIndexed
            }

            if (!options.mergeLines) {
                out += DocxWriter.Element.Paragraph(listOf(DocxWriter.Run(line.text, bold = line.bold)))
                return@forEachIndexed
            }

            if (pending.isNotEmpty()) {
                val previous = lines[index - 1]
                if (continuesParagraph(previous.text, line.text)) {
                    // A wrapped line: join with a space, not a paragraph break.
                    pending.append(' ').append(line.text)
                    return@forEachIndexed
                }
                flush()
            }
            pending.append(line.text)
            pendingBold = line.bold
        }
        flush()
        return out
    }

    /**
     * A line continues the previous one when the previous did not end a sentence
     * and this one does not look like a new heading or list item. Getting this
     * wrong in either direction is visible: too eager and paragraphs run together,
     * too shy and every line becomes its own paragraph.
     */
    private fun continuesParagraph(previous: String, current: String): Boolean {
        if (previous.isEmpty() || current.isEmpty()) return false
        val last = previous.trimEnd().lastOrNull() ?: return false
        if (last in ".!?:;”\"" ) return false
        if (previous.length < 34) return false // short line: probably a title or cell
        val first = current.trimStart().firstOrNull() ?: return false
        if (first == '•' || first == '-' || first == '–') return false
        if (current.matches(Regex("^\\d+[.)]\\s.*"))) return false
        return true
    }

    private fun headingStyle(line: Line, bodySize: Float): DocxWriter.Style {
        if (bodySize <= 0f) return DocxWriter.Style.BODY
        // Headings are short. A long line in a large font is a large-print
        // document, not a title.
        if (line.text.length > 120) return DocxWriter.Style.BODY
        val ratio = line.sizePt / bodySize
        return when {
            ratio >= 1.45f -> DocxWriter.Style.H1
            ratio >= 1.22f -> DocxWriter.Style.H2
            ratio >= 1.10f -> DocxWriter.Style.H3
            // Bold, short, and on its own is a heading even at body size.
            line.bold && line.text.length < 70 -> DocxWriter.Style.H3
            else -> DocxWriter.Style.BODY
        }
    }

    private fun confidence(pages: Int, pagesWithText: Int, lineCount: Int, bodySize: Float): Int {
        if (pages == 0 || pagesWithText == 0) return 0
        var score = 100
        // Pages with no text at all are scans this cannot read.
        score -= ((pages - pagesWithText).toFloat() / pages * 60).toInt()
        if (bodySize <= 0f) score -= 20
        if (lineCount < pages * 3) score -= 15 // suspiciously little text per page
        return score.coerceIn(0, 100)
    }
}
