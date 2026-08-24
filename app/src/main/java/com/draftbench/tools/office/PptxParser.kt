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
 * Feature 4 — PowerPoint → PDF.
 *
 * Slides become pages of structured text rather than pictures of slides. That is a
 * deliberate trade: a rasterised slide looks right and is useless — unsearchable,
 * uncopyable, and large. This produces a readable document of the deck's content,
 * and says so rather than pretending to be pixel-perfect.
 */
object PptxParser {

    private const val EMU_PER_POINT = 12700f

    data class Options(val includeNotes: Boolean = false)

    fun parse(pkg: OpcPackage, notes: ParseNotes, options: Options = Options()): List<Block> {
        val slidePaths = pkg.namesUnder("ppt/slides/slide")
            .filter { it.endsWith(".xml") }
            .sortedBy { path ->
                // slide2 must come before slide10.
                path.substringAfterLast("slide").removeSuffix(".xml").toIntOrNull() ?: Int.MAX_VALUE
            }
        if (slidePaths.isEmpty()) error("This does not look like a presentation — no slides found")

        val blocks = mutableListOf<Block>()
        reportUnsupported(pkg, notes)

        slidePaths.forEachIndexed { index, path ->
            val slide = pkg.xml(path) ?: return@forEachIndexed
            if (index > 0) blocks += Block.PageBreak

            val number = index + 1
            blocks += Block.Para("Slide $number", ParaStyle.H6)

            val rels = Relationships.from(
                pkg,
                "ppt/slides/_rels/${path.substringAfterLast('/')}.rels",
            )

            val tree = slide.descendant("spTree")
            if (tree == null) {
                blocks += Block.Para("(this slide has no content)", ParaStyle.BODY)
                return@forEachIndexed
            }

            // Shapes in document order, which is close enough to reading order for
            // the overwhelming majority of decks.
            tree.childElements().forEach { shape ->
                when (shape.localName) {
                    "sp" -> blocks += textShape(shape)
                    "pic" -> picture(shape, rels, pkg, notes)?.let { blocks += it }
                    "graphicFrame" -> shape.descendant("tbl")?.let { blocks += pptTable(it, notes) }
                    "grpSp" -> shape.descendants("sp").forEach { blocks += textShape(it) }
                    else -> Unit
                }
            }

            if (options.includeNotes) {
                val notesPath = "ppt/notesSlides/notesSlide$number.xml"
                pkg.xml(notesPath)?.let { notesSlide ->
                    val text = paragraphsOf(notesSlide).filter { it.isNotBlank() }
                    if (text.isNotEmpty()) {
                        blocks += Block.Para("Speaker notes", ParaStyle.H6)
                        text.forEach { blocks += Block.Para(it, ParaStyle.QUOTE) }
                    }
                }
            }
        }

        notes.preserve("${slidePaths.size} slide${if (slidePaths.size == 1) "" else "s"}")
        notes.approximate("slide layout (content reflowed as a document)", 4)
        return blocks
    }

    /** Title placeholders become headings; everything else becomes body or bullets. */
    private fun textShape(sp: Element): List<Block> {
        val body = sp.descendant("txBody") ?: return emptyList()
        val placeholder = sp.descendant("ph")?.attr("type")
        val isTitle = placeholder == "title" || placeholder == "ctrTitle"

        val out = mutableListOf<Block>()
        body.children("p").forEach { p ->
            val text = inline(p)
            if (text.isBlank()) return@forEach

            val level = p.child("pPr")?.attr("lvl")?.toIntOrNull() ?: 0
            // A bullet is the default in a PowerPoint body; buNone turns it off.
            val hasBullet = !isTitle && p.child("pPr")?.child("buNone") == null

            out += when {
                isTitle -> Block.Para(text, ParaStyle.H2)
                hasBullet -> Block.Para(
                    SpannableStringBuilder("•  ").append(text),
                    ParaStyle.BULLET,
                    indentPt = level * 14f,
                    hangingPt = 16f,
                )
                else -> Block.Para(text, ParaStyle.BODY, indentPt = level * 14f)
            }
        }
        return out
    }

    private fun paragraphsOf(root: Element): List<String> =
        root.descendants("p").map { p -> p.descendants("t").joinToString("") { it.textContent } }

    /** DrawingML runs: `a:r` with `a:rPr` and `a:t`. */
    private fun inline(p: Element): CharSequence {
        val sb = SpannableStringBuilder()
        p.childElements().forEach { child ->
            when (child.localName) {
                "r" -> {
                    val start = sb.length
                    sb.append(child.child("t")?.textContent.orEmpty())
                    if (sb.length == start) return@forEach
                    val rPr = child.child("rPr")
                    val bold = rPr?.attr("b") == "1"
                    val italic = rPr?.attr("i") == "1"
                    if (bold && italic) {
                        sb.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else if (bold) {
                        sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else if (italic) {
                        sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    val underline = rPr?.attr("u")
                    if (underline != null && underline != "none") {
                        sb.setSpan(UnderlineSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                "br" -> sb.append('\n')
                "fld" -> sb.append(child.child("t")?.textContent.orEmpty())
                else -> Unit
            }
        }
        return sb
    }

    private fun picture(
        pic: Element,
        rels: Relationships,
        pkg: OpcPackage,
        notes: ParseNotes,
    ): Block.Image? {
        val blip = pic.descendant("blip") ?: return null
        val id = blip.attr("embed") ?: blip.attr("link") ?: return null
        val target = rels.target(id) ?: return null

        val normalised = target.removePrefix("../").removePrefix("/")
        val bytes = pkg.part("ppt/$normalised")
            ?: pkg.part(normalised)
            ?: pkg.part("ppt/media/${target.substringAfterLast('/')}")

        if (bytes == null) {
            notes.drop("a slide image that could not be read", 3)
            return null
        }

        val extent = pic.descendant("ext")
        return Block.Image(
            bytes = bytes,
            intrinsicWidthPt = extent?.attr("cx")?.toFloatOrNull()?.div(EMU_PER_POINT) ?: 0f,
            intrinsicHeightPt = extent?.attr("cy")?.toFloatOrNull()?.div(EMU_PER_POINT) ?: 0f,
            name = target.substringAfterLast('/'),
        )
    }

    private fun pptTable(tbl: Element, notes: ParseNotes): Block.Table {
        val rows = tbl.children("tr")
        val parsed = rows.map { tr ->
            tr.children("tc").map { tc ->
                val text = SpannableStringBuilder()
                tc.descendants("p").forEachIndexed { i, p ->
                    if (i > 0) text.append('\n')
                    text.append(inline(p))
                }
                text as CharSequence
            }
        }
        if (parsed.isEmpty()) return Block.Table(emptyList(), emptyList(), emptyList())
        notes.preserve("${rows.size}-row slide table")
        val header = parsed.first()
        return Block.Table(header, parsed.drop(1), List(header.size) { CellAlign.LEFT })
    }

    private fun reportUnsupported(pkg: OpcPackage, notes: ParseNotes) {
        if (pkg.has("ppt/charts/")) notes.drop("charts", 8)
        if (pkg.has("ppt/embeddings/")) notes.drop("embedded objects", 5)
        if (pkg.has("ppt/media/media")) notes.drop("audio and video", 4)
        notes.drop("animations, transitions and exact slide positioning", 6)
    }
}
