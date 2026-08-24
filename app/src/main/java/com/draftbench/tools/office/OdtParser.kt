package com.draftbench.tools.office

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import com.draftbench.tools.texttopdf.Block
import com.draftbench.tools.texttopdf.CellAlign
import com.draftbench.tools.texttopdf.ParaStyle
import com.draftbench.tools.texttopdf.ParseNotes
import org.w3c.dom.Element

/**
 * OpenDocument Text.
 *
 * ODF is a friendlier format than OOXML for this purpose: heading level is an
 * attribute on the element rather than something to be inferred from a style
 * table, so `text:h outline-level="2"` needs no resolution at all.
 */
object OdtParser {

    fun parse(pkg: OpcPackage, notes: ParseNotes): List<Block> {
        val root = pkg.xml("content.xml")
            ?: error("This does not look like an ODF document — content.xml is missing")

        val body = root.descendant("body") ?: error("The document body is missing")
        val textRoot = body.child("text") ?: body

        val styles = OdfStyles.from(pkg)
        reportUnsupported(pkg, root, notes)

        val blocks = mutableListOf<Block>()
        var listDepth = 0
        var listCounter = 0

        fun walk(container: Element) {
            container.childElements().forEach { node ->
                when (node.localName) {
                    "h" -> {
                        val level = node.attr("outline-level")?.toIntOrNull() ?: 1
                        blocks += Block.Para(inline(node, styles), headingFor(level))
                    }

                    "p" -> {
                        val styleName = node.attr("style-name")
                        val style = when {
                            styles.isQuote(styleName) -> ParaStyle.QUOTE
                            styles.isMono(styleName) -> ParaStyle.CODE
                            else -> ParaStyle.BODY
                        }
                        blocks += Block.Para(inline(node, styles), style)
                    }

                    "list" -> {
                        listDepth++
                        val ordered = styles.isOrdered(node.attr("style-name"))
                        if (listDepth == 1) listCounter = 0
                        node.children("list-item").forEach { item ->
                            listCounter++
                            val text = SpannableStringBuilder()
                            val marker = if (ordered) "$listCounter.  " else "•  "
                            text.append(marker)
                            item.children("p").forEachIndexed { i, p ->
                                if (i > 0) text.append(' ')
                                text.append(inline(p, styles))
                            }
                            blocks += Block.Para(
                                text = text,
                                style = if (ordered) ParaStyle.NUMBERED else ParaStyle.BULLET,
                                indentPt = (listDepth - 1) * 14f,
                                hangingPt = 16f,
                            )
                            // Nested lists inside this item.
                            item.children("list").forEach { walk(item) }
                        }
                        listDepth--
                    }

                    "table" -> blocks += odfTable(node, styles, notes)

                    "section" -> walk(node)

                    else -> Unit
                }
            }
        }

        walk(textRoot)
        notes.preserve("${blocks.count { it is Block.Para }} paragraphs")
        return blocks
    }

    private fun headingFor(level: Int) = when (level) {
        1 -> ParaStyle.H1
        2 -> ParaStyle.H2
        3 -> ParaStyle.H3
        4 -> ParaStyle.H4
        5 -> ParaStyle.H5
        else -> ParaStyle.H6
    }

    /**
     * ODF encodes runs as `text:span` with a style name, and repeated spaces as
     * `text:s`. Reading textContent alone loses both.
     */
    private fun inline(container: Element, styles: OdfStyles): CharSequence {
        val sb = SpannableStringBuilder()

        fun walk(element: Element) {
            element.childNodes.let { kids ->
                for (i in 0 until kids.length) {
                    val node = kids.item(i)
                    when {
                        node.nodeType == org.w3c.dom.Node.TEXT_NODE -> sb.append(node.nodeValue)
                        node.nodeType == org.w3c.dom.Node.ELEMENT_NODE -> {
                            val child = node as Element
                            when (child.localName) {
                                "s" -> {
                                    val count = child.attr("c")?.toIntOrNull() ?: 1
                                    sb.append(" ".repeat(count.coerceIn(1, 80)))
                                }
                                "tab" -> sb.append('\t')
                                "line-break" -> sb.append('\n')
                                "span" -> {
                                    val start = sb.length
                                    walk(child)
                                    val name = child.attr("style-name")
                                    if (styles.isBold(name) && styles.isItalic(name)) {
                                        sb.setSpan(
                                            StyleSpan(Typeface.BOLD_ITALIC), start, sb.length,
                                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                                        )
                                    } else if (styles.isBold(name)) {
                                        sb.setSpan(
                                            StyleSpan(Typeface.BOLD), start, sb.length,
                                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                                        )
                                    } else if (styles.isItalic(name)) {
                                        sb.setSpan(
                                            StyleSpan(Typeface.ITALIC), start, sb.length,
                                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                                        )
                                    }
                                    if (styles.isUnderline(name)) {
                                        sb.setSpan(
                                            UnderlineSpan(), start, sb.length,
                                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                                        )
                                    }
                                }
                                "a" -> {
                                    val start = sb.length
                                    walk(child)
                                    sb.setSpan(
                                        UnderlineSpan(), start, sb.length,
                                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                                    )
                                }
                                else -> walk(child)
                            }
                        }
                    }
                }
            }
        }
        walk(container)
        return sb
    }

    private fun odfTable(table: Element, styles: OdfStyles, notes: ParseNotes): Block.Table {
        val rows = table.children("table-row")
        val parsed = rows.map { row ->
            row.children("table-cell").map { cell ->
                val text = SpannableStringBuilder()
                cell.children("p").forEachIndexed { i, p ->
                    if (i > 0) text.append('\n')
                    text.append(inline(p, styles))
                }
                text as CharSequence
            }
        }
        if (parsed.isEmpty()) return Block.Table(emptyList(), emptyList(), emptyList())
        notes.preserve("${rows.size}-row table")
        val header = parsed.first()
        return Block.Table(header, parsed.drop(1), List(header.size) { CellAlign.LEFT })
    }

    private fun reportUnsupported(pkg: OpcPackage, root: Element, notes: ParseNotes) {
        if (root.descendants("frame").any { it.descendant("image") != null }) {
            notes.drop("images in frames", 5)
        }
        if (root.descendants("note").isNotEmpty()) notes.drop("footnotes", 5)
        if (pkg.has("Pictures/")) notes.approximate("embedded pictures (not placed)", 4)
        if (root.descendants("object").isNotEmpty()) notes.drop("embedded objects", 6)
    }
}

/** Automatic and named ODF styles, flattened to the handful of flags we use. */
class OdfStyles(
    private val bold: Set<String>,
    private val italic: Set<String>,
    private val underline: Set<String>,
    private val mono: Set<String>,
    private val quote: Set<String>,
    private val ordered: Set<String>,
) {
    fun isBold(name: String?) = name != null && name in bold
    fun isItalic(name: String?) = name != null && name in italic
    fun isUnderline(name: String?) = name != null && name in underline
    fun isMono(name: String?) = name != null && name in mono
    fun isQuote(name: String?) = name != null && (name in quote || name.contains("Quote", true))
    fun isOrdered(name: String?) = name != null && name in ordered

    companion object {
        fun from(pkg: OpcPackage): OdfStyles {
            val bold = mutableSetOf<String>()
            val italic = mutableSetOf<String>()
            val underline = mutableSetOf<String>()
            val mono = mutableSetOf<String>()
            val quote = mutableSetOf<String>()
            val ordered = mutableSetOf<String>()

            listOf("content.xml", "styles.xml").forEach { partName ->
                val root = pkg.xml(partName) ?: return@forEach
                root.descendants("style").forEach { style ->
                    val name = style.attr("name") ?: return@forEach
                    val text = style.child("text-properties")
                    if (text?.attr("font-weight")?.startsWith("bold") == true) bold += name
                    if (text?.attr("font-style") == "italic") italic += name
                    val u = text?.attr("text-underline-style")
                    if (u != null && u != "none") underline += name
                    val family = text?.attr("font-name") ?: text?.attr("font-family")
                    if (family != null && listOf("mono", "courier", "consol").any {
                            family.lowercase().contains(it)
                        }
                    ) mono += name
                    if (style.attr("parent-style-name")?.contains("Quote", true) == true) quote += name
                }
                root.descendants("list-style").forEach { listStyle ->
                    val name = listStyle.attr("name") ?: return@forEach
                    if (listStyle.child("list-level-style-number") != null ||
                        listStyle.descendant("list-level-style-number") != null
                    ) ordered += name
                }
            }
            return OdfStyles(bold, italic, underline, mono, quote, ordered)
        }
    }
}
