package com.codespace.ide.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REQUEST (2026-12-03): an approval card must carry a sentence naming the change.
 *
 * The sentence is derived from the two contents the store already holds, so it cannot disagree with
 * what Apply will write. These tests pin the wording to the real counts rather than to a template.
 */
class ApprovalSentenceTest {

    private fun say(base: String, new: String, existed: Boolean = true) =
        PendingChangesStore.describeChange("/proj/app/src/Main.kt", base, new, existed, "/proj")

    @Test
    fun aNewFileSaysItIsCreated() {
        val s = say("", "a\nb\nc", existed = false)
        assertTrue(s, s.startsWith("Create "))
        assertTrue(s, s.contains("3 lines"))
        assertTrue("relative path, not absolute", !s.contains("/proj/"))
    }

    @Test
    fun anEditNamesTheFileAndTheDirection() {
        val s = say("a\nb", "a\nb\nc\nd")
        assertTrue(s, s.startsWith("Edit "))
        assertTrue(s, s.contains("2 to 4 lines"))
        assertTrue(s, s.contains("2 added"))
    }

    @Test
    fun aRemovalIsCountedAsRemoved() {
        val s = say("a\nb\nc\nd", "a\nb")
        assertTrue(s, s.contains("4 to 2 lines"))
        assertTrue(s, s.contains("2 removed"))
    }

    @Test
    fun aSameSizeRewriteSaysInPlace() {
        val s = say("a\nb", "x\ny")
        assertTrue(s, s.contains("2 lines replaced in place"))
    }

    @Test
    fun identicalContentIsNotPresentedAsAChange() {
        val s = say("a\nb", "a\nb")
        assertTrue(s, s.contains("nothing would change"))
    }

    @Test
    fun aLargeFileIsMeasuredInKilobytes() {
        val s = say("", "x".repeat(3_000), existed = false)
        assertTrue(s, s.contains("KB"))
    }

    @Test
    fun aPathOutsideTheProjectStillProducesAReadableName() {
        val s = PendingChangesStore.describeChange(
            "/elsewhere/notes.txt", "", "hi", existed = false, "/proj",
        )
        assertTrue(s, s.contains("notes.txt"))
        assertFalse(s, s.contains("/elsewhere"))
    }
}
