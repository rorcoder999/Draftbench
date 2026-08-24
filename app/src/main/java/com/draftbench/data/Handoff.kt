package com.draftbench.data

import android.net.Uri

/**
 * Feature 46 — passing a result from one tool into the next.
 *
 * Deliberately in memory and single-slot. A file handed between tools is a live
 * URI grant that dies with the process, so persisting it would only produce a
 * "Send to…" that fails silently after a restart.
 */
object Handoff {

    /**
     * [mime] is carried so a receiving tool can tell whether the waiting file is
     * any use to it. Offering a PDF to the crop tool would be a dead end the user
     * only discovers after tapping.
     */
    data class Payload(
        val uri: Uri,
        val name: String,
        val fromTool: String,
        val mime: String,
    )

    const val MIME_PDF = "application/pdf"
    const val MIME_IMAGE = "image/*"

    @Volatile
    private var pending: Payload? = null

    fun offer(uri: Uri, name: String, fromTool: String, mime: String) {
        pending = Payload(uri, name, fromTool, mime)
    }

    /**
     * The waiting payload, but only if this tool can actually open it. [accepts] is
     * matched loosely, so a tool asking for any image type matches a PNG.
     *
     * Note for editors: never write a wildcard mime literally in a comment here.
     * Kotlin nests block comments, so the slash-star inside one opens a nested
     * comment and the next close tag ends that instead of the doc — silently
     * commenting out the rest of the file.
     */
    fun peekFor(accepts: String): Payload? {
        val payload = pending ?: return null
        return if (mimeMatches(accepts, payload.mime)) payload else null
    }

    /**
     * Split out from [peekFor] so it can be tested without an Android Uri, which is
     * the only reason the rest of this object needs a device.
     */
    fun mimeMatches(accepts: String, offered: String): Boolean {
        if (accepts.isBlank() || offered.isBlank()) return false
        val wantedType = accepts.substringBefore('/').lowercase()
        val offeredType = offered.substringBefore('/').lowercase()
        val wildcard = accepts.substringAfter('/', "") == "*" ||
            offered.substringAfter('/', "") == "*"
        return if (wildcard) wantedType == offeredType else accepts.equals(offered, ignoreCase = true)
    }

    /** Takes the payload if there is one. Reading it clears it. */
    fun consume(): Payload? {
        val value = pending
        pending = null
        return value
    }

    fun peek(): Payload? = pending

    fun clear() {
        pending = null
    }
}
