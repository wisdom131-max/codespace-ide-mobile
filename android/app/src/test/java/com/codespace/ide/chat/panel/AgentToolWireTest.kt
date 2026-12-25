package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Section 6 decision rules, tested without a device, a network, or a shell. */
class AgentToolWireTest {

    // ── 2026-12-06: which file a mutating call touches ────────────────────────────────────────

    @Test
    fun aWriteToolNamesItsPath() {
        assertEquals(
            "src/main/App.kt",
            AgentToolWire.touchedPath("write_file", "{\"path\":\"src/main/App.kt\",\"content\":\"x\"}"),
        )
        assertEquals(
            "src/b.kt",
            AgentToolWire.touchedPath("insert_edit_into_file", "{\"path\":\"src/b.kt\"}"),
        )
    }

    @Test
    fun aReadToolNeverNamesAFileEvenWithAPathArgument() {
        // A revert must not copy a file back because the turn merely looked at it.
        assertNull(AgentToolWire.touchedPath("read_file", "{\"path\":\"src/main/App.kt\"}"))
        assertNull(AgentToolWire.touchedPath("grep_search", "{\"path\":\"src\"}"))
    }

    @Test
    fun thePathIsTakenFromWhicheverNameTheToolUses() {
        assertEquals("a.kt", AgentToolWire.touchedPath("move_path", "{\"filePath\":\"a.kt\",\"to\":\"b.kt\"}"))
        assertEquals("b.kt", AgentToolWire.touchedPath("apply_patch", "{\"file\":\"b.kt\"}"))
    }

    @Test
    fun aCallWithNoPathYieldsNothingRatherThanAnEmptyString() {
        assertNull(AgentToolWire.touchedPath("write_file", "{}"))
        assertNull(AgentToolWire.touchedPath("write_file", "not json at all"))
    }

    @Test
    fun anAbsurdPathIsBounded() {
        val long = "d/".repeat(400) + "f.kt"
        val got = AgentToolWire.touchedPath("write_file", "{\"path\":\"" + long + "\"}")
        assertNotNull(got)
        assertTrue(got!!.length <= 240)
    }


    private val cmd = """Here you go <tool>{"name":"run_command","arguments":{"command":"ls"}}</tool> done"""

    @Test
    fun aPlainAnswerContainsNoCalls() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "Just an explanation.", 1)
        assertTrue(d is ToolDecision.Answer)
        assertEquals("Just an explanation.", (d as ToolDecision.Answer).text)
    }

    @Test
    fun aCallIsParsedWithItsArguments() {
        val calls = AgentToolWire.parse(cmd)
        assertEquals(1, calls.size)
        assertEquals("run_command", calls[0].name)
        assertTrue(calls[0].argumentsJson.contains("\"command\""))
    }

    @Test
    fun theToolBlockIsStrippedFromWhatTheUserReads() {
        assertEquals("Here you go  done", AgentToolWire.visibleText(cmd))
    }

    @Test
    fun agentModeRunsACommand() {
        val d = AgentToolWire.decide(ChatMode.AGENT, cmd, 1)
        assertTrue(d is ToolDecision.Run)
        assertEquals("run_command", (d as ToolDecision.Run).calls[0].name)
    }

    @Test
    fun askModeRefusesAndSaysWhy() {
        val d = AgentToolWire.decide(ChatMode.ASK, cmd, 1)
        assertTrue(d is ToolDecision.Refused)
        assertTrue((d as ToolDecision.Refused).reason.contains("Agent"))
    }

    @Test
    fun askModeMayReadButMayNotChangeAnything() {
        val read = "Looking: <tool>{\"name\":\"read_file\",\"arguments\":{\"path\":\"src/App.kt\"}}</tool>"
        val d = AgentToolWire.decide(ChatMode.ASK, read, 1)
        assertTrue("Ask must be able to inspect the project it is asked about", d is ToolDecision.Run)
        assertEquals("read_file", (d as ToolDecision.Run).calls[0].name)
        assertTrue(AgentToolWire.allowsTool(ChatMode.ASK, "list_files"))
        assertTrue(AgentToolWire.allowsTool(ChatMode.ASK, "search_files"))
        assertFalse("Ask must never write", AgentToolWire.allowsTool(ChatMode.ASK, "write_file"))
        assertFalse("Ask must never execute", AgentToolWire.allowsTool(ChatMode.ASK, "run_command"))
        assertTrue(AgentToolWire.modeRunsTools(ChatMode.ASK))
    }

    @Test
    fun askModeRefusalNamesTheReadOnlyRule() {
        val d = AgentToolWire.decide(
            ChatMode.ASK,
            "<tool>{\"name\":\"write_file\",\"arguments\":{\"path\":\"a.txt\",\"content\":\"x\"}}</tool>",
            1,
        )
        assertTrue(d is ToolDecision.Refused)
        assertTrue((d as ToolDecision.Refused).reason.contains("only reads the project"))
    }

    @Test
    fun editModeStagesWritesInsteadOfTouchingDisk() {
        // Edit mode's prompt promises review-before-apply. The decision layer must agree.
        assertTrue(AgentToolWire.isStagedWrite(ChatMode.EDIT, "write_file"))
        assertFalse("reads are not proposals", AgentToolWire.isStagedWrite(ChatMode.EDIT, "read_file"))
        assertFalse("agent writes execute (behind the gate)", AgentToolWire.isStagedWrite(ChatMode.AGENT, "write_file"))
        assertFalse(AgentToolWire.isStagedWrite(ChatMode.ASK, "write_file"))
    }

    @Test
    fun aStagedNoteNeverClaimsTheFileWasWritten() {
        val note = AgentToolWire.stagedNote("src/App.kt", 42)
        assertTrue(note.contains("src/App.kt"))
        assertTrue(note.contains("42"))
        assertTrue(note.contains("Nothing has been written"))
        assertFalse(note.contains("Done"))
    }

    @Test
    fun editModeWritesFilesButNeverExecutesAnything() {
        val write = """<tool>{"name":"write_file","arguments":{"path":"a.txt","content":"x"}}</tool>"""
        assertTrue(AgentToolWire.decide(ChatMode.EDIT, write, 1) is ToolDecision.Run)
        assertTrue("Edit must not run commands", AgentToolWire.decide(ChatMode.EDIT, cmd, 1) is ToolDecision.Refused)
    }

    @Test
    fun secretsAreAgentOnly() {
        // 2026-10-31: the owner lifted the parking decision, so Agent may call these. The weaker
        // modes still refuse them, which is the part that keeps a read-only prompt read-only.
        for (t in listOf("save_secret", "get_secret")) {
            val call = """<tool>{"name":"$t","arguments":{}}</tool>"""
            assertFalse(t + " must stay refused in Ask", AgentToolWire.decide(ChatMode.ASK, call, 1) is ToolDecision.Run)
            assertFalse(t + " must stay refused in Edit", AgentToolWire.decide(ChatMode.EDIT, call, 1) is ToolDecision.Run)
            assertFalse(t + " must not be advertised in Edit", ToolRegistry.allows(ChatMode.EDIT, t))
        }
    }

    @Test
    fun theRoundCapStopsALoop() {
        assertTrue(AgentToolWire.decide(ChatMode.AGENT, cmd, AgentToolWire.MAX_ROUNDS - 1) is ToolDecision.Run)
        // 2026-12-05: the ceiling no longer refuses the batch and leaves the reader with nothing.
        // It spends ONE final answer-only round (OpenCode session/runner/llm.ts:277 does the same
        // with toolChoice "none"), so the steps already paid for become a summary.
        val atCap = AgentToolWire.decide(ChatMode.AGENT, cmd, AgentToolWire.MAX_ROUNDS)
        assertTrue(atCap is ToolDecision.WrapUp)
        assertTrue((atCap as ToolDecision.WrapUp).note.contains("ceiling"))
    }

    @Test
    fun severalCallsInOneReplyAreAllFoundInOrder() {
        val two = """<tool>{"name":"list_files","arguments":{"path":"."}}</tool>
            |<tool>{"name":"read_file","arguments":{"path":"a.txt"}}</tool>""".trimMargin()
        assertEquals(listOf("list_files", "read_file"), AgentToolWire.parse(two).map { it.name })
    }

    @Test
    fun aMalformedBlockIsIgnoredRatherThanCrashing() {
        assertTrue("no name means no call", AgentToolWire.parse("""<tool>{"arguments":{}}</tool>""").isEmpty())
    }

    @Test
    fun theResultMessageTellsTheModelWhatHappened() {
        val msg = AgentToolWire.resultMessage(ParsedToolCall("run_command", "{}"), "file.txt")
        assertTrue(msg.contains("run_command"))
        assertTrue(msg.contains("file.txt"))
        assertTrue("must invite continuation", msg.contains("Continue"))
    }

    @Test
    fun theProtocolOnlyAdvertisesToolsTheModeMayActuallyRun() {
        val agent = AgentToolWire.protocol(ChatMode.AGENT)
        assertTrue(agent.contains("run_command"))
        assertTrue("the format must be shown", agent.contains("<tool>"))
        val edit = AgentToolWire.protocol(ChatMode.EDIT)
        assertFalse("offering a command tool to Edit then refusing it is a trap", edit.contains("run_command"))
        assertTrue(edit.contains("write_file"))
        // Batch 1 changed Ask's rule: it now reads the project it is asked about (a
        // listing is not file contents), and still may not write or execute. This
        // assertion is the corrected contract, not a relaxation of it.
        val ask = AgentToolWire.protocol(ChatMode.ASK)
        assertTrue(ask.contains("read_file"))
        assertTrue(ask.contains("list_files"))
        assertTrue(ask.contains("search_files"))
        assertFalse("Ask must never be offered a write", ask.contains("write_file"))
        assertFalse("Ask must never be offered a command", ask.contains("run_command"))
    }

    @Test
    fun theSummaryNamesTheCommandOrPath() {
        assertTrue(
            AgentToolWire.summary(ParsedToolCall("run_command", """{"command":"npm test"}"""))
                .contains("npm test"),
        )
        assertTrue(
            AgentToolWire.summary(ParsedToolCall("write_file", """{"path":"src/a.kt","content":"x"}"""))
                .contains("src/a.kt"),
        )
    }

    @Test
    fun longOutputIsClippedToOneLine() {
        val one = AgentToolWire.firstLine("\n\nfirst real line\nsecond line\n")
        assertEquals("first real line", one)
        assertTrue(AgentToolWire.firstLine("x".repeat(400)).length <= 120)
    }

    // 2026-12-22 (owner): the declaration written as markup was leaking into the answer and the
    // turn never got its "done". Both shapes must be the same statement, and neither may be read.
    @Test
    fun aMarkupCompletionDeclarationCountsAndIsNotShown() {
        val reply = "The tests pass now. <task complete>"
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 1)
        assertTrue("it is still a plain answer", d is ToolDecision.Answer)
        assertTrue(
            "the marker is not read as prose",
            !(d as ToolDecision.Answer).text.contains("task complete"),
        )
    }

    @Test
    fun aBareMarkerAloneIsNotAnEmptyReply() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "<task_complete/>", 1)
        assertTrue("not treated as silence", d !is ToolDecision.Empty)
    }

    // 2026-12-22 (owner): the same recognition must not fire when the marker is being DISCUSSED.
    // He asked how the copilot sees completed work; a reply that quotes the marker must be prose,
    // must stay visible, and must not end his turn as if the work were done.
    @Test
    fun aMarkerQuotedInCodeIsNotADeclaration() {
        val reply = "When I finish I write `task_complete` as a call, not as prose."
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 1)
        assertTrue("still a plain answer", d is ToolDecision.Answer)
        assertTrue(
            "the quoted example stays readable",
            (d as ToolDecision.Answer).text.contains("task_complete"),
        )
    }

    @Test
    fun aMarkerInTheMiddleOfASentenceIsProse() {
        val reply = "<task complete> is the marker I send when the work is finished."
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 1)
        assertTrue("not read as a declaration", d is ToolDecision.Answer)
    }

    @Test
    fun aMarkerTheModelWasShownIsAnEcho() {
        val shown = "When the request is fully done, call task_complete."
        val d = AgentToolWire.decide(
            ChatMode.AGENT,
            "You told me to call task_complete <task_complete>",
            1,
            turnContext = listOf(shown),
        )
        assertTrue("an echo is not a declaration", d is ToolDecision.Answer)
    }
}

/**
 * 2026-12-25 (owner, screenshot): the answer ended with a bare "task_complete" printed in it, and
 * the turn never got its done. The marker is the same statement with or without brackets.
 */
class BareDoneMarkerTest {

    @Test
    fun aTrailingBareMarkerIsTheDeclarationAndIsStripped() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "The rea MCP is running.\ntask_complete", 1)
        assertTrue(d is ToolDecision.Incomplete || d is ToolDecision.Answer)
        val visible = (d as? ToolDecision.Answer)?.text ?: (d as ToolDecision.Incomplete).visibleText
        assertFalse(visible.contains("task_complete"))
        assertTrue(visible.contains("rea MCP is running"))
    }

    @Test
    fun aMarkerMidSentenceIsStillProse() {
        val d = AgentToolWire.decide(
            ChatMode.AGENT,
            "I write task_complete when the work is finished, and nothing else.",
            1,
        )
        assertTrue("prose must not be eaten", (d as ToolDecision.Answer).text.contains("task_complete"))
    }

    @Test
    fun aBareMarkerInsideCodeIsAnExample() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "Call it like this: `task_complete`", 1)
        assertTrue((d as ToolDecision.Answer).text.contains("task_complete"))
    }
}
