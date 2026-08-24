package com.draftbench.tools.levels

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Feature 34 — Histogram & Levels.
 *
 * A histogram plus a black point, white point and gamma is the whole of classic
 * levels correction, and it is exact arithmetic rather than a guess about what
 * the picture "should" look like.
 */
object LevelsEngine {

    data class Histogram(
        val red: IntArray,
        val green: IntArray,
        val blue: IntArray,
        val luma: IntArray,
        val peak: Int,
    ) {
        // Arrays in a data class: equals/hashCode would compare references, which
        // is misleading. Nothing here relies on them, so make that explicit.
        override fun equals(other: Any?): Boolean = this === other
        override fun hashCode(): Int = System.identityHashCode(this)
    }

    data class Levels(
        val blackPoint: Int = 0,
        val whitePoint: Int = 255,
        val gamma: Float = 1f,
    ) {
        val isIdentity: Boolean get() = blackPoint == 0 && whitePoint == 255 && gamma == 1f
    }

    fun analyse(bitmap: Bitmap): Histogram {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val r = IntArray(256)
        val g = IntArray(256)
        val b = IntArray(256)
        val l = IntArray(256)

        pixels.forEach { p ->
            if (Color.alpha(p) < 24) return@forEach
            val rv = Color.red(p)
            val gv = Color.green(p)
            val bv = Color.blue(p)
            r[rv]++
            g[gv]++
            b[bv]++
            l[((rv * 299 + gv * 587 + bv * 114) / 1000).coerceIn(0, 255)]++
        }

        // Ignore the extreme bins when scaling the chart: a large flat black or
        // white area otherwise squashes everything else to invisibility.
        val peak = (1..254).maxOf { maxOf(r[it], g[it], b[it], l[it]) }.coerceAtLeast(1)
        return Histogram(r, g, b, l, peak)
    }

    fun lut(levels: Levels): IntArray {
        val black = levels.blackPoint.coerceIn(0, 254)
        val white = levels.whitePoint.coerceIn(black + 1, 255)
        val invGamma = 1.0 / levels.gamma.coerceIn(0.1f, 4f).toDouble()
        return IntArray(256) { v ->
            val normalised = ((v - black).toDouble() / (white - black)).coerceIn(0.0, 1.0)
            (normalised.pow(invGamma) * 255.0).roundToInt().coerceIn(0, 255)
        }
    }

    fun apply(source: Bitmap, levels: Levels): Bitmap {
        if (levels.isIdentity) return source
        val table = lut(levels)
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            pixels[i] = Color.argb(
                Color.alpha(p),
                table[Color.red(p)],
                table[Color.green(p)],
                table[Color.blue(p)],
            )
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /** The auto button: same 0.5% clip the scan tool uses, exposed as levels. */
    fun suggest(histogram: Histogram, totalSamples: Int): Levels {
        val clip = (totalSamples * 0.005).toInt().coerceAtLeast(1)
        var low = 0
        var high = 255
        var seen = 0
        for (v in 0..255) {
            seen += histogram.luma[v]
            if (seen > clip) { low = v; break }
        }
        seen = 0
        for (v in 255 downTo 0) {
            seen += histogram.luma[v]
            if (seen > clip) { high = v; break }
        }
        return if (high > low) Levels(low, high, 1f) else Levels()
    }
}
