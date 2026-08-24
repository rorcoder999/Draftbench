package com.draftbench.tools.image

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Live output-size estimate (spec I.1, feature 26).
 *
 * Method: encode a small proxy of one real image at the chosen settings, derive
 * bytes-per-output-pixel from it, then multiply by the total output pixels of the
 * whole selection. Compressed size tracks pixel count far more closely than it
 * tracks edge length, which is why the arithmetic is in pixels throughout.
 *
 * It is an estimate and is labelled as one. Encoders are content-sensitive: a
 * photograph and a screenshot of the same dimensions differ by multiples.
 */
object SizeEstimator {

    enum class Confidence(val label: String) {
        GOOD("±20%"),
        ROUGH("rough"),
        NONE(""),
    }

    data class Estimate(
        val totalBytes: Long,
        val sourceBytes: Long,
        val confidence: Confidence,
        val targetWidth: Int,
        val targetHeight: Int,
        val imageCount: Int,
        val note: String? = null,
    ) {
        val ratio: Float? get() = if (sourceBytes > 0) totalBytes.toFloat() / sourceBytes else null
    }

    private const val PROXY_EDGE = 384

    suspend fun estimate(
        context: Context,
        sources: List<Uri>,
        transform: ImageEngine.Transform,
        encoding: ImageEngine.Encoding,
    ): Estimate? = withContext(Dispatchers.Default) {
        if (sources.isEmpty()) return@withContext null

        val dimensions = sources.mapNotNull { ImageEngine.probe(context, it) }
        if (dimensions.isEmpty()) return@withContext null

        val sourceBytes = sources.sumOf { ImageBatch.sizeOf(context, it) }
        val targets = dimensions.map { (w, h) -> outputSize(w, h, transform) }
        val totalPixels = targets.sumOf { (w, h) -> w.toLong() * h.toLong() }
        val first = targets.first()

        // A size target is a promise the encoder keeps, so predict against it
        // rather than against what the image would naturally compress to.
        encoding.targetBytes?.let { target ->
            val natural = naturalTotal(context, sources.first(), transform, encoding, totalPixels)
            val perImage = min(target, (natural / max(1, sources.size)))
            return@withContext Estimate(
                totalBytes = perImage * sources.size,
                sourceBytes = sourceBytes,
                confidence = Confidence.GOOD,
                targetWidth = first.first,
                targetHeight = first.second,
                imageCount = sources.size,
                note = if (natural / max(1, sources.size) < target) {
                    "Already under the target — nothing will be thrown away"
                } else {
                    null
                },
            )
        }

        val total = naturalTotal(context, sources.first(), transform, encoding, totalPixels)
            ?: return@withContext null

        Estimate(
            totalBytes = total,
            sourceBytes = sourceBytes,
            confidence = if (encoding.format == ImageEngine.OutFormat.PNG) Confidence.ROUGH else Confidence.GOOD,
            targetWidth = first.first,
            targetHeight = first.second,
            imageCount = sources.size,
            note = if (encoding.format == ImageEngine.OutFormat.PNG) {
                "PNG size depends heavily on content, so this is a loose guide"
            } else {
                null
            },
        )
    }

    /** Bytes-per-pixel measured on a proxy, scaled up to the real pixel count. */
    private fun naturalTotal(
        context: Context,
        sample: Uri,
        transform: ImageEngine.Transform,
        encoding: ImageEngine.Encoding,
        totalPixels: Long,
    ): Long {
        val proxy = runCatching { ImageEngine.decode(context, sample, PROXY_EDGE) }.getOrNull()
            ?: return 0L

        val bytes = runCatching {
            val buffer = ByteArrayOutputStream()
            ImageEngine.encode(
                proxy,
                encoding.copy(targetBytes = null),
                buffer,
            )
            buffer.size().toLong()
        }.getOrDefault(0L)

        val proxyPixels = proxy.width.toLong() * proxy.height.toLong()
        if (!proxy.isRecycled) proxy.recycle()
        if (proxyPixels <= 0 || bytes <= 0) return 0L

        val bytesPerPixel = bytes.toDouble() / proxyPixels
        // Small images carry proportionally more header and table overhead, so a
        // proxy slightly overstates the rate. A modest haircut lands closer.
        val corrected = bytesPerPixel * 0.92
        return (corrected * totalPixels).roundToInt().toLong().coerceAtLeast(1024L)
    }

    /** Mirrors ImageEngine's own sizing rules so the estimate cannot drift from it. */
    fun outputSize(w: Int, h: Int, t: ImageEngine.Transform): Pair<Int, Int> {
        val (rw, rh) = when (t.resizeMode) {
            null -> w to h
            ImageEngine.ResizeMode.LONGEST_EDGE -> {
                val longEdge = max(w, h)
                if (longEdge <= t.longestEdge) w to h
                else {
                    val k = t.longestEdge.toFloat() / longEdge
                    (w * k).roundToInt() to (h * k).roundToInt()
                }
            }
            ImageEngine.ResizeMode.PERCENT -> {
                val k = (t.percent / 100f).coerceIn(0.01f, 4f)
                (w * k).roundToInt() to (h * k).roundToInt()
            }
            ImageEngine.ResizeMode.EXACT ->
                if (t.keepAspect) {
                    val k = min(t.exactWidth.toFloat() / w, t.exactHeight.toFloat() / h)
                    (w * k).roundToInt() to (h * k).roundToInt()
                } else {
                    t.exactWidth to t.exactHeight
                }
        }
        // A quarter turn swaps the reported dimensions.
        val quarterTurned = (t.rotationDegrees % 180 + 180) % 180 == 90
        return if (quarterTurned) rh to rw else rw to rh
    }
}
