package com.codespace.ide.agent

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-31 (cluster D): the two rules that keep a blocked turn honest, ported from the products'
 * own plan tools and read at line level.
 *
 * Claude Code 2.1.100, cli.pretty.js:308108 "in_progress: Currently working on (limit to ONE task at
 * a time)" and :308124 "If you encounter errors, blockers, or cannot finish, keep the task as
 * in_progress". Codex's update_plan (core/src/tools/handlers/plan.rs, plan_tool.rs) carries the same
 * three statuses and no such rule.
 */
class PlanBlockerRuleTest {

    @Test
    fun theBlockTellsTheModelToKeepABlockedStepInProgressAndSaySo() {
        // The rule text is the contract; it is injected every turn through PlanContext.engineBlock().
        val src = java.io.File("src/main/java/com/codespace/ide/agent/PlanContext.kt").readText()
        assertTrue("one step at a time", src.contains("At most one step is in_progress at a time"))
        assertTrue("a blocked step stays in_progress", src.contains("keep that step"))
        assertTrue("and the reason is spoken", src.contains("say in your reply what blocked it"))
        assertTrue("a silent in_progress ending is forbidden", src.contains("Never end a"))
    }
}
