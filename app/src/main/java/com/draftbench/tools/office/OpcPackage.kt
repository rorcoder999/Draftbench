package com.draftbench.tools.office

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A DOCX, ODT or XLSX is a ZIP of XML parts. This reads one into memory once, so
 * the parsers can jump between `document.xml`, `styles.xml`, `numbering.xml` and
 * the relationship files without reopening the stream.
 *
 * Guarded against zip bombs: a malicious 2 KB archive can claim to hold gigabytes,
 * and the spec's test corpus includes exactly that case.
 */
class OpcPackage private constructor(val parts: Map<String, ByteArray>) {

    fun part(name: String): ByteArray? = parts[name] ?: parts[name.removePrefix("/")]

    fun text(name: String): String? = part(name)?.toString(Charsets.UTF_8)

    fun has(prefix: String): Boolean = parts.keys.any { it.startsWith(prefix) }

    fun namesUnder(prefix: String): List<String> = parts.keys.filter { it.startsWith(prefix) }.sorted()

    fun xml(name: String): Element? {
        val bytes = part(name) ?: return null
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                // No DTDs, no external entities. An office document has no business
                // asking the parser to fetch anything, and this app cannot anyway.
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                isExpandEntityReferences = false
            }
            factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
        }.getOrNull()
    }

    companion object {
        private const val MAX_TOTAL_BYTES = 220L * 1024 * 1024
        private const val MAX_PART_BYTES = 90L * 1024 * 1024
        private const val MAX_PARTS = 4000

        fun isZip(bytes: ByteArray): Boolean =
            bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
                (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte())

        fun open(bytes: ByteArray): OpcPackage {
            val parts = LinkedHashMap<String, ByteArray>()
            var total = 0L

            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (parts.size >= MAX_PARTS) error("This archive has an implausible number of parts")

                    // Path traversal in a document part is never legitimate.
                    val name = entry.name.replace('\\', '/')
                    if (name.contains("../")) continue

                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var partSize = 0L
                    while (true) {
                        val read = zip.read(chunk)
                        if (read <= 0) break
                        partSize += read
                        total += read
                        if (partSize > MAX_PART_BYTES || total > MAX_TOTAL_BYTES) {
                            error("This file expands to an implausible size and was not opened")
                        }
                        buffer.write(chunk, 0, read)
                    }
                    parts[name] = buffer.toByteArray()
                }
            }
            require(parts.isNotEmpty()) { "That archive is empty or damaged" }
            return OpcPackage(parts)
        }
    }
}

// ---- small DOM helpers, since we walk these trees by hand -------------------

fun Element.childElements(): List<Element> {
    val out = ArrayList<Element>()
    val kids = childNodes
    for (i in 0 until kids.length) {
        val node = kids.item(i)
        if (node.nodeType == Node.ELEMENT_NODE) out += node as Element
    }
    return out
}

/** Direct children with this local name, namespace ignored. */
fun Element.children(local: String): List<Element> = childElements().filter { it.localName == local }

fun Element.child(local: String): Element? = childElements().firstOrNull { it.localName == local }

/** First descendant with this local name, breadth-first. */
fun Element.descendant(local: String): Element? {
    val queue = ArrayDeque(childElements())
    while (queue.isNotEmpty()) {
        val e = queue.removeFirst()
        if (e.localName == local) return e
        queue.addAll(e.childElements())
    }
    return null
}

fun Element.descendants(local: String): List<Element> {
    val out = ArrayList<Element>()
    val queue = ArrayDeque(childElements())
    while (queue.isNotEmpty()) {
        val e = queue.removeFirst()
        if (e.localName == local) out += e
        queue.addAll(e.childElements())
    }
    return out
}

/** Attribute by local name, whichever prefix the producer used. */
fun Element.attr(local: String): String? {
    val attributes = attributes
    for (i in 0 until attributes.length) {
        val a = attributes.item(i)
        if (a.localName == local || a.nodeName == local) return a.nodeValue
    }
    return null
}

/**
 * Word writes `<w:b/>` for on and `<w:b w:val="0"/>` for off, and both forms
 * appear in real files. Treating presence alone as true bolds text that should
 * not be bold.
 */
fun Element?.isToggleOn(): Boolean {
    if (this == null) return false
    val v = attr("val") ?: return true
    return v != "0" && !v.equals("false", true) && !v.equals("none", true)
}
