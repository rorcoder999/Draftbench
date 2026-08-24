package com.draftbench.tools.office

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import com.draftbench.tools.texttopdf.Block
import com.draftbench.tools.texttopdf.CellAlign
import com.draftbench.tools.texttopdf.FontKind
import com.draftbench.tools.texttopdf.PageSetup
import com.draftbench.tools.texttopdf.ParaStyle
import com.draftbench.tools.texttopdf.ParsedDocument
import com.draftbench.tools.texttopdf.ParseNotes
import com.draftbench.tools.texttopdf.RunningText
import com.draftbench.tools.texttopdf.TextAlign
import org.w3c.dom.Element

/**
 * Tier 2 of the Word → PDF engine (spec V.1).
 *
 * Reads WordprocessingML and emits the shared Block model, carrying the
 * document's own page size, margins, font sizes, alignment, spacing and colours.
 * Formatting resolves in the order OOXML requires: document defaults, then the
 * style chain, then direct properties.
 *
 * What this is not: a layout engine with Word's line-breaking, kerning and
 * widow control. Text reflows, so a paragraph may end on a different line than
 * it does in Word. Everything the format *states* is honoured; nothing about how
 * Word *computes* is reimplemented. That gap is what Tier 1 exists to close.
 */
object DocxParser {

    private const val TWIPS_PER_POINT = 20f
    private const val EMU_PER_POINT = 12700f

    fun parse(pkg: OpcPackage, notes: ParseNotes): ParsedDocument {
        val document = pkg.xml("word/document.xml")
            ?: error("This does not look like a Word document — word/document.xml is missing")

        val styles = DocxStyles.from(pkg)
        val numbering = NumberingTable.from(pkg)
        val relationships = Relationships.from(pkg, "word/_rels/document.xml.rels")

        reportUnsupported(pkg, document, notes)

        val body = document.child("body") ?: error("The document body is missing")
        val blocks = mutableListOf<Block>()

        body.childElements().forEach { node ->
            when (node.localName) {
                "p" -> emitParagraph(node, styles, numbering, relationships, pkg, notes, blocks)
                "tbl" -> blocks += table(node, styles, notes)
                else -> Unit
            }
        }

        val setup = pageSetup(body)
        if (setup != null) notes.preserve("page size and margins")
        notes.preserve("${blocks.count { it is Block.Para }} paragraphs")

        val sectPr = body.children("sectPr").lastOrNull()
        val header = runningText(pkg, relationships, sectPr, styles, "headerReference", notes)
        val footer = runningText(pkg, relationships, sectPr, styles, "footerReference", notes)

        return ParsedDocument(
            blocks = blocks,
            pageSetup = setup,
            header = header,
            footer = footer,
            differentFirstPage = sectPr?.child("titlePg").isToggleOn(),
        )
    }

    /**
     * Pulls the default header or footer for the section.
     *
     * Word stores these as separate parts referenced by relationship id, with
     * `type` distinguishing first-page, even-page and default. We render the
     * default on every page, which is right for the overwhelming majority of
     * documents and wrong for mirrored-margin books.
     */
    private fun runningText(
        pkg: OpcPackage,
        rels: Relationships,
        sectPr: Element?,
        styles: DocxStyles,
        referenceName: String,
        notes: ParseNotes,
    ): RunningText? {
        val references = sectPr?.children(referenceName) ?: return null
        val chosen = references.firstOrNull { it.attr("type") == "default" }
            ?: references.firstOrNull { it.attr("type") == null }
            ?: references.firstOrNull()
            ?: return null

        val id = chosen.attr("id") ?: return null
        val target = rels.target(id) ?: return null
        val root = pkg.xml("word/${target.removePrefix("/").removePrefix("../")}") ?: return null

        val paragraphs = root.children("p")
        if (paragraphs.isEmpty()) return null

        val builder = SpannableStringBuilder()
        var align = TextAlign.START
        var size = 9f
        var any = false

        paragraphs.forEachIndexed { index, p ->
            val format = styles.resolve(p.child("pPr")?.child("pStyle")?.attr("val"))
                .mergedWith(DocxStyles.paragraphFormatting(p.child("pPr")))
            if (index == 0) {
                align = format.align ?: TextAlign.START
                format.sizePt?.let { size = it }
            }
            val line = runsWithFields(p, styles, format, notes)
            if (line.isNotBlank()) {
                if (any) builder.append('\n')
                builder.append(line)
                any = true
            }
        }

        if (!any) return null
        notes.preserve(if (referenceName.startsWith("header")) "header" else "footer")
        return RunningText(builder, align, size.coerceIn(6f, 18f))
    }

    /**
     * Like [runsToSpanned] but turns PAGE and NUMPAGES fields into tokens instead
     * of using their cached values, so each page can print its own number.
     */
    private fun runsWithFields(
        p: Element,
        styles: DocxStyles,
        format: Formatting,
        notes: ParseNotes,
    ): CharSequence {
        val sb = SpannableStringBuilder()
        var pendingInstruction: String? = null

        p.childElements().forEach { child ->
            when (child.localName) {
                "fldSimple" -> {
                    val instruction = child.attr("instr").orEmpty().uppercase()
                    sb.append(tokenFor(instruction) ?: child.descendants("t").joinToString("") { it.textContent })
                }
                "r" -> {
                    val instruction = child.child("instrText")?.textContent?.uppercase()
                    if (instruction != null) {
                        pendingInstruction = instruction
                        return@forEach
                    }
                    // A complex field's result runs follow its instruction; replace
                    // the cached result with a token so it updates per page.
                    val fieldChar = child.child("fldChar")?.attr("fldCharType")
                    if (fieldChar == "separate") return@forEach
                    if (fieldChar == "end") {
                        pendingInstruction = null
                        return@forEach
                    }
                    if (fieldChar == "begin") return@forEach

                    val token = pendingInstruction?.let(::tokenFor)
                    if (token != null) {
                        if (!sb.endsWith(token)) sb.append(token)
                        return@forEach
                    }
                    sb.append(runsToSpanned(wrap(child), styles, format, notes))
                }
                else -> Unit
            }
        }
        return sb
    }

    private fun tokenFor(instruction: String): String? = when {
        instruction.contains("NUMPAGES") -> RunningText.PAGES_TOKEN
        instruction.trim().startsWith("PAGE") -> RunningText.PAGE_TOKEN
        else -> null
    }

    /** runsToSpanned walks children, so a lone run needs a parent to sit in. */
    private fun wrap(run: Element): Element {
        val parent = run.ownerDocument.createElement("w:p")
        parent.appendChild(run.cloneNode(true))
        return parent
    }

    /** `w:sectPr` at the end of the body carries the section's page geometry. */
    private fun pageSetup(body: Element): PageSetup? {
        val sectPr = body.children("sectPr").lastOrNull()
            ?: body.descendants("sectPr").lastOrNull()
            ?: return null
        val size = sectPr.child("pgSz")
        val margins = sectPr.child("pgMar")

        val widthTwips = size?.attr("w")?.toFloatOrNull() ?: return null
        val heightTwips = size?.attr("h")?.toFloatOrNull() ?: return null
        val landscape = size.attr("orient") == "landscape"

        var width = widthTwips / TWIPS_PER_POINT
        var height = heightTwips / TWIPS_PER_POINT
        // Word usually writes swapped w/h for landscape, but not always.
        if (landscape && height > width) {
            val swap = width
            width = height
            height = swap
        }

        val setup = PageSetup(
            widthPt = width,
            heightPt = height,
            marginLeftPt = (margins?.attr("left")?.toFloatOrNull() ?: 1440f) / TWIPS_PER_POINT,
            marginRightPt = (margins?.attr("right")?.toFloatOrNull() ?: 1440f) / TWIPS_PER_POINT,
            marginTopPt = (margins?.attr("top")?.toFloatOrNull() ?: 1440f) / TWIPS_PER_POINT,
            marginBottomPt = (margins?.attr("bottom")?.toFloatOrNull() ?: 1440f) / TWIPS_PER_POINT,
            headerDistancePt = (margins?.attr("header")?.toFloatOrNull() ?: 720f) / TWIPS_PER_POINT,
            footerDistancePt = (margins?.attr("footer")?.toFloatOrNull() ?: 720f) / TWIPS_PER_POINT,
        )
        return setup.takeIf { it.isPlausible }
    }

    // ---- paragraphs --------------------------------------------------------

    private fun emitParagraph(
        p: Element,
        styles: DocxStyles,
        numbering: NumberingTable,
        rels: Relationships,
        pkg: OpcPackage,
        notes: ParseNotes,
        out: MutableList<Block>,
    ) {
        val pPr = p.child("pPr")
        if (pPr?.child("pageBreakBefore").isToggleOn()) out += Block.PageBreak

        val styleId = pPr?.child("pStyle")?.attr("val")

        // Precedence: defaults → style chain → direct paragraph properties →
        // the paragraph mark's own run properties.
        val format = styles.resolve(styleId)
            .mergedWith(DocxStyles.paragraphFormatting(pPr))
            .mergedWith(DocxStyles.runFormatting(pPr?.child("rPr")))

        val numPr = pPr?.child("numPr")
        val images = collectImages(p, rels, pkg, notes)
        val text = runsToSpanned(p, styles, format, notes)

        if (text.isBlank() && images.isNotEmpty()) {
            out += images
            return
        }

        val paraStyle = classify(styleId, format, numPr != null, numbering, pPr)
        val depth = numPr?.child("ilvl")?.attr("val")?.toIntOrNull() ?: 0

        val marker = when (paraStyle) {
            ParaStyle.BULLET -> "•  "
            ParaStyle.NUMBERED -> "${numbering.nextNumber(numPr?.child("numId")?.attr("val"), depth)}.  "
            else -> ""
        }

        val content: CharSequence = if (marker.isEmpty()) {
            text
        } else {
            SpannableStringBuilder(marker).append(text)
        }

        if (content.isBlank() && images.isEmpty()) {
            // A blank paragraph is deliberate spacing in Word; keep it, at its size.
            out += Block.Para("", ParaStyle.BODY, sizePt = format.sizePt)
            return
        }

        out += Block.Para(
            text = content,
            style = paraStyle,
            indentPt = (format.indentLeftPt ?: 0f) + depth * 18f,
            hangingPt = if (marker.isEmpty()) (format.hangingPt ?: 0f) else 18f,
            align = format.align ?: TextAlign.START,
            sizePt = format.sizePt,
            bold = format.bold == true,
            italic = format.italic == true,
            family = format.family,
            spaceBeforePt = format.spaceBeforePt,
            spaceAfterPt = format.spaceAfterPt,
            lineMultiple = format.lineMultiple,
            firstLineIndentPt = if (marker.isEmpty()) (format.firstLineIndentPt ?: 0f) else 0f,
            backgroundRgb = shadingOf(pPr?.child("shd")),
        )
        out += images
    }

    /**
     * Which of our paragraph kinds this is. Only used for fallbacks now that real
     * sizes come from the style chain — a heading still needs to avoid being
     * stranded at the foot of a page.
     */
    private fun classify(
        styleId: String?,
        format: Formatting,
        isListItem: Boolean,
        numbering: NumberingTable,
        pPr: Element?,
    ): ParaStyle {
        if (isListItem) {
            val numId = pPr?.child("numPr")?.child("numId")?.attr("val")
            val depth = pPr?.child("numPr")?.child("ilvl")?.attr("val")?.toIntOrNull() ?: 0
            return if (numbering.isBullet(numId, depth)) ParaStyle.BULLET else ParaStyle.NUMBERED
        }

        format.outlineLevel?.let { level ->
            return when (level) {
                0 -> ParaStyle.H1
                1 -> ParaStyle.H2
                2 -> ParaStyle.H3
                3 -> ParaStyle.H4
                4 -> ParaStyle.H5
                else -> ParaStyle.H6
            }
        }

        val name = (format.styleName ?: styleId).orEmpty().lowercase()
        return when {
            name == "title" -> ParaStyle.H1
            name.startsWith("heading 1") || name == "heading1" -> ParaStyle.H1
            name.startsWith("heading 2") || name == "heading2" || name == "subtitle" -> ParaStyle.H2
            name.startsWith("heading 3") || name == "heading3" -> ParaStyle.H3
            name.startsWith("heading 4") || name == "heading4" -> ParaStyle.H4
            name.startsWith("heading 5") || name == "heading5" -> ParaStyle.H5
            name.startsWith("heading 6") || name == "heading6" -> ParaStyle.H6
            name.contains("quote") -> ParaStyle.QUOTE
            name.contains("code") || name.contains("preformatted") -> ParaStyle.CODE
            else -> ParaStyle.BODY
        }
    }

    /**
     * Runs, with character formatting as spans.
     *
     * [paragraphFormat] is the resolved paragraph baseline: a run only gets a size
     * span when it differs from it, which keeps the spannable small and lets the
     * renderer set the base paint size once.
     */
    private fun runsToSpanned(
        container: Element,
        styles: DocxStyles,
        paragraphFormat: Formatting,
        notes: ParseNotes,
    ): CharSequence {
        val sb = SpannableStringBuilder()

        fun appendRun(run: Element, insideHyperlink: Boolean) {
            val rPr = run.child("rPr")
            val runStyleId = rPr?.child("rStyle")?.attr("val")
            val format = styles.resolve(runStyleId).mergedWith(DocxStyles.runFormatting(rPr))
            val start = sb.length

            run.childElements().forEach { child ->
                when (child.localName) {
                    "t" -> sb.append(child.textContent)
                    "tab" -> sb.append('\t')
                    "br" -> if (child.attr("type") != "page") sb.append('\n')
                    "noBreakHyphen" -> sb.append('‑')
                    "softHyphen" -> Unit
                    "sym" -> sb.append('◻')
                    else -> Unit
                }
            }
            if (sb.length == start) return

            val bold = format.bold == true
            val italic = format.italic == true
            if (bold && italic) {
                sb.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (bold) {
                sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (italic) {
                sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }

            if (format.underline == true || insideHyperlink) {
                sb.setSpan(UnderlineSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (format.strike == true || rPr?.child("dstrike").isToggleOn()) {
                sb.setSpan(StrikethroughSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            when (rPr?.child("vertAlign")?.attr("val")) {
                "superscript" -> sb.setSpan(SuperscriptSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                "subscript" -> sb.setSpan(SubscriptSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }

            // Only span the size when this run differs from the paragraph baseline.
            val size = format.sizePt
            if (size != null && paragraphFormat.sizePt != null &&
                kotlin.math.abs(size - paragraphFormat.sizePt) > 0.2f
            ) {
                // dip = false, because the PDF canvas already works in points.
                sb.setSpan(
                    AbsoluteSizeSpan(size.toInt().coerceIn(4, 96), false),
                    start,
                    sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }

            format.colorRgb?.let {
                sb.setSpan(ForegroundColorSpan(it), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }

            highlightColor(rPr?.child("highlight")?.attr("val"))?.let {
                sb.setSpan(BackgroundColorSpan(it), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }

            if (format.family != null && format.family != paragraphFormat.family) {
                val name = when (format.family) {
                    FontKind.MONO -> "monospace"
                    FontKind.SERIF -> "serif"
                    FontKind.SANS -> "sans-serif"
                }
                sb.setSpan(TypefaceSpan(name), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        container.childElements().forEach { child ->
            when (child.localName) {
                "r" -> appendRun(child, insideHyperlink = false)
                "hyperlink" -> {
                    child.children("r").forEach { appendRun(it, insideHyperlink = true) }
                    notes.preserve("hyperlink text")
                }
                "ins" -> child.descendants("r").forEach { appendRun(it, false) }
                "del" -> notes.approximate("deleted tracked changes (left out)", 1)
                "smartTag", "sdt" -> child.descendants("r").forEach { appendRun(it, false) }
                "fldSimple" -> {
                    val cached = child.descendants("t").joinToString("") { it.textContent }
                    if (cached.isNotBlank()) {
                        sb.append(cached)
                        notes.approximate("field codes (cached values used)", 1)
                    }
                }
                else -> Unit
            }
        }
        return sb
    }

    /** `w:highlight` uses named colours, not hex. */
    private fun highlightColor(name: String?): Int? = when (name?.lowercase()) {
        null, "none" -> null
        "yellow" -> 0xFFFFF176.toInt()
        "green", "brightgreen" -> 0xFFA5D6A7.toInt()
        "cyan" -> 0xFF80DEEA.toInt()
        "magenta" -> 0xFFF48FB1.toInt()
        "blue" -> 0xFF90CAF9.toInt()
        "red" -> 0xFFEF9A9A.toInt()
        "darkyellow" -> 0xFFD4B106.toInt()
        "darkgreen" -> 0xFF66BB6A.toInt()
        "darkcyan" -> 0xFF4DD0E1.toInt()
        "darkblue" -> 0xFF64B5F6.toInt()
        "darkred" -> 0xFFE57373.toInt()
        "darkmagenta" -> 0xFFCE93D8.toInt()
        "lightgray", "lightgrey" -> 0xFFE0E0E0.toInt()
        "darkgray", "darkgrey" -> 0xFFBDBDBD.toInt()
        "black" -> 0xFF9E9E9E.toInt() // never black-on-black
        "white" -> null
        else -> null
    }

    // ---- tables ------------------------------------------------------------

    private fun table(tbl: Element, styles: DocxStyles, notes: ParseNotes): Block.Table {
        val rows = tbl.children("tr")
        if (rows.isEmpty()) return Block.Table(emptyList(), emptyList(), emptyList())

        val parsed = rows.map { tr ->
            tr.children("tc").map { tc ->
                val text = SpannableStringBuilder()
                tc.children("p").forEachIndexed { index, p ->
                    if (index > 0) text.append('\n')
                    val format = styles.resolve(p.child("pPr")?.child("pStyle")?.attr("val"))
                        .mergedWith(DocxStyles.paragraphFormatting(p.child("pPr")))
                    text.append(runsToSpanned(p, styles, format, notes))
                }
                text as CharSequence
            }
        }

        // The document's own column grid, in points.
        val gridWidths = tbl.child("tblGrid")?.children("gridCol")
            ?.mapNotNull { it.attr("w")?.toFloatOrNull()?.div(TWIPS_PER_POINT) }
            ?.takeIf { it.isNotEmpty() && it.all { w -> w > 4f } }

        val alignments = rows.first().children("tc").map { tc ->
            when (tc.descendant("jc")?.attr("val")) {
                "center" -> CellAlign.CENTER
                "right", "end" -> CellAlign.RIGHT
                else -> CellAlign.LEFT
            }
        }

        if (tbl.descendants("vMerge").isNotEmpty() || tbl.descendants("gridSpan").isNotEmpty()) {
            notes.approximate("merged table cells (drawn as separate cells)", 3)
        }
        notes.preserve("${rows.size}-row table")

        // Word marks a repeating header row; without it, row one is just data.
        val firstRowIsHeader = rows.first().descendant("tblHeader") != null ||
            rows.first().descendants("b").any { it.isToggleOn() }

        val shading = rows.map { tr ->
            tr.children("tc").map { tc -> shadingOf(tc.child("tcPr")?.child("shd")) }
        }

        return Block.Table(
            header = parsed.first(),
            rows = parsed.drop(1),
            alignments = alignments.ifEmpty { List(parsed.first().size) { CellAlign.LEFT } },
            columnWidthsPt = gridWidths,
            hasHeader = firstRowIsHeader,
            showGrid = hasVisibleBorders(tbl),
            cellShading = shading.takeIf { rowsHaveShading -> rowsHaveShading.any { it.any { c -> c != null } } },
        )
    }

    /**
     * Word tables very often have no borders at all. Drawing a grid regardless is
     * one of the most visible ways a converted document looks wrong.
     */
    private fun hasVisibleBorders(tbl: Element): Boolean {
        val borders = tbl.child("tblPr")?.child("tblBorders")
            ?: return tbl.descendants("tcBorders").isNotEmpty()
        val edges = listOf("top", "left", "bottom", "right", "insideH", "insideV")
            .mapNotNull { borders.child(it) }
        if (edges.isEmpty()) return false
        return edges.any { edge ->
            val value = edge.attr("val")
            value != null && value != "none" && value != "nil"
        }
    }

    /** `w:shd` fill, ignoring "auto" and white, which mean "no shading". */
    private fun shadingOf(shd: Element?): Int? {
        val fill = shd?.attr("fill") ?: return null
        if (fill.equals("auto", true)) return null
        val hex = fill.removePrefix("#").trim()
        if (hex.length != 6) return null
        val rgb = hex.toIntOrNull(16) ?: return null
        if (rgb == 0xFFFFFF) return null
        return 0xFF000000.toInt() or rgb
    }

    // ---- images ------------------------------------------------------------

    private fun collectImages(
        p: Element,
        rels: Relationships,
        pkg: OpcPackage,
        notes: ParseNotes,
    ): List<Block.Image> {
        val drawings = p.descendants("drawing")
        if (drawings.isEmpty()) return emptyList()

        val out = mutableListOf<Block.Image>()
        drawings.forEach { drawing ->
            val blip = drawing.descendant("blip")
            val id = blip?.attr("embed") ?: blip?.attr("link")
            val target = id?.let { rels.target(it) }
            val bytes = target?.let {
                pkg.part("word/${it.removePrefix("/").removePrefix("../")}") ?: pkg.part(it)
            }

            if (bytes == null) {
                notes.drop("an embedded picture that could not be read", 4)
                return@forEach
            }

            val extent = drawing.descendant("extent")
            out += Block.Image(
                bytes = bytes,
                intrinsicWidthPt = extent?.attr("cx")?.toFloatOrNull()?.div(EMU_PER_POINT) ?: 0f,
                intrinsicHeightPt = extent?.attr("cy")?.toFloatOrNull()?.div(EMU_PER_POINT) ?: 0f,
                name = target.substringAfterLast('/'),
            )
        }
        if (out.isNotEmpty()) notes.preserve("${out.size} image${if (out.size == 1) "" else "s"}")
        return out
    }

    // ---- what we cannot do -------------------------------------------------

    private fun reportUnsupported(pkg: OpcPackage, document: Element, notes: ParseNotes) {
        // Headers and footers are rendered now; only the variants we ignore count
        // against fidelity.
        val headerParts = pkg.namesUnder("word/header").size
        val footerParts = pkg.namesUnder("word/footer").size
        if (headerParts > 1 || footerParts > 1) {
            notes.approximate("first-page and even-page header variants", 3)
        }
        if (pkg.part("word/footnotes.xml") != null) {
            val count = pkg.xml("word/footnotes.xml")?.children("footnote")?.size ?: 0
            if (count > 2) notes.drop("footnotes", 5)
        }
        if (pkg.part("word/comments.xml") != null) notes.drop("comments", 2)
        if (pkg.has("word/charts/") || document.descendants("chart").isNotEmpty()) {
            notes.drop("charts", 8)
        }
        if (document.descendants("object").isNotEmpty()) notes.drop("embedded objects", 6)
        if (document.descendants("txbxContent").isNotEmpty()) notes.drop("text boxes", 5)
        if (document.descendants("sdt").isNotEmpty()) notes.approximate("content controls", 2)
        if (document.descendants("cols").any { (it.attr("num")?.toIntOrNull() ?: 1) > 1 }) {
            notes.approximate("multi-column layout (rendered single column)", 5)
        }
        if (document.descendants("shd").any { it.attr("fill") != null && it.attr("fill") != "auto" }) {
            notes.approximate("cell and paragraph shading", 2)
        }
        if (pkg.part("word/vbaProject.bin") != null) notes.drop("macros (never executed)", 0)

        // Stated once, plainly, because it is the honest headline of Tier 2.
        notes.approximate("line breaks (text reflows; Word's exact breaks are not reproduced)", 3)
    }
}

/** numbering.xml: numId + level → bullet or decimal, with running counters. */
class NumberingTable(private val bulletByKey: Map<String, Boolean>) {

    private val counters = mutableMapOf<String, Int>()

    fun isBullet(numId: String?, level: Int): Boolean = bulletByKey["$numId:$level"] ?: true

    fun nextNumber(numId: String?, level: Int): Int {
        val key = "$numId:$level"
        val next = (counters[key] ?: 0) + 1
        counters[key] = next
        counters.keys
            .filter { it.startsWith("$numId:") && (it.substringAfterLast(':').toIntOrNull() ?: 0) > level }
            .forEach { counters[it] = 0 }
        return next
    }

    companion object {
        fun from(pkg: OpcPackage): NumberingTable {
            val root = pkg.xml("word/numbering.xml") ?: return NumberingTable(emptyMap())

            val abstractFormats = mutableMapOf<String, MutableMap<Int, Boolean>>()
            root.children("abstractNum").forEach { abstract ->
                val id = abstract.attr("abstractNumId") ?: return@forEach
                val levels = abstractFormats.getOrPut(id) { mutableMapOf() }
                abstract.children("lvl").forEach { lvl ->
                    val level = lvl.attr("ilvl")?.toIntOrNull() ?: return@forEach
                    val format = lvl.child("numFmt")?.attr("val") ?: "decimal"
                    levels[level] = format == "bullet" || format == "none"
                }
            }

            val byKey = mutableMapOf<String, Boolean>()
            root.children("num").forEach { num ->
                val numId = num.attr("numId") ?: return@forEach
                val abstractId = num.child("abstractNumId")?.attr("val") ?: return@forEach
                abstractFormats[abstractId]?.forEach { (level, isBullet) ->
                    byKey["$numId:$level"] = isBullet
                }
            }
            return NumberingTable(byKey)
        }
    }
}

/** A `_rels` part: relationship id → target path. */
class Relationships(private val targets: Map<String, String>) {
    fun target(id: String): String? = targets[id]

    companion object {
        fun from(pkg: OpcPackage, path: String): Relationships {
            val root = pkg.xml(path) ?: return Relationships(emptyMap())
            val map = root.children("Relationship").mapNotNull { rel ->
                val id = rel.attr("Id") ?: return@mapNotNull null
                val target = rel.attr("Target") ?: return@mapNotNull null
                id to target
            }.toMap()
            return Relationships(map)
        }
    }
}

/** Twips are 1/20 pt. */
fun twipsToPoints(twips: String?): Float = (twips?.toFloatOrNull() ?: 0f) / 20f
