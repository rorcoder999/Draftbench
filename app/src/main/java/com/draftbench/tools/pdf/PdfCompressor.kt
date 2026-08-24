package com.draftbench.tools.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * Feature 12 — Compress PDF.
 *
 * Two honest modes rather than one magic slider:
 *
 * **Lossless** rewrites the file's structure and strips metadata. Modest gains,
 * nothing lost, text stays text.
 *
 * **Rasterise** renders each page to a JPEG. Large gains on scans, and it
 * destroys the text layer — the document becomes pictures of pages, no longer
 * searchable or selectable. That is stated in the UI before you run it, because
 * it is the kind of thing people discover a week later.
 */
object PdfCompressor {

    enum class Mode(val label: String) {
        LOSSLESS("Lossless"),
        RASTERISE("Rasterise"),
    }

    enum class Dpi(val label: String, val value: Int) {
        LOW("96 dpi", 96),
        SCREEN("120 dpi", 120),
        STANDARD("150 dpi", 150),
        PRINT("220 dpi", 220),
    }

    data class Options(
        val mode: Mode = Mode.RASTERISE,
        val dpi: Dpi = Dpi.STANDARD,
        val quality: Int = 70,
        val greyscale: Boolean = false,
        val stripMetadata: Boolean = true,
    )

    data class Result(val bytes: Long, val pages: Int, val originalBytes: Long) {
        val savedFraction: Float
            get() = if (originalBytes > 0) 1f - bytes.toFloat() / originalBytes else 0f
    }

    data class Estimate(val bytes: Long, val originalBytes: Long, val sampledPages: Int) {
        val savedFraction: Float
            get() = if (originalBytes > 0) 1f - bytes.toFloat() / originalBytes else 0f
    }

    /**
     * Renders up to three pages at the chosen settings and scales the result by the
     * page count. Sampling more than one page matters: a cover page is not
     * representative of a document full of photographs.
     */
    suspend fun estimate(
        context: Context,
        uri: Uri,
        options: Options,
        originalBytes: Long,
    ): Estimate? = withContext(Dispatchers.IO) {
        if (options.mode == Mode.LOSSLESS) {
            // Structural savings are content-dependent and modest; do not invent a
            // number, just say what is typical.
            return@withContext null
        }

        val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext null
        descriptor.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val total = renderer.pageCount
                if (total == 0) return@withContext null
                val indices = listOf(0, total / 2, total - 1).distinct().filter { it in 0 until total }

                var sampled = 0L
                indices.forEach { index ->
                    val page = renderer.openPage(index)
                    val bitmap = renderPage(page, options)
                    page.close()
                    val buffer = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, options.quality, buffer)
                    bitmap.recycle()
                    sampled += buffer.size()
                }
                val perPage = sampled / indices.size
                // ~2 KB of per-page object overhead, plus a small fixed header.
                Estimate(perPage * total + 2048L * total + 4096, originalBytes, indices.size)
            }
        }
    }

    suspend fun compress(
        context: Context,
        uri: Uri,
        options: Options,
        output: OutputStream,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result = withContext(Dispatchers.IO) {
        val originalBytes = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            ?: 0L

        if (options.mode == Mode.LOSSLESS) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Cannot read that file")
            val counting = CountingStream(output)
            PDDocument.load(bytes).use { doc ->
                if (options.stripMetadata) {
                    doc.documentInformation.let { info ->
                        info.title = null
                        info.author = null
                        info.subject = null
                        info.keywords = null
                        info.creator = null
                        info.producer = "Draftbench"
                    }
                    doc.documentCatalog.metadata = null
                }
                onProgress(doc.numberOfPages / 2, doc.numberOfPages)
                doc.save(counting)
                onProgress(doc.numberOfPages, doc.numberOfPages)
                return@withContext Result(counting.count, doc.numberOfPages, originalBytes)
            }
        }

        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Cannot open that PDF")
        val counting = CountingStream(output)

        descriptor.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val total = renderer.pageCount
                PDDocument().use { out ->
                    for (index in 0 until total) {
                        coroutineContext.ensureActive()
                        onProgress(index, total)

                        val page = renderer.openPage(index)
                        // Keep the original page size in points so the document still
                        // prints at the right physical dimensions.
                        val widthPt = page.width.toFloat()
                        val heightPt = page.height.toFloat()
                        val bitmap = renderPage(page, options)
                        page.close()

                        val newPage = PDPage(PDRectangle(widthPt, heightPt))
                        out.addPage(newPage)
                        val image = JPEGFactory.createFromImage(out, bitmap, options.quality / 100f)
                        PDPageContentStream(out, newPage).use { stream ->
                            stream.drawImage(image, 0f, 0f, widthPt, heightPt)
                        }
                        bitmap.recycle()
                    }
                    out.save(counting)
                    onProgress(total, total)
                    Result(counting.count, total, originalBytes)
                }
            }
        }
    }

    private fun renderPage(page: PdfRenderer.Page, options: Options): Bitmap {
        val scale = options.dpi.value / 72f
        val width = (page.width * scale).roundToInt().coerceIn(1, 6000)
        val height = (page.height * scale).roundToInt().coerceIn(1, 6000)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // JPEG has no alpha, and PdfRenderer draws onto transparency.
        Canvas(bitmap).drawColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

        if (!options.greyscale) return bitmap

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            val p = pixels[i]
            val y = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
            pixels[i] = Color.rgb(y, y, y)
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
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
    }
}
