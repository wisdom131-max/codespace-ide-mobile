package com.codespace.ide.agent

import com.codespace.ide.agent.subagents.DelegationControl
import com.codespace.ide.agent.subagents.DelegationScheduler
import com.codespace.ide.agent.subagents.DelegationScheduler.State
import com.codespace.ide.agent.subagents.DelegationScheduler.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G42 (2026-12-21, owner: "Cover the 4 gaps fully"). Codex's send_input, close_agent and
 * resume_agent, as rules over a board.
 */
class DelegationControlTest {

    private fun task(
        id: String,
        title: String,
        state: State,
        parentId: String? = null,
        input: String = "",
    ) = Task(
        id = id,
        roleId = "builder",
        title = title,
        planStepId = null,
        reads = emptySet(),
        writes = emptySet(),
        dedupeKey = id,
        tools = setOf("read_file"),
        state = state,
        parentId = parentId,
        tool = "read_file",
        args = "{}",
        input = input,
    )

    private fun board(vararg tasks: Task) = DelegationScheduler.Board(tasks = tasks.toList())

    @Test
    fun `send_input reaches a queued step and says when it applies`() {
        val r = DelegationControl.sendInput(board(task("t1", "Read the build", State.QUEUED)), "t1", "only src/main", 5L)
        assertTrue(r is DelegationControl.Result.Ok)
        r as DelegationControl.Result.Ok
        assertEquals("only src/main", r.board.task("t1")!!.input)
        assertTrue(r.message.contains("applied when that step starts"))
    }

    @Test
    fun `send_input on a running step is honest that it lands on a resume`() {
        val r = DelegationControl.sendInput(board(task("t1", "Build", State.RUNNING)), "t1", "use debug", 5L) as
            DelegationControl.Result.Ok
        assertTrue(r.message.contains("already running"))
    }

    @Test
    fun `send_input is refused once the agent has finished`() {
        val r = DelegationControl.sendInput(board(task("t1", "Build", State.COMPLETED)), "t1", "hi", 5L)
        assertTrue(r is DelegationControl.Result.Refused)
        assertTrue((r as DelegationControl.Result.Refused).reason.contains("already completed"))
    }

    @Test
    fun `send_input with no message is refused rather than silently ignored`() {
        val r = DelegationControl.sendInput(board(task("t1", "Build", State.QUEUED)), "t1", "   ", 5L)
        assertTrue(r is DelegationControl.Result.Refused)
    }

    @Test
    fun `a step is found by id, by exact title and by a unique prefix`() {
        val b = board(task("t1", "Read the build log", State.QUEUED), task("t2", "Write the fix", State.QUEUED))
        assertEquals("t1", DelegationControl.find(b, "t1")!!.id)
        assertEquals("t2", DelegationControl.find(b, "write the fix")!!.id)
        assertEquals("t1", DelegationControl.find(b, "Read the")!!.id)
    }

    @Test
    fun `an ambiguous prefix finds nothing instead of guessing`() {
        val b = board(task("t1", "Read one", State.QUEUED), task("t2", "Read two", State.QUEUED))
        assertEquals(null, DelegationControl.find(b, "Read"))
    }

    @Test
    fun `close_agent cancels the step and the work it started`() {
        val b = board(
            task("t1", "Build", State.RUNNING),
            task("t2", "Child", State.QUEUED, parentId = "t1"),
            task("t3", "Other", State.QUEUED),
        )
        val r = DelegationControl.closeAgent(b, "t1", 9L) as DelegationControl.Result.Ok
        assertEquals(State.CANCELLED, r.board.task("t1")!!.state)
        assertEquals(State.CANCELLED, r.board.task("t2")!!.state)
        assertEquals("the other step is untouched", State.QUEUED, r.board.task("t3")!!.state)
        assertTrue(r.message.contains("A step already running finishes"))
    }

    @Test
    fun `close_agent refuses a step that already ended`() {
        val r = DelegationControl.closeAgent(board(task("t1", "Build", State.COMPLETED)), "t1", 9L)
        assertTrue((r as DelegationControl.Result.Refused).reason.contains("already completed"))
    }

    @Test
    fun `resume_agent puts a failed step back in the queue`() {
        val b = board(task("t1", "Build", State.FAILED))
        val r = DelegationControl.resumeAgent(b, "t1", 11L) as DelegationControl.Result.Ok
        assertEquals(State.QUEUED, r.board.task("t1")!!.state)
        assertEquals(null, r.board.task("t1")!!.startedAt)
        assertEquals("Resumed by the owner", r.board.task("t1")!!.note)
    }

    @Test
    fun `resume_agent refuses completed, running and blocked steps`() {
        assertTrue(DelegationControl.resumeAgent(board(task("t1", "A", State.COMPLETED)), "t1", 1L) is
            DelegationControl.Result.Refused)
        assertTrue(DelegationControl.resumeAgent(board(task("t1", "A", State.RUNNING)), "t1", 1L) is
            DelegationControl.Result.Refused)
        assertTrue(DelegationControl.resumeAgent(board(task("t1", "A", State.BLOCKED)), "t1", 1L) is
            DelegationControl.Result.Refused)
    }

    @Test
    fun `an unknown step is refused with the ones that do exist`() {
        val r = DelegationControl.closeAgent(board(task("t1", "Build", State.QUEUED)), "nope", 1L)
        val reason = (r as DelegationControl.Result.Refused).reason
        assertTrue(reason.contains("no delegated step"))
        assertTrue(reason.contains("t1"))
    }
}
