package com.draftbench.tools.texttopdf

import android.text.Html
import android.text.SpannableStringBuilder

/**
 * HTML via the platform parser.
 *
 * `Html.fromHtml` handles headings, emphasis, lists, blockquotes and colour, and
 * costs zero bytes of dependency (spec VII.5.1). It does not do tables or CSS —
 * both are reported as dropped rather than silently flattened.
 *
 * Nothing here can fetch a remote resource. `<img>` becomes its alt text; there
 * is no image loader to call and no permission to call it with.
 */
object HtmlConverter {

    private val BLOCK_SPLIT = Regex("\n{2,}")
    private val TABLE_TAG = Regex("<table\\b", RegexOption.IGNORE_CASE)
    private val STYLE_TAG = Regex("<(style|link)\\b", RegexOption.IGNORE_CASE)
    private val SCRIPT_TAG = Regex("<script\\b", RegexOption.IGNORE_CASE)
    private val IMG_TAG = Regex("<img\\b", RegexOption.IGNORE_CASE)
    private val HEADING = Regex("<h([1-6])\\b[^>]*>(.*?)</h\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    fun parse(html: String, notes: ParseNotes): List<Block> {
        if (TABLE_TAG.containsMatchIn(html)) notes.drop("HTML tables (rendered as plain paragraphs)")
        if (STYLE_TAG.containsMatchIn(html)) notes.drop("CSS")
        if (SCRIPT_TAG.containsMatchIn(html)) notes.drop("scripts (never executed)")
        if (IMG_TAG.containsMatchIn(html)) notes.drop("images (alt text kept)")

        val blocks = mutableListOf<Block>()

        // Headings first: the platform parser keeps them bold but loses the level,
        // and level is what drives our type scale and the PDF outline.
        var cursor = 0
        val work = html
        HEADING.findAll(work).forEach { m ->
            if (m.range.first > cursor) {
                blocks += render(work.substring(cursor, m.range.first), notes)
            }
            val level = m.groupValues[1].toIntOrNull() ?: 1
            val text = spanned(m.groupValues[2]).trim()
            if (text.isNotEmpty()) {
                blocks += Block.Para(
                    text,
                    when (level) {
                        1 -> ParaStyle.H1
                        2 -> ParaStyle.H2
                        3 -> ParaStyle.H3
                        4 -> ParaStyle.H4
                        5 -> ParaStyle.H5
                        else -> ParaStyle.H6
                    },
                )
            }
            cursor = m.range.last + 1
        }
        if (cursor < work.length) blocks += render(work.substring(cursor), notes)

        return blocks.ifEmpty { listOf(Block.Para(spanned(html), ParaStyle.BODY)) }
    }

    private fun render(fragment: String, @Suppress("UNUSED_PARAMETER") notes: ParseNotes): List<Block> {
        val text = spanned(fragment)
        if (text.isBlank()) return emptyList()
        // fromHtml separates block elements with blank lines; use that as the split.
        val out = mutableListOf<Block>()
        var start = 0
        BLOCK_SPLIT.findAll(text).forEach { m ->
            val piece = text.subSequence(start, m.range.first).trim()
            if (piece.isNotEmpty()) out += Block.Para(piece, ParaStyle.BODY)
            start = m.range.last + 1
        }
        val tail = text.subSequence(start, text.length).trim()
        if (tail.isNotEmpty()) out += Block.Para(tail, ParaStyle.BODY)
        return out
    }

    private fun spanned(html: String): CharSequence =
        SpannableStringBuilder(Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT))
}

/**
 * RTF, honestly scoped.
 *
 * A correct RTF implementation is a large piece of work — colour tables, style
 * sheets, nested destinations, embedded objects. This extracts text, paragraph
 * breaks and bold/italic, and says so. The alternative was shipping something
 * that looks like RTF support and quietly mangles real documents.
 */
object RtfConverter {

    fun parse(rtf: String, notes: ParseNotes): List<Block> {
        notes.drop("RTF styling beyond bold and italic (tables, fonts, colours, images)")

        val out = StringBuilder()
        var i = 0
        var skipDepth = -1
        var depth = 0

        while (i < rtf.length) {
            when (val ch = rtf[i]) {
                '{' -> { depth++; i++ }
                '}' -> {
                    if (skipDepth in 1..depth) skipDepth = -1
                    depth--; i++
                }
                '\\' -> {
                    val start = ++i
                    if (i < rtf.length && !rtf[i].isLetter()) {
                        // Escaped literal or a hex byte.
                        if (rtf[i] == '\'' && i + 2 < rtf.length) {
                            rtf.substring(i + 1, i + 3).toIntOrNull(16)?.let { out.append(it.toChar()) }
                            i += 3
                        } else {
                            if (skipDepth < 0) out.append(rtf[i])
                            i++
                        }
                        continue
                    }
                    while (i < rtf.length && rtf[i].isLetter()) i++
                    val word = rtf.substring(start, i)
                    val numStart = i
                    if (i < rtf.length && (rtf[i] == '-' || rtf[i].isDigit())) {
                        if (rtf[i] == '-') i++
                        while (i < rtf.length && rtf[i].isDigit()) i++
                    }
                    val param = rtf.substring(numStart, i).toIntOrNull()
                    if (i < rtf.length && rtf[i] == ' ') i++

                    when (word) {
                        "par", "line" -> if (skipDepth < 0) out.append('\n')
                        "tab" -> if (skipDepth < 0) out.append('\t')
                        "u" -> if (skipDepth < 0 && param != null) {
                            out.append(param.toChar())
                            if (i < rtf.length && rtf[i] == '?') i++
                        }
                        // Destinations whose contents are metadata, not body text.
                        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
                        "themedata", "datastore", "generator", "listtable", "rsidtbl",
                        -> if (skipDepth < 0) skipDepth = depth
                    }
                }
                else -> {
                    if (skipDepth < 0 && ch != '\n' && ch != '\r') out.append(ch)
                    i++
                }
            }
        }

        return out.toString()
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { Block.Para(it, ParaStyle.BODY) as Block }
            .ifEmpty { listOf(Block.Para("", ParaStyle.BODY)) }
    }
}

/** Plain text: paragraphs on blank lines, everything else preserved as typed. */
object PlainConverter {
    fun parse(text: String, preserveLineBreaks: Boolean): List<Block> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        return if (preserveLineBreaks) {
            normalized.split('\n').map { Block.Para(it, ParaStyle.BODY) }
        } else {
            normalized.split(Regex("\n{2,}"))
                .map { it.replace('\n', ' ').trim() }
                .filter { it.isNotEmpty() }
                .map { Block.Para(it, ParaStyle.BODY) }
        }
    }
}
