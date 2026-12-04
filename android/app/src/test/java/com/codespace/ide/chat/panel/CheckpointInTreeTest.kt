package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ThinkingTreeStore
import com.codespace.ide.chat.ui.ChatRowModel
import com.codespace.ide.chat.ui.ThinkingPlacement
import com.codespace.ide.chat.ui.TreeStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The checkpoint lives inside the turn's tree, not in a grey box under it.
 *
 * DEVICE REPORT (2026-12-04), from a screen recording of the copilot: "the grey boxes showed but
 * with writings and not inside the thinking tree". Every finished turn drew a card reading
 * "Checkpoint · goal=...; state=completed (UNKNOWN)" followed by "Goal: ..." - the same turn's state
 * twice, the goal twice, and none of it in the tree. It is now a tree node under the turn id that
 * turn's steps already use, and the row that made the box is no longer written at all.
 */
class CheckpointInTreeTest {

    @Test
    fun `an unrecognised verdict is not printed as information`() {
        assertEquals("completed", checkpointStateText("completed", "UNKNOWN"))
        assertEquals("completed", checkpointStateText("completed", ""))
        assertEquals("completed (stop)", checkpointStateText("completed", "stop"))
        assertEquals("failed (OUTPUT_LIMIT)", checkpointStateText("failed", "OUTPUT_LIMIT"))
    }

    @Test
    fun `the node body does not repeat the goal`() {
        val detail = checkpointTreeDetail("completed (stop)", emptyList())
        assertEquals("state=completed (stop)", detail)
        assertFalse("the goal is the turn's own request and must not be echoed", detail.contains("Goal:"))
    }

    @Test
    fun `a blocked turn says what blocked it`() {
        val detail = checkpointTreeDetail("failed", listOf("The AI provider is busy. Try again in 4 seconds."))
        assertTrue(detail.contains("state=failed"))
        assertTrue(detail.contains("blocked=The AI provider is busy"))
    }

    @Test
    fun `the node id is stable per turn and unique per conversation`() {
        assertEquals(checkpointNodeId("c1", "t9"), checkpointNodeId("c1", "t9"))
        assertTrue(checkpointNodeId("c1", "t9") != checkpointNodeId("c2", "t9"))
        assertTrue(checkpointNodeId("c1", "t9") != checkpointNodeId("c1", "t10"))
    }

    /**
     * The store keeps the node inside the turn it belongs to, and the planner then draws it in that
     * turn's section. Two steps of one turn plus its checkpoint must be ONE group, not two.
     */
    @Test
    fun `a checkpoint sharing the turn id stays in that turn's group`() {
        val root = java.nio.file.Files.createTempDirectory("tree").toFile()
        ThinkingTreeStore.appendTo(root, "p", "c", ThinkingTreeStore.Step(
            nodeId = "r1c1", turnId = "t1", label = "Reading a file", detail = "read_file"))
        ThinkingTreeStore.appendTo(root, "p", "c", ThinkingTreeStore.Step(
            nodeId = checkpointNodeId("c", "t1"), turnId = "t1", label = "Checkpoint",
            detail = checkpointTreeDetail("completed", emptyList())))
        val stored = ThinkingTreeStore.loadFrom(root, "p", "c")
        assertEquals("both nodes are stored", 2, stored.size)
        assertEquals("one turn, one group", 1, stored.map { it.turnId }.distinct().size)

        // The planner pairs the turn's run of work notes with that one group.
        val rows = listOf(
            ChatRowModel.User("what does this file do"),
            ChatRowModel.InfoNote("read_file", ChatRowModel.NoticeKind.WORK_STEP),
            ChatRowModel.AssistantStream("it renders the list", cursorOn = false),
        )
        val steps = stored.map { TreeStep(it.nodeId, it.turnId ?: "", it.label, it.detail, it.ok) }
        val drawn = ThinkingPlacement.apply(rows, steps, running = false)
        val section = drawn.filterIsInstance<ChatRowModel.Thinking>().singleOrNull()
        assertTrue("the turn gets exactly one tree section", section != null)
        assertEquals("the checkpoint is inside it", 2, section!!.tree.size)
        assertTrue("and it is the last node", section.tree.last().label == "Checkpoint")
        assertTrue("no grey box is drawn for it",
            drawn.none { it is ChatRowModel.Checkpoint })
    }
}
