package com.draftbench.tools.pdf

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Feature 17 — PDF Comparison.
 *
 * Compares the text of two documents rather than their pixels. Two PDFs printed
 * from the same source by different producers differ in almost every byte and in
 * plenty of pixels while saying exactly the same thing; what people want to know
 * is whether the *words* changed.
 *
 * Reading the PDFs and diffing them are kept apart on purpose: [diff] takes two
 * lists of lines and touches no Android or PDFBox type, so the comparison logic
 * is testable on the JVM without a device or a fixture PDF.
 */
object PdfDiff {

    enum class Kind { SAME, ADDED, REMOVED }

    data class Line(val kind: Kind, val text: String, val page: Int)

    /** A line of text as extracted, with the page it was found on. */
    data class TextLine(val page: Int, val text: String)

    data class Report(
        val added: Int,
        val removed: Int,
        val unchanged: Int,
        val leftPages: Int,
        val rightPages: Int,
        val changes: List<Line>,
        val leftHasText: Boolean,
        val rightHasText: Boolean,
    ) {
        val identical: Boolean get() = added == 0 && removed == 0
        val changeRatio: Float
            get() {
                val total = added + removed + unchanged
                return if (total == 0) 0f else (added + removed).toFloat() / total
            }
    }

    private const val MAX_LINES = 4000

    /** Beyond this the list stops growing; the counts above it stay exact. */
    private const val MAX_LISTED_CHANGES = 400

    suspend fun compare(
        context: Context,
        left: Uri,
        right: Uri,
        ignoreWhitespace: Boolean,
        ignoreCase: Boolean,
    ): Report = withContext(Dispatchers.IO) {
        val leftLines = extract(context, left)
        val rightLines = extract(context, right)
        diff(
            left = leftLines,
            right = rightLines,
            ignoreWhitespace = ignoreWhitespace,
            ignoreCase = ignoreCase,
            leftPages = pageCount(context, left),
            rightPages = pageCount(context, right),
        )
    }

    /**
     * The comparison itself. Pure: same input, same report, no I/O.
     *
     * Page counts are passed in rather than derived from the lines, because a page
     * that contains no extractable text still counts as a page — that difference is
     * exactly what tells a user their scan has no text layer.
     */
    fun diff(
        left: List<TextLine>,
        right: List<TextLine>,
        ignoreWhitespace: Boolean = false,
        ignoreCase: Boolean = false,
        leftPages: Int = 0,
        rightPages: Int = 0,
    ): Report {
        fun normalise(text: String): String {
            var value = text
            if (ignoreWhitespace) value = value.replace(Regex("\\s+"), " ").trim()
            if (ignoreCase) value = value.lowercase()
            return value
        }

        val a = left.map { normalise(it.text) }
        val b = right.map { normalise(it.text) }

        val changes = mutableListOf<Line>()
        var added = 0
        var removed = 0
        var unchanged = 0

        // Longest common subsequence over lines. O(n·m) in a table of shorts, which
        // is why the line count is capped — a 500-page pair would otherwise ask for
        // hundreds of megabytes. At MAX_LINES the table is ~32 MB, which the target
        // device can hold; an IntArray here would be 64 MB and is not worth it,
        // since no run length can exceed MAX_LINES and so never overflows a short.
        val lcs = longestCommonSubsequence(a, b)

        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            when {
                i < a.size && j < b.size && a[i] == b[j] -> {
                    unchanged++
                    i++
                    j++
                }
                j < b.size && (i >= a.size || lcs[i][j + 1] >= lcs[i + 1][j]) -> {
                    added++
                    if (changes.size < MAX_LISTED_CHANGES) {
                        changes += Line(Kind.ADDED, right[j].text, right[j].page)
                    }
                    j++
                }
                i < a.size -> {
                    removed++
                    if (changes.size < MAX_LISTED_CHANGES) {
                        changes += Line(Kind.REMOVED, left[i].text, left[i].page)
                    }
                    i++
                }
                else -> break
            }
        }

        return Report(
            added = added,
            removed = removed,
            unchanged = unchanged,
            leftPages = leftPages,
            rightPages = rightPages,
            changes = changes,
            leftHasText = left.isNotEmpty(),
            rightHasText = right.isNotEmpty(),
        )
    }

    /** Standard LCS table; `lcs[i][j]` is the match length of the suffixes from i, j. */
    private fun longestCommonSubsequence(a: List<String>, b: List<String>): Array<ShortArray> {
        val table = Array(a.size + 1) { ShortArray(b.size + 1) }
        for (i in a.indices.reversed()) {
            for (j in b.indices.reversed()) {
                table[i][j] = if (a[i] == b[j]) {
                    (table[i + 1][j + 1].toInt() + 1).toShort()
                } else {
                    val skipLeft = table[i + 1][j].toInt()
                    val skipRight = table[i][j + 1].toInt()
                    (if (skipLeft >= skipRight) skipLeft else skipRight).toShort()
                }
            }
        }
        return table
    }

    /** Returns the text lines of the document, skipping blanks. */
    private fun extract(context: Context, uri: Uri): List<TextLine> {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read that file")

        return PDDocument.load(bytes).use { doc ->
            val out = mutableListOf<TextLine>()
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            for (page in 1..doc.numberOfPages) {
                if (out.size >= MAX_LINES) break
                stripper.startPage = page
                stripper.endPage = page
                val text = runCatching { stripper.getText(doc) }.getOrDefault("")
                text.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { if (out.size < MAX_LINES) out += TextLine(page, it) }
            }
            out
        }
    }

    private fun pageCount(context: Context, uri: Uri): Int = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            PDDocument.load(stream).use { it.numberOfPages }
        } ?: 0
    }.getOrDefault(0)
}
