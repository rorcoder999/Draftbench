package com.draftbench.tools.pdftoimages

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.draftbench.tools.image.ImageEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * Feature 11 — PDF → Images.
 *
 * Rendering goes through the platform's [PdfRenderer], which is PDFium already
 * present on the device. Bundling our own copy would have cost ~7 MB per ABI for
 * a capability the OS gives away (spec VII.5.1).
 *
 * Known limits, surfaced in the UI rather than discovered: PdfRenderer refuses
 * password-protected files, and it renders annotations as part of the page.
 */
object PdfToImagesEngine {

    enum class Dpi(val label: String, val value: Int) {
        SCREEN("96 dpi", 96),
        STANDARD("150 dpi", 150),
        HIGH("220 dpi", 220),
        PRINT("300 dpi", 300),
        MAX("600 dpi", 600),
    }

    data class Options(
        val dpi: Dpi = Dpi.STANDARD,
        val format: ImageEngine.OutFormat = ImageEngine.OutFormat.PNG,
        val quality: Int = 90,
        val whiteBackground: Boolean = true,
        val pageRange: String = "",
    )

    data class Report(val pagesWritten: Int, val totalPages: Int, val bytes: Long, val names: List<String>)

    fun pageCount(context: Context, uri: Uri): Int =
        openRenderer(context, uri).use { (_, renderer) -> renderer.pageCount }

    suspend fun render(
        context: Context,
        pdf: Uri,
        treeUri: Uri,
        baseName: String,
        options: Options,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Report = withContext(Dispatchers.Default) {
        val tree = DocumentFile.fromTreeUri(context, treeUri) ?: error("That folder is not writable")

        openRenderer(context, pdf).use { (_, renderer) ->
            val total = renderer.pageCount
            val wanted = parseRange(options.pageRange, total)
            val names = mutableListOf<String>()
            var bytes = 0L

            wanted.forEachIndexed { index, pageIndex ->
                coroutineContext.ensureActive()
                onProgress(index, wanted.size)

                // Pages must be opened one at a time; PdfRenderer allows exactly one.
                val page = renderer.openPage(pageIndex)
                val scale = options.dpi.value / 72f
                val width = (page.width * scale).roundToInt().coerceIn(1, 10_000)
                val height = (page.height * scale).roundToInt().coerceIn(1, 10_000)

                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                // PdfRenderer draws onto transparency. JPEG has no alpha, so an
                // unpainted background would come out black rather than white.
                if (options.whiteBackground) Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()

                val name = "$baseName-p${(pageIndex + 1).toString().padStart(3, '0')}.${options.format.ext}"
                val target = tree.createFile(options.format.mime, name) ?: error("Could not create $name")
                val outcome = context.contentResolver.openOutputStream(target.uri)?.use { out ->
                    ImageEngine.encode(
                        bitmap,
                        ImageEngine.Encoding(format = options.format, quality = options.quality),
                        out,
                    )
                } ?: error("Could not write $name")

                bitmap.recycle()
                names += name
                bytes += outcome.bytes
            }

            onProgress(wanted.size, wanted.size)
            Report(names.size, total, bytes, names)
        }
    }

    /** `1-5, 8, 11-13` → zero-based page indices, clamped and de-duplicated. */
    fun parseRange(spec: String, total: Int): List<Int> {
        if (spec.isBlank()) return (0 until total).toList()
        val out = linkedSetOf<Int>()
        spec.split(',').forEach { part ->
            val piece = part.trim()
            if (piece.isEmpty()) return@forEach
            val dash = piece.indexOf('-', startIndex = 1)
            if (dash > 0) {
                val from = piece.substring(0, dash).trim().toIntOrNull()
                val to = piece.substring(dash + 1).trim().toIntOrNull()
                if (from != null && to != null) {
                    for (p in minOf(from, to)..maxOf(from, to)) {
                        if (p in 1..total) out += p - 1
                    }
                }
            } else {
                piece.toIntOrNull()?.let { if (it in 1..total) out += it - 1 }
            }
        }
        return if (out.isEmpty()) (0 until total).toList() else out.sorted()
    }

    private class RendererHandle(
        val descriptor: ParcelFileDescriptor,
        val renderer: PdfRenderer,
    ) : AutoCloseable {
        operator fun component1() = descriptor
        operator fun component2() = renderer
        override fun close() {
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
        }
    }

    private fun openRenderer(context: Context, uri: Uri): RendererHandle {
        val fd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Cannot open that PDF")
        val renderer = runCatching { PdfRenderer(fd) }.getOrElse {
            runCatching { fd.close() }
            error(
                "This PDF cannot be opened for rendering. Password-protected files " +
                    "are not supported — remove the password first (tool 19).",
            )
        }
        return RendererHandle(fd, renderer)
    }
}
