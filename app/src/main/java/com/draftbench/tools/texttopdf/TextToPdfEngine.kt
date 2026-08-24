package com.draftbench.tools.texttopdf

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import com.draftbench.tools.office.CsvParser
import com.draftbench.tools.office.DocxParser
import com.draftbench.tools.office.EmlParser
import com.draftbench.tools.office.OdtParser
import com.draftbench.tools.office.OpcPackage
import com.draftbench.tools.office.PptxParser
import com.draftbench.tools.office.XlsxParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.max

/**
 * Feature 35 — Text → PDF.
 *
 * Real, selectable, vector text: [StaticLayout] draws straight onto the PDF
 * canvas, so glyphs land in the file as text rather than as a picture of text.
 * Like tool 1, this uses only platform classes and adds no dependency bytes.
 *
 * Pagination lays each block out once at the content width, then walks its lines
 * and breaks whenever the next line would cross the bottom margin. A block can
 * span pages; a line never splits.
 */
object TextToPdfEngine {

    enum class PageSize(val label: String, val widthPt: Float, val heightPt: Float) {
        A4("A4", 595f, 842f),
        LETTER("Letter", 612f, 792f),
        A5("A5", 420f, 595f),
        LEGAL("Legal", 612f, 1008f),
    }

    enum class FontFamily(val label: String) {
        SERIF("Serif"),
        SANS("Sans"),
        MONO("Mono"),
    }

    data class Options(
        val pageSize: PageSize = PageSize.A4,
        val marginPt: Float = 56f,
        val bodySizePt: Float = 11f,
        val lineSpacing: Float = 1.35f,
        val font: FontFamily = FontFamily.SERIF,
        val pageNumbers: Boolean = true,
        val preserveLineBreaks: Boolean = false,
        val formatOverride: SourceFormat? = null,
        /** PowerPoint only: append each slide's notes after its content. */
        val includeSpeakerNotes: Boolean = false,
        /**
         * Use the source document's page size, margins, font sizes and spacing
         * instead of the settings above. On by default — for an office document
         * the point is to match the original, not to restyle it.
         */
        val followDocumentLayout: Boolean = true,
    )

    data class Result(
        val pages: Int,
        val bytes: Long,
        val format: SourceFormat,
        val charset: String,
        val charsetConfident: Boolean,
        val blocks: Int,
        val dropped: List<String>,
        /** Set when the source stated its own geometry and we followed it. */
        val pageSetup: PageSetup? = null,
        /** Spec V.3 — the fidelity report. */
        val engine: String = "Tier 2 — Native layout",
        val fidelity: Int = 100,
        val preserved: List<String> = emptyList(),
        val approximated: List<String> = emptyList(),
    )

    // Near-black rather than black: on paper #1A1A1A reads softer than pure ink.
    private const val INK = 0xFF1A1A1A.toInt()
    private const val FAINT = 0xFF6B7280.toInt()
    private const val QUOTE_INK = 0xFF44506A.toInt()
    private const val RULE_COLOR = 0xFFCBD2DC.toInt()
    private const val CODE_BG = 0xFFF2F4F7.toInt()
    private const val QUOTE_BAR = 0xFF9AA7BD.toInt()

    private const val CELL_PAD = 5f

    suspend fun convertUri(
        context: Context,
        uri: Uri,
        fileName: String?,
        options: Options,
        output: OutputStream,
        onProgress: (Float) -> Unit = {},
    ): Result {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read the selected file")
        return convertBytes(bytes, fileName, options, output, onProgress)
    }

    suspend fun convertText(
        text: String,
        options: Options,
        output: OutputStream,
        onProgress: (Float) -> Unit = {},
    ): Result = convertBytes(text.toByteArray(Charsets.UTF_8), null, options, output, onProgress)

    private suspend fun convertBytes(
        bytes: ByteArray,
        fileName: String?,
        options: Options,
        output: OutputStream,
        onProgress: (Float) -> Unit,
    ): Result = withContext(Dispatchers.Default) {
        val notes = ParseNotes()

        // Office formats are ZIP packages and must never be text-decoded first.
        val packageFormat = options.formatOverride?.takeIf { it.isPackage }
            ?: TextSource.detectPackageFormat(fileName, bytes)

        if (packageFormat != null) {
            val pkg = OpcPackage.open(bytes)
            val parsed = when (packageFormat) {
                SourceFormat.DOCX -> DocxParser.parse(pkg, notes)
                SourceFormat.ODT -> ParsedDocument(OdtParser.parse(pkg, notes))
                SourceFormat.XLSX -> ParsedDocument(XlsxParser.parse(pkg, notes))
                SourceFormat.PPTX -> ParsedDocument(
                    PptxParser.parse(
                        pkg,
                        notes,
                        PptxParser.Options(includeNotes = options.includeSpeakerNotes),
                    ),
                )
                else -> error("Unsupported package format")
            }
            val blocks = parsed.blocks
            val setup = parsed.pageSetup?.takeIf { options.followDocumentLayout }
            val header = parsed.header?.takeIf { options.followDocumentLayout }
            val footer = parsed.footer?.takeIf { options.followDocumentLayout }

            // "Page 3 of 12" cannot be resolved until the total is known, so lay the
            // document out once into a discarded document to count the pages, then
            // render for real. Only worth it when something actually asks for it.
            val needsCount = header?.needsPageCount == true || footer?.needsPageCount == true
            val total = if (needsCount) {
                runCatching {
                    Renderer(options, setup, header, footer, parsed.differentFirstPage)
                        .run(blocks, NullOutputStream(), {}).first
                }.getOrNull()
            } else {
                null
            }

            val (pages, size) = Renderer(
                options, setup, header, footer, parsed.differentFirstPage, total,
            ).run(blocks, output, onProgress)
            return@withContext Result(
                pages = pages,
                bytes = size,
                format = packageFormat,
                charset = "XML / UTF-8",
                charsetConfident = true,
                blocks = blocks.size,
                pageSetup = setup,
                dropped = notes.dropped.toList(),
                engine = "Tier 2 — Native layout",
                fidelity = notes.fidelity(blocks.size),
                preserved = notes.preserved.toList(),
                approximated = notes.approximated.toList(),
            )
        }

        val decoded = TextSource.decode(bytes)
        val format = options.formatOverride ?: TextSource.detectFormat(fileName, decoded.text)

        val blocks = when (format) {
            SourceFormat.MARKDOWN -> MarkdownParser.parse(decoded.text, notes)
            SourceFormat.HTML -> HtmlConverter.parse(decoded.text, notes)
            SourceFormat.RTF -> RtfConverter.parse(decoded.text, notes)
            SourceFormat.CSV -> CsvParser.parse(decoded.text, notes)
            SourceFormat.EML -> EmlParser.parse(bytes, notes)
            SourceFormat.PLAIN -> PlainConverter.parse(decoded.text, options.preserveLineBreaks)
            else -> error("${format.label} is a package format but the bytes are not an archive")
        }

        val (pages, size) = Renderer(options).run(blocks, output, onProgress)

        Result(
            pages = pages,
            bytes = size,
            format = format,
            charset = decoded.charsetName,
            charsetConfident = decoded.confident,
            blocks = blocks.size,
            dropped = notes.dropped.toList(),
            engine = if (format == SourceFormat.RTF) "Tier 3 — Salvage" else "Tier 2 — Native layout",
            fidelity = notes.fidelity(blocks.size),
            preserved = notes.preserved.toList(),
            approximated = notes.approximated.toList(),
        )
    }

    // ---- rendering ---------------------------------------------------------

    private class Style(val paint: TextPaint, val spaceBefore: Float, val spaceAfter: Float)

    /**
     * Holds the mutable page cursor in one place. The earlier version threaded
     * `y` through closures and lost track of it across page breaks inside tables.
     */
    private class Renderer(
        private val o: Options,
        private val setup: PageSetup? = null,
        private val header: RunningText? = null,
        private val footer: RunningText? = null,
        private val differentFirstPage: Boolean = false,
        /** Total pages, known only after a measure pass. Null suppresses "of N". */
        private val totalPages: Int? = null,
    ) {

        private val doc = PdfDocument()

        // The document's own geometry wins when it states any, because rendering a
        // Letter page onto A4 changes every line break in the file.
        private val pageW = setup?.widthPt ?: o.pageSize.widthPt
        private val pageH = setup?.heightPt ?: o.pageSize.heightPt
        private val marginLeft = setup?.marginLeftPt ?: o.marginPt
        private val marginRight = setup?.marginRightPt ?: o.marginPt
        private val marginTop = setup?.marginTopPt ?: o.marginPt
        private val marginBottom = setup?.marginBottomPt ?: o.marginPt
        private val contentW = pageW - marginLeft - marginRight
        private val bottomLimit = pageH - marginBottom

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = RULE_COLOR
            strokeWidth = 0.7f
            style = Paint.Style.STROKE
        }
        private val numberPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 8.5f
            color = FAINT
            textAlign = Paint.Align.CENTER
        }

        private var pageNumber = 0
        private var page: PdfDocument.Page? = null
        private var y = 0f

        private val canvas: Canvas get() = requireNotNull(page).canvas

        private fun startPage() {
            val info = PdfDocument.PageInfo.Builder(pageW.toInt(), pageH.toInt(), ++pageNumber).create()
            page = doc.startPage(info)
            y = marginTop
            drawRunningText(header, isHeader = true)
        }

        private fun endPage() {
            val p = page ?: return
            drawRunningText(footer, isHeader = false)
            // The app's own page number is redundant once the document supplies one.
            if (o.pageNumbers && footer == null) {
                p.canvas.drawText(pageNumber.toString(), pageW / 2f, pageH - marginBottom * 0.55f, numberPaint)
            }
            doc.finishPage(p)
            page = null
        }

        private fun ensurePage() {
            if (page == null) startPage()
        }

        private fun newPage() {
            endPage()
            startPage()
        }

        suspend fun run(
            blocks: List<Block>,
            output: OutputStream,
            onProgress: (Float) -> Unit,
        ): Pair<Int, Long> {
            require(contentW > 72f) { "Margins leave no room for text" }
            try {
                blocks.forEachIndexed { index, block ->
                    coroutineContext.ensureActive()
                    onProgress(index.toFloat() / max(1, blocks.size))
                    ensurePage()
                    when (block) {
                        is Block.Rule -> drawRule()
                        is Block.Para -> drawParagraph(block)
                        is Block.Table -> drawTable(block)
                        is Block.Image -> drawImage(block)
                        is Block.PageBreak -> if (y > marginTop) newPage()
                    }
                }
                ensurePage() // an empty document is still one page
                endPage()

                val counting = CountingStream(output)
                doc.writeTo(counting)
                counting.flush()
                onProgress(1f)
                return pageNumber to counting.count
            } finally {
                page?.let { doc.finishPage(it) }
                page = null
                doc.close()
            }
        }

        /**
         * Running headers and footers, with PAGE and NUMPAGES resolved for this
         * page. Drawn inside the margin area, at the distance the document asked
         * for, so body text is never displaced by them.
         */
        private fun drawRunningText(running: RunningText?, isHeader: Boolean) {
            val text = running?.text ?: return
            val target = page ?: return
            if (differentFirstPage && pageNumber == 1) return

            val resolved = text.toString()
                .replace(RunningText.PAGE_TOKEN, pageNumber.toString())
                .replace(RunningText.PAGES_TOKEN, totalPages?.toString() ?: pageNumber.toString())
            if (resolved.isBlank()) return

            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = running.sizePt
                color = INK
                typeface = familyOf(o.font)
            }
            val layout = StaticLayout.Builder
                .obtain(resolved, 0, resolved.length, paint, contentW.toInt().coerceAtLeast(40))
                .setAlignment(
                    when (running.align) {
                        TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                        TextAlign.END -> Layout.Alignment.ALIGN_OPPOSITE
                        else -> Layout.Alignment.ALIGN_NORMAL
                    },
                )
                .setIncludePad(false)
                .build()

            val distance = setup?.let { if (isHeader) it.headerDistancePt else it.footerDistancePt } ?: 30f
            val top = if (isHeader) distance else pageH - distance - layout.height

            target.canvas.save()
            target.canvas.translate(marginLeft, top)
            layout.draw(target.canvas)
            target.canvas.restore()
        }

        private fun drawRule() {
            if (y + 18f > bottomLimit) newPage()
            y += 8f
            fill.color = RULE_COLOR
            fill.style = Paint.Style.FILL
            fill.strokeWidth = 0.8f
            canvas.drawLine(marginLeft, y, pageW - marginRight, y, fill)
            y += 10f
        }

        /**
         * Pictures from a DOCX or ODT. The document's own stated size wins when it
         * fits the text column; otherwise the image is scaled down to fit, since a
         * figure wider than the page is worse than a slightly smaller one.
         */
        private fun drawImage(block: Block.Image) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(block.bytes, 0, block.bytes.size, options)
            val pixelW = options.outWidth
            val pixelH = options.outHeight
            if (pixelW <= 0 || pixelH <= 0) return

            val statedW = block.intrinsicWidthPt
            val statedH = block.intrinsicHeightPt
            var drawW: Float
            var drawH: Float
            if (statedW > 4f && statedH > 4f) {
                drawW = statedW
                drawH = statedH
            } else {
                // No stated size: assume the picture was authored at 96 dpi.
                drawW = pixelW * 72f / 96f
                drawH = pixelH * 72f / 96f
            }
            if (drawW > contentW) {
                val k = contentW / drawW
                drawW *= k
                drawH *= k
            }
            val maxHeight = pageH - marginTop - marginBottom
            if (drawH > maxHeight) {
                val k = maxHeight / drawH
                drawW *= k
                drawH *= k
            }

            if (y + drawH > bottomLimit && y > marginTop) newPage()

            // Decode no larger than the placement needs; a 12 MP photo placed at
            // 300 pt wide does not need 4000 px of pixels in memory.
            val targetPx = (drawW / 72f * 200f).toInt().coerceAtLeast(64)
            var sample = 1
            while (pixelW / (sample * 2) >= targetPx) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(
                block.bytes,
                0,
                block.bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return

            val left = marginLeft + (contentW - drawW) / 2f
            canvas.drawBitmap(
                bitmap,
                null,
                RectF(left, y, left + drawW, y + drawH),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
            )
            bitmap.recycle()
            y += drawH + o.bodySizePt * 0.6f
        }

        private fun drawParagraph(block: Block.Para) {
            val style = styleFor(block, o)
            val quoteInset = if (block.style == ParaStyle.QUOTE) 14f else 0f
            val codeInset = if (block.style == ParaStyle.CODE) 10f else 0f
            val left = marginLeft + block.indentPt + quoteInset + codeInset
            val width = (contentW - block.indentPt - quoteInset - codeInset * 2)
                .toInt().coerceAtLeast(40)

            val layout = buildLayout(block, style.paint, width)
            y += style.spaceBefore

            // Never strand a heading at the foot of a page.
            val isHeading = block.style.ordinal <= ParaStyle.H6.ordinal
            if (isHeading && y > marginTop &&
                y + minOf(layout.height, layout.getLineBottom(0) * 2) > bottomLimit
            ) {
                newPage()
            }

            var line = 0
            while (line < layout.lineCount) {
                val top = layout.getLineTop(line)

                // Does even one line fit? If not, and we are not already at the
                // top of a fresh page, break and retry. The y check is what stops
                // a line taller than the page from looping forever.
                if (y + (layout.getLineBottom(line) - top) > bottomLimit && y > marginTop) {
                    newPage()
                    continue
                }

                var last = line
                while (last < layout.lineCount - 1 &&
                    y + (layout.getLineBottom(last + 1) - top) <= bottomLimit
                ) last++

                val segmentH = (layout.getLineBottom(last) - top).toFloat()

                // Document shading first, then our own quote bar or code plate.
                block.backgroundRgb?.let { shade ->
                    fill.style = Paint.Style.FILL
                    fill.color = shade
                    canvas.drawRect(
                        RectF(marginLeft, y - 2f, marginLeft + contentW, y + segmentH + 2f),
                        fill,
                    )
                }
                drawBackdrop(block.style, marginLeft + block.indentPt, y, contentW - block.indentPt, segmentH)

                canvas.save()
                canvas.translate(left, y - top)
                canvas.clipRect(0f, top.toFloat(), width.toFloat(), layout.getLineBottom(last).toFloat())
                layout.draw(canvas)
                canvas.restore()

                y += segmentH
                line = last + 1
            }
            y += style.spaceAfter
        }

        private fun buildLayout(block: Block.Para, paint: TextPaint, width: Int): StaticLayout {
            // A hanging indent keeps a wrapped list item aligned under its own text
            // rather than under its bullet; a first-line indent is the opposite,
            // and Word documents use both.
            val marginSpan = when {
                block.hangingPt > 0f -> LeadingMarginSpan.Standard(0, block.hangingPt.toInt())
                block.firstLineIndentPt > 0f ->
                    LeadingMarginSpan.Standard(block.firstLineIndentPt.toInt(), 0)
                else -> null
            }

            val text: CharSequence = if (marginSpan != null) {
                SpannableStringBuilder(block.text).apply {
                    setSpan(marginSpan, 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
                }
            } else {
                block.text
            }

            val alignment = when (block.align) {
                TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                TextAlign.END -> Layout.Alignment.ALIGN_OPPOSITE
                TextAlign.START, TextAlign.JUSTIFY -> Layout.Alignment.ALIGN_NORMAL
            }

            val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(alignment)
                .setLineSpacing(
                    0f,
                    block.lineMultiple
                        ?: if (block.style == ParaStyle.CODE) 1.2f else o.lineSpacing,
                )
                .setIncludePad(false)

            // Justification is a platform feature from API 26; minSdk here is 28.
            if (block.align == TextAlign.JUSTIFY) {
                builder.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)
            }
            return builder.build()
        }

        private fun drawBackdrop(style: ParaStyle, left: Float, top: Float, width: Float, height: Float) {
            fill.style = Paint.Style.FILL
            when (style) {
                ParaStyle.CODE -> {
                    fill.color = CODE_BG
                    canvas.drawRoundRect(RectF(left, top - 3f, left + width, top + height + 3f), 3f, 3f, fill)
                }
                ParaStyle.QUOTE -> {
                    fill.color = QUOTE_BAR
                    canvas.drawRect(RectF(left, top - 1f, left + 2.5f, top + height + 1f), fill)
                }
                else -> Unit
            }
        }

        /**
         * Rows stay atomic: one that will not fit moves whole to the next page and
         * the header repeats there. A row torn across a page boundary is worse
         * than a page break in an awkward place.
         */
        private fun drawTable(table: Block.Table) {
            val columns = max(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
            if (columns == 0) return

            val family = familyOf(o.font)
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = o.bodySizePt * 0.94f
                color = INK
                typeface = family
            }
            val headPaint = TextPaint(bodyPaint).apply {
                typeface = Typeface.create(family, Typeface.BOLD)
            }

            val widths = documentWidths(table, columns) ?: columnWidths(table, columns, headPaint)
            y += 4f

            // Only style row one as a header when the source says it is one.
            if (table.header.isNotEmpty()) {
                emitRow(
                    table.header,
                    if (table.hasHeader) headPaint else bodyPaint,
                    table.hasHeader,
                    widths,
                    columns,
                    table,
                    0,
                )
            }
            table.rows.forEachIndexed { index, row ->
                emitRow(row, bodyPaint, false, widths, columns, table, index + 1)
            }

            y += o.bodySizePt * 0.6f
        }

        /**
         * The document's own `tblGrid`, scaled to the content width. Word states
         * exact column widths, and honouring them is far closer to the original
         * than measuring the text and guessing.
         */
        private fun documentWidths(table: Block.Table, columns: Int): FloatArray? {
            val stated = table.columnWidthsPt ?: return null
            if (stated.size < columns) return null
            val used = stated.take(columns)
            val total = used.sum()
            if (total <= 1f) return null
            // Scale to fit: a table authored for wider margins would overflow.
            val scale = if (total > contentW) contentW / total else 1f
            return FloatArray(columns) { used[it] * scale }
        }

        private fun columnWidths(table: Block.Table, columns: Int, paint: TextPaint): FloatArray {
            // Proportional to the longest cell, floored so a narrow column stays
            // readable and rescaled so the row always spans the content width.
            val natural = FloatArray(columns) { col ->
                val cells = buildList {
                    table.header.getOrNull(col)?.let { add(it) }
                    table.rows.forEach { r -> r.getOrNull(col)?.let { add(it) } }
                }
                (cells.maxOfOrNull { paint.measureText(it.toString()) } ?: 0f) + CELL_PAD * 2
            }
            val total = natural.sum().coerceAtLeast(1f)
            val minW = contentW / (columns * 2.5f)
            val widths = FloatArray(columns) { (natural[it] / total * contentW).coerceAtLeast(minW) }
            val scale = contentW / widths.sum()
            for (i in widths.indices) widths[i] = widths[i] * scale
            return widths
        }

        private fun emitRow(
            cells: List<CharSequence>,
            paint: TextPaint,
            header: Boolean,
            widths: FloatArray,
            columns: Int,
            table: Block.Table,
            rowIndex: Int,
        ) {
            var layouts = cellLayouts(cells, paint, widths, columns, table)
            var rowH = rowHeight(layouts)

            if (y + rowH > bottomLimit) {
                newPage()
                if (!header && table.header.isNotEmpty() && table.hasHeader) {
                    val headPaint = TextPaint(paint).apply {
                        typeface = Typeface.create(familyOf(o.font), Typeface.BOLD)
                    }
                    val headLayouts = cellLayouts(table.header, headPaint, widths, columns, table)
                    paintRow(headLayouts, rowHeight(headLayouts), widths, true, table, 0)
                }
                layouts = cellLayouts(cells, paint, widths, columns, table)
                rowH = rowHeight(layouts)
            }
            paintRow(layouts, rowH, widths, header, table, rowIndex)
        }

        private fun cellLayouts(
            cells: List<CharSequence>,
            paint: TextPaint,
            widths: FloatArray,
            columns: Int,
            table: Block.Table,
        ): List<StaticLayout> = (0 until columns).map { col ->
            val text = cells.getOrNull(col) ?: ""
            StaticLayout.Builder
                .obtain(text, 0, text.length, paint, (widths[col] - CELL_PAD * 2).toInt().coerceAtLeast(16))
                .setAlignment(
                    when (table.alignments.getOrNull(col) ?: CellAlign.LEFT) {
                        CellAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                        CellAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                        CellAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
                    },
                )
                .setIncludePad(false)
                .build()
        }

        private fun rowHeight(layouts: List<StaticLayout>): Float =
            (layouts.maxOfOrNull { it.height } ?: 0).toFloat() + CELL_PAD * 2

        private fun paintRow(
            layouts: List<StaticLayout>,
            rowH: Float,
            widths: FloatArray,
            header: Boolean,
            table: Block.Table,
            rowIndex: Int,
        ) {
            val shadingRow = table.cellShading?.getOrNull(rowIndex)

            if (header && shadingRow == null) {
                fill.style = Paint.Style.FILL
                fill.color = CODE_BG
                canvas.drawRect(RectF(marginLeft, y, marginLeft + widths.sum(), y + rowH), fill)
            }

            var x = marginLeft
            layouts.forEachIndexed { col, layout ->
                shadingRow?.getOrNull(col)?.let { shade ->
                    fill.style = Paint.Style.FILL
                    fill.color = shade
                    canvas.drawRect(RectF(x, y, x + widths[col], y + rowH), fill)
                }
                canvas.save()
                canvas.translate(x + CELL_PAD, y + CELL_PAD)
                layout.draw(canvas)
                canvas.restore()
                // Only rule the table when the source actually has borders.
                if (table.showGrid) canvas.drawRect(RectF(x, y, x + widths[col], y + rowH), grid)
                x += widths[col]
            }
            y += rowH
        }
    }

    private fun familyOf(f: FontFamily): Typeface = when (f) {
        FontFamily.SERIF -> Typeface.SERIF
        FontFamily.SANS -> Typeface.SANS_SERIF
        FontFamily.MONO -> Typeface.MONOSPACE
    }

    /**
     * The document's own values win wherever it stated them; the app's scale is
     * only a fallback for formats that carry no formatting (plain text, Markdown).
     * This is the whole difference between "same words" and "same document".
     */
    private fun styleFor(block: Block.Para, o: Options): Style {
        val base = o.bodySizePt
        val s = block.style
        val stated = block.sizePt

        val family = when (block.family) {
            FontKind.SERIF -> Typeface.SERIF
            FontKind.SANS -> Typeface.SANS_SERIF
            FontKind.MONO -> Typeface.MONOSPACE
            null -> familyOf(o.font)
        }

        fun paint(size: Float, bold: Boolean = false, mono: Boolean = false, color: Int = INK) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                val requestedBold = bold || block.bold
                val requestedItalic = block.italic
                val weight = when {
                    requestedBold && requestedItalic -> Typeface.BOLD_ITALIC
                    requestedBold -> Typeface.BOLD
                    requestedItalic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                typeface = Typeface.create(if (mono) Typeface.MONOSPACE else family, weight)
            }

        // Fallback scale, used only when the source did not state a size.
        val fallback = when (s) {
            ParaStyle.H1 -> base * 2.0f
            ParaStyle.H2 -> base * 1.6f
            ParaStyle.H3 -> base * 1.32f
            ParaStyle.H4 -> base * 1.15f
            ParaStyle.H5 -> base * 1.05f
            ParaStyle.H6 -> base
            ParaStyle.CODE -> base * 0.88f
            else -> base
        }
        val size = stated ?: fallback

        // Spacing follows the same rule: stated wins, otherwise scale with the size.
        val defaultBefore = when (s) {
            ParaStyle.H1 -> size * 0.7f
            ParaStyle.H2 -> size * 0.6f
            ParaStyle.H3, ParaStyle.H4, ParaStyle.H5, ParaStyle.H6 -> size * 0.55f
            ParaStyle.QUOTE, ParaStyle.CODE -> size * 0.4f
            else -> 0f
        }
        val defaultAfter = when (s) {
            ParaStyle.H1, ParaStyle.H2, ParaStyle.H3, ParaStyle.H4, ParaStyle.H5, ParaStyle.H6 ->
                size * 0.35f
            ParaStyle.BULLET, ParaStyle.NUMBERED -> size * 0.28f
            else -> size * 0.55f
        }

        val bold = s.ordinal <= ParaStyle.H6.ordinal
        val mono = s == ParaStyle.CODE
        val color = when {
            s == ParaStyle.QUOTE -> QUOTE_INK
            s == ParaStyle.H6 && stated == null -> FAINT
            else -> INK
        }

        return Style(
            paint = paint(size, bold = bold, mono = mono, color = color),
            spaceBefore = block.spaceBeforePt ?: defaultBefore,
            spaceAfter = block.spaceAfterPt ?: defaultAfter,
        )
    }

    /** Swallows the measure pass's output; only its page count is wanted. */
    private class NullOutputStream : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    private class CountingStream(private val delegate: OutputStream) : OutputStream() {
        var count: Long = 0
            private set

        override fun write(b: Int) {
            delegate.write(b); count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len); count += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }
}
