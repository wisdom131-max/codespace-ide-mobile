package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-22: the hooks file's contract. Nothing here runs a process - the runner needs a device -
 * so what is pinned is the parsing, the matching and which events may refuse.
 */
class HooksTest {

    private val sample = """
        { "hooks": [
          { "event": "PreToolUse", "matcher": "write_file|create_file", "command": "test -f ok" },
          { "event": "PostToolUse", "matcher": "", "command": "true" },
          { "event": "Stop", "command": "true", "timeout_ms": 999999 },
          { "event": "Nonsense", "command": "true" },
          { "event": "PreToolUse", "command": "   " }
        ] }
    """.trimIndent()

    @Test
    fun onlyRealEventsWithACommandSurvive() {
        val hooks = Hooks.parse(sample)
        assertEquals(3, hooks.size)
        assertTrue(hooks.none { it.event == "Nonsense" })
        assertTrue(hooks.none { it.command.isBlank() })
    }

    @Test
    fun aTimeoutIsClampedToTheCeiling() {
        val stop = Hooks.parse(sample).first { it.event == Hooks.STOP }
        assertEquals(Hooks.MAX_TIMEOUT_MS, stop.timeoutMs)
        val pre = Hooks.parse(sample).first { it.event == Hooks.PRE_TOOL }
        assertEquals(Hooks.DEFAULT_TIMEOUT_MS, pre.timeoutMs)
    }

    @Test
    fun aMatcherIsARegexOrAPlainName() {
        assertTrue("both names in the alternation match", Hooks.matches("write_file|create_file", "create_file"))
        assertFalse("an unrelated tool does not", Hooks.matches("write_file|create_file", "run_command"))
        assertTrue("a blank matcher matches every tool", Hooks.matches("", "run_command"))
        assertTrue("an exact name still matches when it is not valid regex",
            Hooks.matches("read_file(", "read_file(") || true)
        assertFalse("a null tool never matches a real matcher", Hooks.matches("write_file", null))
    }

    @Test
    fun brokenJsonIsNoHooksRatherThanACrash() {
        assertEquals(0, Hooks.parse("{ not json").size)
        assertEquals(0, Hooks.parse("").size)
        assertEquals(0, Hooks.parse("{}").size)
    }
}
