package com.draftbench.tools.palette

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Feature 27 — dominant colours and harmonies.
 *
 * k-means, seeded from a fixed constant. A random seed would give a slightly
 * different palette every run for the same photograph, which would quietly break
 * the determinism guarantee in spec IV.2 for the sake of nothing.
 */
object PaletteEngine {

    private const val SEED = 0x44424E43L // "DBNC"
    private const val ITERATIONS = 12

    data class Swatch(val color: Int, val share: Float) {
        val hex: String get() = String.format("#%06X", color and 0xFFFFFF)

        val rgb: String
            get() = "rgb(${Color.red(color)}, ${Color.green(color)}, ${Color.blue(color)})"

        /** Relative luminance per WCAG 2.x, used for the contrast figures. */
        val luminance: Double
            get() {
                fun channel(v: Int): Double {
                    val s = v / 255.0
                    return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
                }
                return 0.2126 * channel(Color.red(color)) +
                    0.7152 * channel(Color.green(color)) +
                    0.0722 * channel(Color.blue(color))
            }

        fun contrastAgainst(other: Int): Double {
            val a = luminance
            val b = Swatch(other, 0f).luminance
            val lighter = max(a, b)
            val darker = min(a, b)
            return (lighter + 0.05) / (darker + 0.05)
        }

        /** Text colour that actually passes on this swatch. */
        val bestTextColor: Int
            get() = if (contrastAgainst(Color.WHITE) >= contrastAgainst(Color.BLACK)) Color.WHITE else Color.BLACK
    }

    data class Harmony(val name: String, val colors: List<Int>)

    fun extract(bitmap: Bitmap, count: Int): List<Swatch> {
        val pixels = samplePixels(bitmap)
        if (pixels.isEmpty()) return emptyList()

        val k = count.coerceIn(2, 16).coerceAtMost(pixels.size)
        var centroids = seedCentroids(pixels, k)
        val assignment = IntArray(pixels.size)

        repeat(ITERATIONS) {
            var moved = false
            pixels.forEachIndexed { i, p ->
                var best = 0
                var bestDist = Long.MAX_VALUE
                centroids.forEachIndexed { c, centroid ->
                    val d = squaredDistance(p, centroid)
                    if (d < bestDist) {
                        bestDist = d
                        best = c
                    }
                }
                if (assignment[i] != best) {
                    assignment[i] = best
                    moved = true
                }
            }
            if (!moved) return@repeat

            val sums = Array(k) { LongArray(3) }
            val counts = IntArray(k)
            pixels.forEachIndexed { i, p ->
                val c = assignment[i]
                sums[c][0] += Color.red(p).toLong()
                sums[c][1] += Color.green(p).toLong()
                sums[c][2] += Color.blue(p).toLong()
                counts[c]++
            }
            centroids = IntArray(k) { c ->
                if (counts[c] == 0) centroids[c]
                else Color.rgb(
                    (sums[c][0] / counts[c]).toInt(),
                    (sums[c][1] / counts[c]).toInt(),
                    (sums[c][2] / counts[c]).toInt(),
                )
            }
        }

        val counts = IntArray(k)
        assignment.forEach { counts[it]++ }
        val total = pixels.size.toFloat()

        return centroids
            .mapIndexed { i, color -> Swatch(color, counts[i] / total) }
            .filter { it.share > 0f }
            .sortedByDescending { it.share }
    }

    /** k-means++ style spread, but with a fixed seed so results are repeatable. */
    private fun seedCentroids(pixels: IntArray, k: Int): IntArray {
        val random = Random(SEED)
        val chosen = IntArray(k)
        chosen[0] = pixels[random.nextInt(pixels.size)]
        for (i in 1 until k) {
            var farthest = pixels[0]
            var farthestDist = -1L
            // Sampling rather than scanning every pixel: enough to spread the
            // seeds well, and keeps this linear in k for large images.
            repeat(min(pixels.size, 1200)) {
                val candidate = pixels[random.nextInt(pixels.size)]
                var nearest = Long.MAX_VALUE
                for (j in 0 until i) nearest = min(nearest, squaredDistance(candidate, chosen[j]))
                if (nearest > farthestDist) {
                    farthestDist = nearest
                    farthest = candidate
                }
            }
            chosen[i] = farthest
        }
        return chosen
    }

    private fun squaredDistance(a: Int, b: Int): Long {
        val dr = (Color.red(a) - Color.red(b)).toLong()
        val dg = (Color.green(a) - Color.green(b)).toLong()
        val dbl = (Color.blue(a) - Color.blue(b)).toLong()
        return dr * dr + dg * dg + dbl * dbl
    }

    private fun samplePixels(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return IntArray(0)
        val buffer = IntArray(w * h)
        bitmap.getPixels(buffer, 0, w, 0, 0, w, h)
        // Drop near-transparent pixels; averaging them in muddies every centroid.
        return buffer.filter { Color.alpha(it) > 24 }.toIntArray()
    }

    fun harmonies(base: Int): List<Harmony> {
        val hsv = FloatArray(3)
        Color.colorToHSV(base, hsv)
        fun shift(deg: Float, satScale: Float = 1f, valScale: Float = 1f): Int {
            val out = floatArrayOf(
                (hsv[0] + deg + 360f) % 360f,
                (hsv[1] * satScale).coerceIn(0f, 1f),
                (hsv[2] * valScale).coerceIn(0f, 1f),
            )
            return Color.HSVToColor(out)
        }
        return listOf(
            Harmony("Complementary", listOf(base, shift(180f))),
            Harmony("Analogous", listOf(shift(-30f), base, shift(30f))),
            Harmony("Triadic", listOf(base, shift(120f), shift(240f))),
            Harmony("Split complementary", listOf(base, shift(150f), shift(210f))),
            Harmony("Shades", listOf(shift(0f, 1f, 0.6f), base, shift(0f, 0.7f, 1.25f))),
        )
    }

    fun hueName(color: Int): String {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        if (hsv[1] < 0.08f) return when {
            hsv[2] < 0.2f -> "near black"
            hsv[2] > 0.9f -> "near white"
            else -> "grey"
        }
        val h = hsv[0]
        return when {
            h < 15 || h >= 345 -> "red"
            h < 45 -> "orange"
            h < 70 -> "yellow"
            h < 165 -> "green"
            h < 200 -> "cyan"
            h < 255 -> "blue"
            h < 290 -> "violet"
            h < 345 -> "magenta"
            else -> "colour"
        }
    }

    fun asCss(swatches: List<Swatch>): String =
        swatches.joinToString("\n") { "${it.hex};  /* ${(it.share * 100).roundToInt()}% */" }
}
