package com.draftbench.tools.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Shared image pipeline for tools 20, 21, 25 and 26.
 *
 * Decode → transform → encode, with every step deterministic (spec IV.2). No
 * model, no inference, no invented pixels: a resize is a resample and says so.
 */
object ImageEngine {

    enum class OutFormat(val label: String, val mime: String, val ext: String, val lossy: Boolean) {
        JPEG("JPEG", "image/jpeg", "jpg", true),
        PNG("PNG", "image/png", "png", false),
        WEBP("WebP", "image/webp", "webp", true),
    }

    enum class ResizeMode(val label: String) {
        LONGEST_EDGE("Longest edge"),
        PERCENT("Percentage"),
        EXACT("Exact size"),
    }

    enum class Flip(val label: String) {
        NONE("None"),
        HORIZONTAL("Horizontal"),
        VERTICAL("Vertical"),
        BOTH("Both"),
    }

    /**
     * Feature 23. Every one of these is a closed-form colour matrix, so the same
     * input and settings always produce identical bytes (spec IV.2).
     */
    data class Adjustments(
        val brightness: Float = 0f, // -100..100
        val contrast: Float = 0f, // -100..100
        val saturation: Float = 0f, // -100..100, -100 is greyscale
        val warmth: Float = 0f, // -100 cool .. 100 warm
    ) {
        val isIdentity: Boolean
            get() = brightness == 0f && contrast == 0f && saturation == 0f && warmth == 0f
    }

    /** Feature 24 — document clean-up. All classical, all deterministic. */
    enum class ScanStyle(val label: String) {
        NONE("Off"),
        GREYSCALE("Greyscale"),
        AUTO_LEVELS("Auto-levels"),
        BLACK_AND_WHITE("Black & white"),
    }

    data class ScanSpec(
        val style: ScanStyle = ScanStyle.NONE,
        /** Ignored when [useOtsu] is set. */
        val threshold: Int = 128,
        val useOtsu: Boolean = true,
    )

    data class Transform(
        val resizeMode: ResizeMode? = null,
        val longestEdge: Int = 1920,
        val percent: Float = 50f,
        val exactWidth: Int = 1080,
        val exactHeight: Int = 1080,
        val keepAspect: Boolean = true,
        val rotationDegrees: Int = 0,
        val flip: Flip = Flip.NONE,
        val applyExif: Boolean = true,
        val adjustments: Adjustments = Adjustments(),
        val scan: ScanSpec = ScanSpec(),
        /** Feature 28. 1 means no enlargement. */
        val enlargeFactor: Int = 1,
        val sharpenAmount: Float = 0.6f,
        /** Feature 30. Null means no denoising. */
        val denoise: ImageFilters.DenoiseKind? = null,
        val denoiseStrength: Int = 40,
        /** Feature 41. */
        val lut: ImageFilters.Lut = ImageFilters.Lut.NONE,
        val lutIntensity: Float = 1f,
    )

    data class Encoding(
        val format: OutFormat = OutFormat.JPEG,
        val quality: Int = 85,
        /** When set, quality is searched for instead of used directly. */
        val targetBytes: Long? = null,
        /** Let a target-size search shrink dimensions once quality bottoms out. */
        val allowDownscale: Boolean = true,
    )

    data class Outcome(
        val name: String,
        val width: Int,
        val height: Int,
        val bytes: Long,
        val qualityUsed: Int,
        val downscaledTo: Float?,
    )

    /** Absolute ceiling so a 200 MP source cannot take the process down. */
    private const val MAX_DECODE_EDGE = 8000

    /**
     * How many pixels we may hold at once, derived from the heap this app is
     * actually allowed rather than from the phone's RAM.
     *
     * Android caps each app's heap independently of device memory, so a 108 MP
     * photo — 12000 × 9000, which is 434 MB decoded at 4 bytes a pixel — will
     * exhaust it on a phone with 8 GB free. A quarter of the heap leaves room for
     * the output bitmap, the encoder's buffer and everything else alive at once.
     */
    private fun maxDecodePixels(): Long {
        val heapBytes = Runtime.getRuntime().maxMemory()
        return ((heapBytes / 4) / 4L).coerceIn(4_000_000L, 40_000_000L)
    }

    fun probe(context: Context, uri: Uri): Pair<Int, Int>? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        return if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }

    fun decode(context: Context, uri: Uri, targetLongEdge: Int?): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not a decodable image" }

        val wanted = (targetLongEdge ?: MAX_DECODE_EDGE).coerceAtMost(MAX_DECODE_EDGE)
        val longEdge = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longEdge / (sample * 2) >= wanted) sample *= 2

        // Edge length alone is not enough: a 12000 x 9000 phone photo passes an
        // 8000 px edge test at sample 2 and still needs 108 MB of heap. Keep
        // halving until the pixel count fits the budget.
        val budget = maxDecodePixels()
        while (
            (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > budget &&
            sample < 64
        ) {
            sample *= 2
        }

        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(
                stream,
                null,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            )
        } ?: error("Cannot open image")
    }

    fun transform(context: Context, uri: Uri, source: Bitmap, t: Transform): Bitmap {
        var bmp = if (t.applyExif) applyExif(context, uri, source) else source

        val (targetW, targetH) = targetSize(bmp.width, bmp.height, t) ?: (bmp.width to bmp.height)
        if (targetW != bmp.width || targetH != bmp.height) {
            val scaled = Bitmap.createScaledBitmap(bmp, targetW.coerceAtLeast(1), targetH.coerceAtLeast(1), true)
            if (scaled != bmp) recycleIfNot(bmp, source)
            bmp = scaled
        }

        if (t.rotationDegrees % 360 != 0 || t.flip != Flip.NONE) {
            val m = Matrix()
            when (t.flip) {
                Flip.HORIZONTAL -> m.postScale(-1f, 1f)
                Flip.VERTICAL -> m.postScale(1f, -1f)
                Flip.BOTH -> m.postScale(-1f, -1f)
                Flip.NONE -> Unit
            }
            if (t.rotationDegrees % 360 != 0) m.postRotate(t.rotationDegrees.toFloat())
            val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (out != bmp) recycleIfNot(bmp, source)
            bmp = out
        }

        if (!t.adjustments.isIdentity) {
            val out = applyAdjustments(bmp, t.adjustments)
            if (out !== bmp) recycleIfNot(bmp, source)
            bmp = out
        }

        // Denoise before enlarging: magnifying noise first then trying to remove it
        // is strictly worse, and slower, than cleaning the smaller image.
        t.denoise?.let { kind ->
            val out = when (kind) {
                ImageFilters.DenoiseKind.MEDIAN -> ImageFilters.medianFilter(bmp)
                ImageFilters.DenoiseKind.SMOOTH ->
                    ImageFilters.smooth(bmp, (t.denoiseStrength / 30).coerceIn(1, 3))
                ImageFilters.DenoiseKind.EDGE_AWARE ->
                    ImageFilters.edgeAwareSmooth(bmp, t.denoiseStrength.coerceIn(5, 160), radius = 2)
            }
            if (out !== bmp) recycleIfNot(bmp, source)
            bmp = out
        }

        if (t.enlargeFactor > 1) {
            val out = ImageFilters.enlarge(bmp, t.enlargeFactor, t.sharpenAmount)
            if (out !== bmp) recycleIfNot(bmp, source)
            bmp = out
        }

        if (t.lut != ImageFilters.Lut.NONE) {
            val out = ImageFilters.applyMatrix(bmp, ImageFilters.gradeMatrix(t.lut, t.lutIntensity))
            if (out !== bmp) recycleIfNot(bmp, source)
            bmp = out
        }

        if (t.scan.style != ScanStyle.NONE) {
            val out = applyScan(bmp, t.scan)
            if (out !== bmp) recycleIfNot(bmp, source)
            bmp = out
        }
        return bmp
    }

    fun applyScan(source: Bitmap, spec: ScanSpec): Bitmap {
        if (spec.style == ScanStyle.NONE) return source
        if (spec.style == ScanStyle.GREYSCALE) {
            return applyAdjustments(source, Adjustments(saturation = -100f))
        }

        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val luma = IntArray(pixels.size)
        val histogram = IntArray(256)
        for (i in pixels.indices) {
            val p = pixels[i]
            // Rec. 601 weights: closer to perceived brightness than a flat mean,
            // which matters for text on tinted paper.
            val y = ((Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000)
                .coerceIn(0, 255)
            luma[i] = y
            histogram[y]++
        }

        when (spec.style) {
            ScanStyle.AUTO_LEVELS -> {
                // Clip the extreme 0.5% at each end before stretching, so one
                // blown highlight or dust speck cannot flatten the whole range.
                val clip = (pixels.size * 0.005).toInt().coerceAtLeast(1)
                var low = 0
                var high = 255
                var seen = 0
                for (v in 0..255) {
                    seen += histogram[v]
                    if (seen > clip) { low = v; break }
                }
                seen = 0
                for (v in 255 downTo 0) {
                    seen += histogram[v]
                    if (seen > clip) { high = v; break }
                }
                if (high <= low) return source

                val lut = IntArray(256) { v ->
                    (((v - low).toFloat() / (high - low) * 255f)).toInt().coerceIn(0, 255)
                }
                for (i in pixels.indices) {
                    val p = pixels[i]
                    pixels[i] = Color.argb(
                        Color.alpha(p),
                        lut[Color.red(p)],
                        lut[Color.green(p)],
                        lut[Color.blue(p)],
                    )
                }
            }

            ScanStyle.BLACK_AND_WHITE -> {
                val cut = if (spec.useOtsu) otsu(histogram, pixels.size) else spec.threshold.coerceIn(1, 254)
                for (i in pixels.indices) {
                    val on = luma[i] >= cut
                    pixels[i] = if (on) Color.WHITE else Color.BLACK
                }
            }

            else -> Unit
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * Otsu's method: pick the threshold that maximises between-class variance.
     * A fixed 50% cut turns a grey photocopy into a black rectangle; this adapts
     * to the actual exposure of the page.
     */
    fun otsu(histogram: IntArray, total: Int): Int {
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

    fun applyAdjustments(source: Bitmap, a: Adjustments): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            0f,
            0f,
            Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrixFor(a)) },
        )
        return out
    }

    /**
     * Order matters: saturation, then contrast about mid-grey, then brightness as
     * a straight offset, then the warmth tilt. Applying contrast without
     * re-centring on 127.5 would darken the image as a side effect.
     */
    fun matrixFor(a: Adjustments): ColorMatrix {
        val result = ColorMatrix()

        val saturation = (1f + a.saturation / 100f).coerceIn(0f, 2f)
        result.postConcat(ColorMatrix().apply { setSaturation(saturation) })

        val contrast = (1f + a.contrast / 100f).coerceIn(0f, 2f)
        val shift = (1f - contrast) * 127.5f
        result.postConcat(
            ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, shift,
                    0f, contrast, 0f, 0f, shift,
                    0f, 0f, contrast, 0f, shift,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )

        val brightness = a.brightness / 100f * 96f
        if (brightness != 0f) {
            result.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, brightness,
                        0f, 1f, 0f, 0f, brightness,
                        0f, 0f, 1f, 0f, brightness,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        }

        val warmth = a.warmth / 100f * 28f
        if (warmth != 0f) {
            result.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, warmth,
                        0f, 1f, 0f, 0f, warmth * 0.25f,
                        0f, 0f, 1f, 0f, -warmth,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        }
        return result
    }

    private fun targetSize(w: Int, h: Int, t: Transform): Pair<Int, Int>? = when (t.resizeMode) {
        null -> null
        ResizeMode.LONGEST_EDGE -> {
            val longEdge = max(w, h)
            if (longEdge <= t.longestEdge) w to h // never upscale by accident
            else {
                val k = t.longestEdge.toFloat() / longEdge
                (w * k).roundToInt() to (h * k).roundToInt()
            }
        }
        ResizeMode.PERCENT -> {
            val k = (t.percent / 100f).coerceIn(0.01f, 4f)
            (w * k).roundToInt() to (h * k).roundToInt()
        }
        ResizeMode.EXACT ->
            if (t.keepAspect) {
                val k = min(t.exactWidth.toFloat() / w, t.exactHeight.toFloat() / h)
                (w * k).roundToInt() to (h * k).roundToInt()
            } else {
                t.exactWidth to t.exactHeight
            }
    }

    /**
     * A phone photo is stored landscape with an orientation tag. JPEG keeps the
     * tag; PNG and WebP have nowhere to put it, so bake the rotation in.
     */
    private fun applyExif(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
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
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    private fun compressFormat(f: OutFormat): Bitmap.CompressFormat = when (f) {
        OutFormat.JPEG -> Bitmap.CompressFormat.JPEG
        OutFormat.PNG -> Bitmap.CompressFormat.PNG
        OutFormat.WEBP ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
            else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
    }

    /** JPEG has no alpha; without this, transparency comes out black. */
    private fun flattenIfNeeded(bitmap: Bitmap, format: OutFormat): Bitmap {
        if (format != OutFormat.JPEG || !bitmap.hasAlpha()) return bitmap
        val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return flat
    }

    fun encode(bitmap: Bitmap, enc: Encoding, out: OutputStream): Outcome {
        val flat = flattenIfNeeded(bitmap, enc.format)
        val target = enc.targetBytes

        if (target == null || !enc.format.lossy) {
            val buffer = ByteArrayOutputStream()
            flat.compress(compressFormat(enc.format), enc.quality, buffer)
            buffer.writeTo(out)
            return Outcome("", flat.width, flat.height, buffer.size().toLong(), enc.quality, null)
        }

        // Binary search on quality first: it degrades the image far less than
        // throwing pixels away, so dimensions are the last resort, not the first.
        var lo = 30
        var hi = 100
        var bestBytes: ByteArray? = null
        var bestQuality = lo
        repeat(7) {
            if (lo > hi) return@repeat
            val mid = (lo + hi) / 2
            val buffer = ByteArrayOutputStream()
            flat.compress(compressFormat(enc.format), mid, buffer)
            val bytes = buffer.toByteArray()
            if (bytes.size <= target) {
                bestBytes = bytes
                bestQuality = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }

        if (bestBytes != null) {
            out.write(bestBytes!!)
            return Outcome("", flat.width, flat.height, bestBytes!!.size.toLong(), bestQuality, null)
        }

        if (!enc.allowDownscale) {
            val buffer = ByteArrayOutputStream()
            flat.compress(compressFormat(enc.format), 30, buffer)
            buffer.writeTo(out)
            return Outcome("", flat.width, flat.height, buffer.size().toLong(), 30, null)
        }

        // Still too big at quality 30. Shrink by the square root of the overshoot,
        // since file size tracks pixel count rather than edge length.
        var working = flat
        var factor = 1f
        var attempt = 0
        while (attempt < 6) {
            val buffer = ByteArrayOutputStream()
            working.compress(compressFormat(enc.format), 62, buffer)
            if (buffer.size() <= target) {
                buffer.writeTo(out)
                return Outcome("", working.width, working.height, buffer.size().toLong(), 62, factor)
            }
            val shrink = sqrt(target.toDouble() / buffer.size()).toFloat().coerceIn(0.35f, 0.92f)
            factor *= shrink
            val next = Bitmap.createScaledBitmap(
                working,
                (working.width * shrink).roundToInt().coerceAtLeast(16),
                (working.height * shrink).roundToInt().coerceAtLeast(16),
                true,
            )
            if (working !== flat && working !== bitmap) working.recycle()
            working = next
            attempt++
        }

        val buffer = ByteArrayOutputStream()
        working.compress(compressFormat(enc.format), 55, buffer)
        buffer.writeTo(out)
        return Outcome("", working.width, working.height, buffer.size().toLong(), 55, factor)
    }

    private fun recycleIfNot(candidate: Bitmap, keep: Bitmap) {
        if (candidate !== keep && !candidate.isRecycled) candidate.recycle()
    }

    /** `photo.jpg` + `-small` + png → `photo-small.png` */
    fun deriveName(source: String?, suffix: String, ext: String, index: Int): String {
        val base = source?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: "image-${index + 1}"
        return "$base$suffix.$ext"
    }
}
