package com.codespace.ide.chat.panel

import com.codespace.ide.engine.ProviderStreamNormaliser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import com.codespace.ide.engine.StreamEvent
import com.codespace.ide.engine.StreamProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-12-05): "I think the copilot aren't allowed or are blocked from using tools -
 * run a simulation testing everything together to see the problems."
 *
 * This is that simulation, in one place, over the real components and in the order a turn actually
 * runs: the offer decides what may be advertised, the prompt and the native declarations carry it,
 * the provider's payload is normalised, the reply is rendered as the markup the panel parses, and the
 * gate decides whether the call runs. No Android Context is involved, so it is a JVM test and it
 * runs on every push.
 *
 * A failure here names the stage and the tool, which is the whole point: "it is blocked" becomes
 * "stage X refused tool Y in mode Z, because ...".
 */
class CopilotToolSimulationTest {

    private val modes = listOf(ChatMode.ASK, ChatMode.EDIT, ChatMode.AGENT)
    private val request = "fix the failing test in HistoryBudget and run the build"

    @After
    fun cleanUp() {
        ToolLoadout.clear()
    }

    private fun offer(mode: ChatMode): List<String> {
        ToolLoadout.clear()
        ToolLoadout.beginTask(mode)
        return ToolOffer.plan(mode, request).names
    }

    /** Mirrors `ChatEngineImpl.nativeCallMarkup`, which is private by design. */
    private fun nativeMarkup(name: String, argsJson: String): String =
        "\n<tool_call>{\"name\":\"" + name + "\",\"arguments\":" + argsJson + "}</tool_call>\n"

    // ── Stage 1: the offer ─────────────────────────────────────────────────────────────────────

    @Test
    fun stage1TheOfferIsInsideTheTargetAndContainsEveryCore() {
        for (mode in modes) {
            val offered = offer(mode)
            val target = ToolMetaIndex.target(mode)
            assertTrue(mode.name + " offered " + offered.size + " over target " + target,
                offered.size <= target)
            for (core in ToolMetaIndex.core(mode)) {
                assertTrue(mode.name + " offer dropped the core tool " + core, core in offered)
            }
            assertEquals(mode.name + " offer has duplicates", offered.size, offered.toSet().size)
        }
    }

    // ── Stage 2: registration and permission ──────────────────────────────────────────────────

    @Test
    fun stage2EveryOfferedToolIsRegisteredAndAllowedInItsMode() {
        for (mode in modes) {
            for (name in offer(mode)) {
                assertTrue(mode.name + ": " + name + " is offered but not registered",
                    ToolRegistry.spec(name) != null)
                assertTrue(mode.name + ": " + name + " is offered but the registry forbids it",
                    ToolRegistry.allows(mode, name))
            }
        }
    }

    // ── Stage 3: the prompt declares exactly what the gate will run ───────────────────────────

    @Test
    fun stage3ThePromptDeclaresExactlyTheOfferedTools() {
        for (mode in modes) {
            val offered = offer(mode)
            val prompt = ChatInstructions.build(mode, true, offered, "", "", emptySet(), "")
            val declared = Regex("(?m)^- ([A-Za-z0-9_]+):").findAll(prompt).map { it.groupValues[1] }.toSet()
            assertEquals(mode.name + ": the prompt declares a different set than the offer",
                offered.toSet(), declared)
        }
    }

    // ── Stage 4: a provider payload becomes a runnable call ───────────────────────────────────

    @Test
    fun stage4ANativeOpenAiCallSurvivesTheWholeChain() {
        // The payload shape OpenAI sends for a complete tool call in one chunk.
        val chunk = "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\"," +
            "\"type\":\"function\",\"function\":{\"name\":\"read_file\"," +
            "\"arguments\":\"{\\\"path\\\":\\\"app/build.gradle.kts\\\"}\"}}]}}]}"
        val normaliser = ProviderStreamNormaliser(StreamProvider.OPENAI)
        val events = normaliser.feed(chunk) + normaliser.feed(
            "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}",
        )
        val completed = events.filterIsInstance<StreamEvent.ToolCallCompleted>()
        assertEquals("the provider's tool call was not normalised", 1, completed.size)
        val call = completed.first().call
        assertEquals("read_file", call.name)

        // The engine renders that call as markup; the panel parses that markup back.
        val reply = nativeMarkup(call.name, call.argumentsJson)
        ToolLoadout.clear()
        ToolLoadout.beginTask(ChatMode.AGENT)
        val decision = AgentToolWire.decide(ChatMode.AGENT, reply, round = 1, toolsOffered = true)
        assertTrue("the native call was not run: " + decision,
            decision is ToolDecision.Run)
        val run = decision as ToolDecision.Run
        assertEquals(1, run.calls.size)
        assertEquals("read_file", run.calls.first().name)
        assertTrue("arguments were lost on the way",
            run.calls.first().argumentsJson.contains("app/build.gradle.kts"))
    }

    @Test
    fun stage4bEveryOfferedToolSurvivesTheGateInTheModesThatRunTools() {
        for (mode in listOf(ChatMode.EDIT, ChatMode.AGENT)) {
            for (name in offer(mode)) {
                ToolLoadout.clear()
                ToolLoadout.beginTask(mode)
                val decision = AgentToolWire.decide(mode, nativeMarkup(name, "{}"), round = 1, toolsOffered = true)
                assertTrue(mode.name + ": the gate refused " + name + " -> " + decision,
                    decision is ToolDecision.Run)
            }
        }
    }

    @Test
    fun stage4cAskRefusesForAStatedReasonRatherThanSilently() {
        // Not a defect: Ask is read-only by the owner's own constraint line. What matters is that
        // the refusal says so, instead of the call disappearing.
        ToolLoadout.clear()
        ToolLoadout.beginTask(ChatMode.ASK)
        val decision = AgentToolWire.decide(ChatMode.ASK, nativeMarkup("write_file", "{}"), round = 1, toolsOffered = true)
        assertTrue("Ask must refuse a write with a reason, was " + decision,
            decision is ToolDecision.Refused)
        assertTrue((decision as ToolDecision.Refused).reason.isNotBlank())
    }

    // ── Stage 4d: the whole loop through the real engine ──────────────────────────────────────

    private class ScriptedTransport(private val chunks: List<String>) : com.codespace.ide.engine.ChatTransport {
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> = flow {
            for (c in chunks) emit(c)
        }
    }

    @Test
    fun stage4dTheRealEngineRendersAnOfferedCallAsRunnableMarkup() = kotlinx.coroutines.test.runTest {
        val callChunk = "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0," +
            "\"id\":\"call_9\",\"type\":\"function\",\"function\":{\"name\":\"read_file\"," +
            "\"arguments\":\"{\\\"path\\\":\\\"a.kt\\\"}\"}}]}}]}\n\n"
        val endChunk = "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n"
        val transport = ScriptedTransport(listOf(callChunk, endChunk, "data: [DONE]\n\n"))
        val engine = com.codespace.ide.engine.ChatEngineImpl("sim", transport)
        val config = com.codespace.ide.engine.EngineConfig(
            modelId = "gpt-test",
            systemInstruction = "you have tools",
            providerId = "openai",
            baseUrl = "http://127.0.0.1:1",
            apiKey = "k",
            toolDeclarations = listOf(
                com.codespace.ide.engine.ToolDeclaration("read_file", "read a file", "{}"),
            ),
            toolsOffered = 1,
        )
        val text = engine.send("read the build file", emptyList(), config)
            .toList()
            .filterIsInstance<com.codespace.ide.engine.EngineEvent.Delta>()
            .joinToString("") { it.text }
        assertTrue("the engine did not render the offered call as markup: [" + text + "]",
            text.contains("<tool_call>") && text.contains("read_file"))

        // ...and the panel's gate accepts exactly that markup.
        ToolLoadout.clear()
        ToolLoadout.beginTask(ChatMode.AGENT)
        val decision = AgentToolWire.decide(ChatMode.AGENT, text, round = 1, toolsOffered = true)
        assertTrue("the engine's own markup was refused by the gate: " + decision,
            decision is ToolDecision.Run)
    }

    // ── Stage 7: the approval gate, which is where "it never runs" would really come from ─────

    /**
     * `AgentFlowGate.mustAsk` is pure, so the policy is asserted without Android prefs. Under
     * AUTO_ALL an ordinary tool must NOT ask: a card nobody expected is indistinguishable from a
     * block, because the turn waits on an answer. The three forced families must still ask.
     */
    @Test
    fun stage7AutoAllNeverStopsAnOfferedToolForApproval() {
        for (mode in modes) {
            for (name in offer(mode)) {
                val forced = com.codespace.ide.agent.AgentFlowGate.requiresForcedApproval(name)
                assertTrue(mode.name + ": " + name + " is forced to ask for approval, so AUTO_ALL " +
                    "cannot run it", !forced)
                val mustAsk = com.codespace.ide.agent.AgentFlowGate.mustAsk(
                    name, autoApproved = true, sessionAllowed = false,
                )
                assertTrue(mode.name + ": AUTO_ALL still asks before running " + name, !mustAsk)
            }
        }
    }

    @Test
    fun stage7bTheForcedFamiliesStillAskUnderAutoAll() {
        for (name in listOf("use_connector", "service_write", "mcp_filesystem_read")) {
            assertTrue(name + " must always ask",
                com.codespace.ide.agent.AgentFlowGate.mustAsk(name, autoApproved = true, sessionAllowed = true))
        }
    }

    // ── Stage 8: the same chain for the other two provider dialects ────────────────────────────

    /**
     * GAP (2026-12-05): the engine-to-gate hop was proven for OpenAI only. Gemini sends
     * `functionCall` parts and Anthropic sends `tool_use` blocks with streamed `input_json_delta`,
     * and either could break on the way to the markup the panel parses without any OpenAI test
     * noticing. These are the two payload shapes, taken from the normaliser's own branches.
     */
    @Test
    fun stage8GeminiCallSurvivesTheWholeChain() {
        val payload = "{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":" +
            "{\"name\":\"read_file\",\"args\":{\"path\":\"a.kt\"}}}]}}]}"
        val events = ProviderStreamNormaliser(StreamProvider.GEMINI).feed(payload)
        val call = events.filterIsInstance<StreamEvent.ToolCallCompleted>().firstOrNull()
        assertTrue("Gemini's functionCall was not normalised", call != null)
        assertTrue("Gemini's call was reported incomplete", call!!.call.complete)
        assertEquals("read_file", call.call.name)

        ToolLoadout.clear()
        ToolLoadout.beginTask(ChatMode.AGENT)
        val decision = AgentToolWire.decide(
            ChatMode.AGENT, nativeMarkup(call.call.name, call.call.argumentsJson), round = 1, toolsOffered = true,
        )
        assertTrue("Gemini's call was refused by the gate: " + decision, decision is ToolDecision.Run)
    }

    @Test
    fun stage8bAnthropicCallSurvivesTheWholeChain() {
        val start = "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":" +
            "{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"read_file\",\"input\":{}}}"
        val delta = "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":" +
            "{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"path\\\":\\\"a.kt\\\"}\"}}"
        val stop = "{\"type\":\"content_block_stop\",\"index\":0}"
        val n = ProviderStreamNormaliser(StreamProvider.ANTHROPIC)
        val events = n.feed(start) + n.feed(delta) + n.feed(stop)
        val call = events.filterIsInstance<StreamEvent.ToolCallCompleted>().firstOrNull()
        assertTrue("Anthropic's tool_use block was not normalised", call != null)
        assertTrue("Anthropic's call was reported incomplete", call!!.call.complete)
        assertEquals("read_file", call.call.name)
        assertTrue("the arguments were lost", call.call.argumentsJson.contains("a.kt"))

        ToolLoadout.clear()
        ToolLoadout.beginTask(ChatMode.AGENT)
        val decision = AgentToolWire.decide(
            ChatMode.AGENT, nativeMarkup(call.call.name, call.call.argumentsJson), round = 1, toolsOffered = true,
        )
        assertTrue("Anthropic's call was refused by the gate: " + decision, decision is ToolDecision.Run)
    }

    // ── Stage 5: the result comes back as a continuing instruction ────────────────────────────

    @Test
    fun stage5TheToolResultIsCarriedBackIntoTheConversation() {
        val call = ParsedToolCall("read_file", "{\"path\":\"a.kt\"}")
        val message = AgentToolWire.resultMessage(call, "line 1\nline 2")
        assertTrue(message.contains("read_file"))
        assertTrue("the result text was lost", message.contains("line 2"))
        assertTrue("the model is not told to continue", message.contains("Continue the task"))
    }

    // ── Stage 6: nothing is offered that the prompt cannot describe ───────────────────────────

    @Test
    fun stage6NoOfferedToolIsMissingFromTheRegistryDescription() {
        for (mode in modes) {
            for (name in offer(mode)) {
                val spec = ToolRegistry.spec(name)
                assertTrue(mode.name + ": " + name + " has no description",
                    spec != null && spec.description.isNotBlank())
                assertTrue(mode.name + ": " + name + " has no schema", spec != null && spec.schema.isNotBlank())
            }
        }
    }
}
