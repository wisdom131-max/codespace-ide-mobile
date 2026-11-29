package com.codespace.ide.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-11-29): every tool request on a Cloudflare-hosted model ended as an ordinary
 * answer, with no tool run.
 *
 * ChatSession built EngineConfig without setting `toolsOffered`, so it kept its default of 0 while
 * the tool schemas WERE on the wire. ChatEngineImpl:404 renders a completed native call only when
 * `config.toolsOffered > 0`, so every call the model made was dropped and the turn read as a plain
 * answer. These tests drive the real engine with SSE-framed chunks and prove the gate.
 */
class ToolsOfferedGatesCallsTest {

    private class Fake(private val chunks: List<String>) : ChatTransport {
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> =
            flow { chunks.forEach { emit(it) } }
    }

    private fun cfg(offered: Int) = EngineConfig(
        modelId = "@cf/openai/gpt-oss-120b", providerId = "custom", baseUrl = "https://x.test/ai/v1",
        apiKey = "fake-key-for-tests-only", toolsOffered = offered,
        toolDeclarations = listOf(
            ToolDeclaration(name = "web_search", description = "search", parametersJson = "{}"),
        ),
    )

    private val stream = listOf(
        "data: " + """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":"{\"query\":\"omni\"}"}}]}}]}""" + "\n\n",
        "data: " + """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""" + "\n\n",
    )

    private suspend fun reply(offered: Int): String {
        val engine = ChatEngineImpl("offered-$offered", Fake(stream), OpenAIAdapter())
        return engine.send("search the web", emptyList(), cfg(offered)).toList()
            .filterIsInstance<EngineEvent.Delta>().joinToString("") { it.text }
    }

    @Test
    fun `a native call reaches the reply when the engine knows tools were offered`() = runTest {
        val text = reply(1)
        assertTrue("expected an executable call, reply was: " + text.take(200), text.contains("<tool_call>"))
        assertTrue("the call must name the tool, reply was: " + text.take(200), text.contains("web_search"))
        assertTrue("the arguments must survive", text.contains("omni"))
    }

    @Test
    fun `the same stream yields no call when the engine believes nothing was offered`() = runTest {
        val text = reply(0)
        assertFalse(
            "a tool-less turn must never hand a call to the gate, reply was: " + text.take(200),
            text.contains("<tool_call>"),
        )
    }
}
