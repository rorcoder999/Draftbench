package com.draftbench.tools.crop

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Feature 22 — Crop & Aspect.
 *
 * The crop is described in normalised coordinates (0..1 of the source), so the
 * rectangle you position on a 400 px preview applies exactly to a 6000 px
 * original. Working in pixels would round differently at each zoom level.
 */
object CropEngine {

    enum class Ratio(val label: String, val value: Float?) {
        FREE("Free", null),
        SQUARE("1:1", 1f),
        FOUR_THREE("4:3", 4f / 3f),
        THREE_TWO("3:2", 3f / 2f),
        SIXTEEN_NINE("16:9", 16f / 9f),
        NINE_SIXTEEN("9:16", 9f / 16f),
        GOLDEN("Golden", 1.618f),
    }

    /**
     * Official photo sizes, in millimetres at 300 dpi. These are the ones people
     * actually get rejected for, so the output pixel count is fixed rather than
     * left to whatever the crop happened to produce.
     */
    enum class IdPreset(val label: String, val widthMm: Float, val heightMm: Float) {
        NONE("Off", 0f, 0f),
        PASSPORT_35_45("35 × 45 mm", 35f, 45f),
        US_2X2("2 × 2 in", 50.8f, 50.8f),
        VISA_51_51("51 × 51 mm", 51f, 51f),
        INDIA_35_35("35 × 35 mm", 35f, 35f);

        val aspect: Float get() = if (heightMm == 0f) 1f else widthMm / heightMm
        fun pixels(dpi: Int): Pair<Int, Int> =
            (widthMm / 25.4f * dpi).roundToInt() to (heightMm / 25.4f * dpi).roundToInt()
    }

    /** Normalised crop window: centre plus size, all in 0..1 of the source. */
    data class Window(
        val centerX: Float = 0.5f,
        val centerY: Float = 0.5f,
        val scale: Float = 0.8f,
    )

    /**
     * Resolves the window against a real image, honouring the aspect ratio and
     * clamping so the rectangle can never leave the picture.
     */
    fun resolve(sourceW: Int, sourceH: Int, window: Window, aspect: Float?): Rect {
        val scale = window.scale.coerceIn(0.05f, 1f)

        var w: Float
        var h: Float
        if (aspect == null) {
            w = sourceW * scale
            h = sourceH * scale
        } else {
            // Largest rectangle of this aspect that fits, then scaled down.
            val fitW = min(sourceW.toFloat(), sourceH * aspect)
            val fitH = fitW / aspect
            w = fitW * scale
            h = fitH * scale
        }
        w = w.coerceIn(8f, sourceW.toFloat())
        h = h.coerceIn(8f, sourceH.toFloat())

        val halfW = w / 2f
        val halfH = h / 2f
        val cx = (window.centerX * sourceW).coerceIn(halfW, sourceW - halfW)
        val cy = (window.centerY * sourceH).coerceIn(halfH, sourceH - halfH)

        return Rect(
            (cx - halfW).roundToInt().coerceAtLeast(0),
            (cy - halfH).roundToInt().coerceAtLeast(0),
            (cx + halfW).roundToInt().coerceAtMost(sourceW),
            (cy + halfH).roundToInt().coerceAtMost(sourceH),
        )
    }

    fun crop(source: Bitmap, rect: Rect, exactSize: Pair<Int, Int>?): Bitmap {
        val safe = Rect(
            rect.left.coerceIn(0, source.width - 1),
            rect.top.coerceIn(0, source.height - 1),
            rect.right.coerceIn(1, source.width),
            rect.bottom.coerceIn(1, source.height),
        )
        val cropped = Bitmap.createBitmap(
            source,
            safe.left,
            safe.top,
            (safe.width()).coerceAtLeast(1),
            (safe.height()).coerceAtLeast(1),
        )
        if (exactSize == null) return cropped

        val (w, h) = exactSize
        val scaled = Bitmap.createScaledBitmap(cropped, w, h, true)
        if (scaled != cropped) cropped.recycle()
        return scaled
    }
}
