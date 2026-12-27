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
        // 2026-12-27: the bound is the FILE (MAX_BYTES), not a step count, because a fixed count was
        // a limit of our own making that made a long turn's tree vanish while its message stayed.
        // Each step here carries a real excerpt, so two turns of 70 overflow the byte bound and the
        // older turn must still go as a WHOLE turn, never as a fragment.
        val excerpt = "x".repeat(20_000)
        for (i in 1..70) {
            ThinkingTreeStore.appendTo(root, "p", "c",
                ThinkingTreeStore.Step("a$i", "tA", "step $i", detail = excerpt))
        }
        for (i in 1..70) {
            ThinkingTreeStore.appendTo(root, "p", "c",
                ThinkingTreeStore.Step("b$i", "tB", "step $i", detail = excerpt))
        }
        val kept = ThinkingTreeStore.loadFrom(root, "p", "c")
        assertTrue("the byte bound still holds",
            ThinkingTreeStore.estimateBytes(kept) <= ThinkingTreeStore.MAX_BYTES)
        assertTrue("no fragment of the older turn may remain", kept.none { it.turnId == "tA" })
        assertEquals("the newer turn is kept whole", 70, kept.count { it.turnId == "tB" })
        // And a normal conversation is never pruned at all: 120 small steps used to be the ceiling.
        val small = tempRoot()
        for (i in 1..200) {
            ThinkingTreeStore.appendTo(small, "p", "c", ThinkingTreeStore.Step("s$i", "tC", "step $i"))
        }
        assertEquals("an ordinary long conversation keeps every step", 200,
            ThinkingTreeStore.loadFrom(small, "p", "c").size)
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
