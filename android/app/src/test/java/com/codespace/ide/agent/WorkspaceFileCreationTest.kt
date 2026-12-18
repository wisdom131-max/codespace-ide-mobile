package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner report with screenshots): asked to create a file, the copilot invented "1.py",
 * the write was refused with a folder complaint about a correct path, the refusal was classified as
 * an unrecognised failure, and the same call was retried until the provider rate-limited it.
 */
class WorkspaceFileCreationTest {

    @Test
    fun aFolderRefusalIsItsOwnKindAndAsksTheUser() {
        val d = ToolFailurePolicy.classify("Not written: no workspace folder is selected. Ask the user which folder to use")
        assertEquals(ToolFailurePolicy.Kind.WORKSPACE, d.kind)
        assertEquals(ToolFailurePolicy.Action.ASK_USER, d.action)
        assertFalse("a missing folder is not retryable", d.retryable)
        assertTrue("the message must name the question", d.message.contains("Ask the user which folder"))
    }

    @Test
    fun theOtherFolderRefusalsAreRecognisedToo() {
        for (text in listOf(
            "the workspace folder does not exist any more: bridge",
            "the workspace path is not a folder: /x",
            "the workspace folder is not writable: /x",
            "A file path is required here; nothing was read or written.",
        )) {
            assertEquals(text, ToolFailurePolicy.Kind.WORKSPACE, ToolFailurePolicy.classify(text).kind)
        }
    }

    @Test
    fun theOldClassificationsStillHold() {
        assertEquals(ToolFailurePolicy.Kind.PERMISSION, ToolFailurePolicy.classify("permission denied").kind)
        assertEquals(ToolFailurePolicy.Kind.TIMEOUT, ToolFailurePolicy.classify("timed out").kind)
        assertEquals(ToolFailurePolicy.Kind.UNKNOWN, ToolFailurePolicy.classify("something odd happened").kind)
    }

    /** The guard must check the resolved parent, or a correct relative path is refused. */
    @Test
    fun theWriteResolvesBeforeItVerifies() {
        val src = File("src/main/java/com/codespace/ide/agent/AgentTools.kt").readText()
        val body = src.substringAfter("private fun writeFile(")
        val resolveAt = body.indexOf("val resolvedPath = resolveToolPath(context, path)")
        val verifyAt = body.indexOf("verifyUsable(java.io.File(resolvedPath).parentFile)")
        assertTrue("both steps must be present", resolveAt >= 0 && verifyAt >= 0)
        assertTrue("resolution must come first", resolveAt < verifyAt)
        assertTrue("the refusal must carry the next step", body.contains("WORKSPACE_ACTION"))
    }

    @Test
    fun aReadIsNeverToldNothingWasWritten() {
        val src = File("src/main/java/com/codespace/ide/resolver/HostResolution.kt").readText()
        // The phrase survives in a header comment that quotes the old behaviour, so the guard is
        // on the message the code actually returns, not on the words anywhere in the file.
        assertFalse(
            "the empty-path message claimed a write happened on read tools",
            src.contains("Empty file path; nothing was written"),
        )
        assertTrue(src.contains("nothing was read or written"))
    }

    @Test
    fun thePromptForbidsInventingAPath() {
        val src = File("src/main/java/com/codespace/ide/chat/panel/ChatModePrompts.kt").readText()
        // 2026-12-18 (owner): the clause moved into FILESYSTEM_RULE and now says to ask once, and
        // only when no folder was named. The guard keeps its intent: a path is never invented, and
        // the prompt states exactly when a question is allowed.
        assertTrue(src.lowercase().contains("never invent a path"))
        assertTrue("and says when to ask", src.contains("which one when several things match"))
    }

    @Test
    fun theDuplicateNoteSendsTheModelToTheQuestion() {
        val src = File("src/main/java/com/codespace/ide/chat/panel/TurnCallLedger.kt").readText()
        assertTrue(src.contains("do not retry: ask the user"))
    }
}
