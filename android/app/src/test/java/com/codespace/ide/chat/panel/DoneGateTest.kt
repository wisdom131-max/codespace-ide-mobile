package com.codespace.ide.chat.panel

import com.codespace.ide.agent.TodoBoard
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I4 (2026-12-19). Owner: "he says the work is done but it isn't".
 *
 * A completion declaration is a mechanism in VS Code (taskCompleteTool.ts, with an explicit "when NOT
 * to call" list), in Codex (update_plan as state) and in Cline (Plan separated from Act). This is the
 * same idea where the app can enforce it: "done" over a plan the model itself wrote and left open is
 * refused once, with the open steps named.
 */
class DoneGateTest {

    private fun stored(vararg items: Pair<String, String>): String {
        val arr = JSONArray()
        items.forEachIndexed { i, (text, status) ->
            arr.put(JSONObject().put("id", (i + 1).toString()).put("text", text).put("status", status))
        }
        return JSONObject().put("todos", arr).toString()
    }

    private val doneCall = "<tool_call>{\"name\":\"task_complete\",\"arguments\":{}}</tool_call>"

    private fun decide(open: List<String>, lastFailed: Boolean = false) = AgentToolWire.decide(
        mode = ChatMode.AGENT,
        reply = "All finished." + doneCall,
        round = 2,
        toolsOffered = true,
        lastToolFailed = lastFailed,
        openPlanSteps = open,
    )

    @Test
    fun doneOverAnOpenPlanIsRefusedAndTheStepsAreNamed() {
        val d = decide(listOf("install rea", "verify the handshake"))
        assertTrue(d is ToolDecision.Incomplete)
        val reason = (d as ToolDecision.Incomplete).reason
        assertTrue(reason.contains("install rea"))
        assertTrue(reason.contains("verify the handshake"))
        assertTrue(reason.contains("2 open step"))
    }

    @Test
    fun doneOverAFinishedPlanIsAnAnswer() {
        assertTrue(decide(emptyList()) is ToolDecision.Answer)
    }

    @Test
    fun aPlanFromAnEarlierTurnStillBlocksDone() {
        // B1 (2026-12-19, owner: "I don't want any limits for mine"). The board used to be read only
        // when the plan had been written in the same turn, so a plan the model wrote three turns ago
        // and never finished stopped meaning anything. The plan is state: whatever is open on the
        // board blocks the declaration, whichever turn wrote it.
        val d = decide(listOf("install rea", "verify the handshake"))
        assertTrue(d is ToolDecision.Incomplete)
        assertTrue((d as ToolDecision.Incomplete).reason.contains("install rea"))
    }

    @Test
    fun theRefusalNamesTheHonestWayOutOfAPlanThatNoLongerApplies() {
        // A stale plan must not be a trap: the model is told to update the board, not to repeat the
        // declaration until it is believed.
        val d = decide(listOf("install rea"))
        val reason = (d as ToolDecision.Incomplete).reason
        assertTrue(reason.contains("manage_todo_list"))
        assertTrue(reason.contains("no longer applies"))
    }

    @Test
    fun aFailedToolIsStillTheFirstReason() {
        val d = decide(listOf("install rea"), lastFailed = true)
        assertTrue(d is ToolDecision.Incomplete)
        assertTrue((d as ToolDecision.Incomplete).reason.contains("had failed"))
    }

    @Test
    fun theBoardSaysWhichStepsAreStillOpen() {
        assertEquals(
            listOf("install rea", "verify"),
            TodoBoard.openStepTexts(stored("clone" to "completed", "install rea" to "in_progress", "verify" to "pending")),
        )
        assertEquals(emptyList<String>(), TodoBoard.openStepTexts(stored("a" to "completed")))
        assertEquals(emptyList<String>(), TodoBoard.openStepTexts(null))
        assertEquals(emptyList<String>(), TodoBoard.openStepTexts("not json"))
    }

    @Test
    fun anUntitledStepIsStillNamedSoTheRefusalIsUsable() {
        assertEquals(listOf("step 2"), TodoBoard.openStepTexts(stored("done" to "completed", "" to "pending")))
    }
}
