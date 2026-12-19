package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I2 and I3 (2026-12-19): the plan is state, and the app speaks it.
 *
 * Owner: "research converting A1 from a prompt into a mechanism". VS Code, Codex and Gemini CLI all
 * keep the plan as a list the model edits, refuse two items in progress, and let the app render the
 * progress line. These tests pin the two rules we took from them.
 */
class TodoBoardPlanTest {

    private fun board(vararg items: Pair<String, String>): String =
        items.joinToString(",", "[", "]") { (text, status) ->
            """{"id":"${text.take(2)}","text":"$text","status":"$status"}"""
        }

    @Test
    fun twoItemsInProgressAreRefused() {
        val result = TodoBoard.write(board("install" to "in_progress", "verify" to "in_progress"))
        assertTrue(result is EditResult.Refused)
        assertTrue((result as EditResult.Refused).reason.contains("in_progress"))
    }

    @Test
    fun oneItemInProgressIsAccepted() {
        val result = TodoBoard.write(board("install" to "in_progress", "verify" to "pending"))
        assertTrue(result is EditResult.Ok)
    }

    @Test
    fun progressCountsWhatIsDoneAndNamesWhatIsBeingWorkedOn() {
        val line = TodoBoard.progressLine(
            board("first" to "completed", "second" to "in_progress", "third" to "pending"),
        )
        assertNotNull(line)
        assertEquals("Plan \u00b7 1/3 done: second", line)
    }

    @Test
    fun aFinishedBoardHasNoCurrentStep() {
        val line = TodoBoard.progressLine(board("first" to "completed", "second" to "completed"))
        assertEquals("Plan \u00b7 2/2 done", line)
    }

    @Test
    fun anEmptyOrMissingBoardSaysNothing() {
        assertNull(TodoBoard.progressLine(null))
        assertNull(TodoBoard.progressLine("[]"))
        assertNull(TodoBoard.progressLine("not json"))
    }

    @Test
    fun theLineIsFoundInsideAToolResult() {
        val result = "Saved 2 todo(s).\nPlan \u00b7 1/2 done: second\n[>] 2. second"
        assertEquals("Plan \u00b7 1/2 done: second", TodoBoard.progressLineOf(result))
        assertNull(TodoBoard.progressLineOf("Saved 1 todo(s)."))
    }
}
