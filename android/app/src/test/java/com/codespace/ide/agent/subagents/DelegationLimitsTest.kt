package com.codespace.ide.agent.subagents

import com.codespace.ide.agent.ManagedPolicy
import com.codespace.ide.chat.panel.ToolCategory
import com.codespace.ide.chat.panel.ToolMeta
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * G37 (2026-12-21). Owner: "please tell me if I'm right ... correct me if I'm wrong", then
 * "Ok continue".
 *
 * Codex makes every delegation limit a SETTING: `[agents] max_depth`
 * (config_toml.rs:839 -> core/src/config/mod.rs:4470, `unwrap_or(DEFAULT_AGENT_MAX_DEPTH)`),
 * `max_concurrent_threads_per_session` with alias `max_threads` (config_toml.rs:835, default
 * DEFAULT_AGENT_MAX_THREADS = Some(6)), and it rejects a count below 1 outright (mod.rs:4464).
 * Ours were four constants, which is a limit of our own making. These cases pin that the policy now
 * decides, that an empty policy changes nothing, and that a negative depth means no cap at all.
 */
class DelegationLimitsTest {

    @Before fun reset() = ManagedPolicy.resetForTest()

    @After fun clean() = ManagedPolicy.resetForTest()

    private val meta = mapOf("read_file" to ToolMeta(ToolCategory.FILES))
    private val permitted: Set<String> = meta.keys
    private fun lookup(name: String): ToolMeta? = meta[name]

    private fun board() = DelegationScheduler.Board(allowedTools = permitted)

    /** A board with one RUNNING task, so childBoard has something to delegate from. */
    private fun running(): DelegationScheduler.Board {
        val enqueued = DelegationScheduler.enqueue(
            board(),
            listOf(DelegationScheduler.Request("researcher", "read it", reads = setOf("a.kt"))),
            permitted, ::lookup,
        )
        return DelegationScheduler.start(enqueued.board, enqueued.queued.first().id, 1L)
    }

    private fun childOf(b: DelegationScheduler.Board) =
        DelegationScheduler.childBoard(b, b.tasks.first().id, b.tasks.first().tools)

    @Test
    fun anEmptyPolicyKeepsThisAppsOwnDefaults() {
        assertEquals(DelegationScheduler.MAX_DEPTH, DelegationScheduler.maxDepth())
        assertEquals(DelegationScheduler.MAX_AGENTS, DelegationScheduler.maxAgents())
        assertEquals(DelegationScheduler.MAX_TASKS, DelegationScheduler.maxTasks())
        assertEquals(DelegationScheduler.MAX_CONCURRENT, DelegationScheduler.maxConcurrent())
        assertEquals(DelegationScheduler.MAX_AGENTS, DelegationScheduler.Budget().agentsLeft)
    }

    @Test
    fun thePolicyRaisesAndLowersTheDepthInForce() {
        ManagedPolicy.primeForTest(
            ManagedPolicy.Policy(agents = ManagedPolicy.AgentLimits(maxDepth = 0)),
        )
        assertEquals(0, DelegationScheduler.maxDepth())
        val refused = childOf(running())
        assertTrue("a policy of 0 must refuse the first child", refused is DelegationScheduler.Child.Refused)
        assertTrue((refused as DelegationScheduler.Child.Refused).reason.contains("0 levels deep"))
    }

    @Test
    fun aNegativeDepthMeansNoCapAtAll() {
        ManagedPolicy.primeForTest(
            ManagedPolicy.Policy(agents = ManagedPolicy.AgentLimits(maxDepth = -1)),
        )
        val deep = running().let { it.copy(budget = it.budget.copy(depth = 50)) }
        assertTrue(
            "a negative setting is the owner saying there is no cap",
            childOf(deep) is DelegationScheduler.Child.Ok,
        )
    }

    @Test
    fun theBudgetDefaultsComeFromThePolicy() {
        ManagedPolicy.primeForTest(
            ManagedPolicy.Policy(
                agents = ManagedPolicy.AgentLimits(maxAgents = 2, maxTasks = 4, maxConcurrent = 1),
            ),
        )
        val budget = DelegationScheduler.Budget()
        assertEquals(2, budget.agentsLeft)
        assertEquals(4, budget.tasksLeft)
        assertEquals(1, budget.maxConcurrent)
        // The cap is in force for real work, not just for the number on the budget.
        val enqueued = DelegationScheduler.enqueue(
            board(),
            (1..4).map { DelegationScheduler.Request("researcher", "read " + it, reads = setOf("f$it.kt")) },
            permitted, ::lookup,
        )
        assertEquals(1, DelegationScheduler.wave(enqueued.board).size)
    }

    @Test
    fun codexKeyNamesAreUnderstoodIncludingTheThreadAlias() {
        val parsed = ManagedPolicy.parse(
            """{"agents":{"max_depth":4,"max_threads":9}}""",
        )
        assertEquals(4, parsed.agents.maxDepth)
        assertEquals("max_threads is Codex's alias for the concurrency cap", 9, parsed.agents.maxConcurrent)
        val long = ManagedPolicy.parse(
            """{"agents":{"max_concurrent_threads_per_session":2}}""",
        )
        assertEquals(2, long.agents.maxConcurrent)
    }

    @Test
    fun aCountBelowOneIsIgnoredRatherThanApplied() {
        // Codex errors on max_concurrent_threads_per_session = 0 (config/mod.rs:4464). Here an
        // unusable value falls back to the default, which is what an absent value does too.
        val parsed = ManagedPolicy.parse("""{"agents":{"max_concurrent":0,"max_agents":-3}}""")
        assertEquals(null, parsed.agents.maxConcurrent)
        assertEquals(null, parsed.agents.maxAgents)
        assertEquals(DelegationScheduler.MAX_CONCURRENT, DelegationScheduler.maxConcurrent())
    }

    @Test
    fun theApprovalSectionsStillParseBesideTheAgentsSection() {
        // The same file carries the approval policy (G22). A new section must not disturb it.
        val parsed = ManagedPolicy.parse(
            """{"locked":true,"defaultApprovalMode":"review","agents":{"max_depth":3},
               "connectors":{"slack":{"approvalMode":"auto"}}}""",
        )
        assertTrue(parsed.locked)
        assertEquals(3, parsed.agents.maxDepth)
        assertEquals(com.codespace.ide.agent.McpApproval.AUTO, parsed.connectors["slack"])
    }
}
