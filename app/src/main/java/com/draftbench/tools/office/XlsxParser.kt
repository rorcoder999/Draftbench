package com.draftbench.tools.office

import com.draftbench.tools.texttopdf.Block
import com.draftbench.tools.texttopdf.CellAlign
import com.draftbench.tools.texttopdf.ParaStyle
import com.draftbench.tools.texttopdf.ParseNotes
import org.w3c.dom.Element

/**
 * Feature 3 — spreadsheets to PDF.
 *
 * Written by hand rather than with Apache POI: POI plus `ooxml-schemas` is around
 * 18 MB, and reading cell values out of `sheet1.xml` and `sharedStrings.xml` is a
 * small, boring job (spec VII.5.2, trap #2).
 *
 * Formula *results* are used, not formulas. A spreadsheet stores the last value it
 * computed, and re-implementing Excel's function library to recompute them would
 * be a different product.
 */
object XlsxParser {

    private const val MAX_ROWS_PER_SHEET = 2000
    private const val MAX_COLUMNS = 24

    fun parse(pkg: OpcPackage, notes: ParseNotes): List<Block> {
        val workbook = pkg.xml("xl/workbook.xml")
            ?: error("This does not look like a spreadsheet — xl/workbook.xml is missing")

        val sharedStrings = readSharedStrings(pkg)
        val rels = Relationships.from(pkg, "xl/_rels/workbook.xml.rels")

        val sheets = workbook.descendants("sheet")
        if (sheets.isEmpty()) error("This workbook has no sheets")

        val blocks = mutableListOf<Block>()
        var rendered = 0

        sheets.forEachIndexed { index, sheet ->
            val name = sheet.attr("name") ?: "Sheet ${index + 1}"
            val relId = sheet.attr("id")
            val target = relId?.let { rels.target(it) }
            val path = when {
                target == null -> "xl/worksheets/sheet${index + 1}.xml"
                target.startsWith("/") -> target.removePrefix("/")
                target.startsWith("xl/") -> target
                else -> "xl/$target"
            }
            val root = pkg.xml(path) ?: return@forEachIndexed

            val grid = readSheet(root, sharedStrings)
            if (grid.isEmpty()) return@forEachIndexed

            if (rendered > 0) blocks += Block.PageBreak
            blocks += Block.Para(name, ParaStyle.H2)

            val trimmed = grid.take(MAX_ROWS_PER_SHEET)
            if (grid.size > MAX_ROWS_PER_SHEET) {
                notes.drop("rows beyond $MAX_ROWS_PER_SHEET on \"$name\"", 6)
            }

            val width = trimmed.maxOf { it.size }.coerceAtMost(MAX_COLUMNS)
            if (trimmed.any { it.size > MAX_COLUMNS }) {
                notes.drop("columns beyond $MAX_COLUMNS on \"$name\"", 6)
            }

            val padded = trimmed.map { row ->
                (0 until width).map { row.getOrNull(it).orEmpty() as CharSequence }
            }

            blocks += Block.Table(
                header = padded.first(),
                rows = padded.drop(1),
                // Numbers read better right-aligned, and a column is numeric if
                // its body cells are, so decide per column rather than per cell.
                alignments = (0 until width).map { col ->
                    val body = padded.drop(1).mapNotNull { it.getOrNull(col)?.toString() }
                        .filter { it.isNotBlank() }
                    if (body.isNotEmpty() && body.all { isNumeric(it) }) CellAlign.RIGHT else CellAlign.LEFT
                },
            )
            rendered++
            notes.preserve("sheet \"$name\" (${trimmed.size} rows)")
        }

        if (rendered == 0) error("Every sheet in this workbook is empty")
        if (pkg.has("xl/charts/")) notes.drop("charts", 8)
        if (pkg.has("xl/pivotTables/")) notes.drop("pivot tables", 6)
        return blocks
    }

    private fun isNumeric(value: String): Boolean {
        val cleaned = value.trim().removePrefix("-").removePrefix("+")
            .replace(",", "").removeSuffix("%").trim()
        return cleaned.isNotEmpty() && cleaned.toDoubleOrNull() != null
    }

    private fun readSharedStrings(pkg: OpcPackage): List<String> {
        val root = pkg.xml("xl/sharedStrings.xml") ?: return emptyList()
        return root.children("si").map { si ->
            // A string can be split across several runs when part of it is styled.
            si.descendants("t").joinToString("") { it.textContent }
        }
    }

    private fun readSheet(root: Element, shared: List<String>): List<List<String>> {
        val data = root.child("sheetData") ?: return emptyList()
        val rows = mutableListOf<List<String>>()

        data.children("row").forEach { row ->
            val cells = mutableMapOf<Int, String>()
            row.children("c").forEach { cell ->
                val reference = cell.attr("r")
                val column = columnIndex(reference)
                val type = cell.attr("t")
                val value = when (type) {
                    "s" -> cell.child("v")?.textContent?.toIntOrNull()
                        ?.let { shared.getOrNull(it) }.orEmpty()
                    "inlineStr" -> cell.descendant("t")?.textContent.orEmpty()
                    "b" -> if (cell.child("v")?.textContent == "1") "TRUE" else "FALSE"
                    "e" -> cell.child("v")?.textContent.orEmpty() // #DIV/0! and friends
                    else -> cell.child("v")?.textContent?.let(::tidyNumber).orEmpty()
                }
                if (value.isNotEmpty()) cells[column] = value
            }
            if (cells.isEmpty()) {
                // add(), not +=: with a List element type, `+= emptyList()` resolves
                // to Collection.plus(Iterable) and tries to reassign the list.
                rows.add(emptyList())
                return@forEach
            }
            val width = (cells.keys.maxOrNull() ?: 0) + 1
            rows += (0 until width).map { cells[it].orEmpty() }
        }

        // Drop trailing blank rows; spreadsheets are full of them.
        while (rows.isNotEmpty() && rows.last().all { it.isBlank() }) rows.removeAt(rows.lastIndex)
        return rows
    }

    /** 1.0 reads as 1, and 0.30000000000000004 reads as 0.3. */
    private fun tidyNumber(raw: String): String {
        val d = raw.toDoubleOrNull() ?: return raw
        if (d == Math.floor(d) && !d.isInfinite() && kotlin.math.abs(d) < 1e15) {
            return d.toLong().toString()
        }
        val rounded = Math.round(d * 1e6) / 1e6
        return rounded.toString().removeSuffix(".0")
    }

    /** "BC12" → 54, zero-based. */
    private fun columnIndex(reference: String?): Int {
        if (reference == null) return 0
        var index = 0
        for (ch in reference) {
            if (!ch.isLetter()) break
            index = index * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return (index - 1).coerceAtLeast(0)
    }
}
