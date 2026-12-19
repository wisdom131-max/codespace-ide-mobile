package com.codespace.ide.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-19 (owner): "MCP HTTP and SSE transports with sampling and elicitation, all at once".
 *
 * These pin the ANSWER side of a server-initiated request, which is the half that used to hang.
 * The wire is not exercised here (that needs a server), but every branch of the protocol answer is:
 * roots, ping, an unregistered sampling request, a registered one, a decline, and an unknown method.
 */
class McpServerRequestsTest {

    @After
    fun clearHandlers() {
        McpServerRequests.sampling = null
        McpServerRequests.elicitation = null
    }

    private fun answer(method: String, params: JSONObject?, id: Any? = 7): String {
        val got = CompletableDeferred<String>()
        McpServerRequests.answer("srv", id, method, params) { got.complete(it) }
        return runBlocking { withTimeoutOrNull(2_000) { got.await() } ?: error("no reply for $method") }
    }

    @Test
    fun `roots answers with an empty list rather than a guess`() {
        val reply = JSONObject(answer("roots/list", null))
        assertEquals(7, reply.getInt("id"))
        assertEquals(0, reply.getJSONObject("result").getJSONArray("roots").length())
    }

    @Test
    fun `ping answers with an empty result`() {
        val reply = JSONObject(answer("ping", null))
        assertTrue(reply.has("result"))
    }

    @Test
    fun `sampling without a handler is refused by name, not left hanging`() {
        val reply = JSONObject(answer("sampling/createMessage", JSONObject()))
        assertEquals(-32601, reply.getJSONObject("error").getInt("code"))
        assertTrue(reply.getJSONObject("error").getString("message").contains("sampling"))
    }

    @Test
    fun `sampling with a handler answers in the protocol shape`() {
        McpServerRequests.sampling = { _, _ -> "the completion" }
        val reply = JSONObject(answer("sampling/createMessage", JSONObject()))
        val result = reply.getJSONObject("result")
        assertEquals("assistant", result.getString("role"))
        assertEquals("the completion", result.getJSONObject("content").getString("text"))
    }

    @Test
    fun `a sampling handler that declines is refused, never faked`() {
        McpServerRequests.sampling = { _, _ -> null }
        val reply = JSONObject(answer("sampling/createMessage", JSONObject()))
        assertTrue(reply.has("error"))
        assertTrue(!reply.has("result"))
    }

    @Test
    fun `elicitation carries the message to the handler and answers accept`() {
        var seen = ""
        McpServerRequests.elicitation = { _, message, _ ->
            seen = message
            "yes"
        }
        val reply = JSONObject(answer("elicitation/create", JSONObject().put("message", "Which repo?")))
        assertEquals("Which repo?", seen)
        assertEquals("accept", reply.getJSONObject("result").getString("action"))
        assertEquals("yes", reply.getJSONObject("result").getJSONObject("content").getString("value"))
    }

    @Test
    fun `elicitation without a handler declines in the protocol's own words`() {
        val reply = JSONObject(answer("elicitation/create", JSONObject().put("message", "hi")))
        assertEquals(-32601, reply.getJSONObject("error").getInt("code"))
    }

    @Test
    fun `an unknown method is refused with the method named`() {
        val reply = JSONObject(answer("some/unknown", null))
        assertTrue(reply.getJSONObject("error").getString("message").contains("some/unknown"))
    }

    @Test
    fun `no handler is registered by default`() {
        assertNull(McpServerRequests.sampling)
        assertNull(McpServerRequests.elicitation)
    }
}
