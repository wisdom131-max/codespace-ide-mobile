package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** G42: a send_input message only goes where the tool's own schema says it can. */
class SteeringArgsTest {

    private val promptSchema =
        """{"type":"object","properties":{"prompt":{"type":"string"},"model":{"type":"string"}}}"""

    @Test
    fun `the preferred field is chosen`() {
        assertEquals("prompt", SteeringArgs.keyFor(promptSchema))
    }

    @Test
    fun `a tool with no free-text field cannot carry a message`() {
        val noText = """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}"""
        // path is a single string property but is not a place an instruction belongs
        assertNull(SteeringArgs.keyFor("""{"type":"object","properties":{"limit":{"type":"integer"}}}"""))
        assertFalse(SteeringArgs.canCarry(noText) && SteeringArgs.keyFor(noText) == "path")
    }

    @Test
    fun `a message is appended, never replacing what the step already said`() {
        val args = """{"prompt":"Read the log"}"""
        val out = SteeringArgs.apply(args, promptSchema, "only the last 50 lines")
        assertEquals("Read the log\nonly the last 50 lines", out.optString("prompt"))
    }

    @Test
    fun `a message fills an empty field`() {
        val out = SteeringArgs.apply("{}", promptSchema, "do the thing")
        assertEquals("do the thing", out.optString("prompt"))
    }

    @Test
    fun `with no message the arguments are untouched`() {
        val out = SteeringArgs.apply("""{"prompt":"x"}""", promptSchema, "")
        assertEquals("x", out.optString("prompt"))
    }

    @Test
    fun `a schema that cannot be read is not guessed at`() {
        assertNull(SteeringArgs.keyFor("not json"))
        assertNull(SteeringArgs.keyFor(null))
        assertTrue(SteeringArgs.keyFor("""{"type":"object","properties":{"message":{"type":"string"}}}""") == "message")
    }
}
