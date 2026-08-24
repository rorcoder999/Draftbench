package com.draftbench.tools.office

import com.draftbench.tools.texttopdf.Block
import com.draftbench.tools.texttopdf.CellAlign
import com.draftbench.tools.texttopdf.ParseNotes

/**
 * Delimited text, done properly.
 *
 * A split on commas handles about 80% of real CSV files and mangles the rest.
 * Quoted fields containing commas, escaped quotes and embedded newlines are all
 * normal in exported data, so this is a character-level parse rather than a split.
 */
object CsvParser {

    private const val MAX_ROWS = 2000
    private const val MAX_COLUMNS = 24

    data class Dialect(val delimiter: Char, val label: String)

    /**
     * Counts candidate delimiters outside quotes and picks the one with the most
     * consistent count per line. Frequency alone is fooled by prose containing
     * commas; consistency is what actually identifies a table.
     */
    fun detectDialect(text: String): Dialect {
        val candidates = listOf(',' to "comma", '\t' to "tab", ';' to "semicolon", '|' to "pipe")
        val lines = text.lineSequence().filter { it.isNotBlank() }.take(24).toList()
        if (lines.isEmpty()) return Dialect(',', "comma")

        var best = Dialect(',', "comma")
        var bestScore = -1.0

        candidates.forEach { (delimiter, label) ->
            val counts = lines.map { line -> countOutsideQuotes(line, delimiter) }
            val average = counts.average()
            if (average < 1.0) return@forEach
            val variance = counts.sumOf { (it - average) * (it - average) } / counts.size
            // Reward frequency, punish inconsistency.
            val score = average / (1.0 + variance)
            if (score > bestScore) {
                bestScore = score
                best = Dialect(delimiter, label)
            }
        }
        return best
    }

    private fun countOutsideQuotes(line: String, delimiter: Char): Int {
        var count = 0
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> i++
                ch == '"' -> inQuotes = !inQuotes
                ch == delimiter && !inQuotes -> count++
            }
            i++
        }
        return count
    }

    fun parse(text: String, notes: ParseNotes): List<Block> {
        val dialect = detectDialect(text)
        val rows = readRows(text, dialect.delimiter)
        if (rows.isEmpty()) error("There is no tabular data in this file")

        notes.preserve("${dialect.label}-separated, ${rows.size} rows")

        val trimmed = rows.take(MAX_ROWS)
        if (rows.size > MAX_ROWS) notes.drop("rows beyond $MAX_ROWS", 6)

        val width = trimmed.maxOf { it.size }.coerceAtMost(MAX_COLUMNS)
        if (trimmed.any { it.size > MAX_COLUMNS }) notes.drop("columns beyond $MAX_COLUMNS", 6)

        val padded = trimmed.map { row -> (0 until width).map { row.getOrNull(it).orEmpty() as CharSequence } }

        return listOf(
            Block.Table(
                header = padded.first(),
                rows = padded.drop(1),
                alignments = (0 until width).map { col ->
                    val body = padded.drop(1).mapNotNull { it.getOrNull(col)?.toString() }
                        .filter { it.isNotBlank() }
                    if (body.isNotEmpty() && body.all { isNumeric(it) }) CellAlign.RIGHT else CellAlign.LEFT
                },
            ),
        )
    }

    private fun isNumeric(value: String): Boolean {
        val cleaned = value.trim().removePrefix("-").removePrefix("+")
            .replace(",", "").removeSuffix("%").removePrefix("$").removePrefix("£").removePrefix("€").trim()
        return cleaned.isNotEmpty() && cleaned.toDoubleOrNull() != null
    }

    /** RFC 4180 with the usual real-world tolerances. */
    fun readRows(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0

        fun endField() {
            row.add(field.toString())
            field.setLength(0)
        }

        fun endRow() {
            endField()
            if (row.any { it.isNotBlank() }) rows.add(row)
            row = mutableListOf()
        }

        while (i < text.length) {
            val ch = text[i]
            when {
                inQuotes && ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                    field.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == delimiter && !inQuotes -> endField()
                (ch == '\n' || ch == '\r') && !inQuotes -> {
                    // Treat CRLF as one break, not two.
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    endRow()
                }
                else -> field.append(ch)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}
