package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24 (owner: "implement the remaining 12"). Codex's hooks are not only shell commands: a
 * target can be an MCP tool call or an environment change. A target that cannot run is dropped, never
 * turned into a hook that silently does nothing.
 */
class HookTargetsTest {

    private val json = """
        {"hooks":[
          {"event":"PreToolUse","command":"echo hi"},
          {"event":"PostToolUse","type":"mcp","server":"git","tool":"status"},
          {"event":"PostToolUse","type":"environment","env":{"PATH_EXTRA":"/opt/x/bin"}},
          {"event":"PostToolUse","type":"mcp","server":"git"},
          {"event":"PostToolUse","type":"environment","env":{}},
          {"event":"PostToolUse","type":"mcp","server":"git","tool":"status","timeout_ms":900000}
        ]}
    """.trimIndent()

    @Test
    fun theThreeTargetsParseAndUnusableOnesAreDropped() {
        val hooks = Hooks.parse(json)
        assertEquals("a bare mcp row and an empty env row are not hooks", 4, hooks.size)
        assertEquals(Hooks.TYPE_COMMAND, hooks[0].type)
        assertEquals(Hooks.TYPE_MCP, hooks[1].type)
        assertEquals("git", hooks[1].server)
        assertEquals("status", hooks[1].tool)
        assertEquals(Hooks.TYPE_ENVIRONMENT, hooks[2].type)
        assertEquals("/opt/x/bin", hooks[2].env["PATH_EXTRA"])
    }

    @Test
    fun aHooksTimeoutIsClampedToTheCeiling() {
        val last = Hooks.parse(json).last()
        assertEquals(Hooks.MAX_TIMEOUT_MS, last.timeoutMs)
    }

    @Test
    fun anEnvironmentTargetIsNotRunAsAShellCommand() {
        val env = Hooks.parse(json).first { it.type == Hooks.TYPE_ENVIRONMENT }
        assertTrue("an environment hook has no command to run", env.command.isEmpty())
    }

    @Test
    fun theEnvironmentOverlayIsReadableAndClearable() {
        HookEnv.clear()
        HookEnv.put("PATH_EXTRA", "/opt/x/bin")
        assertEquals("/opt/x/bin", HookEnv.get("PATH_EXTRA"))
        assertEquals(1, HookEnv.size())
        assertEquals("/opt/x/bin", HookEnv.snapshot()["PATH_EXTRA"])
        HookEnv.clear()
        assertEquals(0, HookEnv.size())
    }

    @Test
    fun anMcpTargetWithoutAContextFailsHonestly() {
        Hooks.appContextForHooks = null
        val hook = Hooks.Hook(
            event = Hooks.POST_TOOL, matcher = "", command = "", timeoutMs = 1_000L,
            type = Hooks.TYPE_MCP, server = "git", tool = "status",
        )
        val out = Hooks.fireForTest(hook, "{}")
        assertTrue(out.startsWith("HOOK_FAILED:"))
        assertTrue(out.contains("no context"))
    }
}
