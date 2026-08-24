package com.draftbench.tools.office

import com.draftbench.tools.texttopdf.Block
import com.draftbench.tools.texttopdf.HtmlConverter
import com.draftbench.tools.texttopdf.ParaStyle
import com.draftbench.tools.texttopdf.ParseNotes
import com.draftbench.tools.texttopdf.PlainConverter
import java.nio.charset.Charset
import java.util.Base64

/**
 * Feature 5 — Email → PDF.
 *
 * RFC 5322 headers plus MIME bodies, decoded on device. Remote images are never
 * fetched: this app has no network, which means printing an email here cannot
 * trigger the tracking pixels that most mail clients load for you.
 */
object EmlParser {

    private const val MAX_ATTACHMENT_LIST = 20

    fun parse(bytes: ByteArray, notes: ParseNotes): List<Block> {
        // Headers are ASCII by definition; the body's charset comes from them.
        val raw = String(bytes, Charsets.ISO_8859_1)
        val split = splitHeadersAndBody(raw)
        val headers = parseHeaders(split.first)
        val body = split.second

        val blocks = mutableListOf<Block>()

        val subject = headers.value("subject")?.let(::decodeEncodedWords)
        blocks += Block.Para(subject?.ifBlank { "(no subject)" } ?: "(no subject)", ParaStyle.H2)

        listOf("From", "To", "Cc", "Date", "Reply-To").forEach { label ->
            headers.value(label.lowercase())?.let { value ->
                blocks += Block.Para("$label: ${decodeEncodedWords(value)}", ParaStyle.BODY)
            }
        }
        blocks += Block.Rule

        val contentType = headers.value("content-type").orEmpty()
        val attachments = mutableListOf<String>()

        val bodyBlocks = when {
            contentType.contains("multipart", true) -> {
                val boundary = parameter(contentType, "boundary")
                if (boundary == null) {
                    notes.approximate("multipart body without a boundary (read as plain text)", 3)
                    PlainConverter.parse(decodeBody(body, headers), false)
                } else {
                    multipart(body, boundary, notes, attachments, depth = 0)
                }
            }
            contentType.contains("text/html", true) -> {
                notes.preserve("HTML body")
                HtmlConverter.parse(decodeBody(body, headers), notes)
            }
            else -> {
                notes.preserve("plain text body")
                PlainConverter.parse(decodeBody(body, headers), false)
            }
        }
        blocks += bodyBlocks

        if (attachments.isNotEmpty()) {
            blocks += Block.Rule
            blocks += Block.Para("Attachments", ParaStyle.H6)
            attachments.take(MAX_ATTACHMENT_LIST).forEach {
                blocks += Block.Para("•  $it", ParaStyle.BULLET, hangingPt = 16f)
            }
            // Listing them is honest; embedding them would need a PDF writer that
            // supports file attachments, which is a later job.
            notes.drop("attachment contents (names are listed)", 4)
        }

        if (raw.contains("cid:", ignoreCase = true)) {
            notes.approximate("inline images referenced by content id", 3)
        }
        if (Regex("<img[^>]+src=[\"']https?://", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
            notes.preserve("remote images blocked (no network)")
        }

        return blocks
    }

    // ---- structure ---------------------------------------------------------

    private fun splitHeadersAndBody(raw: String): Pair<String, String> {
        val markers = listOf("\r\n\r\n", "\n\n", "\r\r")
        var index = -1
        var length = 0
        markers.forEach { marker ->
            val at = raw.indexOf(marker)
            if (at >= 0 && (index == -1 || at < index)) {
                index = at
                length = marker.length
            }
        }
        return if (index == -1) raw to "" else raw.substring(0, index) to raw.substring(index + length)
    }

    private class Headers(private val entries: List<Pair<String, String>>) {
        fun value(name: String): String? =
            entries.firstOrNull { it.first.equals(name, true) }?.second?.trim()
    }

    /** Header values can continue on following lines that begin with whitespace. */
    private fun parseHeaders(text: String): Headers {
        val unfolded = mutableListOf<String>()
        text.split(Regex("\r\n|\n|\r")).forEach { line ->
            if (line.isNotEmpty() && (line[0] == ' ' || line[0] == '\t') && unfolded.isNotEmpty()) {
                unfolded[unfolded.lastIndex] = unfolded.last() + " " + line.trim()
            } else {
                unfolded += line
            }
        }
        return Headers(
            unfolded.mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon <= 0) null else line.substring(0, colon).trim() to line.substring(colon + 1).trim()
            },
        )
    }

    private fun multipart(
        body: String,
        boundary: String,
        notes: ParseNotes,
        attachments: MutableList<String>,
        depth: Int,
    ): List<Block> {
        if (depth > 4) return emptyList()

        val delimiter = "--$boundary"
        val sections = body.split(delimiter)
            .drop(1)
            .filterNot { it.trimStart().startsWith("--") }

        var html: List<Block>? = null
        var plain: List<Block>? = null

        sections.forEach { section ->
            val (headerText, partBody) = splitHeadersAndBody(section.trimStart('\r', '\n'))
            val headers = parseHeaders(headerText)
            val type = headers.value("content-type").orEmpty()
            val disposition = headers.value("content-disposition").orEmpty()

            val filename = parameter(disposition, "filename") ?: parameter(type, "name")
            if (disposition.contains("attachment", true) || filename != null) {
                attachments += (filename?.let(::decodeEncodedWords) ?: "unnamed attachment")
                return@forEach
            }

            when {
                type.contains("multipart", true) -> {
                    val nested = parameter(type, "boundary")
                    if (nested != null) {
                        val inner = multipart(partBody, nested, notes, attachments, depth + 1)
                        if (inner.isNotEmpty() && plain == null) plain = inner
                    }
                }
                type.contains("text/html", true) -> html = HtmlConverter.parse(decodeBody(partBody, headers), notes)
                type.contains("text/plain", true) || type.isBlank() ->
                    plain = PlainConverter.parse(decodeBody(partBody, headers), false)
            }
        }

        // Prefer HTML: it is what the sender laid out, and the plain part is
        // usually a lossy fallback generated by their client.
        return when {
            html != null -> {
                notes.preserve("HTML body")
                html!!
            }
            plain != null -> {
                notes.preserve("plain text body")
                plain!!
            }
            else -> emptyList()
        }
    }

    // ---- decoding ----------------------------------------------------------

    private fun decodeBody(body: String, headers: Headers): String {
        val encoding = headers.value("content-transfer-encoding")?.lowercase()?.trim()
        val charsetName = parameter(headers.value("content-type").orEmpty(), "charset")
        val charset = runCatching { Charset.forName(charsetName ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)

        val rawBytes = when (encoding) {
            "base64" -> runCatching {
                Base64.getMimeDecoder().decode(body.toByteArray(Charsets.ISO_8859_1))
            }.getOrDefault(ByteArray(0))

            "quoted-printable" -> decodeQuotedPrintable(body)
            else -> body.toByteArray(Charsets.ISO_8859_1)
        }
        return String(rawBytes, charset)
    }

    private fun decodeQuotedPrintable(input: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch == '=' && i + 1 < input.length && (input[i + 1] == '\r' || input[i + 1] == '\n') -> {
                    // Soft line break: the '=' and the newline both disappear.
                    i++
                    if (i < input.length && input[i] == '\r') i++
                    if (i < input.length && input[i] == '\n') i++
                    continue
                }
                ch == '=' && i + 2 < input.length -> {
                    val hex = input.substring(i + 1, i + 3)
                    val value = hex.toIntOrNull(16)
                    if (value != null) {
                        out.write(value)
                        i += 3
                        continue
                    }
                    out.write(ch.code)
                }
                else -> out.write(ch.code)
            }
            i++
        }
        return out.toByteArray()
    }

    /** RFC 2047: `=?UTF-8?B?...?=` in subjects and filenames. */
    fun decodeEncodedWords(input: String): String {
        val pattern = Regex("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=")
        var result = input
        pattern.findAll(input).forEach { match ->
            val charset = runCatching { Charset.forName(match.groupValues[1]) }.getOrDefault(Charsets.UTF_8)
            val kind = match.groupValues[2].uppercase()
            val payload = match.groupValues[3]
            val decoded = runCatching {
                if (kind == "B") {
                    String(Base64.getMimeDecoder().decode(payload), charset)
                } else {
                    // Q encoding is quoted-printable with '_' meaning space.
                    String(decodeQuotedPrintable(payload.replace('_', ' ')), charset)
                }
            }.getOrNull()
            if (decoded != null) result = result.replace(match.value, decoded)
        }
        return result
    }

    private fun parameter(header: String, name: String): String? {
        val match = Regex("$name\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(header)
            ?: Regex("$name\\s*=\\s*([^;\\s]+)", RegexOption.IGNORE_CASE).find(header)
        return match?.groupValues?.get(1)?.trim()
    }
}
