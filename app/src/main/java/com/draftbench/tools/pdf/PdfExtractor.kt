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
import kotlin.math.abs

/**
 * Feature 10 — PDF → Word.
 *
 * Headings are found by clustering font sizes rather than by guessing from line
 * length or capitalisation. A PDF has no notion of "heading"; what it has is text
 * drawn at a size, and the size that dominates a document is its body text.
 * Anything materially larger is a heading, which is the same inference a reader
 * makes by eye.
 */
object PdfExtractor {

    data class Line(
        val text: String,
        val sizePt: Float,
        val bold: Boolean,
        val page: Int,
    )

    data class Report(
        val paragraphs: Int,
        val headings: Int,
        val pages: Int,
        val bodySizePt: Float,
        /** 0–100. Low means the PDF's text layer was sparse or chaotic. */
        val confidence: Int,
        val isImageOnly: Boolean,
    )

    /** Captures the font size and weight of every line, which the base class discards. */
    private class LineStripper : PDFTextStripper() {
        val lines = mutableListOf<Line>()

        override fun writeString(text: String, textPositions: List<TextPosition>) {
            if (text.isNotBlank() && textPositions.isNotEmpty()) {
                val size = textPositions
                    .map { it.fontSizeInPt }
                    .filter { it > 0f }
                    .let { if (it.isEmpty()) 0f else it.average().toFloat() }

                val bold = textPositions.count { position ->
                    val name = runCatching { position.font?.name }.getOrNull().orEmpty()
                    name.contains("bold", true) || name.contains("black", true) ||
                        name.contains("heavy", true)
                } > textPositions.size / 2

                lines += Line(text.trim(), size, bold, currentPageNo)
            }
            super.writeString(text, textPositions)
        }
    }

    suspend fun toDocx(
        context: Context,
        uri: Uri,
        password: String?,
        output: OutputStream,
        title: String?,
        onProgress: (Float) -> Unit = {},
    ): Report = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read that file")

        PDDocument.load(bytes, password ?: "").use { doc ->
            val stripper = LineStripper().apply {
                sortByPosition = true
                startPage = 1
                endPage = doc.numberOfPages
            }
            stripper.getText(doc)
            onProgress(0.5f)

            val lines = stripper.lines
            if (lines.isEmpty()) {
                // Still produce a valid file, so the user gets an explanation rather
                // than a zero-byte download.
                DocxWriter.write(
                    listOf(
                        DocxWriter.Element.Paragraph(
                            listOf(DocxWriter.Run("No text could be extracted from this PDF.")),
                            DocxWriter.Style.H2,
                        ),
                        DocxWriter.Element.Paragraph(
                            listOf(
                                DocxWriter.Run(
                                    "Every page appears to be an image — a scan or photograph. " +
                                        "Draftbench has no OCR, so it cannot read text out of pictures.",
                                ),
                            ),
                        ),
                    ),
                    output,
                    title,
                )
                return@withContext Report(0, 0, doc.numberOfPages, 0f, 0, isImageOnly = true)
            }

            val bodySize = dominantSize(lines)
            val elements = mutableListOf<DocxWriter.Element>()
            var headings = 0
            var paragraphs = 0
            var lastPage = lines.first().page
            val buffer = StringBuilder()
            var bufferBold = false

            fun flush() {
                if (buffer.isBlank()) return
                elements += DocxWriter.Element.Paragraph(
                    listOf(DocxWriter.Run(buffer.toString().trim(), bold = bufferBold)),
                )
                paragraphs++
                buffer.setLength(0)
                bufferBold = false
            }

            lines.forEachIndexed { index, line ->
                if (line.page != lastPage) {
                    flush()
                    elements += DocxWriter.Element.PageBreak
                    lastPage = line.page
                }

                val style = headingStyle(line, bodySize)
                if (style != DocxWriter.Style.BODY) {
                    flush()
                    elements += DocxWriter.Element.Paragraph(
                        listOf(DocxWriter.Run(line.text, bold = true)),
                        style,
                    )
                    headings++
                } else {
                    // Join wrapped lines into one paragraph: a line that ends without
                    // sentence punctuation and is nearly full width is a wrap, not a
                    // paragraph break.
                    if (buffer.isNotEmpty()) buffer.append(' ')
                    buffer.append(line.text)
                    bufferBold = bufferBold || line.bold
                    val endsSentence = line.text.trimEnd().lastOrNull() in listOf('.', '!', '?', ':', ';')
                    val nextIsHeading = lines.getOrNull(index + 1)
                        ?.let { headingStyle(it, bodySize) != DocxWriter.Style.BODY } ?: true
                    if (endsSentence || nextIsHeading) flush()
                }
                if (index % 64 == 0) onProgress(0.5f + 0.4f * index / lines.size)
            }
            flush()

            DocxWriter.write(elements, output, title)
            onProgress(1f)

            Report(
                paragraphs = paragraphs,
                headings = headings,
                pages = doc.numberOfPages,
                bodySizePt = bodySize,
                confidence = confidence(lines, doc.numberOfPages),
                isImageOnly = false,
            )
        }
    }

    /** The most common rounded size, weighted by how much text is set in it. */
    private fun dominantSize(lines: List<Line>): Float {
        val weights = mutableMapOf<Int, Int>()
        lines.forEach { line ->
            val bucket = line.sizePt.toInt()
            if (bucket in 4..96) {
                weights[bucket] = (weights[bucket] ?: 0) + line.text.length
            }
        }
        return weights.maxByOrNull { it.value }?.key?.toFloat() ?: 11f
    }

    private fun headingStyle(line: Line, bodySize: Float): DocxWriter.Style {
        if (bodySize <= 0f) return DocxWriter.Style.BODY
        val ratio = line.sizePt / bodySize
        // A long line is prose whatever its size; headings are short.
        val short = line.text.length <= 120
        return when {
            !short -> DocxWriter.Style.BODY
            ratio >= 1.55f -> DocxWriter.Style.H1
            ratio >= 1.25f -> DocxWriter.Style.H2
            ratio >= 1.12f -> DocxWriter.Style.H3
            line.bold && abs(ratio - 1f) < 0.08f && line.text.length <= 70 -> DocxWriter.Style.H3
            else -> DocxWriter.Style.BODY
        }
    }

    /**
     * How much to trust the result. Text per page and size consistency both matter:
     * a page with three stray words is a failed extraction even though it produced
     * something.
     */
    private fun confidence(lines: List<Line>, pages: Int): Int {
        if (pages == 0) return 0
        val characters = lines.sumOf { it.text.length }
        val perPage = characters.toFloat() / pages
        val volumeScore = (perPage / 900f).coerceIn(0f, 1f)

        val sizes = lines.mapNotNull { it.sizePt.takeIf { s -> s > 0f } }
        val distinct = sizes.map { it.toInt() }.distinct().size
        // A handful of sizes is normal typography; forty means the extraction is
        // picking up fragments rather than lines.
        val structureScore = when {
            distinct <= 1 -> 0.6f
            distinct <= 8 -> 1f
            distinct <= 16 -> 0.75f
            else -> 0.45f
        }
        return ((volumeScore * 0.6f + structureScore * 0.4f) * 100).toInt().coerceIn(5, 99)
    }
}
