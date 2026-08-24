package com.draftbench.tools.imagestopdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Feature 1 — Images → PDF.
 *
 * Uses the platform's [PdfDocument], so this tool costs zero bytes of dependency
 * (spec VII.5.1). Source bitmaps are embedded at their decoded resolution and
 * placed by transform, so page size is layout, not quality.
 */
object ImagesToPdfEngine {

    /** Page sizes in PostScript points (1/72"). */
    enum class PageSize(val label: String, val widthPt: Float, val heightPt: Float) {
        FIT_IMAGE("Fit image", 0f, 0f),
        A4("A4", 595f, 842f),
        LETTER("Letter", 612f, 792f),
        A5("A5", 420f, 595f),
        A3("A3", 842f, 1191f),
        LEGAL("Legal", 612f, 1008f),
        TABLOID("Tabloid", 792f, 1224f),
    }

    enum class Orientation(val label: String) { AUTO("Auto"), PORTRAIT("Portrait"), LANDSCAPE("Landscape") }

    enum class Quality(val label: String, val dpi: Int) {
        DRAFT("Draft", 96),
        STANDARD("Standard", 150),
        HIGH("High", 220),
        ARCHIVE("Archive", 300),
    }

    enum class Fit(val label: String) {
        CONTAIN("Fit inside page"),
        COVER("Fill page (crops)"),
    }

    data class Options(
        val pageSize: PageSize = PageSize.A4,
        val orientation: Orientation = Orientation.AUTO,
        val quality: Quality = Quality.STANDARD,
        val fit: Fit = Fit.CONTAIN,
        val marginPt: Float = 24f,
    )

    data class Result(val pages: Int, val bytes: Long, val skipped: List<String>)

    /** Absolute guard against a 108 MP phone photo taking the process down. */
    private const val MAX_EDGE_PX = 6000

    suspend fun convert(
        context: Context,
        images: List<Uri>,
        options: Options,
        output: OutputStream,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Result = withContext(Dispatchers.Default) {
        val doc = PdfDocument()
        val skipped = mutableListOf<String>()
        var pageNumber = 0

        try {
            images.forEachIndexed { index, uri ->
                coroutineContext.ensureActive()
                onProgress(index, images.size)

                val bitmap = runCatching { decodeScaled(context, uri, options) }.getOrNull()
                if (bitmap == null) {
                    skipped += uri.lastPathSegment ?: uri.toString()
                    return@forEachIndexed
                }

                val (pageW, pageH) = pageDimensions(bitmap, options)
                val info = PdfDocument.PageInfo.Builder(
                    pageW.roundToInt().coerceAtLeast(1),
                    pageH.roundToInt().coerceAtLeast(1),
                    ++pageNumber,
                ).create()

                val page = doc.startPage(info)
                drawImage(page.canvas, bitmap, pageW, pageH, options)
                doc.finishPage(page)
                bitmap.recycle()
            }

            if (pageNumber == 0) error("No readable images")

            val counting = CountingOutputStream(output)
            doc.writeTo(counting)
            counting.flush()
            onProgress(images.size, images.size)
            Result(pages = pageNumber, bytes = counting.count, skipped = skipped)
        } finally {
            doc.close()
        }
    }

    private fun pageDimensions(bitmap: Bitmap, o: Options): Pair<Float, Float> {
        if (o.pageSize == PageSize.FIT_IMAGE) {
            // 1 px == 1 pt would make a 300 dpi scan enormous on paper, so map the
            // pixel dimensions through the chosen dpi to get a sane physical size.
            val scale = 72f / o.quality.dpi
            return (bitmap.width * scale + o.marginPt * 2) to (bitmap.height * scale + o.marginPt * 2)
        }
        val portrait = o.pageSize.widthPt to o.pageSize.heightPt
        return when (o.orientation) {
            Orientation.PORTRAIT -> portrait
            Orientation.LANDSCAPE -> portrait.second to portrait.first
            Orientation.AUTO ->
                if (bitmap.width > bitmap.height) portrait.second to portrait.first else portrait
        }
    }

    private fun drawImage(canvas: Canvas, bitmap: Bitmap, pageW: Float, pageH: Float, o: Options) {
        val availW = (pageW - o.marginPt * 2).coerceAtLeast(1f)
        val availH = (pageH - o.marginPt * 2).coerceAtLeast(1f)
        val sx = availW / bitmap.width
        val sy = availH / bitmap.height
        val scale = if (o.fit == Fit.COVER) max(sx, sy) else min(sx, sy)

        val drawW = bitmap.width * scale
        val drawH = bitmap.height * scale
        val left = o.marginPt + (availW - drawW) / 2f
        val top = o.marginPt + (availH - drawH) / 2f

        if (o.fit == Fit.COVER) {
            canvas.save()
            canvas.clipRect(o.marginPt, o.marginPt, o.marginPt + availW, o.marginPt + availH)
        }

        val m = Matrix().apply {
            setScale(scale, scale)
            postTranslate(left, top)
        }
        canvas.drawBitmap(bitmap, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))

        if (o.fit == Fit.COVER) canvas.restore()
    }

    /**
     * Decode no larger than the page actually needs. A 12 MP photo placed on A4 at
     * 150 dpi needs ~1240x1750; decoding the full frame would cost 48 MB of heap
     * for pixels that get thrown away.
     */
    private fun decodeScaled(context: Context, uri: Uri, o: Options): Bitmap {
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        require(srcW > 0 && srcH > 0) { "Not a decodable image: $uri" }

        val targetEdge = targetLongEdgePx(o).coerceAtMost(MAX_EDGE_PX)
        val longEdge = max(srcW, srcH)

        var sample = 1
        while (longEdge / (sample * 2) >= targetEdge) sample *= 2

        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(
                stream,
                null,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            )
        } ?: error("Cannot open $uri")

        return applyExifRotation(context, uri, decoded)
    }

    private fun targetLongEdgePx(o: Options): Int {
        val longEdgePt = when (o.pageSize) {
            PageSize.FIT_IMAGE -> 842f
            else -> max(o.pageSize.widthPt, o.pageSize.heightPt)
        } - o.marginPt * 2
        return (longEdgePt / 72f * o.quality.dpi).roundToInt().coerceAtLeast(320)
    }

    /**
     * Feature 21's EXIF rule, applied here too: a phone photo is stored landscape
     * with an orientation tag, and a PDF has nowhere to put that tag.
     */
    private fun applyExifRotation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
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
