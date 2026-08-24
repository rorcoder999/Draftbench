package com.draftbench.tools.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Classical pixel operations for features 28, 29, 30 and 41.
 *
 * Every one of these is an explicit algorithm with parameters you can see. None
 * of them invents content: the enlarger resamples, the denoiser averages, the
 * background remover measures colour distance. That is the whole point of the
 * no-ML position (spec IV.2) — you can predict what each will do to your image.
 */
object ImageFilters {

    /** Above this, a full-resolution pass costs more time and heap than it is worth. */
    const val MAX_WORKING_PIXELS = 32_000_000L

    // ---- 28: enlargement ---------------------------------------------------

    enum class Upscale(val label: String, val factor: Int) {
        X2("2×", 2),
        X4("4×", 4),
    }

    /**
     * Enlargement in repeated 2× steps with sharpening between them.
     *
     * Doing 4× as two 2× passes beats one 4× jump: each step has more neighbouring
     * detail to work from. There is still no new information in the result — the
     * UI says so, because a sharper large blur is not the same as detail.
     */
    fun enlarge(source: Bitmap, factor: Int, sharpenAmount: Float): Bitmap {
        var current = source
        var applied = 1
        while (applied < factor) {
            val nextW = current.width * 2
            val nextH = current.height * 2
            if (nextW.toLong() * nextH > MAX_WORKING_PIXELS) break

            val scaled = Bitmap.createScaledBitmap(current, nextW, nextH, true)
            if (current !== source && !current.isRecycled) current.recycle()
            current = if (sharpenAmount > 0f) {
                val sharpened = unsharpMask(scaled, sharpenAmount, radius = 1)
                if (sharpened !== scaled) scaled.recycle()
                sharpened
            } else {
                scaled
            }
            applied *= 2
        }
        return current
    }

    /**
     * Unsharp mask: subtract a blurred copy from the original to lift edges.
     * `out = src + amount * (src - blur)`, clamped.
     */
    fun unsharpMask(source: Bitmap, amount: Float, radius: Int): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val blurred = pixels.copyOf()
        boxBlur(blurred, w, h, radius)

        for (i in pixels.indices) {
            val p = pixels[i]
            val b = blurred[i]
            pixels[i] = Color.argb(
                Color.alpha(p),
                sharpen(Color.red(p), Color.red(b), amount),
                sharpen(Color.green(p), Color.green(b), amount),
                sharpen(Color.blue(p), Color.blue(b), amount),
            )
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun sharpen(original: Int, blurred: Int, amount: Float): Int =
        (original + amount * (original - blurred)).roundToInt().coerceIn(0, 255)

    /** Separable box blur — two O(n) passes instead of one O(n·r²). */
    private fun boxBlur(pixels: IntArray, w: Int, h: Int, radius: Int) {
        if (radius < 1) return
        val temp = IntArray(pixels.size)
        blurPass(pixels, temp, w, h, radius, horizontal = true)
        blurPass(temp, pixels, w, h, radius, horizontal = false)
    }

    private fun blurPass(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int, horizontal: Boolean) {
        val outer = if (horizontal) h else w
        val inner = if (horizontal) w else h
        for (o in 0 until outer) {
            for (i in 0 until inner) {
                var r = 0
                var g = 0
                var b = 0
                var a = 0
                var count = 0
                for (k in -radius..radius) {
                    val j = i + k
                    if (j < 0 || j >= inner) continue
                    val index = if (horizontal) o * w + j else j * w + o
                    val p = src[index]
                    a += Color.alpha(p)
                    r += Color.red(p)
                    g += Color.green(p)
                    b += Color.blue(p)
                    count++
                }
                val index = if (horizontal) o * w + i else i * w + o
                dst[index] = Color.argb(a / count, r / count, g / count, b / count)
            }
        }
    }

    // ---- 30: denoise -------------------------------------------------------

    enum class DenoiseKind(val label: String, val detail: String) {
        MEDIAN("Median", "Best for speckle and salt-and-pepper noise"),
        SMOOTH("Smooth", "Averages gently; softens JPEG blocking"),
        EDGE_AWARE("Edge-aware", "Averages flat areas, leaves edges alone"),
    }

    /**
     * Median of a 3×3 neighbourhood. Unlike an average it discards outliers
     * entirely, which is why a single bright dust speck disappears rather than
     * smearing into a grey smudge.
     */
    fun medianFilter(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val src = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)
        val dst = IntArray(w * h)

        val r = IntArray(9)
        val g = IntArray(9)
        val b = IntArray(9)

        for (y in 0 until h) {
            for (x in 0 until w) {
                var n = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        val p = src[yy * w + xx]
                        r[n] = Color.red(p)
                        g[n] = Color.green(p)
                        b[n] = Color.blue(p)
                        n++
                    }
                }
                dst[y * w + x] = Color.argb(
                    Color.alpha(src[y * w + x]),
                    median9(r),
                    median9(g),
                    median9(b),
                )
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }

    /** Insertion sort on nine values beats a general sort at this size. */
    private fun median9(values: IntArray): Int {
        for (i in 1 until 9) {
            val key = values[i]
            var j = i - 1
            while (j >= 0 && values[j] > key) {
                values[j + 1] = values[j]
                j--
            }
            values[j + 1] = key
        }
        return values[4]
    }

    /**
     * Edge-aware smoothing: a neighbour only contributes when its colour is close
     * to the centre pixel's, so flat areas average and edges survive. This is the
     * range-weight half of a bilateral filter, without the spatial Gaussian.
     */
    fun edgeAwareSmooth(source: Bitmap, threshold: Int, radius: Int): Bitmap {
        val w = source.width
        val h = source.height
        val src = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)
        val dst = IntArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val centre = src[y * w + x]
                val cr = Color.red(centre)
                val cg = Color.green(centre)
                val cb = Color.blue(centre)
                var r = 0
                var g = 0
                var b = 0
                var count = 0

                for (dy in -radius..radius) {
                    val yy = y + dy
                    if (yy < 0 || yy >= h) continue
                    for (dx in -radius..radius) {
                        val xx = x + dx
                        if (xx < 0 || xx >= w) continue
                        val p = src[yy * w + xx]
                        val distance = abs(Color.red(p) - cr) +
                            abs(Color.green(p) - cg) + abs(Color.blue(p) - cb)
                        if (distance <= threshold) {
                            r += Color.red(p)
                            g += Color.green(p)
                            b += Color.blue(p)
                            count++
                        }
                    }
                }
                dst[y * w + x] = if (count == 0) centre
                else Color.argb(Color.alpha(centre), r / count, g / count, b / count)
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }

    fun smooth(source: Bitmap, radius: Int): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        boxBlur(pixels, w, h, radius)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    // ---- 41: colour grading ------------------------------------------------

    enum class Lut(val label: String) {
        NONE("Original"),
        CINEMATIC("Cinematic"),
        VINTAGE("Vintage"),
        COOL("Cool"),
        WARM("Warm"),
        MONO("B&W"),
        SEPIA("Sepia"),
        FADED("Faded"),
        PUNCH("Punch"),
    }

    /**
     * Each grade is a 4×5 colour matrix, mixed with identity by [intensity] so the
     * slider is a true blend rather than an on/off switch.
     */
    fun gradeMatrix(lut: Lut, intensity: Float): ColorMatrix {
        val target = when (lut) {
            Lut.NONE -> return ColorMatrix()
            Lut.CINEMATIC -> floatArrayOf(
                1.05f, 0f, 0f, 0f, -8f,
                0f, 1.0f, 0.03f, 0f, -4f,
                0f, 0.05f, 1.1f, 0f, 10f,
                0f, 0f, 0f, 1f, 0f,
            )
            Lut.VINTAGE -> floatArrayOf(
                0.95f, 0.12f, 0.05f, 0f, 8f,
                0.05f, 0.9f, 0.05f, 0f, 6f,
                0.05f, 0.08f, 0.8f, 0f, 4f,
                0f, 0f, 0f, 1f, 0f,
            )
            Lut.COOL -> floatArrayOf(
                0.92f, 0f, 0f, 0f, -4f,
                0f, 0.98f, 0f, 0f, 0f,
                0f, 0f, 1.12f, 0f, 8f,
                0f, 0f, 0f, 1f, 0f,
            )
            Lut.WARM -> floatArrayOf(
                1.12f, 0f, 0f, 0f, 10f,
                0f, 1.02f, 0f, 0f, 2f,
                0f, 0f, 0.9f, 0f, -8f,
                0f, 0f, 0f, 1f, 0f,
            )
            Lut.MONO -> floatArrayOf(
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
            Lut.SEPIA -> floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
            Lut.FADED -> floatArrayOf(
                0.85f, 0f, 0f, 0f, 28f,
                0f, 0.85f, 0f, 0f, 26f,
                0f, 0f, 0.88f, 0f, 24f,
                0f, 0f, 0f, 1f, 0f,
            )
            Lut.PUNCH -> floatArrayOf(
                1.25f, -0.1f, -0.1f, 0f, -8f,
                -0.08f, 1.22f, -0.08f, 0f, -8f,
                -0.08f, -0.1f, 1.25f, 0f, -8f,
                0f, 0f, 0f, 1f, 0f,
            )
        }

        val identity = floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        val t = intensity.coerceIn(0f, 1f)
        val mixed = FloatArray(20) { identity[it] + (target[it] - identity[it]) * t }
        return ColorMatrix(mixed)
    }

    fun applyMatrix(source: Bitmap, matrix: ColorMatrix): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            0f,
            0f,
            Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) },
        )
        return out
    }

    // ---- 29: background removal --------------------------------------------

    data class KeyResult(val bitmap: Bitmap, val removedFraction: Float)

    /**
     * Colour-range keying, seeded from the image's own corners.
     *
     * Deliberately simple and predictable: a pixel is removed when its colour is
     * within [tolerance] of the sampled background. It excels on a plain or studio
     * backdrop and will not cope with a cluttered room — the UI reports how much it
     * removed so an obviously wrong result is visible before saving.
     */
    fun removeBackground(
        source: Bitmap,
        tolerance: Int,
        featherRange: Int,
        replacement: Int?,
        sampled: Int?,
    ): KeyResult {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val key = sampled ?: averageCorners(pixels, w, h)
        val kr = Color.red(key)
        val kg = Color.green(key)
        val kb = Color.blue(key)

        var removed = 0
        for (i in pixels.indices) {
            val p = pixels[i]
            val distance = sqrt(
                (((Color.red(p) - kr) * (Color.red(p) - kr)) +
                    ((Color.green(p) - kg) * (Color.green(p) - kg)) +
                    ((Color.blue(p) - kb) * (Color.blue(p) - kb))).toDouble(),
            ).toInt()

            val alpha = when {
                distance <= tolerance -> 0
                featherRange > 0 && distance <= tolerance + featherRange ->
                    // Ramp the edge so the cut-out does not look stencilled.
                    ((distance - tolerance).toFloat() / featherRange * 255).roundToInt().coerceIn(0, 255)
                else -> 255
            }

            if (alpha == 0) removed++
            pixels[i] = when {
                replacement != null && alpha < 255 ->
                    blend(replacement, p, alpha / 255f)
                else -> (alpha shl 24) or (p and 0x00FFFFFF)
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return KeyResult(out, removed.toFloat() / pixels.size)
    }

    private fun blend(background: Int, foreground: Int, alpha: Float): Int = Color.argb(
        255,
        (Color.red(background) * (1 - alpha) + Color.red(foreground) * alpha).roundToInt().coerceIn(0, 255),
        (Color.green(background) * (1 - alpha) + Color.green(foreground) * alpha).roundToInt().coerceIn(0, 255),
        (Color.blue(background) * (1 - alpha) + Color.blue(foreground) * alpha).roundToInt().coerceIn(0, 255),
    )

    /** Corners are the least likely part of a photo to contain the subject. */
    fun averageCorners(pixels: IntArray, w: Int, h: Int): Int {
        val patch = max(2, min(w, h) / 24)
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0L

        fun sample(x0: Int, y0: Int) {
            for (y in y0 until min(y0 + patch, h)) {
                for (x in x0 until min(x0 + patch, w)) {
                    val p = pixels[y * w + x]
                    r += Color.red(p)
                    g += Color.green(p)
                    b += Color.blue(p)
                    count++
                }
            }
        }
        sample(0, 0)
        sample(w - patch, 0)
        sample(0, h - patch)
        sample(w - patch, h - patch)

        if (count == 0L) return Color.WHITE
        return Color.rgb((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    }
}
