package com.codespace.ide.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G36 (2026-12-21). Owner: "It always gets stuck here and never past" - the chat frozen on
 * "Done - The todo list is empty." with `manage_todo_list {"items":"` in the transcript.
 *
 * The tool advertised a STRING under "todos"; every model that knows this tool name sends an ARRAY
 * under "items" (VS Code's shape) or "plan" (Codex's). The list was silently dropped and the write
 * was answered with a read, so the model kept asking and the turn never ended. These cases pin the
 * three shapes it now accepts and, just as important, that an unusable list is REFUSED and named
 * rather than answered with the board.
 */
class TodoArgsTest {

    private fun boardOf(result: TodoArgs.Result): String =
        when (result) {
            is TodoArgs.Result.Write -> result.json
            is TodoArgs.Result.Refused -> throw AssertionError("refused: " + result.reason)
            TodoArgs.Result.Read -> throw AssertionError("expected a write, got a read")
        }

    private fun firstText(json: String): String =
        org.json.JSONArray(json).optJSONObject(0).optString("text")

    private fun firstStatus(json: String): String =
        org.json.JSONArray(json).optJSONObject(0).optString("status")

    @Test
    fun vscodeShapeWritesTheBoard() {
        // VS Code's manage_todo_list: items [{id, title, status}], not-started / in-progress / completed.
        val args = JSONObject(
            """{"items":[{"id":"1","title":"install the tool","status":"not-started"},
               {"id":"2","title":"verify it","status":"completed"}]}""",
        )
        val json = boardOf(TodoArgs.normalize(args))
        assertEquals("install the tool", firstText(json))
        assertEquals("pending", firstStatus(json))
        assertEquals(2, org.json.JSONArray(json).length())
    }

    @Test
    fun codexPlanShapeWritesTheBoard() {
        // Codex's update_plan: plan [{step, status}], pending / in_progress / completed.
        val args = JSONObject("""{"plan":[{"step":"read the code","status":"in_progress"}]}""")
        val json = boardOf(TodoArgs.normalize(args))
        assertEquals("read the code", firstText(json))
        assertEquals("in_progress", firstStatus(json))
    }

    @Test
    fun theLegacyStringStillWorks() {
        val args = JSONObject("""{"todos":"[{\"text\":\"a step\",\"status\":\"completed\"}]"}""")
        val json = boardOf(TodoArgs.normalize(args))
        assertEquals("a step", firstText(json))
        assertEquals("completed", firstStatus(json))
    }

    @Test
    fun anEmptyListUnderItemsIsRefusedNotAnsweredWithTheBoard() {
        // THE REPORTED FREEZE: the arguments arrived cut off, so the list was blank. Answering that
        // with "The todo list is empty" is what kept the model asking for ever.
        val refused = TodoArgs.normalize(JSONObject("""{"items":""}"""))
        assertTrue("a blank list must be refused", refused is TodoArgs.Result.Refused)
        val reason = (refused as TodoArgs.Result.Refused).reason
        assertTrue("the refusal must say what to send: " + reason, reason.contains("items"))
    }

    @Test
    fun anUnknownListKeyIsRefusedAndNamedNotAnsweredWithTheBoard() {
        val refused = TodoArgs.normalize(JSONObject("""{"todo_items":[{"title":"x"}]}"""))
        assertTrue("a list under a key we do not know must be refused", refused is TodoArgs.Result.Refused)
        assertTrue((refused as TodoArgs.Result.Refused).reason.contains("todo_items"))
    }

    @Test
    fun codexExplanationAloneStillReadsTheBoard() {
        // Codex's update_plan carries an optional explanation beside the plan.
        assertEquals(TodoArgs.Result.Read, TodoArgs.normalize(JSONObject("""{"explanation":"thinking"}""")))
    }

    @Test
    fun noArgumentsReadsTheBoard() {
        assertEquals(TodoArgs.Result.Read, TodoArgs.normalize(JSONObject()))
        assertEquals(TodoArgs.Result.Read, TodoArgs.normalize(JSONObject("""{"todos":""}""")))
    }

    @Test
    fun anUnknownStatusIsRefusedAndNamed() {
        val refused = TodoArgs.normalize(JSONObject("""{"items":[{"title":"x","status":"blocked"}]}"""))
        assertTrue(refused is TodoArgs.Result.Refused)
        assertTrue((refused as TodoArgs.Result.Refused).reason.contains("blocked"))
    }

    @Test
    fun anItemWithoutATitleIsRefused() {
        val refused = TodoArgs.normalize(JSONObject("""{"items":[{"status":"pending"}]}"""))
        assertTrue(refused is TodoArgs.Result.Refused)
        assertTrue((refused as TodoArgs.Result.Refused).reason.contains("no title"))
    }

    @Test
    fun aListThatIsNotJsonIsRefused() {
        val refused = TodoArgs.normalize(JSONObject("""{"items":"install then verify"}"""))
        assertTrue(refused is TodoArgs.Result.Refused)
    }

    @Test
    fun clearingIsRefusedWhileAStepIsInProgress() {
        // Antigravity's own rule: "cannot clear todos while a task is in progress".
        val live = """{"todos":[{"id":"1","text":"working","status":"in_progress"}]}"""
        val refused = TodoArgs.normalize(JSONObject("""{"items":[]}"""), live)
        assertTrue(refused is TodoArgs.Result.Refused)
        assertTrue((refused as TodoArgs.Result.Refused).reason.contains("in progress"))
    }

    @Test
    fun clearingIsAllowedWhenNothingIsInProgress() {
        val idle = """{"todos":[{"id":"1","text":"done","status":"completed"}]}"""
        assertEquals("[]", boardOf(TodoArgs.normalize(JSONObject("""{"items":[]}"""), idle)))
    }

    @Test
    fun twoItemsInProgressAreStillRefusedByTheBoard() {
        val args = JSONObject(
            """{"items":[{"title":"a","status":"in-progress"},{"title":"b","status":"in-progress"}]}""",
        )
        val json = boardOf(TodoArgs.normalize(args))
        val written = TodoBoard.write(json)
        assertTrue("the board still refuses two in progress", written is EditResult.Refused)
    }

    @Test
    fun theNormalisedBoardRendersAndKeepsProgress() {
        val args = JSONObject(
            """{"items":[{"title":"one","status":"completed"},{"title":"two","status":"in-progress"}]}""",
        )
        val written = TodoBoard.write(boardOf(TodoArgs.normalize(args)))
        assertTrue(written is EditResult.Ok)
        val stored = (written as EditResult.Ok).text
        val rendered = TodoBoard.render(stored)
        assertTrue(rendered.contains("[x] 1. one"))
        assertTrue(rendered.contains("[>] 2. two"))
        assertFalse(TodoBoard.progressLine(stored).isNullOrBlank())
    }
}
