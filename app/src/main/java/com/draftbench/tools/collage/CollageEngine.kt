package com.draftbench.tools.collage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import com.draftbench.tools.image.ImageEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Feature 42 — Collage & Grid.
 *
 * Cells are filled rather than letterboxed: each image is centre-cropped to the
 * cell's aspect ratio. Letterboxing a photo grid leaves bands of background that
 * read as a mistake.
 */
object CollageEngine {

    enum class Layout(val label: String, val cols: Int, val rows: Int) {
        SIDE_BY_SIDE("2 × 1", 2, 1),
        STACKED("1 × 2", 1, 2),
        GRID_2X2("2 × 2", 2, 2),
        GRID_3X2("3 × 2", 3, 2),
        GRID_2X3("2 × 3", 2, 3),
        GRID_3X3("3 × 3", 3, 3),
        GRID_4X3("4 × 3", 4, 3),
        STRIP("Filmstrip", 1, 4);

        val capacity: Int get() = cols * rows
    }

    data class Options(
        val layout: Layout = Layout.GRID_2X2,
        val longEdgePx: Int = 2048,
        val spacingPx: Int = 16,
        val outerPaddingPx: Int = 16,
        val cornerRadiusPx: Int = 12,
        val background: Int = android.graphics.Color.WHITE,
        val format: ImageEngine.OutFormat = ImageEngine.OutFormat.JPEG,
        val quality: Int = 92,
    )

    data class Result(val width: Int, val height: Int, val used: Int, val bytes: Long)

    fun canvasSize(o: Options): Pair<Int, Int> {
        val cols = o.layout.cols
        val rows = o.layout.rows
        return if (cols >= rows) {
            val w = o.longEdgePx
            val h = (w.toFloat() * rows / cols).roundToInt()
            w to h
        } else {
            val h = o.longEdgePx
            val w = (h.toFloat() * cols / rows).roundToInt()
            w to h
        }
    }

    suspend fun build(
        context: Context,
        images: List<Uri>,
        options: Options,
        output: java.io.OutputStream,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Result = withContext(Dispatchers.Default) {
        require(images.isNotEmpty()) { "Choose at least one image" }

        val (canvasW, canvasH) = canvasSize(options)
        val cols = options.layout.cols
        val rows = options.layout.rows

        val cellW = (canvasW - options.outerPaddingPx * 2 - options.spacingPx * (cols - 1)).toFloat() / cols
        val cellH = (canvasH - options.outerPaddingPx * 2 - options.spacingPx * (rows - 1)).toFloat() / rows
        require(cellW > 8 && cellH > 8) { "Spacing and padding leave no room for the images" }

        val sheet = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(options.background)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val used = min(images.size, options.layout.capacity)

        for (index in 0 until used) {
            coroutineContext.ensureActive()
            onProgress(index, used)

            val col = index % cols
            val row = index / cols
            val left = options.outerPaddingPx + col * (cellW + options.spacingPx)
            val top = options.outerPaddingPx + row * (cellH + options.spacingPx)
            val destination = RectF(left, top, left + cellW, top + cellH)

            val decoded = runCatching {
                // Decode only as much as the cell can show.
                ImageEngine.decode(context, images[index], max(cellW, cellH).roundToInt())
            }.getOrNull() ?: continue

            val source = centreCrop(decoded.width, decoded.height, cellW / cellH)

            if (options.cornerRadiusPx > 0) {
                canvas.save()
                val path = android.graphics.Path().apply {
                    addRoundRect(
                        destination,
                        options.cornerRadiusPx.toFloat(),
                        options.cornerRadiusPx.toFloat(),
                        android.graphics.Path.Direction.CW,
                    )
                }
                canvas.clipPath(path)
                canvas.drawBitmap(decoded, source, destination, paint)
                canvas.restore()
            } else {
                canvas.drawBitmap(decoded, source, destination, paint)
            }
            decoded.recycle()
        }

        val outcome = ImageEngine.encode(
            sheet,
            ImageEngine.Encoding(format = options.format, quality = options.quality),
            output,
        )
        sheet.recycle()
        onProgress(used, used)
        Result(canvasW, canvasH, used, outcome.bytes)
    }

    /** Largest centred rectangle of the source matching the cell's aspect ratio. */
    private fun centreCrop(width: Int, height: Int, targetAspect: Float): Rect {
        val sourceAspect = width.toFloat() / height
        return if (sourceAspect > targetAspect) {
            val w = (height * targetAspect).roundToInt().coerceAtMost(width)
            val x = (width - w) / 2
            Rect(x, 0, x + w, height)
        } else {
            val h = (width / targetAspect).roundToInt().coerceAtMost(height)
            val y = (height - h) / 2
            Rect(0, y, width, y + h)
        }
    }
}
