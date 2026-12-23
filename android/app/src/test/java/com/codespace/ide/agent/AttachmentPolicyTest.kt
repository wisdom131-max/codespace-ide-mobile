package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-23 (owner): "I don't want any gate at all" for file types. These pin the replacement:
 * nothing is refused for its type, and a kind the selected model cannot take travels as a path the
 * copilot can read with its own tools instead of being turned away.
 */
class AttachmentPolicyTest {

    private fun route(
        mime: String,
        size: Long = 1024,
        hasText: Boolean = false,
        images: Boolean? = true,
        pdf: Boolean? = true,
    ) = AttachmentPolicy.route(
        mime = mime,
        sizeBytes = size,
        maxBytes = 10L * 1024 * 1024,
        hasText = hasText,
        credential = false,
        takesImages = images,
        takesPdf = pdf,
    )

    @Test
    fun anArchiveIsAcceptedAndTravelsAsAPath() {
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("application/gzip"))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("application/zip"))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("application/octet-stream"))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("video/mp4"))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("audio/mpeg"))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route(""))
    }

    @Test
    fun textStillTravelsAsText() {
        assertEquals(AttachmentPolicy.Route.TEXT, route("text/plain"))
        assertEquals(AttachmentPolicy.Route.TEXT, route("application/json"))
        assertEquals(AttachmentPolicy.Route.TEXT, route("application/x-yaml"))
        assertEquals(AttachmentPolicy.Route.TEXT, route("application/gzip", hasText = true))
    }

    @Test
    fun anImageOrPdfGoesBinaryOnlyWhenTheModelTakesIt() {
        assertEquals(AttachmentPolicy.Route.BINARY, route("image/png"))
        assertEquals(AttachmentPolicy.Route.BINARY, route("application/pdf"))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("image/png", images = false))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("application/pdf", pdf = false))
        // Unknown capability is not a refusal: the provider answers for itself.
        assertEquals(AttachmentPolicy.Route.BINARY, route("image/png", images = null))
    }

    @Test
    fun theTwoGuardsThatRemainAreNotAboutType() {
        // 2026-12-23 (owner): "I don't want any limitations". A file too big for one request is
        // handed over as a path, never refused; only a credential file is still stopped.
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("application/gzip", size = 11L * 1024 * 1024))
        assertEquals(AttachmentPolicy.Route.REFERENCE, route("image/png", size = 40L * 1024 * 1024))
        assertTrue(
            "and it says why it is a path",
            AttachmentPolicy.referenceReason("image/png", 40L * 1024 * 1024, 10L * 1024 * 1024, "m", true, true)
                .contains("larger than one request"),
        )
        assertEquals(
            AttachmentPolicy.Route.CREDENTIAL,
            AttachmentPolicy.route("text/plain", 10, 1000, false, true, true, true),
        )
    }

    @Test
    fun thePathHandoverTellsTheModelItMayInstallWhatItNeeds() {
        val note = AttachmentPolicy.referenceText(
            name = "logs.tar.gz",
            mime = "application/gzip",
            sizeBytes = 2L * 1024 * 1024,
            path = "/project/.vncode/attachments/logs.tar.gz",
            why = "No provider takes this kind directly.",
        )
        assertTrue(note.contains("logs.tar.gz"))
        assertTrue(note.contains("2 MB"))
        assertTrue(note.contains("/project/.vncode/attachments/logs.tar.gz"))
        assertTrue(note.contains("tar -tzf"))
        assertTrue("it may install what a conversion needs", note.contains("install it"))
    }
}
