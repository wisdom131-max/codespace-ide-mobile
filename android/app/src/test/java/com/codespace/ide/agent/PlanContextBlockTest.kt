package com.codespace.ide.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F1 (2026-12-19, owner: "I think it'll be cool if it was built into the thinking tree that way he
 * never forgets").
 *
 * The first test is the important one: it uses the shape the board is ACTUALLY STORED in. The
 * earlier test built a bare array by hand, which is why a progress line that could never be produced
 * in production still passed.
 */
class PlanContextBlockTest {

    private fun stored(vararg items: Pair<String, String>): String {
        val arr = JSONArray()
        items.forEachIndexed { i, (text, status) ->
            arr.put(JSONObject().put("id", (i + 1).toString()).put("text", text).put("status", status))
        }
        return JSONObject().put("todos", arr).toString()
    }

    @Test
    fun theStoredShapeProducesAProgressLine() {
        val line = TodoBoard.progressLine(stored("install" to "completed", "verify" to "in_progress"))
        assertEquals("Plan \u00b7 1/2 done: verify", line)
    }

    @Test
    fun theStoredShapeProducesAPlanBlock() {
        val block = TodoBoard.contextBlock(stored("install" to "in_progress", "verify" to "pending"))
        assertNotNull(block)
        block!!
        assertTrue(block.startsWith("PLAN for the current task"))
        assertTrue(block.contains("[>] 1. install"))
        assertTrue(block.contains("[ ] 2. verify"))
        assertTrue(block.contains("manage_todo_list"))
        assertFalse("the plan must not be restated as prose", block.contains("write the plan as text"))
    }

    @Test
    fun noBoardMeansNoBlockAndNoLine() {
        assertNull(TodoBoard.contextBlock(null))
        assertNull(TodoBoard.contextBlock(""))
        assertNull(TodoBoard.contextBlock("{\"todos\":[]}"))
        assertNull(TodoBoard.contextBlock("[]"))
        assertNull(TodoBoard.contextBlock("not json"))
        assertNull(TodoBoard.progressLine("{\"todos\":[]}"))
    }

    @Test
    fun theBareArrayStillWorksBecauseSomeCallersUseIt() {
        val bare = "[{\"id\":\"1\",\"text\":\"a\",\"status\":\"completed\"}]"
        assertEquals("Plan \u00b7 1/1 done", TodoBoard.progressLine(bare))
        assertNotNull(TodoBoard.contextBlock(bare))
    }

    @Test
    fun aFinishedBoardStillCarriesThePlanSoTheModelDoesNotReplan() {
        val block = TodoBoard.contextBlock(stored("a" to "completed", "b" to "completed"))
        assertNotNull(block)
        assertTrue(block!!.contains("Plan \u00b7 2/2 done"))
    }
}
