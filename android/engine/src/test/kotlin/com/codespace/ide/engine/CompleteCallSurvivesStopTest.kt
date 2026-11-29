package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-11-29, device video): every tool request on a Cloudflare-hosted model ended
 * with the copilot "just stopping", no tool run, nothing in the tree.
 *
 * Reproduced in the normaliser: a COMPLETE call followed by finish_reason "stop" (or by no finish
 * reason) produced no ToolCallCompleted at all, only Ended(INCOMPLETE_TOOL_CALL). The gateway
 * never sends "tool_calls", so the call was discarded every time. A whole call is a call; a half
 * received one must still never execute.
 */
class CompleteCallSurvivesStopTest {

    private fun run(chunks: List<String>): List<StreamEvent> {
        val n = ProviderStreamNormaliser(StreamProvider.OPENAI)
        val events = ArrayList<StreamEvent>()
        for (c in chunks) events.addAll(n.feed(c))
        events.addAll(n.finish())
        return events
    }

    private fun completed(events: List<StreamEvent>) =
        events.filterIsInstance<StreamEvent.ToolCallCompleted>()

    private val wholeCall =
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":"{\"query\":\"omni\"}"}}]}}]}"""

    @Test
    fun `a whole call followed by finish_reason stop is delivered`() {
        val ev = run(listOf(wholeCall, """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""))
        val done = completed(ev)
        assertEquals("the call must be delivered, events: " + ev.map { it::class.simpleName }, 1, done.size)
        assertEquals("web_search", done.first().call.name)
        assertEquals("""{"query":"omni"}""", done.first().call.argumentsJson)
        assertTrue("the call is marked complete", done.first().call.complete)
        assertTrue(
            "the stream ends as a tool handoff, not as an incomplete call",
            ev.filterIsInstance<StreamEvent.Ended>().any { it.reason == StreamEnd.TOOL_CALLS },
        )
        assertTrue(
            "no incomplete verdict may remain for a call that was whole",
            ev.filterIsInstance<StreamEvent.Ended>().none { it.reason == StreamEnd.INCOMPLETE_TOOL_CALL },
        )
    }

    @Test
    fun `the Cloudflare result-wrapped shape delivers its call on stop`() {
        val ev = run(listOf(
            """{"result":{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":"{\"query\":\"omni\"}"}}]},"finish_reason":"stop"}]}}""",
        ))
        assertEquals(1, completed(ev).size)
        assertEquals("web_search", completed(ev).first().call.name)
    }

    @Test
    fun `a whole call when the stream just ends is delivered`() {
        val ev = run(listOf(wholeCall))
        assertEquals("events: " + ev.map { it::class.simpleName }, 1, completed(ev).size)
        assertTrue(ev.filterIsInstance<StreamEvent.Ended>().any { it.reason == StreamEnd.TOOL_CALLS })
    }

    @Test
    fun `the standard tool_calls finish still delivers exactly one call`() {
        val ev = run(listOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":""}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"query\":\"omni\"}"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
        ))
        assertEquals("a call must never be delivered twice", 1, completed(ev).size)
    }

    @Test
    fun `a half received call is still refused on stop`() {
        val ev = run(listOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":"{\"query\":\"om"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
        ))
        assertTrue("a cut-off argument object must NEVER execute", completed(ev).none { it.call.complete })
        assertTrue(
            "it is reported as incomplete",
            ev.filterIsInstance<StreamEvent.Ended>().any { it.reason == StreamEnd.INCOMPLETE_TOOL_CALL },
        )
    }

    @Test
    fun `a half received call is still refused when the stream just ends`() {
        val ev = run(listOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":"{\"query\":"}}]}}]}""",
        ))
        assertTrue(completed(ev).none { it.call.complete })
        assertTrue(ev.filterIsInstance<StreamEvent.Ended>().any { it.reason == StreamEnd.INCOMPLETE_TOOL_CALL })
    }

    @Test
    fun `a length cut keeps its own meaning and never runs a partial call`() {
        val ev = run(listOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":"{\"query\":\"om"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"length"}]}""",
        ))
        assertTrue(completed(ev).none { it.call.complete })
        assertTrue(ev.filterIsInstance<StreamEvent.Ended>().any { it.reason == StreamEnd.INCOMPLETE_TOOL_CALL })
    }

    @Test
    fun `plain text with a stop is untouched`() {
        val ev = run(listOf(
            """{"choices":[{"delta":{"content":"Hello"}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
        ))
        assertTrue(completed(ev).isEmpty())
        assertTrue(ev.filterIsInstance<StreamEvent.Ended>().any { it.reason == StreamEnd.NATURAL })
    }
}
