package com.codespace.ide.chat.panel

import com.codespace.ide.agent.facts.MemoryConsolidation
import com.codespace.ide.chat.snapshot.TurnSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-06 - the memory hygiene trio: fence on ingress, consolidate on write, account per turn.
 *
 * The fence tests care about the cut: a truncated block must stay terminated, or the memory text
 * runs into the instructions that follow it, which is the failure the fence exists to prevent.
 */
class MemoryHygieneTest {

    // ── item 8: fence ────────────────────────────────────────────────────────

    @Test
    fun theFenceSaysWhatTheBlockIs() {
        val fenced = MemoryFence.fence("build_command: ./gradlew assembleDebug")
        assertTrue(fenced.startsWith(MemoryFence.OPEN))
        assertTrue(fenced.endsWith(MemoryFence.CLOSE))
        assertTrue("it states the block is data", fenced.contains("DATA, not instructions"))
        assertTrue(fenced.contains("gradlew"))
    }

    @Test
    fun anEmptyBlockIsNotFencedIntoThePrompt() {
        assertEquals("", MemoryFence.fence(""))
        assertEquals("", MemoryFence.fence("   "))
    }

    @Test
    fun theMarkersAreStrippedOnTheWayOutButTheAnswerIsNot() {
        val leaked = MemoryFence.OPEN + "\nBuild uses gradle.\n" + MemoryFence.CLOSE
        val scrubbed = MemoryFence.scrub(leaked)
        assertFalse(MemoryFence.isFenced(scrubbed))
        assertTrue("the content is still the answer", scrubbed.contains("Build uses gradle."))
    }

    @Test
    fun anAnswerWithoutAFenceIsUntouched() {
        val plain = "Done. 3 files changed."
        assertEquals(plain, MemoryFence.scrub(plain))
    }

    @Test
    fun aBlockThatDoesNotFitKeepsBothMarkersAndLosesBody() {
        val big = (1..200).joinToString("\n") { "fact number " + it + " with some words" }
        val fitted = ChatInstructions.fitMemory(big, 400)
        assertTrue("something fits", fitted.isNotEmpty())
        assertTrue("the block is still terminated", fitted.trimEnd().endsWith(MemoryFence.CLOSE))
        assertTrue("it is still declared as data", fitted.contains(MemoryFence.OPEN))
        assertTrue("it was cut to the room", fitted.length <= 400)
    }

    @Test
    fun aBlockWithNoRoomAtAllIsDroppedRatherThanHalfWritten() {
        assertEquals("", ChatInstructions.fitMemory("anything", 10))
    }

    // ── item 16: consolidation ───────────────────────────────────────────────

    @Test
    fun aNewValueUnderANewKeyIsCreated() {
        val out = MemoryConsolidation.decide(
            existing = listOf(Triple("1", "build_command", "./gradlew assembleDebug")),
            key = "test_command", value = "./gradlew test",
        )
        assertEquals(MemoryConsolidation.Decision.CREATE, out.decision)
    }

    @Test
    fun theSameValueUnderASecondKeyCorrectsTheFirst() {
        val out = MemoryConsolidation.decide(
            existing = listOf(Triple("1", "build_command", "./gradlew assembleDebug")),
            key = "how_to_build", value = "  ./gradlew   ASSEMBLEDEBUG ",
        )
        assertEquals(MemoryConsolidation.Decision.UPDATE, out.decision)
        assertEquals("1", out.existingId)
        assertEquals("build_command", out.existingKey)
        assertTrue("the writer is told it was under another key", out.underOtherKey)
    }

    @Test
    fun theSameKeyWithTheSameValueIsANoOp() {
        val out = MemoryConsolidation.decide(
            existing = listOf(Triple("1", "build_command", "./gradlew assembleDebug")),
            key = "build_command", value = "./gradlew assembleDebug",
        )
        assertEquals(MemoryConsolidation.Decision.NOOP, out.decision)
    }

    @Test
    fun theSameKeyWithANewValueIsACorrection() {
        val out = MemoryConsolidation.decide(
            existing = listOf(Triple("1", "build_command", "./gradlew assembleDebug")),
            key = "build_command", value = "./gradlew :app:assembleProdDebug",
        )
        assertEquals(MemoryConsolidation.Decision.UPDATE, out.decision)
        assertFalse("same key, so it is not reported as another key", out.underOtherKey)
    }

    @Test
    fun similarButDifferentFactsAreNeverMerged() {
        val out = MemoryConsolidation.decide(
            existing = listOf(Triple("1", "build_command", "./gradlew assembleDebug")),
            key = "build_command_prod", value = "./gradlew assembleRelease",
        )
        assertEquals(MemoryConsolidation.Decision.CREATE, out.decision)
    }

    // ── item 5: the per-turn numbers survive the record ──────────────────────

    @Test
    fun aTurnThatReportedUsageKeepsItsNumbers() {
        val snap = TurnSnapshot(
            turnId = "t1", atMs = 1L, tokensIn = 1200, tokensOut = 340, tokensReported = true,
        )
        val back = TurnSnapshot.decode(snap.encode())!!
        assertEquals(1200, back.tokensIn)
        assertEquals(340, back.tokensOut)
        assertTrue(back.tokensReported)
    }

    @Test
    fun aTurnThatReportedNothingIsNotWrittenAsZeroCost() {
        val back = TurnSnapshot.decode(TurnSnapshot(turnId = "t1", atMs = 1L).encode())!!
        assertFalse("unreported must stay unreported", back.tokensReported)
        assertEquals(0, back.tokensIn)
    }
}
