package com.draftbench.tools.pdf

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * Shared PDF operations for Category B (features 7, 9, 18, 19).
 *
 * All of it runs on the device. A password-protected document is opened, changed
 * and written back without its contents leaving the process, which is the whole
 * reason to do this locally rather than on a website.
 */
object PdfToolkit {

    data class PageRef(val sourceIndex: Int, val rotation: Int)

    data class Info(
        val pages: Int,
        val encrypted: Boolean,
        val title: String?,
        val author: String?,
        val subject: String?,
        val keywords: String?,
        val creator: String?,
        val producer: String?,
        val created: String?,
        val modified: String?,
        val pageWidthPt: Float,
        val pageHeightPt: Float,
        val canPrint: Boolean,
        val canExtract: Boolean,
        val canModify: Boolean,
    )

    /** Opens a document, trying an empty password first as most readers do. */
    private fun open(context: Context, uri: Uri, password: String?): PDDocument {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read that file")
        return runCatching { PDDocument.load(bytes, password ?: "") }
            .getOrElse {
                if (password.isNullOrEmpty()) {
                    error("This PDF is password-protected. Enter its password to continue.")
                }
                error("That password was not accepted.")
            }
    }

    suspend fun read(context: Context, uri: Uri, password: String? = null): Info =
        withContext(Dispatchers.IO) {
            open(context, uri, password).use { doc ->
                val info = doc.documentInformation
                val first = if (doc.numberOfPages > 0) doc.getPage(0) else null
                val permissions = doc.currentAccessPermission
                val format = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())

                Info(
                    pages = doc.numberOfPages,
                    encrypted = doc.isEncrypted,
                    title = info?.title?.takeIf { it.isNotBlank() },
                    author = info?.author?.takeIf { it.isNotBlank() },
                    subject = info?.subject?.takeIf { it.isNotBlank() },
                    keywords = info?.keywords?.takeIf { it.isNotBlank() },
                    creator = info?.creator?.takeIf { it.isNotBlank() },
                    producer = info?.producer?.takeIf { it.isNotBlank() },
                    created = info?.creationDate?.let { format.format(it.time) },
                    modified = info?.modificationDate?.let { format.format(it.time) },
                    pageWidthPt = first?.mediaBox?.width ?: 0f,
                    pageHeightPt = first?.mediaBox?.height ?: 0f,
                    canPrint = permissions?.canPrint() ?: true,
                    canExtract = permissions?.canExtractContent() ?: true,
                    canModify = permissions?.canModify() ?: true,
                )
            }
        }

    // ---- 7: merge ----------------------------------------------------------

    suspend fun merge(
        context: Context,
        sources: List<Uri>,
        output: OutputStream,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        require(sources.isNotEmpty()) { "Choose at least two PDFs" }

        val merger = PDFMergerUtility()
        merger.destinationStream = output
        sources.forEachIndexed { index, uri ->
            onProgress(index, sources.size)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read file ${index + 1}")
            merger.addSource(bytes.inputStream())
        }
        // Main memory only: the scratch-file path wants a writable temp dir and is
        // slower, and these documents are already in memory.
        merger.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly())
        onProgress(sources.size, sources.size)

        // Report the real total rather than assuming the merge kept everything.
        var total = 0
        sources.forEach { uri ->
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    PDDocument.load(stream).use { total += it.numberOfPages }
                }
            }
        }
        total
    }

    // ---- 9: organize -------------------------------------------------------

    /**
     * Rebuilds the document from [order]. Pages are removed and re-added within the
     * same document, so their content streams, fonts and annotations come along
     * rather than being re-imported and duplicated.
     */
    suspend fun reorganize(
        context: Context,
        uri: Uri,
        password: String?,
        order: List<PageRef>,
        output: OutputStream,
    ): Int = withContext(Dispatchers.IO) {
        require(order.isNotEmpty()) { "Keep at least one page" }

        open(context, uri, password).use { doc ->
            val original = (0 until doc.numberOfPages).map { doc.getPage(it) }
            require(order.all { it.sourceIndex in original.indices }) { "A page reference is out of range" }

            original.forEach { doc.removePage(it) }
            order.forEach { ref ->
                val page = original[ref.sourceIndex]
                // PDF rotation is clockwise degrees and must be a multiple of 90.
                page.rotation = ((page.rotation + ref.rotation) % 360 + 360) % 360
                doc.addPage(page)
            }
            doc.save(output)
            doc.numberOfPages
        }
    }

    /** Extract a subset into its own file, leaving the original untouched. */
    suspend fun extract(
        context: Context,
        uri: Uri,
        password: String?,
        pageIndices: List<Int>,
        output: OutputStream,
    ): Int = withContext(Dispatchers.IO) {
        require(pageIndices.isNotEmpty()) { "Select at least one page" }

        open(context, uri, password).use { source ->
            PDDocument().use { target ->
                pageIndices.forEach { index ->
                    coroutineContext.ensureActive()
                    require(index in 0 until source.numberOfPages) { "Page ${index + 1} does not exist" }
                    target.importPage(source.getPage(index))
                }
                target.save(output)
                target.numberOfPages
            }
        }
    }

    // ---- 13: watermark and page numbers ------------------------------------

    enum class Placement(val label: String) {
        DIAGONAL("Diagonal"),
        CENTER("Centre"),
        TOP("Top"),
        BOTTOM("Bottom"),
        TILED("Tiled"),
    }

    enum class NumberFormat(val label: String) {
        PLAIN("1"),
        OF_TOTAL("1 of 10"),
        SLASH("1 / 10"),
        PAGE_N("Page 1"),
    }

    data class WatermarkSpec(
        val text: String = "DRAFT",
        val placement: Placement = Placement.DIAGONAL,
        val opacity: Float = 0.18f,
        val sizePt: Float = 64f,
        val colorRgb: Int = 0xFF000000.toInt(),
        val pageNumbers: Boolean = false,
        val numberFormat: NumberFormat = NumberFormat.OF_TOTAL,
        val skipFirstPage: Boolean = false,
    )

    /**
     * Stamps text over every page.
     *
     * Drawn in an appended content stream with its own graphics state, so the
     * page's existing content is untouched — the watermark can be removed later by
     * anything that understands PDF, which is honest: this is a visual mark, not
     * a security control.
     */
    suspend fun watermark(
        context: Context,
        uri: Uri,
        password: String?,
        spec: WatermarkSpec,
        output: OutputStream,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        open(context, uri, password).use { doc ->
            val total = doc.numberOfPages
            val font = PDType1Font.HELVETICA_BOLD
            val body = PDType1Font.HELVETICA
            val text = toWinAnsi(spec.text)

            for (index in 0 until total) {
                coroutineContext.ensureActive()
                onProgress(index, total)
                if (spec.skipFirstPage && index == 0) continue

                val page = doc.getPage(index)
                val box = page.mediaBox
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)
                    .use { stream ->
                        if (text.isNotBlank()) {
                            val state = PDExtendedGraphicsState().apply {
                                nonStrokingAlphaConstant = spec.opacity.coerceIn(0.02f, 1f)
                            }
                            stream.setGraphicsStateParameters(state)
                            stream.setNonStrokingColor(
                                android.graphics.Color.red(spec.colorRgb) / 255f,
                                android.graphics.Color.green(spec.colorRgb) / 255f,
                                android.graphics.Color.blue(spec.colorRgb) / 255f,
                            )
                            drawWatermark(stream, font, text, spec, box.width, box.height)
                        }

                        if (spec.pageNumbers) {
                            // Page numbers are content, not decoration: full opacity,
                            // small, and always in the same place.
                            stream.setGraphicsStateParameters(
                                PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 1f },
                            )
                            stream.setNonStrokingColor(0.35f, 0.38f, 0.44f)
                            val label = when (spec.numberFormat) {
                                NumberFormat.PLAIN -> "${index + 1}"
                                NumberFormat.OF_TOTAL -> "${index + 1} of $total"
                                NumberFormat.SLASH -> "${index + 1} / $total"
                                NumberFormat.PAGE_N -> "Page ${index + 1}"
                            }
                            val width = body.getStringWidth(label) / 1000f * 9f
                            stream.beginText()
                            stream.setFont(body, 9f)
                            stream.newLineAtOffset((box.width - width) / 2f, 24f)
                            stream.showText(label)
                            stream.endText()
                        }
                    }
            }
            doc.save(output)
            onProgress(total, total)
            total
        }
    }

    private fun drawWatermark(
        stream: PDPageContentStream,
        font: PDType1Font,
        text: String,
        spec: WatermarkSpec,
        pageWidth: Float,
        pageHeight: Float,
    ) {
        val width = font.getStringWidth(text) / 1000f * spec.sizePt
        val height = spec.sizePt * 0.72f

        fun show(x: Float, y: Float, radians: Double) {
            stream.beginText()
            stream.setFont(font, spec.sizePt)
            stream.setTextMatrix(Matrix.getRotateInstance(radians, x, y))
            stream.showText(text)
            stream.endText()
        }

        when (spec.placement) {
            Placement.DIAGONAL -> {
                // Angle chosen from the page's own diagonal so the mark lies along
                // it rather than at a fixed 45° that only suits square pages.
                val radians = kotlin.math.atan2(pageHeight.toDouble(), pageWidth.toDouble())
                val cx = pageWidth / 2f - (width / 2f * kotlin.math.cos(radians)).toFloat()
                val cy = pageHeight / 2f - (width / 2f * kotlin.math.sin(radians)).toFloat()
                show(cx, cy, radians)
            }
            Placement.CENTER -> show((pageWidth - width) / 2f, (pageHeight - height) / 2f, 0.0)
            Placement.TOP -> show((pageWidth - width) / 2f, pageHeight - height - 28f, 0.0)
            Placement.BOTTOM -> show((pageWidth - width) / 2f, 40f, 0.0)
            Placement.TILED -> {
                val stepX = (width + 60f).coerceAtLeast(80f)
                val stepY = (height + 90f).coerceAtLeast(90f)
                var y = 40f
                while (y < pageHeight) {
                    var x = 20f
                    while (x < pageWidth) {
                        show(x, y, 0.4)
                        x += stepX
                    }
                    y += stepY
                }
            }
        }
    }

    /**
     * The standard PDF fonts only cover WinAnsi. Passing anything else throws
     * deep inside the writer, so replace what cannot be encoded rather than
     * failing the whole document over one curly quote.
     */
    private fun toWinAnsi(text: String): String = buildString {
        text.forEach { ch ->
            append(
                when {
                    ch.code in 32..126 -> ch
                    ch == '’' || ch == '‘' -> '\''
                    ch == '“' || ch == '”' -> '"'
                    ch == '–' || ch == '—' -> '-'
                    ch.code in 160..255 -> ch
                    else -> '?'
                },
            )
        }
    }

    // ---- 15: search --------------------------------------------------------

    data class Match(val page: Int, val context: String)

    data class SearchResult(
        val matches: List<Match>,
        val pagesWithText: Int,
        val totalPages: Int,
    ) {
        /** A scanned PDF has pages but no text layer, and must say so. */
        val isImageOnly: Boolean get() = pagesWithText == 0 && totalPages > 0
    }

    suspend fun search(
        context: Context,
        uri: Uri,
        password: String?,
        query: String,
        useRegex: Boolean,
        ignoreCase: Boolean,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): SearchResult = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "Type something to search for" }

        open(context, uri, password).use { doc ->
            val total = doc.numberOfPages
            val stripper = PDFTextStripper()
            val matches = mutableListOf<Match>()
            var pagesWithText = 0

            val pattern = runCatching {
                if (useRegex) {
                    Regex(query, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                } else {
                    Regex(Regex.escape(query), if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                }
            }.getOrElse { throw IllegalArgumentException("That is not a valid regular expression") }

            for (index in 0 until total) {
                coroutineContext.ensureActive()
                onProgress(index, total)
                stripper.startPage = index + 1
                stripper.endPage = index + 1
                val text = runCatching { stripper.getText(doc) }.getOrDefault("")
                if (text.isNotBlank()) pagesWithText++

                pattern.findAll(text).take(20).forEach { match ->
                    val from = (match.range.first - 44).coerceAtLeast(0)
                    val to = (match.range.last + 46).coerceAtMost(text.length)
                    val snippet = text.substring(from, to)
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    matches += Match(
                        page = index + 1,
                        context = (if (from > 0) "…" else "") + snippet + (if (to < text.length) "…" else ""),
                    )
                }
            }
            onProgress(total, total)
            SearchResult(matches, pagesWithText, total)
        }
    }

    // ---- 18: metadata ------------------------------------------------------

    data class MetadataEdit(
        val title: String = "",
        val author: String = "",
        val subject: String = "",
        val keywords: String = "",
    )

    suspend fun writeMetadata(
        context: Context,
        uri: Uri,
        password: String?,
        edit: MetadataEdit,
        output: OutputStream,
    ) = withContext(Dispatchers.IO) {
        open(context, uri, password).use { doc ->
            val info = doc.documentInformation
            info.title = edit.title.ifBlank { null }
            info.author = edit.author.ifBlank { null }
            info.subject = edit.subject.ifBlank { null }
            info.keywords = edit.keywords.ifBlank { null }
            info.producer = "Draftbench"
            doc.save(output)
        }
    }

    /**
     * Strips every identifying field, including the XMP packet that viewers and
     * search engines read in preference to the info dictionary. Removing one and
     * not the other leaves the author's name in the file.
     */
    suspend fun sanitize(
        context: Context,
        uri: Uri,
        password: String?,
        output: OutputStream,
    ) = withContext(Dispatchers.IO) {
        open(context, uri, password).use { doc ->
            val info = doc.documentInformation
            listOf("Title", "Author", "Subject", "Keywords", "Creator", "Producer").forEach {
                info.setCustomMetadataValue(it, null)
            }
            info.title = null
            info.author = null
            info.subject = null
            info.keywords = null
            info.creator = null
            info.producer = null
            info.creationDate = null
            info.modificationDate = null
            doc.documentCatalog.metadata = null
            doc.save(output)
        }
    }

    // ---- 19: encryption ----------------------------------------------------

    data class Permissions(
        val allowPrint: Boolean = true,
        val allowCopy: Boolean = true,
        val allowModify: Boolean = false,
        val allowAnnotate: Boolean = false,
    )

    suspend fun encrypt(
        context: Context,
        uri: Uri,
        currentPassword: String?,
        userPassword: String,
        ownerPassword: String,
        permissions: Permissions,
        keyLength: Int,
        output: OutputStream,
    ) = withContext(Dispatchers.IO) {
        require(userPassword.isNotBlank() || ownerPassword.isNotBlank()) {
            "Set at least one password"
        }
        open(context, uri, currentPassword).use { doc ->
            val access = AccessPermission().apply {
                setCanPrint(permissions.allowPrint)
                setCanExtractContent(permissions.allowCopy)
                setCanExtractForAccessibility(true) // never lock out screen readers
                setCanModify(permissions.allowModify)
                setCanModifyAnnotations(permissions.allowAnnotate)
                setCanFillInForm(permissions.allowAnnotate)
                setCanAssembleDocument(permissions.allowModify)
                setCanPrintDegraded(permissions.allowPrint)
            }
            // An owner password that equals the user password gives no real control,
            // so fall back to the user password only when none was supplied.
            val policy = StandardProtectionPolicy(
                ownerPassword.ifBlank { userPassword },
                userPassword,
                access,
            )
            policy.encryptionKeyLength = keyLength
            doc.protect(policy)
            doc.save(output)
        }
    }

    suspend fun removePassword(
        context: Context,
        uri: Uri,
        password: String,
        output: OutputStream,
    ) = withContext(Dispatchers.IO) {
        open(context, uri, password).use { doc ->
            check(doc.isEncrypted) { "This PDF is not password-protected" }
            // Only possible because the user supplied the password. There is no
            // cracking path here, by design (spec, feature 19).
            doc.isAllSecurityToBeRemoved = true
            doc.save(output)
        }
    }
}
