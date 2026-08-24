package com.draftbench.tools.image

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.draftbench.data.Journal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Runs an [ImageEngine] pipeline over a set of images and writes the results
 * through the Storage Access Framework.
 *
 * One file out goes to a caller-chosen document; several go into a caller-chosen
 * folder. Either way the user picks the destination, so the app never needs
 * broad storage permission to save work.
 */
object ImageBatch {

    data class Report(
        val written: List<ImageEngine.Outcome>,
        val failed: List<String>,
        val totalIn: Long,
        val totalOut: Long,
    ) {
        val savedRatio: Float?
            get() = if (totalIn > 0 && totalOut > 0) 1f - totalOut.toFloat() / totalIn else null
    }

    suspend fun runToFolder(
        context: Context,
        sources: List<Uri>,
        treeUri: Uri,
        transform: ImageEngine.Transform,
        encoding: ImageEngine.Encoding,
        suffix: String,
        journalTool: String = "batch-image",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Report = withContext(Dispatchers.Default) {
        val tree = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("That folder is not writable")

        val written = mutableListOf<ImageEngine.Outcome>()
        val failed = mutableListOf<String>()
        var totalIn = 0L
        var totalOut = 0L

        sources.forEachIndexed { index, uri ->
            coroutineContext.ensureActive()
            onProgress(index, sources.size)
            val sourceName = displayName(context, uri)

            val outcome = runCatching {
                totalIn += sizeOf(context, uri)
                val name = ImageEngine.deriveName(sourceName, suffix, encoding.format.ext, index)
                val target = tree.createFile(encoding.format.mime, name)
                    ?: error("Could not create $name")

                val decoded = ImageEngine.decode(context, uri, decodeHint(transform))
                val processed = ImageEngine.transform(context, uri, decoded, transform)
                val result = context.contentResolver.openOutputStream(target.uri)?.use { out ->
                    ImageEngine.encode(processed, encoding, out)
                } ?: error("Could not write $name")
                if (!processed.isRecycled) processed.recycle()
                result.copy(name = name)
            }.getOrElse {
                failed += (sourceName ?: uri.lastPathSegment ?: "image ${index + 1}")
                null
            }

            if (outcome != null) {
                written += outcome
                totalOut += outcome.bytes
            }
        }
        onProgress(sources.size, sources.size)
        if (written.isNotEmpty()) {
            Journal.record(
                context,
                tool = journalTool,
                name = if (written.size == 1) written.first().name else "${written.size} images",
                bytes = totalOut,
            )
        }
        Report(written, failed, totalIn, totalOut)
    }

    suspend fun runToFile(
        context: Context,
        source: Uri,
        target: Uri,
        transform: ImageEngine.Transform,
        encoding: ImageEngine.Encoding,
        journalTool: String = "batch-image",
    ): Report = withContext(Dispatchers.Default) {
        val name = displayName(context, target) ?: "output.${encoding.format.ext}"
        val decoded = ImageEngine.decode(context, source, decodeHint(transform))
        val processed = ImageEngine.transform(context, source, decoded, transform)
        val outcome = context.contentResolver.openOutputStream(target)?.use { out ->
            ImageEngine.encode(processed, encoding, out)
        } ?: error("Could not write the destination file")
        if (!processed.isRecycled) processed.recycle()
        Journal.record(context, journalTool, name, outcome.bytes)
        Report(listOf(outcome.copy(name = name)), emptyList(), sizeOf(context, source), outcome.bytes)
    }

    /**
     * Decoding straight to roughly the output size keeps peak memory down. Only
     * safe when the transform is a pure downscale — a percentage over 100 or an
     * exact size larger than the source must decode at full resolution.
     */
    private fun decodeHint(t: ImageEngine.Transform): Int? = when (t.resizeMode) {
        ImageEngine.ResizeMode.LONGEST_EDGE -> t.longestEdge
        ImageEngine.ResizeMode.EXACT ->
            if (t.exactWidth > 0 && t.exactHeight > 0) maxOf(t.exactWidth, t.exactHeight) else null
        ImageEngine.ResizeMode.PERCENT -> null
        null -> null
    }

    fun displayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment

    fun sizeOf(context: Context, uri: Uri): Long =
        runCatching {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L }
                ?: 0L
        }.getOrDefault(0L)
}
