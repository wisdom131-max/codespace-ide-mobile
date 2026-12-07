package com.codespace.ide.chat

import com.codespace.ide.chat.ui.TreeStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-07 (owner): "in yours you can see that it can also be expanded to see command and output,
 * I'd like that in mine too".
 *
 * Two rules make that safe to persist: an excerpt is bounded and says what it dropped, and a
 * credential shape never reaches disk even if the tool printed it.
 */
class ThinkingStepExcerptTest {

    @Test
    fun anExcerptIsBoundedAndSaysWhatItDropped() {
        val long = "x".repeat(ThinkingTreeStore.EXCERPT_MAX + 500)
        val cut = ThinkingTreeStore.excerpt(long)
        assertTrue("must be bounded", cut.length < ThinkingTreeStore.EXCERPT_MAX + 80)
        assertTrue("the cut must be stated, not silent", cut.contains("500 more characters not kept"))
    }

    @Test
    fun aShortExcerptIsUntouched() {
        assertEquals("git status --short", ThinkingTreeStore.excerpt("git status --short"))
    }

    @Test
    fun credentialShapesAreMaskedBeforeTheyAreStored() {
        val shapes = listOf(
            "sk-abcdefghijklmnop1234",
            "ghp_abcdefghijklmnopqrstuvwx1234",
            "AKIAIOSFODNN7EXAMPLE",
            "Authorization: Bearer abcdefghijklmnopqrstu",
            "api_key=supersecretvalue123",
            "password: hunter2hunter2",
        )
        for (raw in shapes) {
            val out = ThinkingTreeStore.redact("run: " + raw)
            assertTrue("must mask " + raw, out.contains("[redacted]"))
            assertFalse("must not keep " + raw, out.contains(raw))
        }
    }

    @Test
    fun ordinaryTextSurvivesRedaction() {
        val text = "Read 214 lines from MainActivity.kt and found 3 matches for onCreate"
        assertEquals(text, ThinkingTreeStore.redact(text))
    }

    @Test
    fun aStepWithNoCommandOrOutputStillRendersAsBefore() {
        // Old trees have neither field, so both default to empty and nothing is disclosed.
        val step = TreeStep("s1", "t1", "Reading MainActivity.kt")
        assertEquals("", step.command)
        assertEquals("", step.output)
    }
}
