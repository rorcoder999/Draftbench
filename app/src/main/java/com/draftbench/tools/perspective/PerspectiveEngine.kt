package com.draftbench.tools.perspective

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Features 6 and 33 — perspective correction.
 *
 * The warp itself is the platform's [Matrix.setPolyToPoly], which handles a true
 * four-point projective transform. Hand-rolling a homography would add a hundred
 * lines of matrix arithmetic to reimplement something the graphics stack already
 * does in hardware.
 *
 * Corner detection is deliberately simple and deliberately labelled as a guess:
 * threshold the page away from its background, then take the extreme points along
 * each diagonal. It works on a document lying on a contrasting surface — which is
 * the case people photograph — and it fails visibly rather than subtly, so the
 * corner handles are always there to correct it.
 */
object PerspectiveEngine {

    /** Corners in 0..1 of the source, clockwise from the top left. */
    data class Quad(
        val topLeft: Pair<Float, Float>,
        val topRight: Pair<Float, Float>,
        val bottomRight: Pair<Float, Float>,
        val bottomLeft: Pair<Float, Float>,
    ) {
        fun asList() = listOf(topLeft, topRight, bottomRight, bottomLeft)

        fun replacing(index: Int, x: Float, y: Float): Quad {
            val point = x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
            return when (index) {
                0 -> copy(topLeft = point)
                1 -> copy(topRight = point)
                2 -> copy(bottomRight = point)
                else -> copy(bottomLeft = point)
            }
        }

        companion object {
            val FULL = Quad(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f)

            /** A slightly inset default, so the handles are visible to grab. */
            val INSET = Quad(0.08f to 0.08f, 0.92f to 0.08f, 0.92f to 0.92f, 0.08f to 0.92f)
        }
    }

    /**
     * Finds the page in a photograph.
     *
     * Otsu splits the image into page and background; whichever side the centre
     * pixel falls on is taken to be the page, because a photograph of a document
     * has the document in the middle. Corners are then the points furthest along
     * each diagonal, which is exact for a convex quadrilateral and close enough
     * for one with slightly curled edges.
     */
    fun detect(source: Bitmap): Quad? {
        val scale = 360f / max(source.width, source.height)
        val width = (source.width * scale).roundToInt().coerceAtLeast(24)
        val height = (source.height * scale).roundToInt().coerceAtLeast(24)
        val small = Bitmap.createScaledBitmap(source, width, height, true)

        val pixels = IntArray(width * height)
        small.getPixels(pixels, 0, width, 0, 0, width, height)
        if (small != source) small.recycle()

        val luma = IntArray(pixels.size)
        val histogram = IntArray(256)
        for (i in pixels.indices) {
            val p = pixels[i]
            val y = ((Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000)
                .coerceIn(0, 255)
            luma[i] = y
            histogram[y]++
        }

        val threshold = otsu(histogram, pixels.size)
        val centreIsBright = luma[(height / 2) * width + width / 2] >= threshold

        var tlBest = Int.MAX_VALUE
        var brBest = Int.MIN_VALUE
        var trBest = Int.MIN_VALUE
        var blBest = Int.MAX_VALUE
        var tl = 0 to 0
        var br = 0 to 0
        var tr = 0 to 0
        var bl = 0 to 0
        var count = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val bright = luma[y * width + x] >= threshold
                if (bright != centreIsBright) continue
                count++
                val sum = x + y
                val diff = x - y
                if (sum < tlBest) { tlBest = sum; tl = x to y }
                if (sum > brBest) { brBest = sum; br = x to y }
                if (diff > trBest) { trBest = diff; tr = x to y }
                if (diff < blBest) { blBest = diff; bl = x to y }
            }
        }

        // A detection covering almost everything or almost nothing has found the
        // background, not a page. Better to offer no guess than a wrong one.
        val coverage = count.toFloat() / pixels.size
        if (coverage < 0.12f || coverage > 0.97f) return null

        fun norm(point: Pair<Int, Int>) =
            (point.first.toFloat() / width) to (point.second.toFloat() / height)

        val quad = Quad(norm(tl), norm(tr), norm(br), norm(bl))
        return if (isPlausible(quad)) quad else null
    }

    /** Rejects degenerate results — a sliver or a near-line is not a page. */
    private fun isPlausible(quad: Quad): Boolean {
        val points = quad.asList()
        val width = max(
            distance(points[0], points[1]),
            distance(points[3], points[2]),
        )
        val height = max(
            distance(points[0], points[3]),
            distance(points[1], points[2]),
        )
        if (width < 0.25f || height < 0.25f) return false
        val ratio = width / height
        return ratio in 0.15f..6.5f
    }

    private fun distance(a: Pair<Float, Float>, b: Pair<Float, Float>) =
        hypot(a.first - b.first, a.second - b.second)

    private fun otsu(histogram: IntArray, total: Int): Int {
        var sum = 0.0
        for (v in 0..255) sum += v.toDouble() * histogram[v]
        var sumBackground = 0.0
        var weightBackground = 0
        var best = 128
        var bestVariance = -1.0
        for (v in 0..255) {
            weightBackground += histogram[v]
            if (weightBackground == 0) continue
            val weightForeground = total - weightBackground
            if (weightForeground == 0) break
            sumBackground += v.toDouble() * histogram[v]
            val meanBackground = sumBackground / weightBackground
            val meanForeground = (sum - sumBackground) / weightForeground
            val between = weightBackground.toDouble() * weightForeground *
                (meanBackground - meanForeground) * (meanBackground - meanForeground)
            if (between > bestVariance) {
                bestVariance = between
                best = v
            }
        }
        return best
    }

    /**
     * Straightens the quad into a rectangle.
     *
     * Output size comes from the longest opposing edges, so a page photographed
     * at an angle keeps the resolution of its nearest edge instead of being
     * squashed to the size of the far one.
     */
    fun correct(source: Bitmap, quad: Quad, maxEdge: Int = 3000): Bitmap {
        val points = quad.asList().map { (x, y) -> x * source.width to y * source.height }

        val topWidth = distance(points[0], points[1])
        val bottomWidth = distance(points[3], points[2])
        val leftHeight = distance(points[0], points[3])
        val rightHeight = distance(points[1], points[2])

        var width = max(topWidth, bottomWidth).roundToInt().coerceAtLeast(16)
        var height = max(leftHeight, rightHeight).roundToInt().coerceAtLeast(16)

        val longest = max(width, height)
        if (longest > maxEdge) {
            val k = maxEdge.toFloat() / longest
            width = (width * k).roundToInt().coerceAtLeast(16)
            height = (height * k).roundToInt().coerceAtLeast(16)
        }

        val src = floatArrayOf(
            points[0].first, points[0].second,
            points[1].first, points[1].second,
            points[2].first, points[2].second,
            points[3].first, points[3].second,
        )
        val dst = floatArrayOf(
            0f, 0f,
            width.toFloat(), 0f,
            width.toFloat(), height.toFloat(),
            0f, height.toFloat(),
        )

        val matrix = Matrix()
        // Four point pairs is the maximum setPolyToPoly accepts, and exactly what
        // a projective transform needs.
        if (!matrix.setPolyToPoly(src, 0, dst, 0, 4)) {
            error("Those corners do not describe a shape that can be flattened")
        }

        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }

    /** Feature 33's simple case: rotate a level horizon without changing shape. */
    fun straighten(source: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return source
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }
}
