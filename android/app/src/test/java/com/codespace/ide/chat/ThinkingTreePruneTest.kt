package com.codespace.ide.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2026-12-14: pruning used to drop single steps from the front, so the oldest turn kept a fragment
 * of its work and read as a turn that did less than it did. A turn is now dropped whole.
 */
class ThinkingTreePruneTest {

    private fun tempRoot(): File = File.createTempFile("tree", "").let { it.delete(); it.mkdirs(); it }

    @Test
    fun `pruning drops whole turns and never leaves a fragment`() {
        val root = tempRoot()
        // Two turns of 70 steps each against MAX_STEPS 120: the first turn must go entirely.
        for (i in 1..70) {
            ThinkingTreeStore.appendTo(root, "p", "c", ThinkingTreeStore.Step("a$i", "tA", "step $i"))
        }
        for (i in 1..70) {
            ThinkingTreeStore.appendTo(root, "p", "c", ThinkingTreeStore.Step("b$i", "tB", "step $i"))
        }
        val kept = ThinkingTreeStore.loadFrom(root, "p", "c")
        assertTrue("the cap still holds", kept.size <= ThinkingTreeStore.MAX_STEPS)
        assertTrue("no fragment of the older turn may remain", kept.none { it.turnId == "tA" })
        assertEquals("the newer turn is kept whole", 70, kept.count { it.turnId == "tB" })
    }

    // 2026-12-14 (owner): a failed call drew a tick because the step was written at dispatch with
    // ok = true and never updated. The store is idempotent by nodeId, which is what makes the
    // write-back in ChatSession.noteAndRecord an update rather than a duplicate.
    @Test
    fun writingTheSameNodeAgainReplacesItInsteadOfAddingOne() {
        val dir = tempRoot()
        val first = ThinkingTreeStore.Step(
            nodeId = "s1r1c1", turnId = "t1", label = "Running a command",
            detail = "done", ok = true, state = "DONE", atMs = 1L,
        )
        ThinkingTreeStore.appendTo(dir, "p", "c", first)
        ThinkingTreeStore.appendTo(
            dir, "p", "c",
            first.copy(ok = false, state = "FAILED", output = "FAILED: exit 127", atMs = 2L),
        )
        val steps = ThinkingTreeStore.loadFrom(dir, "p", "c")
        assertEquals(1, steps.size)
        assertEquals(false, steps[0].ok)
        assertEquals("FAILED", steps[0].state)
    }
}
