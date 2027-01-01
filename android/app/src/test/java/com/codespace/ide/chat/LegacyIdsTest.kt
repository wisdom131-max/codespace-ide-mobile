package com.codespace.ide.chat

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 2027-01-01 (owner: "I think I want all to have ids because I still see fall backs").
 *
 * The rule: a record written before ids existed is given them at load, once, from the boundaries the
 * data still shows. A row that already has an id is never touched, so nothing that works is renamed.
 */
class LegacyIdsTest {

    private fun user(t: String, id: String = "") = ChatRowModel.User(t, turnId = id)
    private fun reply(t: String, id: String = "") = ChatRowModel.AssistantStream(t, cursorOn = false, turnId = id)
    private fun note(t: String) = ChatRowModel.InfoNote(t, ChatRowModel.NoticeKind.WORK_STEP)
    private fun step(id: String, turn: String? = null, label: String = "run") =
        ThinkingTreeStore.Step(nodeId = id, turnId = turn, label = label)

    @Test
    fun aLegacyTranscriptIsGroupedByItsOwnMessageBoundaries() {
        val rows = LegacyIds.forRows(
            listOf(user("first"), note("a"), reply("done"), user("second"), note("b"), reply("done too")),
        )
        assertEquals(LegacyIds.PREFIX + "1", (rows[0] as ChatRowModel.User).turnId)
        assertEquals(LegacyIds.PREFIX + "1", (rows[2] as ChatRowModel.AssistantStream).turnId)
        assertEquals(LegacyIds.PREFIX + "2", (rows[3] as ChatRowModel.User).turnId)
        assertEquals(LegacyIds.PREFIX + "2", (rows[5] as ChatRowModel.AssistantStream).turnId)
    }

    @Test
    fun aRowThatAlreadyHasAnIdIsNeverRenamed() {
        val rows = LegacyIds.forRows(listOf(user("first", "t9"), note("a"), reply("done")))
        assertEquals("t9", (rows[0] as ChatRowModel.User).turnId)
        // and the blank reply joins the turn that was already open
        assertEquals("t9", (rows[2] as ChatRowModel.AssistantStream).turnId)
    }

    @Test
    fun runningItTwiceChangesNothing() {
        val once = LegacyIds.forRows(listOf(user("a"), reply("b"), user("c"), reply("d")))
        assertEquals(once, LegacyIds.forRows(once))
    }

    @Test
    fun legacyStepsAreSplitAtTheirCheckpoints() {
        val steps = LegacyIds.forSteps(
            listOf(step("s1"), step("s2"), step("c1", label = "Checkpoint"), step("s3"), step("c2", label = "Checkpoint")),
        )
        assertEquals(LegacyIds.PREFIX + "1", steps[0].turnId)
        assertEquals(LegacyIds.PREFIX + "1", steps[1].turnId)
        assertEquals(LegacyIds.PREFIX + "1", steps[2].turnId)
        // the checkpoint closed turn 1, so the next step opens turn 2 rather than joining turn 1
        assertEquals(LegacyIds.PREFIX + "2", steps[3].turnId)
        assertNotEquals(steps[0].turnId, steps[3].turnId)
    }

    @Test
    fun aStepWithItsOwnTurnIdKeepsIt() {
        val steps = LegacyIds.forSteps(listOf(step("s1", turn = "t7"), step("s2")))
        assertEquals("t7", steps[0].turnId)
        assertEquals("t7", steps[1].turnId)
    }
}
