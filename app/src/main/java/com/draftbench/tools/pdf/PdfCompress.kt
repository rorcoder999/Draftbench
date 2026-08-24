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
 * Two honest modes rather than one magic button:
 *
 * **Lossless** rewrites the file, dropping metadata and unused objects. Text stays
 * text. Savings are modest and entirely safe.
 *
 * **Rasterise** renders each page to a JPEG. Savings are large — often 80% on a
 * scanned document — but the text stops being text: no selecting, no searching,
 * no copying. The UI states that before you commit, because a "compressed" PDF
 * that silently became a stack of pictures is a nasty surprise later.
 */
object PdfCompress {

    enum class Mode(val label: String) {
        LOSSLESS("Lossless"),
        RASTERISE("Rasterise"),
    }

    enum class Dpi(val label: String, val value: Int, val note: String) {
        LOW("96 dpi", 96, "Screen reading only"),
        MEDIUM("150 dpi", 150, "Good for most documents"),
        HIGH("220 dpi", 220, "Close to print quality"),
        PRINT("300 dpi", 300, "Print quality, larger files"),
    }

    data class Options(
        val mode: Mode = Mode.RASTERISE,
        val dpi: Dpi = Dpi.MEDIUM,
        val quality: Int = 70,
        val grayscale: Boolean = false,
    )

    data class Estimate(val bytes: Long, val sourceBytes: Long, val pages: Int) {
        val ratio: Float? get() = if (sourceBytes > 0) bytes.toFloat() / sourceBytes else null
    }

    data class Result(val bytes: Long, val sourceBytes: Long, val pages: Int, val rasterised: Boolean)

    /**
     * Renders one page at the chosen settings and scales the result by the page
     * count (spec I.1: sample, extrapolate, ±15%). Rendering all of them just to
     * predict a size would take as long as doing the job.
     */
    suspend fun estimate(
        context: Context,
        uri: Uri,
        options: Options,
        sourceBytes: Long,
    ): Estimate? = withContext(Dispatchers.IO) {
        if (options.mode == Mode.LOSSLESS) {
            // Lossless savings come from metadata and object cleanup, which is a
            // roughly fixed proportion rather than something worth sampling.
            return@withContext Estimate((sourceBytes * 0.92f).toLong(), sourceBytes, 0)
        }

        val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext null
        descriptor.use { fd ->
            runCatching {
                PdfRenderer(fd).use { renderer ->
                    val pages = renderer.pageCount
                    if (pages == 0) return@use null
                    val sample = renderer.openPage(0)
                    val bitmap = renderPage(sample, options)
                    sample.close()

                    val buffer = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, options.quality, buffer)
                    bitmap.recycle()

                    // Structural overhead: xref, page objects, the catalogue.
                    val perPage = buffer.size().toLong() + 400
                    Estimate(perPage * pages + 1200, sourceBytes, pages)
                }
            }.getOrNull()
        }
    }

    suspend fun compress(
        context: Context,
        uri: Uri,
        password: String?,
        options: Options,
        output: OutputStream,
        sourceBytes: Long,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result = withContext(Dispatchers.IO) {
        if (options.mode == Mode.LOSSLESS) {
            val counting = CountingStream(output)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Cannot read that file")
            PDDocument.load(bytes, password ?: "").use { doc ->
                val info = doc.documentInformation
                info.creator = null
                info.producer = "Draftbench"
                doc.documentCatalog.metadata = null
                doc.save(counting)
                counting.flush()
                return@withContext Result(counting.count, sourceBytes, doc.numberOfPages, false)
            }
        }

        // Rasterising needs the platform renderer, which cannot open encrypted
        // files at all — so say why rather than failing with a null descriptor.
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Cannot open that file")

        val counting = CountingStream(output)
        descriptor.use { fd ->
            val renderer = runCatching { PdfRenderer(fd) }.getOrElse {
                error(
                    "This PDF cannot be rasterised. Password-protected files must have " +
                        "their password removed first (PDF Encryption).",
                )
            }
            renderer.use { source ->
                PDDocument().use { target ->
                    val total = source.pageCount
                    for (index in 0 until total) {
                        coroutineContext.ensureActive()
                        onProgress(index, total)

                        val page = source.openPage(index)
                        val widthPt = page.width.toFloat()
                        val heightPt = page.height.toFloat()
                        val bitmap = renderPage(page, options)
                        page.close()

                        val newPage = PDPage(PDRectangle(widthPt, heightPt))
                        target.addPage(newPage)

                        val image = JPEGFactory.createFromImage(target, bitmap, options.quality / 100f)
                        PDPageContentStream(target, newPage).use { stream ->
                            stream.drawImage(image, 0f, 0f, widthPt, heightPt)
                        }
                        bitmap.recycle()
                    }
                    target.save(counting)
                    counting.flush()
                    onProgress(total, total)
                    Result(counting.count, sourceBytes, total, true)
                }
            }
        }
    }

    private fun renderPage(page: PdfRenderer.Page, options: Options): Bitmap {
        val scale = options.dpi.value / 72f
        val width = (page.width * scale).roundToInt().coerceIn(1, 10_000)
        val height = (page.height * scale).roundToInt().coerceIn(1, 10_000)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // JPEG has no alpha; without a white fill the page comes out black.
        Canvas(bitmap).drawColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

        if (!options.grayscale) return bitmap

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
        override fun close() = delegate.close()
    }
}
