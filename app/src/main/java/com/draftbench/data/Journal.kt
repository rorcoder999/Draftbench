package com.draftbench.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A local record of what this app has produced.
 *
 * Append-only, capped, and stored in app-private storage. It exists so the Recent
 * Files and Statistics screens have something true to show — and it cannot be
 * transmitted anywhere, because nothing in this app can transmit.
 */
object Journal {

    private const val FILE_NAME = "journal.json"
    private const val MAX_ENTRIES = 200

    data class Entry(
        val tool: String,
        val name: String,
        val bytes: Long,
        val at: Long,
        val pages: Int = 0,
    )

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun record(context: Context, tool: String, name: String, bytes: Long, pages: Int = 0) {
        runCatching {
            val entries = read(context).toMutableList()
            entries.add(0, Entry(tool, name, bytes, System.currentTimeMillis(), pages))
            // Oldest first out; this is a convenience log, not an archive.
            while (entries.size > MAX_ENTRIES) entries.removeAt(entries.lastIndex)
            write(context, entries)
        }
    }

    /**
     * Records a file just written to [target], reading its name and size back from
     * the provider rather than trusting what the caller meant to write.
     *
     * The PDF tools write through SAF to a Uri the user chose, so they never hold
     * the bytes or the final name — which is why they recorded nothing at all until
     * this existed, and Recent Files quietly omitted every PDF operation.
     *
     * Never throws: failing to log must not fail the save that already succeeded.
     */
    fun recordSaved(context: Context, tool: String, target: Uri, pages: Int = 0) {
        runCatching {
            var name = target.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
            var size = 0L
            context.contentResolver.query(target, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameColumn >= 0 && !cursor.isNull(nameColumn)) name = cursor.getString(nameColumn)
                    val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                }
            }
            record(context, tool, name, size, pages)
        }
    }

    @Synchronized
    fun read(context: Context): List<Entry> = runCatching {
        val source = file(context)
        if (!source.exists()) return emptyList()
        val array = JSONArray(source.readText())
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            Entry(
                tool = item.optString("tool"),
                name = item.optString("name"),
                bytes = item.optLong("bytes"),
                at = item.optLong("at"),
                pages = item.optInt("pages"),
            )
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    private fun write(context: Context, entries: List<Entry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("tool", entry.tool)
                    put("name", entry.name)
                    put("bytes", entry.bytes)
                    put("at", entry.at)
                    put("pages", entry.pages)
                },
            )
        }
        file(context).writeText(array.toString())
    }

    /** Aggregates for the Statistics screen. */
    data class Summary(
        val files: Int,
        val totalBytes: Long,
        val totalPages: Int,
        val busiestTool: String?,
        val busiestCount: Int,
        val since: Long?,
    )

    fun summarise(entries: List<Entry>): Summary {
        if (entries.isEmpty()) return Summary(0, 0, 0, null, 0, null)
        val byTool = entries.groupingBy { it.tool }.eachCount()
        val busiest = byTool.maxByOrNull { it.value }
        return Summary(
            files = entries.size,
            totalBytes = entries.sumOf { it.bytes },
            totalPages = entries.sumOf { it.pages },
            busiestTool = busiest?.key,
            busiestCount = busiest?.value ?: 0,
            since = entries.minOfOrNull { it.at },
        )
    }
}
