package com.codespace.ide.engine

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolArgCheckTest {

    @Test
    fun aMissingPathIsRefusedByName() {
        val p = ToolArgCheck.problem("read_file", mapOf("pattern" to "x"))
        assertTrue(p != null && p.contains("path"))
        assertTrue(p!!.contains("Nothing was run"))
    }

    @Test
    fun aCompleteCallIsAllowed() {
        assertNull(ToolArgCheck.problem("read_file", mapOf("path" to "/a/b.kt")))
    }

    @Test
    fun anUnknownToolIsNeverRefusedByGuesswork() {
        assertNull(ToolArgCheck.problem("some_future_tool", emptyMap()))
    }

    @Test
    fun theRefusalTeachesTheShapeAndSaysWhatArrived() {
        val p = ToolArgCheck.problem(
            "run_command",
            mapOf("workdir" to "/root"),
            "{\"command\": string, \"workdir\"?: string}",
        )
        assertNotNull(p)
        assertTrue("names the missing field", p!!.contains("command"))
        assertTrue("says what arrived", p.contains("workdir"))
        assertTrue("teaches the shape", p.contains("Send it again in this shape"))
        assertTrue("includes the shape itself", p.contains("\"command\": string"))
    }

    @Test
    fun withoutAShapeItStillNamesTheField() {
        val p = ToolArgCheck.problem("run_command", emptyMap())
        assertNotNull(p)
        assertTrue(p!!.contains("command"))
        assertTrue("no invented shape", !p.contains("Send it again in this shape"))
        assertTrue("says nothing was run", p.contains("Nothing was run"))
    }
}
