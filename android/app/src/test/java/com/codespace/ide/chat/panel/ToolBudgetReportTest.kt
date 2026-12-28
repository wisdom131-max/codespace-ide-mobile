package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "check if my tool loading core is filled up to the extent more tools can't be
 * loaded because of the cap"). The load budget is measured in definition characters
 * (ToolLoadout.MAX_LOADOUT_CHARS), so this prints what every mode actually costs and fails if the
 * whole catalogue cannot fit: a cap the catalogue cannot fit is a cap that silently refuses tools.
 */
class ToolBudgetReportTest {

    private fun cost(spec: ToolSpec): Int =
        spec.name.length + spec.description.length + spec.schema.length

    @Test
    fun theWholeCatalogueFitsTheLoadBudget() {
        for (mode in ChatMode.values()) {
            val specs = ToolRegistry.exposed(mode)
            val total = specs.sumOf { cost(it) }
            println("BUDGET mode=$mode tools=${specs.size} chars=$total cap=${ToolLoadout.MAX_LOADOUT_CHARS}")
        }
        val agent = ToolRegistry.exposed(ChatMode.AGENT)
        val total = agent.sumOf { cost(it) }
        assertTrue(
            "the full Agent catalogue ($total chars) must fit the load budget",
            total <= ToolLoadout.MAX_LOADOUT_CHARS,
        )
    }
}
