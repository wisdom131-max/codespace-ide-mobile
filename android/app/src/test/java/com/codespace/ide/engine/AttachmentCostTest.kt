package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-07 (context-window gap 5): an attachment that is sent is counted.
 *
 * Before this, the meter summed message text only, so a screenshot the provider bills for did not
 * appear in the panel or in the budget. The image figure is an estimate and the test says so: it
 * asserts the stand-in is used, not that any provider's real price has been discovered.
 */
class AttachmentCostTest {

    @Test
    fun anImageIsCountedAtTheDocumentedStandIn() {
        val image = ChatAttachment(id = "a1", name = "shot.png", mimeType = "image/png")
        assertEquals(ContextMeter.IMAGE_CHARS, ContextMeter.attachmentCharsOf(listOf(image)))
    }

    @Test
    fun aTextAttachmentIsMeasuredRatherThanEstimated() {
        val doc = ChatAttachment(
            id = "a2", name = "notes.md", mimeType = "text/markdown", textData = "x".repeat(250),
        )
        assertEquals(250, ContextMeter.attachmentCharsOf(listOf(doc)))
    }

    @Test
    fun nothingAttachedCostsNothing() {
        assertEquals(0, ContextMeter.attachmentCharsOf(emptyList()))
    }

    @Test
    fun theReportIncludesAttachmentsInTheMessageSection() {
        val without = ContextMeter.measure(ContextMeter.Segments(messageChars = 400), windowTokens = 8_000)
        val with = ContextMeter.measure(
            ContextMeter.Segments(messageChars = 400, attachmentChars = ContextMeter.IMAGE_CHARS),
            windowTokens = 8_000,
        )
        val messagesWithout = without.sections.first { it.label == "Messages" }.tokens
        val messagesWith = with.sections.first { it.label == "Messages" }.tokens
        assertEquals("an image costs its stand-in", messagesWithout + ContextMeter.IMAGE_CHARS / 4, messagesWith)
        assertTrue("the used total moves with it", with.usedTokens > without.usedTokens)
    }
}
