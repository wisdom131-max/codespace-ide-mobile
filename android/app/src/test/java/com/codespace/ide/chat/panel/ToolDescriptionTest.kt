package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-07 (VS Code prompt stack, read at 133ed4ce): two things this pins.
 *
 * First, the when-to-use opener. VS Code's tool descriptions begin with what the tool is FOR and
 * what it replaces ("USE THIS INSTEAD OF RUNNING INDIVIDUAL COMMANDS..."), which is the sentence
 * this app's descriptions were missing.
 *
 * Second, a defect this pass found: `read_file` has honoured `offset` since the three-part sample
 * shipped and its own output tells the model to "ask for a specific offset", but the schema never
 * declared the parameter, so the paging it described could not be requested at all.
 */
class ToolDescriptionTest {

    private fun spec(name: String) = ToolRegistry.ALL.first { it.name == name }

    @Test
    fun theHighTrafficToolsOpenWithWhenToUse() {
        for (name in listOf("read_file", "write_file", "run_command")) {
            assertTrue(name + " must open with when-to-use",
                spec(name).description.startsWith("USE THIS"))
        }
    }

    @Test
    fun readFileDeclaresTheOffsetItHonours() {
        val schema = spec("read_file").schema
        assertTrue("offset must be declared, not just honoured", schema.contains("\"offset\""))
        assertTrue("and it must say where the number comes from",
            schema.contains("truncation line"))
    }

    @Test
    fun theReadRuleMatchesWhatReadFileCanDo() {
        // The rule used to say "2000 lines", which no tool in this app accepts.
        val ask = ChatModePrompts.instruction(ChatMode.ASK)
        assertTrue(ask.contains("ask again with the offset"))
        assertTrue("no line-count budget may be claimed", !ask.contains("2000 lines"))
    }

    @Test
    fun delegateStatesTheThreeLimitsItEnforces() {
        // 2026-12-07: the executor refused on all three and told nobody until it refused.
        val text = spec("delegate").description
        assertTrue("tool must be in this mode's set", text.contains("outside this mode is refused"))
        assertTrue("no nested plan", text.contains("may not start its own plan"))
        assertTrue("writes still need approval", text.contains("needs the owner's approval"))
    }

    @Test
    fun delegateDoesNotClaimAnIterationBudget() {
        // This app's children run declared steps, not a loop, so a remaining-turns figure would be
        // an invented capability. VS Code can state one because its children loop.
        val text = spec("delegate").description
        assertTrue("no invented turn budget", !text.contains("turns") && !text.contains("iterations"))
    }
}
