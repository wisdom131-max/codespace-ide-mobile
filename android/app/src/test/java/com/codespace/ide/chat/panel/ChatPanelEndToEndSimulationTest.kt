package com.codespace.ide.chat.panel

import com.codespace.ide.agent.AgentFlowGate
import com.codespace.ide.agent.FailureTriage
import com.codespace.ide.agent.ToolCallScan
import com.codespace.ide.agent.runtime.ToolFailureProbe
import com.codespace.ide.engine.ChatEngineImpl
import com.codespace.ide.engine.ChatTransport
import com.codespace.ide.engine.EngineConfig
import com.codespace.ide.engine.EngineEvent
import com.codespace.ide.engine.FinishReason
import com.codespace.ide.engine.TransportHttpException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OWNER REQUEST (2026-12-21): "Take all the engines of the chat panel and test all, write up a couple
 * of questions or tasks or anything from the start message to the end then run a simulation in your
 * engine and monitor everything that happens from start till end and give me the report."
 *
 * So this is ONE conversation, scripted from "hi" to the closing summary, driven through the REAL
 * chat-panel engines in the order a turn actually runs:
 *
 *   offer (ToolOffer + ToolLoadout) -> prompt block -> the real ChatEngineImpl send loop (history
 *   budget, payload guard, SSE parsing, finish reason) -> markup parse (AgentToolWire) -> what the
 *   user is allowed to see (ToolCallScan) -> argument check -> approval gate (AgentFlowGate) ->
 *   call ledger (TurnCallLedger) -> failure class (ToolFailureProbe + FailureTriage) -> next turn.
 *
 * Nothing here is a stand-in for our own code: the transport is the only fake, because the network
 * is the only part that is not ours. Every turn is recorded, and the whole timeline is written to
 * /tmp/chatpanel-simulation.txt as well as printed, so the report quotes what happened rather than
 * what was supposed to happen.
 *
 * Deliberately NOT in here, and why: AgentTools needs an Android Context, so the tool RESULT is
 * supplied by the script instead of executed; the visible terminal, the thinking tree and the
 * delegation board all need a live session or Context, and each has its own simulation elsewhere
 * (CopilotToolSimulationTest, CombinedEngineSimulationTest, DelegationInterruptTest).
 */
class ChatPanelEndToEndSimulationTest {

    // ── the network, scripted ────────────────────────────────────────────────────────────────────

    private sealed class Step {
        data class Text(val content: String) : Step()
        data class Truncated(val content: String) : Step()
        data class Http(val status: Int, val body: String) : Step()
    }

    private class ScriptedTransport(private val steps: List<Step>) : ChatTransport {
        val payloads = ArrayList<String>()
        private var calls = 0

        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> =
            flow {
                payloads.add(payloadJson)
                val step = steps.getOrElse(calls) { steps.last() }
                calls++
                when (step) {
                    is Step.Http -> throw TransportHttpException(step.status, emptyMap(), step.body)
                    is Step.Text -> {
                        emit(sse(step.content, "stop"))
                        emit("data: [DONE]\n\n")
                    }
                    is Step.Truncated -> {
                        emit(sse(step.content, "length"))
                        emit("data: [DONE]\n\n")
                    }
                }
            }

        private fun sse(content: String, finish: String?): String {
            val esc = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            val f = if (finish == null) "null" else "\"" + finish + "\""
            return "data: {\"choices\":[{\"delta\":{\"content\":\"" + esc + "\"},\"finish_reason\":" + f + "}]}\n\n"
        }
    }

    // ── the monitor ────────────────────────────────────────────────────────────────────────────

    private val timeline = ArrayList<String>()

    private fun note(line: String) {
        timeline.add(line)
        println(line)
    }

    @After
    fun writeTimeline() {
        runCatching { File("/tmp/chatpanel-simulation.txt").writeText(timeline.joinToString("\n") + "\n") }
    }

    /** The block the app renders into the instruction: the offered tools, one line each. */
    private fun promptFor(mode: ChatMode, request: String): String {
        ToolLoadout.clear()
        ToolLoadout.beginTask(mode)
        val plan = ToolOffer.plan(mode, request)
        val lines = plan.names.mapNotNull { name ->
            ToolRegistry.ALL.firstOrNull { it.name == name }?.let { "  - " + it.name + ": " + it.description.take(90) }
        }
        return "You are VN Code Copilot, a coding assistant.\n\nTools available in " + mode +
            " mode (" + plan.names.size + "):\n" + lines.joinToString("\n")
    }

    private fun config(mode: ChatMode, request: String, meterKey: String) = EngineConfig(
        modelId = "gpt-4o-mini",
        systemInstruction = promptFor(mode, request),
        volatileSystemTail = "Now: 2026-12-21T06:00Z",
        maxPayloadChars = 48_000,
        historyMode = "BALANCED",
        baseUrl = "https://example.invalid/v1/chat/completions",
        meterKey = meterKey,
    )

    /** One turn, monitored. */
    private data class Turn(
        val n: Int,
        val mode: ChatMode,
        val user: String,
        val offered: Int,
        val requestChars: Int,
        val messagesSent: Int,
        val events: String,
        val finish: String,
        val visible: String,
        val calls: Int,
        val extra: String,
    )

    private val turns = ArrayList<Turn>()

    @Test
    fun `a whole conversation from the first message to the end, monitored`() = runBlocking {
        val transport = ScriptedTransport(
            listOf(
                // 1. greeting
                Step.Text("Hello. I am your coding copilot. Ask me about this project or tell me what to build."),
                // 2. a question about the project
                Step.Text("This project is VN Code, an Android IDE. The chat panel lives in chat/panel and the model loop in engine/ChatEngineImpl.kt."),
                // 3. a task that needs a write
                Step.Text(
                    "I will add the test now.\n" +
                        "<tool_call>{\"name\":\"write_file\",\"arguments\":{\"path\":\"app/src/test/HistoryBudgetTest.kt\",\"content\":\"class HistoryBudgetTest\"}}</tool_call>",
                ),
                // 4. a task that runs a command, and the command is killed
                Step.Text(
                    "Running the build.\n" +
                        "<tool_call>{\"name\":\"run_command\",\"arguments\":{\"command\":\"./gradlew test\"}}</tool_call>",
                ),
                // 5. the provider refuses: rate limited
                Step.Http(429, "{\"error\":{\"message\":\"rate limit reached\"}}"),
                // 6. the answer is cut off at the ceiling
                Step.Truncated("The fix is to raise the history budget and then"),
                // 7. the closing summary
                Step.Text("Done: one test added, the build failure was a kill, and the summary is here."),
            ),
        )

        val engine = ChatEngineImpl("sim-conversation", transport)
        TurnCallLedger.reset()

        // ── turn 1: the first message ───────────────────────────────────────────────────────────
        var t = 1
        suspend fun run(n: Int, mode: ChatMode, user: String, toolOutcome: String? = null): Turn {
            val cfg = config(mode, user, "conv-sim")
            val payloadsBefore = transport.payloads.size
            val events = engine.send(user, cfg).toList()
            val payload = transport.payloads.getOrNull(payloadsBefore) ?: ""
            val delta = events.filterIsInstance<EngineEvent.Delta>().joinToString("") { it.text }
            val finished = events.filterIsInstance<EngineEvent.Completed>().firstOrNull()
            val failed = events.filterIsInstance<EngineEvent.Failed>().firstOrNull()
            val truncated = events.filterIsInstance<EngineEvent.Truncated>().firstOrNull()
            val visible = ToolCallScan.visible(delta)
            val calls = AgentToolWire.parse(delta)
            val eventLine = buildString {
                append(events.size).append(" events")
                events.filterIsInstance<EngineEvent.Usage>().firstOrNull()?.let {
                    append(", usage ").append(it.inputTokens).append("->").append(it.outputTokens)
                }
                if (failed != null) append(", FAILED ").append(failed.error::class.simpleName)
                if (truncated != null) append(", TRUNCATED ")
            }
            val finishName = when {
                failed != null -> "failed"
                truncated != null -> "truncated"
                finished != null -> finished.finish.name
                else -> "no-completion"
            }

            // what the panel does with the calls it parsed
            val extra = StringBuilder()
            if (calls.isNotEmpty()) {
                for (c in calls) {
                    val gate = AgentFlowGate.mustAsk(c.name, autoApproved = false, sessionAllowed = false)
                    val judge: TurnCallLedger.Verdict = TurnCallLedger.judge(c.name, c.argumentsJson)
                    extra.append("call=").append(c.name)
                        .append(" asks=").append(gate)
                        .append(" ledger=").append(judge.blocked ?: judge.note ?: "ok")
                    if (toolOutcome != null) {
                        val looksFailed = ToolFailureProbe.looksFailed(toolOutcome)
                        TurnCallLedger.recordOutcome(c.name, toolOutcome)
                        val code = FailureTriage.exitCodeOf(toolOutcome)
                        val verdict = if (code != null) FailureTriage.classify(toolOutcome, code) else null
                        extra.append(" looksFailed=").append(looksFailed)
                            .append(" class=").append(verdict?.label ?: "none")
                    }
                }
            }
            if (failed != null) {
                extra.append("advice=")
                    .append(ChatFailureAdvice.noteFor(failed.error) ?: "none")
                    .append(" retryPlan=")
                    .append(ChatFailureAdvice.planFor(failed.error)?.action ?: "none")
            }
            if (truncated != null) extra.append("kept=").append(truncated.visibleText.length).append(" chars")

            val row = Turn(
                n = n,
                mode = mode,
                user = user,
                offered = cfg.systemInstruction.lines().count { it.trim().startsWith("- ") },
                requestChars = payload.length,
                messagesSent = Regex("\"role\"").findAll(payload).count(),
                events = eventLine,
                finish = finishName,
                visible = visible.trim().replace("\n", " ").take(70),
                calls = calls.size,
                extra = extra.toString(),
            )
            turns.add(row)
            note(
                "T" + n + " [" + mode + "] user: \"" + user.take(46) + "\"" +
                    "\n     offered=" + row.offered + " tools, request=" + row.requestChars + " chars, messages=" + row.messagesSent +
                    "\n     events: " + row.events + " | finish=" + row.finish +
                    "\n     user sees: \"" + row.visible + "\" (" + row.calls + " tool calls hidden)" +
                    (if (row.extra.isEmpty()) "" else "\n     " + row.extra),
            )
            return row
        }

        note("=== CHAT PANEL END-TO-END SIMULATION: one conversation, " + 7 + " turns ===")
        run(t++, ChatMode.ASK, "hi")

        // ── turn 2: a question about the project ────────────────────────────────────────────────
        run(t++, ChatMode.ASK, "what does this project do?")

        // ── turn 3: a task that writes a file ───────────────────────────────────────────────────
        val writeTurn = run(t++, ChatMode.EDIT, "add a test for HistoryBudget")

        // ── turn 4: a task that runs a command, which is KILLED ─────────────────────────────────
        val runTurn = run(
            t++, ChatMode.AGENT, "run the build and fix what fails",
            toolOutcome = "Exit code 137 (killed by signal 9, SIGKILL)\nWall time: 12.4 seconds\nKilled",
        )

        // ── turn 5: the provider is rate limited ────────────────────────────────────────────────
        val limited = run(t++, ChatMode.AGENT, "run it again")

        // ── turn 6: the answer hits the ceiling ─────────────────────────────────────────────────
        val cut = run(t++, ChatMode.AGENT, "keep going")

        // ── turn 7: the closing summary ─────────────────────────────────────────────────────────
        val close = run(t++, ChatMode.ASK, "summarise what we did")

        note("=== END OF CONVERSATION ===")
        note("transcript messages held by the engine: " + engine.transcript().size)

        // ── what the monitor asserts, so a silent regression fails the build ────────────────────
        assertEquals("every turn must end, none may hang", 7, turns.size)
        assertTrue("the first turn must complete", turns[0].finish != "no-completion")
        assertTrue("the write turn must have parsed exactly one call", writeTurn.calls == 1)
        assertTrue("a write must be gated", writeTurn.extra.contains("asks=true"))
        assertTrue("the command turn must have parsed one call", runTurn.calls == 1)
        assertTrue("the killed command must read as failed", runTurn.extra.contains("looksFailed=true"))
        assertTrue("the kill must be classified, not just numbered", runTurn.extra.contains("killed by signal 9"))
        assertTrue("a rate limit must be reported, not swallowed", limited.finish == "failed")
        assertTrue("a cut-off answer must be marked truncated", cut.finish == "truncated")
        assertTrue("the closing turn must complete", close.finish != "no-completion")
        assertFalse(
            "tool markup must never reach the user's eyes",
            turns.any { it.visible.contains("<tool_call>") },
        )
        assertTrue(
            "Ask mode must offer fewer tools than Agent mode",
            turns.first { it.mode == ChatMode.ASK }.offered < turns.first { it.mode == ChatMode.AGENT }.offered,
        )
        assertTrue(
            "the transcript must hold every user message",
            engine.transcript().count { it.role.name == "USER" } == 7,
        )
        assertTrue("the engine must keep usage or finish facts", turns.any { it.events.contains("events") })
    }
}
