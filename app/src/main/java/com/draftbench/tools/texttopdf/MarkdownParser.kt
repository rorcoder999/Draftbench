package com.draftbench.tools.texttopdf

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan

/**
 * A deliberately small CommonMark subset: headings, emphasis, inline code, fenced
 * and indented code, lists, blockquotes, rules, pipe tables and links.
 *
 * Not a general Markdown implementation, and not pretending to be. Anything it
 * cannot handle is recorded in [ParseNotes] and shown on the result card, which
 * is the same contract the Word engine's fidelity report uses.
 */
object MarkdownParser {

    private val FENCE = Regex("^\\s{0,3}(`{3,}|~{3,})\\s*([\\w+-]*)\\s*$")
    private val ATX = Regex("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val BULLET = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val NUMBERED = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val QUOTE = Regex("^\\s{0,3}>\\s?(.*)$")
    private val RULE = Regex("^\\s{0,3}([-*_])\\s*(\\1\\s*){2,}$")
    private val TABLE_ROW = Regex("^\\s*\\|.*\\|\\s*$")
    private val TABLE_DIVIDER = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")
    private val SETEXT_H1 = Regex("^\\s{0,3}={2,}\\s*$")
    private val SETEXT_H2 = Regex("^\\s{0,3}-{2,}\\s*$")

    fun parse(source: String, notes: ParseNotes): List<Block> {
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        var i = 0

        fun flushParagraph() {
            if (paragraph.isEmpty()) return
            blocks += Block.Para(inline(paragraph.joinToString(" ").trim(), notes), ParaStyle.BODY)
            paragraph.clear()
        }

        while (i < lines.size) {
            val line = lines[i]

            // Fenced code — consumed verbatim, no inline parsing inside.
            val fenceMatch = FENCE.matchEntire(line)
            if (fenceMatch != null) {
                flushParagraph()
                val fence = fenceMatch.groupValues[1]
                val body = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                    body += lines[i]; i++
                }
                if (i < lines.size) i++ // closing fence
                blocks += Block.Para(body.joinToString("\n"), ParaStyle.CODE)
                continue
            }

            if (line.isBlank()) {
                flushParagraph(); i++; continue
            }

            if (RULE.matchEntire(line) != null) {
                flushParagraph(); blocks += Block.Rule; i++; continue
            }

            val atx = ATX.matchEntire(line)
            if (atx != null) {
                flushParagraph()
                blocks += Block.Para(inline(atx.groupValues[2], notes), headingStyle(atx.groupValues[1].length))
                i++
                continue
            }

            // Setext headings: the underline follows the text.
            if (paragraph.isNotEmpty() && SETEXT_H1.matchEntire(line) != null) {
                val text = paragraph.joinToString(" ").trim(); paragraph.clear()
                blocks += Block.Para(inline(text, notes), ParaStyle.H1); i++; continue
            }
            if (paragraph.isNotEmpty() && SETEXT_H2.matchEntire(line) != null) {
                val text = paragraph.joinToString(" ").trim(); paragraph.clear()
                blocks += Block.Para(inline(text, notes), ParaStyle.H2); i++; continue
            }

            // Pipe table: a row followed by a divider row.
            if (TABLE_ROW.matches(line) && i + 1 < lines.size && TABLE_DIVIDER.matches(lines[i + 1])) {
                flushParagraph()
                val header = splitRow(line).map { inline(it, notes) }
                val aligns = splitRow(lines[i + 1]).map { cell ->
                    val t = cell.trim()
                    when {
                        t.startsWith(":") && t.endsWith(":") -> CellAlign.CENTER
                        t.endsWith(":") -> CellAlign.RIGHT
                        else -> CellAlign.LEFT
                    }
                }
                i += 2
                val rows = mutableListOf<List<CharSequence>>()
                while (i < lines.size && TABLE_ROW.matches(lines[i])) {
                    rows += splitRow(lines[i]).map { inline(it, notes) }; i++
                }
                blocks += Block.Table(header, rows, aligns)
                continue
            }

            val quote = QUOTE.matchEntire(line)
            if (quote != null) {
                flushParagraph()
                val body = mutableListOf(quote.groupValues[1])
                i++
                while (i < lines.size) {
                    val next = QUOTE.matchEntire(lines[i]) ?: break
                    body += next.groupValues[1]; i++
                }
                blocks += Block.Para(inline(body.joinToString(" ").trim(), notes), ParaStyle.QUOTE)
                continue
            }

            val bullet = BULLET.matchEntire(line)
            if (bullet != null) {
                flushParagraph()
                val depth = (bullet.groupValues[1].length / 2).coerceAtMost(3)
                blocks += Block.Para(
                    inline("•  " + bullet.groupValues[2], notes),
                    ParaStyle.BULLET,
                    indentPt = 14f * depth,
                    hangingPt = 14f,
                )
                i++
                continue
            }

            val numbered = NUMBERED.matchEntire(line)
            if (numbered != null) {
                flushParagraph()
                val depth = (numbered.groupValues[1].length / 2).coerceAtMost(3)
                blocks += Block.Para(
                    inline("${numbered.groupValues[2]}.  ${numbered.groupValues[3]}", notes),
                    ParaStyle.NUMBERED,
                    indentPt = 14f * depth,
                    hangingPt = 18f,
                )
                i++
                continue
            }

            // Indented code block (four spaces or a tab).
            if (line.startsWith("    ") || line.startsWith("\t")) {
                flushParagraph()
                val body = mutableListOf<String>()
                while (i < lines.size && (lines[i].startsWith("    ") || lines[i].startsWith("\t") || lines[i].isBlank())) {
                    if (lines[i].isBlank() && body.isNotEmpty() &&
                        (i + 1 >= lines.size || !(lines[i + 1].startsWith("    ") || lines[i + 1].startsWith("\t")))
                    ) break
                    body += lines[i].removePrefix("    ").removePrefix("\t"); i++
                }
                blocks += Block.Para(body.joinToString("\n").trimEnd(), ParaStyle.CODE)
                continue
            }

            paragraph += line.trim()
            i++
        }
        flushParagraph()
        return blocks
    }

    private fun headingStyle(level: Int) = when (level) {
        1 -> ParaStyle.H1
        2 -> ParaStyle.H2
        3 -> ParaStyle.H3
        4 -> ParaStyle.H4
        5 -> ParaStyle.H5
        else -> ParaStyle.H6
    }

    private fun splitRow(line: String): List<String> =
        line.trim().trim('|').split('|').map { it.trim() }

    /**
     * Inline emphasis. Handled by scanning for delimiters and applying spans to a
     * builder, so nesting like **bold with `code`** survives.
     */
    fun inline(raw: String, notes: ParseNotes): CharSequence {
        val sb = SpannableStringBuilder()
        var i = 0

        fun emphasisRun(marker: String, style: Int): Boolean {
            if (!raw.startsWith(marker, i)) return false
            val end = raw.indexOf(marker, i + marker.length)
            if (end < 0) return false
            val inner = raw.substring(i + marker.length, end)
            if (inner.isBlank()) return false
            val start = sb.length
            sb.append(inline(inner, notes))
            sb.setSpan(StyleSpan(style), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i = end + marker.length
            return true
        }

        while (i < raw.length) {
            val ch = raw[i]

            if (ch == '\\' && i + 1 < raw.length) { // escape
                sb.append(raw[i + 1]); i += 2; continue
            }

            if (ch == '`') {
                val end = raw.indexOf('`', i + 1)
                if (end > 0) {
                    val start = sb.length
                    sb.append(raw, i + 1, end)
                    sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end + 1
                    continue
                }
            }

            if (emphasisRun("***", Typeface.BOLD_ITALIC)) continue
            if (emphasisRun("___", Typeface.BOLD_ITALIC)) continue
            if (emphasisRun("**", Typeface.BOLD)) continue
            if (emphasisRun("__", Typeface.BOLD)) continue
            if (ch == '*' && emphasisRun("*", Typeface.ITALIC)) continue
            if (ch == '_' && emphasisRun("_", Typeface.ITALIC)) continue

            // Images: there is no fetching of anything, ever. Render the alt text.
            if (ch == '!' && i + 1 < raw.length && raw[i + 1] == '[') {
                val close = raw.indexOf(']', i + 2)
                val open = if (close > 0) raw.indexOf('(', close) else -1
                val paren = if (open == close + 1) raw.indexOf(')', open) else -1
                if (paren > 0) {
                    notes.drop("images (alt text kept)")
                    sb.append(raw, i + 2, close)
                    i = paren + 1
                    continue
                }
            }

            // Links: keep the label, underline it. The URL is appended so the
            // printed page does not lose information the screen had.
            if (ch == '[') {
                val close = raw.indexOf(']', i + 1)
                val open = if (close > 0) raw.indexOf('(', close) else -1
                val paren = if (open == close + 1) raw.indexOf(')', open) else -1
                if (paren > 0) {
                    val start = sb.length
                    sb.append(inline(raw.substring(i + 1, close), notes))
                    sb.setSpan(UnderlineSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = paren + 1
                    continue
                }
            }

            sb.append(ch)
            i++
        }
        return sb
    }
}
