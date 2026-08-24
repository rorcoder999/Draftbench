package com.draftbench.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Feature 46 — which waiting file a tool is willing to open.
 *
 * Getting this wrong is not cosmetic: too loose and the chaining screen offers a
 * PDF to the crop tool, which fails only after the user taps it; too strict and
 * the hand-over silently never appears.
 */
class HandoffTest {

    @Test
    fun `an exact mime matches itself`() {
        assertTrue(Handoff.mimeMatches("application/pdf", "application/pdf"))
    }

    @Test
    fun `mime comparison ignores case`() {
        assertTrue(Handoff.mimeMatches("APPLICATION/PDF", "application/pdf"))
        assertTrue(Handoff.mimeMatches("image/*", "IMAGE/PNG"))
    }

    @Test
    fun `a wildcard matches any subtype of the same type`() {
        assertTrue(Handoff.mimeMatches("image/*", "image/png"))
        assertTrue(Handoff.mimeMatches("image/*", "image/jpeg"))
        assertTrue(Handoff.mimeMatches("image/*", "image/webp"))
    }

    @Test
    fun `a wildcard on the offered side also matches`() {
        // Image tools park their results as a generic image type.
        assertTrue(Handoff.mimeMatches("image/png", "image/*"))
    }

    @Test
    fun `a wildcard does not cross types`() {
        assertFalse(Handoff.mimeMatches("image/*", "application/pdf"))
        assertFalse(Handoff.mimeMatches("application/*", "image/png"))
    }

    @Test
    fun `different exact mimes do not match`() {
        assertFalse(Handoff.mimeMatches("application/pdf", "image/png"))
        assertFalse(
            "a Word export must not be offered to a PDF tool",
            Handoff.mimeMatches(
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ),
        )
    }

    @Test
    fun `the pdf constant is not treated as a wildcard`() {
        assertFalse(Handoff.mimeMatches(Handoff.MIME_PDF, "application/zip"))
        assertTrue(Handoff.mimeMatches(Handoff.MIME_PDF, "application/pdf"))
    }

    @Test
    fun `the image constant matches concrete image types`() {
        assertTrue(Handoff.mimeMatches(Handoff.MIME_IMAGE, "image/heic"))
        assertFalse(Handoff.mimeMatches(Handoff.MIME_IMAGE, "application/pdf"))
    }

    @Test
    fun `blank input never matches`() {
        assertFalse(Handoff.mimeMatches("", "application/pdf"))
        assertFalse(Handoff.mimeMatches("application/pdf", ""))
        assertFalse(Handoff.mimeMatches("   ", "   "))
    }

    @Test
    fun `a bare type without a subtype does not match a wildcard by accident`() {
        // "image" has no subtype, so it is not the wildcard "image/*" and should
        // only match another exact "image".
        assertFalse(Handoff.mimeMatches("image", "image/png"))
        assertTrue(Handoff.mimeMatches("image", "image"))
    }
}
