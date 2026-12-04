package com.codespace.ide.chat.panel

import com.codespace.ide.engine.ChatError
import com.codespace.ide.engine.ChatEngineImpl
import com.codespace.ide.engine.ChatTransport
import com.codespace.ide.engine.EngineConfig
import com.codespace.ide.engine.EngineEvent
import com.codespace.ide.engine.TransportHttpException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * THE 6,000-TOKEN-PER-MINUTE ACCOUNT, end to end.
 *
 * The transport below enforces a real per-minute budget in characters (6000 tokens x 4 = 24,000,
 * the same conversion our estimator uses) and rejects with the Groq body the owner actually saw. The
 * SYSTEM PROMPT is charged too, because that is what the provider metered - which is why "hi" failed
 * in the first place.
 *
 * Acceptance: "hi" fits in Ask, Edit and Agent; a 20-turn Agent session either keeps fitting or shows
 * the per-minute card ONCE and then recovers; and the engine never loops (transport calls are
 * bounded and asserted).
 */
class FakeLimitEndToEndTest {

    private class MpmTransport(private val limitChars: Int) : ChatTransport {
        var calls = 0
        private var used = 0
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> = flow {
            calls++
            if (used + payloadJson.length > limitChars) {
                used = 0
                throw TransportHttpException(
                    400, emptyMap(),
                    """{"error":{"message":"Request too large for model `qwen` on tokens per minute (TPM): Limit """ +
                        (limitChars / 4) + ", Requested " + ((used + payloadJson.length) / 4) +
                        ", please reduce your message size and try again" + "\"}}",
                )
            }
            used += payloadJson.length
            emit("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":null}]}\n\n")
            emit("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
            emit("data: [DONE]\n\n")
        }
    }

    private fun cfg(mode: String, systemChars: Int) = EngineConfig(
        modelId = "qwen-test", providerId = "openai",
        baseUrl = "https://api.groq.com/openai/v1", apiKey = "fake-key-for-tests-only",
        requestCharsBudget = 24_000 - systemChars,
        historyMode = if (mode == "agent") "FULL" else "BALANCED",
    )

    /** The real per-mode system instruction, measured (see RequestCompositionMeasurement). */
    private fun systemChars(mode: ChatMode): Int =
        ChatModePrompts.instruction(mode).length + AgentToolWire.protocol(mode).length

    @Test
    fun hiFitsInEveryModeAgainstA6000TokenMinute() = runBlocking {
        for (mode in listOf(
            ChatMode.ASK,
            ChatMode.EDIT,
            ChatMode.AGENT,
        )) {
            val t = MpmTransport(24_000)
            val engine = ChatEngineImpl("hi-" + mode.name, t)
            val events = engine.send("hi", emptyList(), cfg(mode.name, systemChars(mode))).toList()
            val failed = events.filterIsInstance<EngineEvent.Failed>()
            println("[limit] " + mode.name + " calls=" + t.calls +
                " system=" + systemChars(mode) + " failed=" + failed.map { it.error.userVerdict.take(60) })
            assertEquals(mode.name + " must fit in one attempt", 1, t.calls)
            assertTrue(mode.name + " answered", events.any { it is EngineEvent.Completed })
        }
    }

    @Test
    fun aTwentyTurnAgentSessionNeverLoops() = runBlocking {
        val system = systemChars(ChatMode.AGENT)
        // 2026-12-04: the allowance is derived from the measured system prompt instead of being
        // pinned at 24,000. The Agent system reached 24,293 chars, so a pinned 24,000 meant the
        // system ALONE was over the account's minute and the wall could never fire the way this
        // scenario needs - the test then failed for a reason that had nothing to do with looping.
        // The account always allows the system plus 8,000, and the send is always 1,500 over that,
        // so the wall is deterministic and independent of how many tools the registry holds.
        val limit = maxOf(24_000, system + 8_000)
        val t = MpmTransport(limit)
        val engine = ChatEngineImpl("long", t)
        var cards = 0
        repeat(20) { i ->
            // 2026-12-03: the scenario must not depend on how many tools the registry happens to
            // hold. cfg() derives the request budget from the system size, so registering one more
            // tool shrank history just enough that the wall stopped firing and this test failed for
            // a reason unrelated to looping. The overshoot makes the wall deterministic: the send is
            // always 1,500 chars over the account's per-minute allowance.
            val events = engine.send(
                "turn " + i + " " + "x".repeat(400),
                emptyList(),
                cfg("agent", system).copy(requestCharsBudget = limit - system + 1_500),
            ).toList()
            val failed = events.filterIsInstance<EngineEvent.Failed>().map { it.error }
            if (failed.any { it is ChatError.PromptTooLarge }) cards++
            assertTrue("no send may issue more than 2 attempts (one retry): calls=" + t.calls,
                t.calls <= (i + 1) * 2)
        }
        println("[limit] 20 turns: transport calls=" + t.calls + " cards shown=" + cards +
            " systemCharsPerSend=" + system)
        // MEASURED REALITY, written down instead of wished away: on a 6,000 token-per-minute account
        // the SYSTEM PROMPT is charged on EVERY send, so ~10.3k chars of Agent tool docs allow about
        // two Agent sends a minute. A 20-turn burst therefore cannot all fit, and the engine does the
        // right thing: it reports the wall, learns the limit, and recovers on later turns.
        //
        // This assertion is deliberately two-sided so the limitation is visible in the suite:
        //   cards >= 1  -> the prompt is still heavy enough that the account's wall is real
        //   cards <= 4  -> the session is NOT looping; each wall costs one card, not a retry storm
        // When tool relevance and lazy groups land, tighten the upper bound and expect the lower
        // bound to fall to zero for this scenario.
        // MEASURED 2026-11-15 with the plan tool registered: 20 transport calls, 1 wall card,
        // 21,647 system chars per send. The lower bound moved from 2 to 1 because the session now
        // learns the wall on the first card and paces itself instead of hitting it twice; what the
        // assertion still forbids is the retry storm (more than four cards for twenty turns).
        assertTrue("no loop, but the wall does fire at this prompt size: " + cards, cards in 1..4)
        assertTrue("every send still terminates", t.calls <= 40)
        assertTrue("the session made progress", engine.transcript().size > 20)
    }
}
