package com.codespace.ide.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fixed part of a request is subtracted before the history is fitted.
 *
 * DEVICE REPORT (2026-12-04): "switching providers makes the copilot forget everything we've been
 * talking about" and "tokens quickly rate limited" were one defect. The history was fitted against
 * a budget that the system instruction and the tool declarations had already spent, because the fit
 * was handed `systemChars = 0` with the 85% headroom described as their allowance. A guess is not an
 * allowance: on a small-window model the prompt IS most of the window, so requests went out at the
 * edge, the provider answered 429, and once a limit was learned the whole conversation was dropped.
 *
 * These tests assert on the BYTES, and on the arithmetic that decides which bytes survive.
 */
class HistoryFixedOverheadTest {

    private class CapturingTransport : ChatTransport {
        var payload: String? = null
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> = flow {
            payload = payloadJson
            emit("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}")
            emit("data: [DONE]")
        }
    }

    private fun msg(role: ChatRole, text: String) =
        ChatMessage(id = "m-" + text.hashCode(), role = role, text = text, state = MessageState.DONE)

    @Test
    fun `the fixed part counts the instruction and every tool declaration`() {
        val engine = ChatEngineImpl("fixed", CapturingTransport())
        val declaration = ToolDeclaration(name = "read_file", description = "read a file", parametersJson = "{\"a\":1}")
        val config = EngineConfig(
            modelId = "gpt-test",
            systemInstruction = "instruction-12345",
            toolDeclarations = listOf(declaration, declaration),
            providerId = "openai",
            baseUrl = "http://127.0.0.1:1",
            apiKey = "k",
        )
        val expected = config.systemInstruction.length + 2 * declaration.toString().length
        assertEquals("instruction plus declarations", expected, engine.fixedRequestChars(config))
        assertTrue("declarations are not free", engine.fixedRequestChars(config) > config.systemInstruction.length)
    }

    @Test
    fun `a large prompt leaves room for history instead of being ignored`() = runTest {
        val transport = CapturingTransport()
        val engine = ChatEngineImpl("budget", transport)
        val filler = "x".repeat(4_000)
        val declaration = ToolDeclaration(name = "read_file", description = filler, parametersJson = "{}")
        // A budget of 12,000 chars: the prompt alone is ~4,050, so history must fit in ~8,000.
        val config = EngineConfig(
            modelId = "gpt-test",
            systemInstruction = filler,
            toolDeclarations = listOf(declaration),
            providerId = "openai",
            baseUrl = "http://127.0.0.1:1",
            apiKey = "k",
            requestCharsBudget = 12_000,
        )
        val history = ArrayList<ChatMessage>()
        for (i in 1..12) {
            history.add(msg(ChatRole.USER, "turn " + i + " " + "a".repeat(1_500)))
            history.add(msg(ChatRole.ASSISTANT, "answer " + i + " " + "b".repeat(1_500)))
        }
        engine.restoreHistory(history)
        engine.send("and now?", emptyList(), config).toList()

        val body = transport.payload ?: error("nothing was sent")
        // THE PROPERTY THIS FIX CHANGES, and the only one asserted here. With the prompt treated as
        // free, history filled the whole 12,000-char budget and the body went out at about 20,000
        // characters. Subtracting what the instruction and the declarations already spent keeps the
        // WHOLE request inside the budget it was given.
        assertTrue("the request must respect its own budget, was " + body.length,
            body.length <= 13_000)
        assertTrue("the newest turn must travel", body.contains("and now?"))

        // And the arithmetic directly, with no adapter in the way: a fit told the prompt costs 8,030
        // of a 12,000 budget may spend at most 3,970 on history.
        val direct = HistoryBudget.fit(
            history, HistoryMode.BALANCED, systemChars = 8_030, budgetChars = 12_000,
        )
        assertTrue("history must be fitted into what the prompt left: " +
            direct.messages.sumOf { it.text.length },
            direct.messages.sumOf { it.text.length } <= 3_970)
    }

    @Test
    fun `without a known budget nothing is dropped`() = runTest {
        val transport = CapturingTransport()
        val engine = ChatEngineImpl("unknown", transport)
        val config = EngineConfig(
            modelId = "gpt-test",
            systemInstruction = "sys",
            providerId = "openai",
            baseUrl = "http://127.0.0.1:1",
            apiKey = "k",
            requestCharsBudget = 0,
        )
        engine.restoreHistory(
            listOf(
                msg(ChatRole.USER, "first question " + "q".repeat(500)),
                msg(ChatRole.ASSISTANT, "first answer"),
            ),
        )
        engine.send("second", emptyList(), config).toList()
        val body = transport.payload ?: error("nothing was sent")
        assertTrue("no learned limit means no trimming", body.contains("first question qqq"))
    }
}
