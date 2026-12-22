package com.codespace.ide.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-11-29): after a web search that produced nothing, "hey" was answered as if the
 * search had never been asked.
 *
 * Measured on the real engine before the fix: the second request carried
 * [user: web search omnivoice for me, user: hey], two user messages with nothing between them.
 * VS Code keeps a failed turn in history with its result attached; so does this now.
 */
class FailedTurnStaysInHistoryTest {

    private fun m(id: String, role: ChatRole, text: String, state: MessageState = MessageState.DONE) =
        ChatMessage(id, role, text, state)

    @Test
    fun `an unanswered earlier message keeps a marker where the answer should be`() {
        val out = HistoryWindow.withFailedTurnMarkers(listOf(
            m("1", ChatRole.USER, "web search omnivoice for me"),
            m("2", ChatRole.ASSISTANT, "", MessageState.DONE),
            m("3", ChatRole.USER, "hey"),
        ))
        assertEquals(listOf(ChatRole.USER, ChatRole.ASSISTANT, ChatRole.USER), out.map { it.role })
        assertEquals(HistoryWindow.NO_REPLY_MARKER, out[1].text)
        assertEquals("web search omnivoice for me", out[0].text)
        assertEquals("hey", out[2].text)
    }

    /**
     * REVERSED 2026-12-22 (owner): this used to assert that an errored reply's text is thrown away
     * and replaced by the no-reply marker, so it could not be replayed as if it were an answer. He
     * then reported the cost: "after sending messages thrice or more because of being rate limited
     * or no reply the copilot loses context of what you were talking about". The old rule deleted
     * the discussion on every failed send. The guard it was protecting is kept in a better form -
     * the text is carried AND labelled unfinished, so it can never read as a finished answer.
     */
    @Test
    fun `an errored reply keeps its words, labelled unfinished`() {
        val out = HistoryWindow.withFailedTurnMarkers(listOf(
            m("1", ChatRole.USER, "run the tests"),
            m("2", ChatRole.ASSISTANT, "partial answer", MessageState.ERROR),
            m("3", ChatRole.USER, "hello"),
        ))
        assertEquals(3, out.size)
        assertTrue("the words are kept", out[1].text.contains("partial answer"))
        assertTrue("and labelled", out[1].text.contains("cut off"))
        assertFalse("never presented as a finished answer", out[1].text == "partial answer")
    }

    @Test
    fun `the message being sent right now never gets a marker`() {
        val out = HistoryWindow.withFailedTurnMarkers(listOf(
            m("1", ChatRole.USER, "hi"),
            m("2", ChatRole.ASSISTANT, "Hello"),
            m("3", ChatRole.USER, "what is 2+2"),
        ))
        assertEquals(listOf("hi", "Hello", "what is 2+2"), out.map { it.text })
    }

    @Test
    fun `answered turns are unchanged`() {
        val src = listOf(
            m("1", ChatRole.USER, "a"), m("2", ChatRole.ASSISTANT, "A"),
            m("3", ChatRole.USER, "b"), m("4", ChatRole.ASSISTANT, "B"),
            m("5", ChatRole.USER, "c"),
        )
        assertEquals(src.map { it.text }, HistoryWindow.withFailedTurnMarkers(src).map { it.text })
    }

    @Test
    fun `two failed turns in a row each keep their own marker`() {
        val out = HistoryWindow.withFailedTurnMarkers(listOf(
            m("1", ChatRole.USER, "one"), m("2", ChatRole.ASSISTANT, "", MessageState.ERROR),
            m("3", ChatRole.USER, "two"), m("4", ChatRole.ASSISTANT, "", MessageState.ERROR),
            m("5", ChatRole.USER, "three"),
        ))
        assertEquals(listOf("one", HistoryWindow.NO_REPLY_MARKER, "two", HistoryWindow.NO_REPLY_MARKER, "three"), out.map { it.text })
    }

    @Test
    fun `the marker carries no provider detail`() {
        assertFalse(HistoryWindow.NO_REPLY_MARKER.contains("http", ignoreCase = true))
        assertFalse(HistoryWindow.NO_REPLY_MARKER.contains("key", ignoreCase = true))
        assertTrue(HistoryWindow.NO_REPLY_MARKER.length < 100)
    }

    private class Capturing(private val replies: MutableList<List<String>>) : ChatTransport {
        val payloads = ArrayList<String>()
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> {
            payloads.add(payloadJson)
            val chunks = if (replies.isEmpty()) emptyList() else replies.removeAt(0)
            return flow { chunks.forEach { emit(it) } }
        }
    }

    @Test
    fun `the real engine now tells the model the earlier request got no reply`() = runTest {
        val cfg = EngineConfig(
            modelId = "@cf/openai/gpt-oss-120b", providerId = "custom", baseUrl = "https://x.test/ai/v1",
            apiKey = "fake-key-for-tests-only", toolsOffered = 1,
        )
        val t = Capturing(mutableListOf(
            listOf("""{"choices":[{"delta":{},"finish_reason":"stop"}]}"""),
            listOf("""{"choices":[{"delta":{"content":"Hey there"}}]}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""),
        ))
        val engine = ChatEngineImpl("failed-turn", t, OpenAIAdapter())
        engine.send("web search omnivoice for me", emptyList(), cfg).toList()
        engine.send("hey", emptyList(), cfg).toList()
        val second = t.payloads.last()
        assertTrue("the earlier request must still be in the second payload", second.contains("web search omnivoice for me"))
        assertTrue("the model must be told it got no reply, payload: " + second.take(400),
            second.contains("No reply was produced for the previous message"))
        val userAt = second.indexOf("web search omnivoice for me")
        val markerAt = second.indexOf("No reply was produced")
        val heyAt = second.lastIndexOf("hey")
        assertTrue("order must be request, marker, new message", userAt < markerAt && markerAt < heyAt)
    }

    /**
     * 2026-12-22 (owner): "after sending messages thrice or more because of being rate limited or
     * no reply the copilot loses context of what you were discussing about... then gets back to it
     * if you give him a hint."
     *
     * A turn that produced half an answer before the provider failed used to be dropped whole, so
     * three failed sends left three questions and three "no reply" markers and none of the words
     * they were about. The half answer now stays, marked as unfinished.
     */
    @Test
    fun aCutOffAnswerKeepsTheWordsItProduced() {
        val msgs = listOf(
            m("1", ChatRole.USER, "compare the two cache designs"),
            m("2", ChatRole.ASSISTANT, "The first caches by file path and the second by", MessageState.ERROR),
            m("3", ChatRole.USER, "and the invalidation?"),
        )
        val kept = HistoryWindow.withFailedTurnMarkers(msgs)
        val answer = kept.first { it.id == "2" }
        assertTrue("the words survive", answer.text.contains("caches by file path"))
        assertTrue("and it says it stopped early", answer.text.contains("cut off"))
        assertTrue(
            "no false 'no reply' marker beside a real partial answer",
            kept.none { it.text == HistoryWindow.NO_REPLY_MARKER },
        )
    }
}
