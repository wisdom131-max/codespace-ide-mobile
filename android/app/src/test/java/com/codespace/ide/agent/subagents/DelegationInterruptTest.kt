package com.codespace.ide.agent.subagents

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G27 (2026-12-21): interrupting ONE delegated step, the way Codex's interrupt_agent does.
 *
 * The rules this pins, and why they are the rules:
 *  - a queued step never starts once it is interrupted;
 *  - a step already running finishes, because killing a write half-way is worse than finishing it;
 *  - the batch keeps its other steps, which is the whole reason a per-task interrupt exists beside
 *    the all-or-nothing stop.
 */
class DelegationInterruptTest {

    private fun task(id: String, state: DelegationScheduler.State) = DelegationScheduler.Task(
        id = id,
        roleId = "scout",
        title = id,
        planStepId = null,
        reads = emptySet(),
        writes = emptySet(),
        dedupeKey = id,
        tools = emptySet(),
        state = state,
    )

    @After fun cleanUp() {
        DelegationInterrupt.clear()
    }

    @Test
    fun anInterruptedQueuedStepIsCancelledAndItsSiblingsAreNot() {
        val board = DelegationScheduler.Board(tasks = listOf(task("a", DelegationScheduler.State.QUEUED), task("b", DelegationScheduler.State.QUEUED)))
        DelegationInterrupt.request("a", "the owner interrupted it")
        val after = DelegationScheduler.cancelOne(board, "a", "a: the owner interrupted it", 1_000L)
        assertEquals(DelegationScheduler.State.CANCELLED, after.tasks.first { it.id == "a" }.state)
        assertEquals(DelegationScheduler.State.QUEUED, after.tasks.first { it.id == "b" }.state)
        // The batch itself is NOT marked cancelled: that is what stop_subagents does.
        assertFalse(after.cancelled)
    }

    @Test
    fun anAlreadyFinishedStepIsLeftAsItEnded() {
        val board = DelegationScheduler.Board(tasks = listOf(task("a", DelegationScheduler.State.COMPLETED)))
        val after = DelegationScheduler.cancelOne(board, "a", "too late", 1_000L)
        assertEquals(DelegationScheduler.State.COMPLETED, after.tasks.first { it.id == "a" }.state)
    }

    @Test
    fun theInterruptCarriesTheReasonAndIsVisible() {
        DelegationInterrupt.request("a", "wrong file")
        assertTrue(DelegationInterrupt.isInterrupted("a"))
        assertEquals("wrong file", DelegationInterrupt.reasonFor("a"))
        assertFalse(DelegationInterrupt.isInterrupted("b"))
        assertEquals(listOf("a"), DelegationInterrupt.ids())
    }

    @Test
    fun aNewBatchStartsWithNoStaleInterrupts() {
        DelegationInterrupt.request("a")
        DelegationInterrupt.clear()
        assertFalse(DelegationInterrupt.isInterrupted("a"))
    }
}
