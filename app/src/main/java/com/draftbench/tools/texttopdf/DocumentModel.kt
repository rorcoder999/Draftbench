package com.draftbench.tools.texttopdf

/**
 * The intermediate form every input format is converted into before rendering.
 *
 * Keeping this deliberately small is what lets Markdown, HTML, RTF, DOCX, ODT and
 * XLSX share one renderer and one pagination algorithm. Anything a format can
 * express that does not fit here is dropped on purpose, and reported, rather than
 * half-rendered.
 */
sealed interface Block {

    /**
     * A run of styled text: paragraph, heading, list item, quote or code.
     *
     * The nullable fields are per-paragraph overrides taken from the source
     * document. When they are null the renderer falls back to its own scale for
     * [style]. This is what separates "the same document" from "the same words".
     */
    data class Para(
        val text: CharSequence,
        val style: ParaStyle,
        val indentPt: Float = 0f,
        val hangingPt: Float = 0f,
        val align: TextAlign = TextAlign.START,
        val sizePt: Float? = null,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val family: FontKind? = null,
        val spaceBeforePt: Float? = null,
        val spaceAfterPt: Float? = null,
        val lineMultiple: Float? = null,
        val firstLineIndentPt: Float = 0f,
        /** Paragraph shading (`w:shd`), drawn behind the text. */
        val backgroundRgb: Int? = null,
    ) : Block

    /** A horizontal rule. */
    data object Rule : Block

    /** A table. Rows are already split into cells. */
    data class Table(
        val header: List<CharSequence>,
        val rows: List<List<CharSequence>>,
        val alignments: List<CellAlign>,
        /** Column widths in points, from the document's own grid when it has one. */
        val columnWidthsPt: List<Float>? = null,
        /** False when the first row is ordinary data rather than a header. */
        val hasHeader: Boolean = true,
        /**
         * False when the source table has no borders. Drawing a grid where Word
         * shows none is one of the most visible ways a conversion looks wrong.
         */
        val showGrid: Boolean = true,
        /** Per-row, per-cell shading (`w:shd`), null where a cell has none. */
        val cellShading: List<List<Int?>>? = null,
    ) : Block

    /**
     * An embedded picture, carried as the original encoded bytes so the renderer
     * decodes at the size it actually needs.
     */
    data class Image(
        val bytes: ByteArray,
        val intrinsicWidthPt: Float,
        val intrinsicHeightPt: Float,
        val name: String,
    ) : Block {
        override fun equals(other: Any?): Boolean = this === other
        override fun hashCode(): Int = System.identityHashCode(this)
    }

    /** Forces the next content onto a new page. */
    data object PageBreak : Block
}

enum class CellAlign { LEFT, CENTER, RIGHT }

enum class TextAlign { START, CENTER, END, JUSTIFY }

/** Which of the three platform families a run asked for. */
enum class FontKind { SERIF, SANS, MONO }

/**
 * Page geometry taken from the source document.
 *
 * Rendering a Letter-size document onto A4 with different margins guarantees
 * every line breaks somewhere else, which is the most visible way a conversion
 * can look wrong even when every word is present.
 */
data class PageSetup(
    val widthPt: Float,
    val heightPt: Float,
    val marginLeftPt: Float,
    val marginRightPt: Float,
    val marginTopPt: Float,
    val marginBottomPt: Float,
    /** Distance from the page edge to the running header and footer. */
    val headerDistancePt: Float = 36f,
    val footerDistancePt: Float = 36f,
) {
    val isPlausible: Boolean
        get() = widthPt in 140f..2600f && heightPt in 140f..2600f &&
            marginLeftPt in 0f..300f && marginRightPt in 0f..300f &&
            marginTopPt in 0f..300f && marginBottomPt in 0f..300f &&
            widthPt - marginLeftPt - marginRightPt > 72f
}

/**
 * A running header or footer.
 *
 * [text] may contain the tokens below, substituted per page at draw time. Page
 * numbers cannot be resolved during parsing because the total is not known until
 * the whole document has been laid out — which is why rendering measures first.
 */
data class RunningText(
    val text: CharSequence,
    val align: TextAlign = TextAlign.START,
    val sizePt: Float = 9f,
) {
    companion object {
        const val PAGE_TOKEN = "PAGE"
        const val PAGES_TOKEN = "PAGES"
    }

    val needsPageCount: Boolean get() = text.contains(PAGES_TOKEN)
}

/** What a parser produces: content plus, where the format states it, page geometry. */
data class ParsedDocument(
    val blocks: List<Block>,
    val pageSetup: PageSetup? = null,
    val header: RunningText? = null,
    val footer: RunningText? = null,
    /** Word omits the header and footer on a title page when this is set. */
    val differentFirstPage: Boolean = false,
)

enum class ParaStyle {
    H1, H2, H3, H4, H5, H6,
    BODY,
    BULLET,
    NUMBERED,
    QUOTE,
    CODE,
}

/**
 * What a conversion kept, approximated, and could not carry.
 *
 * This is the data behind the fidelity report (spec V.3). The rule it enforces is
 * that nothing is ever dropped silently: if the parser cannot represent a chart,
 * the user is told there was a chart.
 */
class ParseNotes {
    val dropped: MutableSet<String> = linkedSetOf()
    val approximated: MutableSet<String> = linkedSetOf()
    val preserved: MutableSet<String> = linkedSetOf()

    /** Weighted against total content volume when scoring. */
    private val penalties = mutableListOf<Int>()

    fun drop(what: String, weight: Int = 6) {
        dropped += what
        penalties += weight
    }

    fun approximate(what: String, weight: Int = 2) {
        approximated += what
        penalties += weight
    }

    fun preserve(what: String) {
        preserved += what
    }

    /**
     * 100 means everything the format expressed came through. The score falls
     * with each unrepresentable feature, scaled down as the document grows: one
     * dropped chart matters more in a two-page memo than in a 300-page book.
     */
    fun fidelity(blockCount: Int): Int {
        if (penalties.isEmpty()) return 100
        val volume = blockCount.coerceAtLeast(1)
        val damage = penalties.sum() * (1.0 + 40.0 / (volume + 40.0))
        return (100 - damage).coerceIn(20.0, 100.0).toInt()
    }
}
