package com.codespace.ide.agent.subagents

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** G25: the read-only view of delegated work, and that it never claims work that is not running. */
class DelegationStateTest {

    @After fun clean() {
        DelegationState.clear()
    }

    private fun task(
        title: String,
        state: DelegationScheduler.State,
        role: String = "",
        tool: String = "",
        writes: Boolean = false,
    ) = DelegationScheduler.Task(
        id = title,
        roleId = role,
        title = title,
        planStepId = null,
        reads = emptySet(),
        writes = if (writes) setOf(title) else emptySet(),
        dedupeKey = title,
        tools = if (tool.isBlank()) emptySet() else setOf(tool),
        state = state,
        tool = tool,
    )

    @Test fun nothingDelegatedIsSaidPlainly() {
        assertTrue(DelegationState.render().contains("No delegated work"))
    }

    @Test fun theBoardIsRenderedWithStatesRolesAndTools() {
        val board = DelegationScheduler.Board(
            tasks = listOf(
                task("read the logs", DelegationScheduler.State.RUNNING, role = "scout", tool = "read_file"),
                task("apply the fix", DelegationScheduler.State.QUEUED, role = "builder", tool = "write_file", writes = true),
            ),
        )
        DelegationState.publish(board, now = 1_000L)
        val text = DelegationState.render(now = 4_000L)
        assertTrue(text.contains("2 task(s)"))
        assertTrue(text.contains("3s elapsed"))
        assertTrue(text.contains("read the logs [running]"))
        assertTrue(text.contains("apply the fix [queued]"))
        assertTrue(text.contains("role: scout"))
        assertTrue(text.contains("tool: write_file"))
        assertTrue(text.contains("(writes)"))
    }

    @Test fun clearingMeansTheNextTaskIsNotToldAboutOldWork() {
        DelegationState.publish(DelegationScheduler.Board(tasks = listOf(task("a", DelegationScheduler.State.RUNNING))), now = 1L)
        DelegationState.clear()
        assertTrue(DelegationState.render().contains("No delegated work"))
    }
}
