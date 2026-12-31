package com.codespace.ide.chat.panel

import com.codespace.ide.agent.CopilotDiag
import com.codespace.ide.engine.ChatTransport
import com.codespace.ide.engine.TransportHttpException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * P4.3: the retry events come from the real ChatSession paths, not from calling the recorder.
 * The provider is a fake transport; everything above it is the production chat code.
 */
class DiagRetryIntegrationTest {

    @Before fun setUp() { CopilotDiag.detach(); CopilotDiag.clear() }
    @After fun tearDown() { CopilotDiag.detach(); CopilotDiag.clear() }

    private class RateLimitedThenOk(
        private val failTimes: Int = 1,
        /** 2026-12-31: a 429 retries only against the server's own deadline (Codex ServerDirected). */
        private val retryAfter: String? = null,
    ) : ChatTransport {
        var calls = 0
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> = flow {
            calls++
            if (calls <= failTimes) throw TransportHttpException(
                429,
                if (retryAfter != null) mapOf("Retry-After" to retryAfter) else emptyMap(),
                "slow down",
            )
            emit("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"recovered\"}]}]}}\n\n")
            emit("data: {\"candidates\":[{\"finishReason\":\"STOP\"}]}\n\n")
        }
    }

    private fun session(t: ChatTransport) = ChatSession(
        "proj", { "k" }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { t },
    )

    private fun settle(s: ChatSession, ms: Long = 2_000) = runBlocking {
        var spins = 0
        while (s.ui.value.streaming && spins < (ms / 10)) { delay(10); spins++ }
        Unit
    }

    private fun kinds() = CopilotDiag.recent().map { it.kind }

    /**
     * 2026-12-25 (owner: Codex's shape). Codex reconnects by itself, so a retryable first failure
     * now DOES emit a scheduled-retry event; what must stay true is that it is a retry event, not a
     * claim that a retry already succeeded, and that a terminal failure emits none.
     */
    @Test fun `a retryable first failure schedules a retry and says so`() {
        // 2026-12-31: a 429 is retryable only against the server's own deadline (Codex
        // RetryPolicy::ServerDirected, protocol/src/error.rs:584-586), so the fixture now states one.
        // A 429 with no deadline surfaces at once, which ChatSessionRetryTest pins separately.
        val s = session(RateLimitedThenOk(retryAfter = "1"))
        s.send("hi")
        settle(s)
        assertEquals(1, kinds().count { it == CopilotDiag.Kind.RETRY_SCHEDULED })
    }

    @Test fun `pressing retry emits RETRY_STARTED from the real retry path`() {
        val s = session(RateLimitedThenOk())
        s.send("hi")
        settle(s)
        s.retry()
        settle(s)
        assertEquals(1, kinds().count { it == CopilotDiag.Kind.RETRY_STARTED })
    }

    @Test fun `the retry event carries the provider and no prompt text`() {
        val s = session(RateLimitedThenOk())
        s.send("hi")
        settle(s)
        s.retry()
        settle(s)
        val e = CopilotDiag.recent().first { it.kind == CopilotDiag.Kind.RETRY_STARTED }
        assertEquals("user retry", e.detail)
        assertTrue(e.name.isNotBlank())
        assertTrue(!e.detail.contains("hi"))
    }

    @Test fun `no retry event claims to be exhausted when failover never ran`() {
        val s = session(RateLimitedThenOk())
        s.send("hi")
        settle(s)
        s.retry()
        settle(s)
        // 2026-12-25: a retryable failure now schedules a retry by itself (Codex's shape), so the
        // scheduled event is expected. What must never appear is a claim that retries were
        // EXHAUSTED when failover never ran: that would be a fact nobody established.
        assertTrue(kinds().none { it == CopilotDiag.Kind.RETRY_EXHAUSTED })
    }

    @Test fun `a normal turn with no failure emits no retry event`() {
        val s = session(RateLimitedThenOk(failTimes = 0))
        s.send("hi")
        settle(s)
        assertTrue(kinds().none { it.name.startsWith("RETRY") })
    }
}
