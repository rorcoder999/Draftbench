package com.draftbench.tools.office

import com.draftbench.tools.texttopdf.FontKind
import com.draftbench.tools.texttopdf.TextAlign

/**
 * Resolved formatting for one paragraph or run.
 *
 * Every field is nullable so that "not specified here" stays distinguishable from
 * "specified as zero". Collapsing the two is why converters lose spacing.
 */
data class Formatting(
    val sizePt: Float? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null,
    val colorRgb: Int? = null,
    val family: FontKind? = null,
    val align: TextAlign? = null,
    val spaceBeforePt: Float? = null,
    val spaceAfterPt: Float? = null,
    val lineMultiple: Float? = null,
    val indentLeftPt: Float? = null,
    val firstLineIndentPt: Float? = null,
    val hangingPt: Float? = null,
    val outlineLevel: Int? = null,
    val styleName: String? = null,
    val basedOn: String? = null,
) {
    /** `other` wins wherever it says something. Used to walk the basedOn chain. */
    fun mergedWith(other: Formatting) = Formatting(
        sizePt = other.sizePt ?: sizePt,
        bold = other.bold ?: bold,
        italic = other.italic ?: italic,
        underline = other.underline ?: underline,
        strike = other.strike ?: strike,
        colorRgb = other.colorRgb ?: colorRgb,
        family = other.family ?: family,
        align = other.align ?: align,
        spaceBeforePt = other.spaceBeforePt ?: spaceBeforePt,
        spaceAfterPt = other.spaceAfterPt ?: spaceAfterPt,
        lineMultiple = other.lineMultiple ?: lineMultiple,
        indentLeftPt = other.indentLeftPt ?: indentLeftPt,
        firstLineIndentPt = other.firstLineIndentPt ?: firstLineIndentPt,
        hangingPt = other.hangingPt ?: hangingPt,
        outlineLevel = other.outlineLevel ?: outlineLevel,
        styleName = other.styleName ?: styleName,
        basedOn = other.basedOn ?: basedOn,
    )
}

/**
 * styles.xml, resolved.
 *
 * OOXML formatting is a chain: document defaults, then the style, then everything
 * the style is basedOn, then direct properties on the paragraph or run. Resolving
 * it in that exact order is what the spec means by getting precedence right
 * (spec V.1, Tier 2 step 2) — and it is the difference between headings that are
 * the document's size and headings that are whatever the converter felt like.
 */
class DocxStyles(
    private val byId: Map<String, Formatting>,
    val documentDefaults: Formatting,
    private val defaultParagraphStyleId: String?,
) {

    /** Walks basedOn to the root, then applies the style's own properties. */
    fun resolve(styleId: String?): Formatting {
        var result = documentDefaults
        val chain = mutableListOf<Formatting>()
        var current = styleId ?: defaultParagraphStyleId
        var guard = 0

        while (current != null && guard++ < 12) {
            val style = byId[current] ?: break
            chain += style
            current = style.basedOn
        }
        // Root first, so a derived style overrides what it inherits.
        chain.asReversed().forEach { result = result.mergedWith(it) }
        return result
    }

    companion object {

        fun from(pkg: OpcPackage): DocxStyles {
            val root = pkg.xml("word/styles.xml")
                ?: return DocxStyles(emptyMap(), Formatting(sizePt = 11f), null)

            val docDefaults = root.child("docDefaults")
            val defaults = Formatting()
                .mergedWith(runFormatting(docDefaults?.child("rPrDefault")?.child("rPr")))
                .mergedWith(paragraphFormatting(docDefaults?.child("pPrDefault")?.child("pPr")))

            val byId = mutableMapOf<String, Formatting>()
            var defaultParagraph: String? = null

            root.children("style").forEach { style ->
                val id = style.attr("styleId") ?: return@forEach
                if (style.attr("type") == "paragraph" && style.attr("default") == "1") {
                    defaultParagraph = id
                }
                val combined = runFormatting(style.child("rPr"))
                    .mergedWith(paragraphFormatting(style.child("pPr")))
                    .copy(
                        styleName = style.child("name")?.attr("val"),
                        basedOn = style.child("basedOn")?.attr("val"),
                        outlineLevel = style.child("pPr")?.child("outlineLvl")
                            ?.attr("val")?.toIntOrNull()?.takeIf { it in 0..8 },
                    )
                byId[id] = combined
            }

            // Word omits sz when it means 11pt, its own default.
            val withFallback = if (defaults.sizePt == null) defaults.copy(sizePt = 11f) else defaults
            return DocxStyles(byId, withFallback, defaultParagraph)
        }

        /** `w:rPr` — character level. */
        fun runFormatting(rPr: org.w3c.dom.Element?): Formatting {
            if (rPr == null) return Formatting()
            // w:sz is in half-points, so 24 means 12pt.
            val halfPoints = rPr.child("sz")?.attr("val")?.toFloatOrNull()
            val underlineVal = rPr.child("u")?.attr("val")
            return Formatting(
                sizePt = halfPoints?.div(2f)?.takeIf { it in 4f..96f },
                bold = rPr.child("b")?.let { it.isToggleOn() },
                italic = rPr.child("i")?.let { it.isToggleOn() },
                underline = if (underlineVal != null) underlineVal != "none" else null,
                strike = rPr.child("strike")?.let { it.isToggleOn() },
                colorRgb = parseColor(rPr.child("color")?.attr("val")),
                family = familyOf(rPr.child("rFonts")),
            )
        }

        /** `w:pPr` — paragraph level. */
        fun paragraphFormatting(pPr: org.w3c.dom.Element?): Formatting {
            if (pPr == null) return Formatting()
            val spacing = pPr.child("spacing")
            val indent = pPr.child("ind")

            // w:line is in 240ths of a line when lineRule is auto.
            val lineRule = spacing?.attr("lineRule")
            val lineValue = spacing?.attr("line")?.toFloatOrNull()
            val lineMultiple = when {
                lineValue == null -> null
                lineRule == null || lineRule == "auto" -> (lineValue / 240f).takeIf { it in 0.5f..4f }
                else -> null // exact/atLeast are in twips; our renderer works in multiples
            }

            return Formatting(
                align = when (pPr.child("jc")?.attr("val")) {
                    "center" -> TextAlign.CENTER
                    "right", "end" -> TextAlign.END
                    "both", "distribute" -> TextAlign.JUSTIFY
                    "left", "start" -> TextAlign.START
                    else -> null
                },
                spaceBeforePt = spacing?.attr("before")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 120f),
                spaceAfterPt = spacing?.attr("after")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 120f),
                lineMultiple = lineMultiple,
                indentLeftPt = indent?.attr("left")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 320f),
                firstLineIndentPt = indent?.attr("firstLine")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 160f),
                hangingPt = indent?.attr("hanging")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 160f),
            )
        }

        /**
         * Maps a document font onto one of the three platform families.
         *
         * Not metric-compatible substitution — that needs the bundled Carlito and
         * Liberation faces described in spec V.2, which are not in this build yet.
         * Getting serif vs sans right is still most of the visual difference.
         */
        fun familyOf(rFonts: org.w3c.dom.Element?): FontKind? {
            val name = (rFonts?.attr("ascii") ?: rFonts?.attr("hAnsi") ?: rFonts?.attr("cs"))
                ?.lowercase() ?: return null
            return when {
                MONO.any { name.contains(it) } -> FontKind.MONO
                SERIF.any { name.contains(it) } -> FontKind.SERIF
                SANS.any { name.contains(it) } -> FontKind.SANS
                else -> null
            }
        }

        private val MONO = listOf("courier", "consol", "mono", "menlo", "cascadia", "roboto mono")
        private val SERIF = listOf(
            "times", "cambria", "georgia", "garamond", "book antiqua", "palatino",
            "serif", "minion", "constantia", "baskerville", "caslon", "century",
        )
        private val SANS = listOf(
            "calibri", "arial", "helvetica", "verdana", "tahoma", "segoe", "roboto",
            "aptos", "franklin", "futura", "gill", "lato", "open sans", "corbel", "candara",
        )

        fun parseColor(value: String?): Int? {
            if (value == null || value.equals("auto", true)) return null
            val hex = value.removePrefix("#").trim()
            if (hex.length != 6) return null
            val rgb = hex.toIntOrNull(16) ?: return null
            // Pure white text on white paper is invisible; Word gets away with it
            // because of shading we do not render.
            if (rgb == 0xFFFFFF) return null
            return 0xFF000000.toInt() or rgb
        }
    }
}
