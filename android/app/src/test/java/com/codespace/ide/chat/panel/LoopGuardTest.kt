package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LOOP HONESTY (2026-12-05).
 *
 * Three states the loop could not previously tell apart, plus the turn-scoped repeat ledger. Every
 * case here is pure: no device, no network, no shell.
 *
 * Sources for the shapes under test:
 *  - Hermes agent/empty_response_guard.py: only an EMPTY completion is classified, content is
 *    never second-guessed, and the guard fails open.
 *  - OpenCode packages/core/src/session/runner/llm.ts:277 + max-steps.ts: at the ceiling the run
 *    spends one answer-only round instead of ending with nothing.
 *  - Cline sdk/packages/agents/src/agent-runtime.ts:2410: a completing signal is honoured only when
 *    its own result is not an error.
 *  - Hermes community plugin repeat-pause.yaml: notice first, hold later, never hold after an
 *    observed error. Hermes core has no tool-call repeat guard, so the tiers here are VN Code's own.
 */
class LoopGuardTest {

    private val done = """<tool>{"name":"task_complete","arguments":{}}</tool>"""
    private val read = """<tool>{"name":"read_file","arguments":{"path":"src/App.kt"}}</tool>"""
    private val readOther = """<tool>{"name":"read_file","arguments":{"path":"src/Main.kt"}}</tool>"""

    // ── empty response ────────────────────────────────────────────────

    @Test
    fun anEmptyReplyIsNotAnAnswer() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "", 1)
        assertTrue("an empty reply must not pass as an answer", d is ToolDecision.Empty)
    }

    @Test
    fun aWhitespaceOnlyReplyIsNotAnAnswer() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "   \n\t ", 1)
        assertTrue(d is ToolDecision.Empty)
    }

    @Test
    fun aShortAnswerIsStillAnAnswer() {
        // The guard classifies SILENCE, never brevity. "Done." is a real answer.
        val d = AgentToolWire.decide(ChatMode.AGENT, "Done.", 1)
        assertTrue(d is ToolDecision.Answer)
        assertEquals("Done.", (d as ToolDecision.Answer).text)
    }

    @Test
    fun aBareCompletionDeclarationIsAnAnswerNotSilence() {
        val d = AgentToolWire.decide(ChatMode.AGENT, done, 1)
        assertTrue("declaring done is content, not an empty reply", d is ToolDecision.Answer)
    }

    @Test
    fun emptyIsNeverReturnedInAskModeForRealText() {
        val d = AgentToolWire.decide(ChatMode.ASK, "Here is the explanation.", 1)
        assertTrue(d is ToolDecision.Answer)
    }

    // ── completion over a failure ─────────────────────────────────────

    @Test
    fun completionIsRefusedWhenTheLastToolFailed() {
        val d = AgentToolWire.decide(ChatMode.AGENT, done, 2, lastToolFailed = true)
        assertTrue("a done over a failed step must not end the turn", d is ToolDecision.Incomplete)
    }

    @Test
    fun completionIsHonouredWhenTheLastToolWorked() {
        val d = AgentToolWire.decide(ChatMode.AGENT, done, 2, lastToolFailed = false)
        assertTrue(d is ToolDecision.Answer)
    }

    @Test
    fun aCompletionBesideRealCallsDoesNotStopTheCalls() {
        // The declaration is removed, the real call still runs.
        val reply = read + " " + done
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 1, lastToolFailed = true)
        assertTrue("a real call must still run even beside a rejected declaration", d is ToolDecision.Run)
        assertEquals(1, (d as ToolDecision.Run).calls.size)
        assertEquals("read_file", d.calls[0].name)
    }

    // ── step ceiling ──────────────────────────────────────────────────

    @Test
    fun theCeilingAsksForAWrapUpInsteadOfRefusing() {
        val d = AgentToolWire.decide(ChatMode.AGENT, read, AgentToolWire.MAX_ROUNDS)
        assertTrue("the ceiling must ask for an answer, not throw the turn away", d is ToolDecision.WrapUp)
        assertTrue((d as ToolDecision.WrapUp).note.contains(AgentToolWire.MAX_ROUNDS.toString()))
    }

    @Test
    fun belowTheCeilingTheCallStillRuns() {
        val d = AgentToolWire.decide(ChatMode.AGENT, read, AgentToolWire.MAX_ROUNDS - 1)
        assertTrue(d is ToolDecision.Run)
    }

    @Test
    fun aReplyWithNoCallAtTheCeilingIsAnAnswerNotAWrapUp() {
        // The wrap-up exists for pending work. A plain answer at the ceiling is already the
        // answer, and spending another request on it would be waste.
        val d = AgentToolWire.decide(ChatMode.AGENT, "Here is where the work stands.", AgentToolWire.MAX_ROUNDS)
        assertTrue(d is ToolDecision.Answer)
    }

    @Test
    fun theCeilingAppliesToAskTooBecauseAskReadsFiles() {
        // modeRunsTools is true for every mode (Ask runs its read-only set), so a long read-only
        // hunt reaches the same ceiling and deserves the same answer instead of silence.
        val d = AgentToolWire.decide(ChatMode.ASK, read, AgentToolWire.MAX_ROUNDS)
        assertTrue(d is ToolDecision.WrapUp)
    }

    // ── turn-scoped repeat ledger ─────────────────────────────────────

    @Test
    fun theFirstCallIsAlwaysAllowed() {
        TurnCallLedger.reset()
        val v = TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        assertNull(v.blocked)
        assertNull(v.note)
    }

    @Test
    fun theSecondIdenticalCallIsNoted() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        val v = TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        assertNull("the first repeat is a word, not a wall", v.blocked)
        assertNotNull("the model must be told it already has this result", v.note)
    }

    @Test
    fun theThirdIdenticalCallIsHeld() {
        TurnCallLedger.reset()
        repeat(2) { TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""") }
        val v = TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        assertNotNull("the second repeat is refused", v.blocked)
        assertTrue(v.blocked!!.startsWith("NOT RUN"))
    }

    @Test
    fun aDifferentCallBreaksTheStreak() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        TurnCallLedger.judge("read_file", """{"path":"src/Main.kt"}""")
        val v = TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        assertNull("editing between two identical reads is legitimate work", v.blocked)
        assertNull(v.note)
    }

    @Test
    fun reindentedArgumentsAreTheSameCall() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        val v = TurnCallLedger.judge("read_file", """{ "path" : "src/App.kt" }""")
        assertNotNull("whitespace must not disguise a repeat", v.note)
    }

    @Test
    fun aRetryAfterAFailureIsNeverHeld() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("run_command", """{"command":"npm test"}""")
        TurnCallLedger.recordOutcome("run_command", "command not found: npm")
        TurnCallLedger.judge("run_command", """{"command":"npm test"}""")
        TurnCallLedger.recordOutcome("run_command", "command not found: npm")
        val v = TurnCallLedger.judge("run_command", """{"command":"npm test"}""")
        assertNull("recovering from an error must never be blocked", v.blocked)
        assertNull(v.note)
    }

    @Test
    fun aSuccessfulRunArmsTheGuard() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("run_command", """{"command":"ls"}""")
        TurnCallLedger.recordOutcome("run_command", "app\nbuild\n")
        TurnCallLedger.judge("run_command", """{"command":"ls"}""")
        TurnCallLedger.recordOutcome("run_command", "app\nbuild\n")
        val v = TurnCallLedger.judge("run_command", """{"command":"ls"}""")
        assertNotNull(v.blocked)
    }

    @Test
    fun pollsNeitherAdvanceNorBreakTheStreak() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("job_status", """{"id":"1"}""")
        TurnCallLedger.judge("job_status", """{"id":"1"}""")
        val v = TurnCallLedger.judge("job_status", """{"id":"1"}""")
        assertNull("waiting on a build is not a loop", v.blocked)
        assertNull(v.note)
        assertEquals(0, TurnCallLedger.streak())
    }

    @Test
    fun aNewTurnStartsClean() {
        TurnCallLedger.reset()
        repeat(2) { TurnCallLedger.judge("read_file", """{"path":"a"}""") }
        TurnCallLedger.reset()
        val v = TurnCallLedger.judge("read_file", """{"path":"a"}""")
        assertNull(v.blocked)
        assertNull(v.note)
        assertEquals(1, TurnCallLedger.streak())
    }

    @Test
    fun theNoteNeverPretendsTheCallRan() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("read_file", """{"path":"a"}""")
        val v = TurnCallLedger.judge("read_file", """{"path":"a"}""")
        assertFalse("the note accompanies the real result, it does not replace it", v.note!!.contains("NOT RUN"))
    }

    @Test
    fun readAndWriteOfTheSamePathAreDifferentCalls() {
        TurnCallLedger.reset()
        TurnCallLedger.judge("read_file", """{"path":"a"}""")
        val v = TurnCallLedger.judge("write_file", """{"path":"a","content":"x"}""")
        assertNull(v.blocked)
        assertNull(v.note)
    }

    @Test
    fun theOtherReadToolPathStillWorks() {
        // Guards against a key that collapses different arguments (the bug WriteCallIdentity would
        // have caused here: it returns null for read-only tools).
        TurnCallLedger.reset()
        TurnCallLedger.judge("read_file", """{"path":"src/App.kt"}""")
        val v = TurnCallLedger.judge("read_file", """{"path":"src/Main.kt"}""")
        assertNull(v.note)
        assertNull(v.blocked)
        assertEquals(1, TurnCallLedger.streak())
    }
}
