package com.codespace.ide.chat.panel

import android.content.Context
import com.codespace.ide.agent.AgentFlowGate
import com.codespace.ide.agent.AgentTools
import com.codespace.ide.agent.ToolCallScan
import com.codespace.ide.engine.ChatEngineImpl
import com.codespace.ide.engine.ChatTransport
import com.codespace.ide.engine.EngineConfig
import com.codespace.ide.engine.EngineEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * G31 (2026-12-21). Owner: "Try again this time use the prompts/instructions, engines everything in
 * the chat panel, all the modes everything. find a way to install the android context and run the
 * testing again monitor everything when you use the whole engine together because separately might
 * not work the way it'll in a phone because I'm noticing something in mine."
 *
 * The previous simulation (G30) was honest about its limit: AgentTools needs an Android Context, so
 * the tool RESULT was scripted. This one has a real Context (Robolectric), so the tools actually
 * RUN, on real files, through the real dispatcher, and the same turn is driven for all three modes.
 *
 * Per mode, in the order a phone does it:
 *   1. the real prompt: ChatInstructions.build with the real offered tools and real mode rules
 *   2. the real engine: ChatEngineImpl with a scripted network (the only fake)
 *   3. the real parse: AgentToolWire, and what the user is allowed to see (ToolCallScan)
 *   4. the real gate: AgentFlowGate
 *   5. the real dispatcher: AgentTools.executeTool with a REAL Context, writing REAL files
 *   6. the real follow-up: the tool's own words go back to the engine, and the turn ends
 *
 * Everything is recorded to /tmp/chatpanel-robolectric-simulation.txt.
 */
@RunWith(RobolectricTestRunner::class)
class ChatPanelRobolectricSimulationTest {

    private class ScriptedTransport(private val replies: List<String>) : ChatTransport {
        val payloads = ArrayList<String>()
        private var calls = 0

        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> =
            flow {
                payloads.add(payloadJson)
                val reply = replies.getOrElse(calls) { replies.last() }
                calls++
                val esc = reply.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                emit("data: {\"choices\":[{\"delta\":{\"content\":\"" + esc + "\"},\"finish_reason\":\"stop\"}]}\n\n")
                emit("data: [DONE]\n\n")
            }
    }

    private val trace = ArrayList<String>()

    private fun note(line: String) {
        trace.add(line)
        println(line)
    }

    @After
    fun writeTrace() {
        runCatching {
            File("/tmp/chatpanel-robolectric-simulation.txt").writeText(trace.joinToString("\n") + "\n")
        }
    }

    @Test
    fun `every mode, the real prompt, the real tools, one turn each`() = runBlocking {
        val context = RuntimeEnvironment.getApplication() as Context
        val sandbox = File(context.filesDir, "sim-workspace").apply { mkdirs() }
        // A file that already exists, so the read path has something real to read.
        val existing = File(sandbox, "Notes.kt")
        existing.writeText("class Notes {\n    fun hello() = \"hi\"\n}\n")

        note("=== CHAT PANEL SIMULATION WITH A REAL ANDROID CONTEXT ===")
        note("context=" + context.javaClass.simpleName + "  sandbox=" + sandbox.absolutePath)
        note("seed file: " + existing.absolutePath + " (" + existing.length() + " bytes)")

        for (mode in listOf(ChatMode.ASK, ChatMode.EDIT, ChatMode.AGENT)) {
            note("")
            note("────────────────────────────── " + mode + " ──────────────────────────────")
            ToolLoadout.clear()
            ToolLoadout.beginTask(mode)
            val request = "read Notes.kt and tell me what it does"
            val plan = ToolOffer.plan(mode, request)
            val prompt = ChatInstructions.build(
                mode = mode,
                sendTools = true,
                offered = plan.names,
                wsBlock = "Workspace: " + sandbox.absolutePath,
                mcpDocs = "",
                blocks = "",
                persona = "",
            )
            note("prompt: " + prompt.length + " chars, " + plan.names.size + " tools offered, " +
                "rules=" + prompt.lines().count { it.trimStart().startsWith("-") })
            note("prompt mentions a write tool: " + plan.names.any { it == "write_file" } +
                " | mentions read_file: " + plan.names.any { it == "read_file" })

            // the reply asks for a real tool call
            val transport = ScriptedTransport(
                listOf(
                    "Reading it now.\n<tool_call>{\"name\":\"read_file\",\"arguments\":{\"path\":\"" +
                        existing.absolutePath + "\"}}</tool_call>",
                    "Notes.kt defines a Notes class with one hello() function that returns \"hi\".",
                ),
            )
            val engine = ChatEngineImpl("sim-" + mode, transport)
            val config = EngineConfig(
                modelId = "gpt-4o-mini",
                systemInstruction = prompt,
                volatileSystemTail = "Now: 2026-12-21T07:00Z",
                maxPayloadChars = 48_000,
                historyMode = "BALANCED",
                baseUrl = "https://example.invalid/v1/chat/completions",
                meterKey = "conv-" + mode,
            )

            // 1. the send
            val events = engine.send(request, config).toList()
            val text = events.filterIsInstance<EngineEvent.Delta>().joinToString("") { it.text }
            val finished = events.filterIsInstance<EngineEvent.Completed>().firstOrNull()
            note("send 1: " + events.size + " events, finish=" + (finished?.finish?.name ?: "none") +
                ", payload=" + transport.payloads.first().length + " chars")
            // the whole prompt is the system message, so the wire must carry it verbatim
            val firstLine = prompt.lineSequence().firstOrNull()?.take(60) ?: ""
            note("prompt on the wire: " + transport.payloads.first().contains(firstLine.trim()) +
                " (\"" + firstLine + "\") | read_file declared: " +
                transport.payloads.first().contains("read_file"))

            // 2. the parse and what the user sees
            val calls = AgentToolWire.parse(text)
            val visible = ToolCallScan.visible(text)
            note("parse: " + calls.size + " call(s); user sees \"" + visible.trim().replace("\n", " ") + "\"")
            assertTrue("the reply must yield a tool call in every mode: " + mode, calls.size == 1)

            // 2b. THE REAL MODE GATE, the same call ChatSession makes before anything runs
            val decision = AgentToolWire.decide(mode, text, round = 0, toolsOffered = true)
            note("decide(" + mode + "): " + decision::class.simpleName +
                (if (decision is ToolDecision.Refused) " reason=\"" + decision.reason + "\"" else ""))

            // 3. the gate
            for (call in calls) {
                val asks = AgentFlowGate.mustAsk(call.name, autoApproved = false, sessionAllowed = false)
                note("gate: " + call.name + " asks=" + asks)

                // 4. the REAL dispatcher, a REAL Context, REAL files - only if the mode allowed it
                val run = decision is ToolDecision.Run
                note("mode allows it: " + run)
                val args = JSONObject(call.argumentsJson)
                val result = if (run) {
                    runCatching { AgentTools.executeTool(call.name, args, context) }
                } else {
                    Result.failure(IllegalStateException("refused by the mode gate, not executed"))
                }
                val body = result.getOrElse { "THREW " + (it.message ?: it.javaClass.simpleName) }
                note("tool ran: " + call.name + " -> " + body.length + " chars, first line: \"" +
                    body.lineSequence().firstOrNull()?.take(110) + "\"")
                note("file readable on disk: " + existing.readText().contains("class Notes"))

                // 5. the tool's own words go back, and the turn ends
                val second = engine.send("Tool result: " + body.take(200), config).toList()
                val finalText = second.filterIsInstance<EngineEvent.Delta>().joinToString("") { it.text }
                note("send 2: " + second.size + " events, answer: \"" + finalText.take(90) + "\"")
                assertTrue("the follow-up turn must answer: " + mode, finalText.isNotBlank())
            }

            // 6. a WRITE offered in this mode, through the SAME gate, so the read-only promise is
            //    tested rather than assumed: in Ask it must be refused before anything runs.
            val target = File(sandbox, "written-by-" + mode + ".kt")
            target.delete()
            val writeReply = "Writing it.\n<tool_call>{\"name\":\"write_file\",\"arguments\":{\"path\":\"" +
                target.absolutePath + "\",\"content\":\"class Written {}\"}}</tool_call>"
            val writeDecision = AgentToolWire.decide(mode, writeReply, round = 0, toolsOffered = true)
            val writeAllowed = writeDecision is ToolDecision.Run
            if (writeAllowed) {
                val writeArgs = JSONObject(
                    "{\"path\":\"" + target.absolutePath + "\",\"content\":\"class Written {}\"}",
                )
                runCatching { AgentTools.executeTool("write_file", writeArgs, context) }
            }
            note("write_file in " + mode + ": gate=" + writeDecision::class.simpleName +
                ", file on disk=" + target.exists() +
                (if (writeDecision is ToolDecision.Refused) " | told the user: \"" +
                    writeDecision.reason + "\"" else ""))
            if (mode == ChatMode.ASK) {
                assertTrue("Ask must refuse a write before it runs", !writeAllowed)
                assertTrue("Ask must not have written the file", !target.exists())
            } else {
                assertTrue("Edit and Agent must be allowed to write", writeAllowed)
                assertTrue("the write must have happened on disk", target.exists())
            }
        }

        note("")
        note("=== END ===")
    }
}
