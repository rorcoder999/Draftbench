package com.draftbench.tools.texttopdf

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Feature 35, step one: get characters out of bytes without guessing badly.
 *
 * Order matters. A BOM is definitive, so it wins. Otherwise we try a strict
 * UTF-8 decode — strict, so that any invalid sequence rejects the whole guess
 * rather than littering the output with replacement characters. Only then do we
 * fall back to Windows-1252, which decodes any byte sequence at all and would
 * therefore always "succeed" if tried earlier.
 */
object TextSource {

    data class Decoded(val text: String, val charsetName: String, val confident: Boolean)

    private val WINDOWS_1252: Charset = runCatching { Charset.forName("windows-1252") }
        .getOrElse { Charsets.ISO_8859_1 }

    fun decode(bytes: ByteArray): Decoded {
        bomCharset(bytes)?.let { (cs, skip) ->
            return Decoded(String(bytes, skip, bytes.size - skip, cs), cs.name(), confident = true)
        }

        // A successful strict UTF-8 decode is not on its own enough to rule out
        // UTF-16: NUL is a perfectly valid UTF-8 byte, so BOM-less UTF-16 Latin text
        // decodes "successfully" into text interleaved with NULs. Real text never
        // contains NUL, so that result is held back rather than returned, which lets
        // the UTF-16 heuristic below have its turn.
        val utf8 = strictDecode(bytes, Charsets.UTF_8)
        if (utf8 != null && utf8.indexOf(0.toChar()) < 0) {
            return Decoded(utf8, "UTF-8", confident = true)
        }

        // UTF-16 without a BOM shows up as alternating NUL bytes in Latin text.
        if (bytes.size >= 4) {
            val sample = bytes.take(512)
            val evenNuls = sample.filterIndexed { i, _ -> i % 2 == 0 }.count { it == 0.toByte() }
            val oddNuls = sample.filterIndexed { i, _ -> i % 2 == 1 }.count { it == 0.toByte() }
            val half = sample.size / 2
            if (half > 0 && evenNuls > half * 0.7) {
                strictDecode(bytes, Charsets.UTF_16BE)?.let { return Decoded(it, "UTF-16BE", false) }
            }
            if (half > 0 && oddNuls > half * 0.7) {
                strictDecode(bytes, Charsets.UTF_16LE)?.let { return Decoded(it, "UTF-16LE", false) }
            }
        }

        // Valid UTF-8, contains NUL, and not UTF-16 either: probably not text at all.
        // Return the UTF-8 reading flagged as a guess rather than pushing it through
        // windows-1252, which would mangle any multi-byte character it does contain.
        if (utf8 != null) return Decoded(utf8, "UTF-8", confident = false)

        return Decoded(String(bytes, WINDOWS_1252), WINDOWS_1252.name(), confident = false)
    }

    private fun bomCharset(b: ByteArray): Pair<Charset, Int>? = when {
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() ->
            Charsets.UTF_8 to 3
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
        else -> null
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = runCatching {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }.getOrNull()

    /**
     * Office formats are ZIP archives, so they must be identified before any
     * attempt to decode the bytes as text — a DOCX read as Latin-1 produces
     * convincing-looking garbage rather than an error.
     */
    fun detectPackageFormat(fileName: String?, bytes: ByteArray): SourceFormat? {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase()
        val byExtension = when (ext) {
            "docx", "docm" -> SourceFormat.DOCX
            "odt", "fodt" -> SourceFormat.ODT
            "xlsx", "xlsm" -> SourceFormat.XLSX
            "pptx", "pptm" -> SourceFormat.PPTX
            else -> null
        }
        if (byExtension != null) return byExtension
        if (!com.draftbench.tools.office.OpcPackage.isZip(bytes)) return null

        // No usable extension: look at what is actually inside.
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        return when {
            head.contains("word/") -> SourceFormat.DOCX
            head.contains("ppt/") -> SourceFormat.PPTX
            head.contains("xl/") -> SourceFormat.XLSX
            head.contains("opendocument.text") || head.contains("content.xml") -> SourceFormat.ODT
            else -> null
        }
    }

    /** Extension first, then content sniffing for the common ambiguous cases. */
    fun detectFormat(fileName: String?, text: String): SourceFormat {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase()
        when (ext) {
            "md", "markdown", "mdown", "mkd" -> return SourceFormat.MARKDOWN
            "html", "htm", "xhtml" -> return SourceFormat.HTML
            "rtf" -> return SourceFormat.RTF
            "csv", "tsv" -> return SourceFormat.CSV
            "eml", "mbox", "msg" -> return SourceFormat.EML
            "txt", "text", "log" -> return SourceFormat.PLAIN
        }

        val head = text.take(2048).trimStart()
        if (head.startsWith("{\\rtf")) return SourceFormat.RTF

        // An email begins with headers. Requiring two of the three avoids
        // misreading a plain-text file that happens to start with "Date:".
        val mailSignals = listOf(
            Regex("^from:\\s*\\S", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)),
            Regex("^subject:", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)),
            Regex("^(received|message-id|mime-version):", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)),
        ).count { it.containsMatchIn(head) }
        if (mailSignals >= 2) return SourceFormat.EML
        if (head.startsWith("<!doctype html", true) || head.startsWith("<html", true) ||
            Regex("<(p|div|h[1-6]|body|table|ul|ol)\\b", RegexOption.IGNORE_CASE).containsMatchIn(head)
        ) return SourceFormat.HTML

        val markdownSignals = listOf(
            Regex("^#{1,6}\\s+\\S", RegexOption.MULTILINE),
            Regex("^\\s*[-*+]\\s+\\S", RegexOption.MULTILINE),
            Regex("^\\s*\\d+[.)]\\s+\\S", RegexOption.MULTILINE),
            Regex("^```", RegexOption.MULTILINE),
            Regex("\\*\\*\\S.*?\\S\\*\\*"),
            Regex("^\\s*\\|.+\\|\\s*$", RegexOption.MULTILINE),
        ).count { it.containsMatchIn(text) }

        return if (markdownSignals >= 2) SourceFormat.MARKDOWN else SourceFormat.PLAIN
    }
}

enum class SourceFormat(val label: String) {
    PLAIN("Plain text"),
    MARKDOWN("Markdown"),
    HTML("HTML"),
    RTF("RTF"),
    DOCX("Word"),
    ODT("OpenDocument"),
    XLSX("Spreadsheet"),
    PPTX("PowerPoint"),
    CSV("Delimited text"),
    EML("Email"),
    ;

    /** Zip packages are read as binary; the rest go through text decoding. */
    val isPackage: Boolean
        get() = this == DOCX || this == ODT || this == XLSX || this == PPTX
}
