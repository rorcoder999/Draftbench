package com.draftbench.tools.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Feature 58 — reading text out of an image.
 *
 * **This is the one part of Draftbench that uses a machine-learning model.** It is
 * the bundled ML Kit Latin recognizer: the weights ship inside the APK, it is
 * loaded and run on the device, and it makes no network call — the app still holds
 * no INTERNET permission, so it could not phone home even if it wanted to.
 *
 * What that costs, stated here rather than discovered later:
 *
 * - **It is not deterministic in the way the rest of this app is.** Every other
 *   transformation here is a documented algorithm that produces byte-identical
 *   output for the same input. A recognizer produces a *guess*, and the guess can
 *   differ between model versions.
 * - **It is Latin script only.** Chinese, Japanese, Korean and Devanagari need
 *   separate models that are not bundled. Text in those scripts comes back empty
 *   or wrong, not flagged.
 * - **It reads printed text.** Handwriting is not supported and will produce
 *   confident nonsense rather than an error.
 * - **Confidence is per-line and advisory.** Low confidence is worth showing the
 *   user, but a high score is not a promise of correctness.
 *
 * Every one of those appears in the UI. A recognizer that quietly returns the
 * wrong characters is worse than no recognizer, because the user stops checking.
 */
object OcrEngine {

    data class Line(
        val text: String,
        val box: Rect?,
        /** Null when the model did not report one, which it often does not. */
        val confidence: Float?,
    )

    data class Result(
        val lines: List<Line>,
        val blocks: Int,
    ) {
        val text: String get() = lines.joinToString("\n") { it.text }
        val isEmpty: Boolean get() = lines.isEmpty()

        /**
         * Lines the model was least sure about, worth surfacing so the user knows
         * where to look rather than proof-reading everything.
         */
        fun lowConfidence(threshold: Float = 0.5f): List<Line> =
            lines.filter { it.confidence != null && it.confidence < threshold }
    }

    /**
     * Recognises Latin text in [bitmap]. Suspends until the recognizer finishes;
     * cancelling the caller's scope abandons the wait, though ML Kit has no way to
     * cancel the inference itself.
     */
    suspend fun read(bitmap: Bitmap): Result = suspendCancellableCoroutine { continuation ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)

        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                val lines = mutableListOf<Line>()
                visionText.textBlocks.forEach { block ->
                    block.lines.forEach { line ->
                        lines += Line(
                            text = line.text,
                            box = line.boundingBox,
                            confidence = runCatching { line.confidence }.getOrNull(),
                        )
                    }
                }
                // The recognizer is a native resource; not closing it leaks the
                // model between runs, which shows up as a slow drift in heap.
                runCatching { recognizer.close() }
                if (continuation.isActive) {
                    continuation.resume(Result(lines = lines, blocks = visionText.textBlocks.size))
                }
            }
            .addOnFailureListener { error ->
                runCatching { recognizer.close() }
                if (continuation.isActive) continuation.resumeWithException(error)
            }

        continuation.invokeOnCancellation { runCatching { recognizer.close() } }
    }

    /**
     * Groups recognised lines into paragraphs by vertical gap, so pasting the
     * result somewhere does not produce one line per visual row.
     *
     * A gap larger than 1.6× the median line height is treated as a paragraph
     * break. It is a heuristic and it is wrong on multi-column pages, which is why
     * the UI offers the raw line-by-line text as well.
     */
    fun asParagraphs(result: Result): String {
        val withBoxes = result.lines.filter { it.box != null }
        if (withBoxes.size < 2) return result.text

        val heights = withBoxes.mapNotNull { it.box?.height() }.sorted()
        val medianHeight = heights[heights.size / 2].coerceAtLeast(1)

        val builder = StringBuilder()
        var previousBottom: Int? = null
        withBoxes.forEach { line ->
            val box = line.box ?: return@forEach
            val gap = previousBottom?.let { box.top - it } ?: 0
            when {
                previousBottom == null -> Unit
                gap > medianHeight * 1.6 -> builder.append("\n\n")
                else -> builder.append(" ")
            }
            builder.append(line.text)
            previousBottom = box.bottom
        }
        return builder.toString()
    }
}
