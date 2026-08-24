package com.draftbench.tools.rename

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Feature 40 — Batch Rename.
 *
 * Pattern tokens are expanded against each file in order. The plan is always
 * computed and shown before anything is touched: renaming is one of the few
 * operations here that cannot be undone by re-running the tool.
 */
object RenameEngine {

    data class Entry(val originalName: String, val lastModified: Long, val sizeBytes: Long)

    data class Planned(
        val from: String,
        val to: String,
        val collision: Boolean = false,
        val unchanged: Boolean = false,
    )

    val TOKENS = listOf(
        "{name}" to "the original name, without extension",
        "{ext}" to "the original extension",
        "{n}" to "position in this list, from 1",
        "{nn}" to "position padded to two digits",
        "{nnn}" to "position padded to three digits",
        "{date}" to "file date as yyyy-MM-dd",
        "{time}" to "file time as HHmm",
        "{parent}" to "name of the containing folder",
    )

    data class Options(
        val pattern: String = "{name}",
        val findRegex: String = "",
        val replaceWith: String = "",
        val startAt: Int = 1,
        val naturalSort: Boolean = true,
        val lowercase: Boolean = false,
    )

    /**
     * Windows and most Android providers reject these outright, and a name that
     * silently fails at write time is worse than one rejected in the preview.
     *
     * Only genuinely illegal characters belong here. A hyphen used to be in this
     * set, which quietly turned every "quarterly-report.pdf" into
     * "quarterly_report.pdf" — and contradicted [resolveCollisions], which appends
     * "-2" itself. Control characters are covered as a class so that a stray NUL
     * cannot sit invisibly in the pattern.
     */
    private val ILLEGAL = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    fun plan(entries: List<Entry>, parentName: String, options: Options): List<Planned> {
        val ordered = if (options.naturalSort) entries.sortedWith(naturalBy { it.originalName }) else entries

        val regex = options.findRegex.takeIf { it.isNotBlank() }?.let {
            runCatching { Regex(it) }.getOrNull()
        }

        val used = mutableSetOf<String>()
        return ordered.mapIndexed { index, entry ->
            val base = entry.originalName.substringBeforeLast('.', entry.originalName)
            val ext = entry.originalName.substringAfterLast('.', "")
            val position = options.startAt + index

            var out = options.pattern
                .replace("{name}", base)
                .replace("{ext}", ext)
                .replace("{nnn}", position.toString().padStart(3, '0'))
                .replace("{nn}", position.toString().padStart(2, '0'))
                .replace("{n}", position.toString())
                .replace("{date}", format("yyyy-MM-dd", entry.lastModified))
                .replace("{time}", format("HHmm", entry.lastModified))
                .replace("{parent}", parentName)

            if (regex != null) out = out.replace(regex, options.replaceWith)
            if (options.lowercase) out = out.lowercase(Locale.ROOT)

            out = ILLEGAL.replace(out.trim(), "_")
            if (out.isBlank()) out = base

            // Keep the extension unless the pattern deliberately supplies one.
            if (ext.isNotEmpty() && !out.endsWith(".$ext", ignoreCase = true) &&
                !options.pattern.contains("{ext}")
            ) {
                out = "$out.$ext"
            }

            val collision = !used.add(out.lowercase(Locale.ROOT))
            Planned(
                from = entry.originalName,
                to = out,
                collision = collision,
                unchanged = out == entry.originalName,
            )
        }
    }

    /** Appends -2, -3 … to anything that would land on a name already taken. */
    fun resolveCollisions(planned: List<Planned>): List<Planned> {
        val used = mutableSetOf<String>()
        return planned.map { p ->
            if (!p.collision) {
                used += p.to.lowercase(Locale.ROOT)
                p
            } else {
                val base = p.to.substringBeforeLast('.', p.to)
                val ext = p.to.substringAfterLast('.', "")
                var suffix = 2
                var candidate: String
                do {
                    candidate = if (ext.isEmpty()) "$base-$suffix" else "$base-$suffix.$ext"
                    suffix++
                } while (!used.add(candidate.lowercase(Locale.ROOT)))
                p.copy(to = candidate, collision = false)
            }
        }
    }

    private fun format(pattern: String, millis: Long): String =
        SimpleDateFormat(pattern, Locale.US).format(Date(if (millis > 0) millis else System.currentTimeMillis()))

    private fun <T> naturalBy(selector: (T) -> String): Comparator<T> = Comparator { a, b ->
        val left = selector(a)
        val right = selector(b)
        var i = 0
        var j = 0
        while (i < left.length && j < right.length) {
            val lc = left[i]
            val rc = right[j]
            if (lc.isDigit() && rc.isDigit()) {
                var li = i
                var rj = j
                while (li < left.length && left[li].isDigit()) li++
                while (rj < right.length && right[rj].isDigit()) rj++
                val ln = left.substring(i, li).trimStart('0').ifEmpty { "0" }
                val rn = right.substring(j, rj).trimStart('0').ifEmpty { "0" }
                if (ln.length != rn.length) return@Comparator ln.length - rn.length
                val cmp = ln.compareTo(rn)
                if (cmp != 0) return@Comparator cmp
                i = li
                j = rj
            } else {
                val cmp = lc.lowercaseChar().compareTo(rc.lowercaseChar())
                if (cmp != 0) return@Comparator cmp
                i++
                j++
            }
        }
        (left.length - i) - (right.length - j)
    }
}
