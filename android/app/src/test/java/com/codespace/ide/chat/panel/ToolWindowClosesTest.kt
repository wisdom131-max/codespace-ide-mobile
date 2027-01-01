package com.codespace.ide.chat.panel

import com.codespace.ide.engine.ChatTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-01 (owner: "being stuck affects all the tools so I don't think it's the problem").
 *
 * The bug this pins: `ChatUiState.runningTool` was written once and cleared nowhere, and
 * `StallPolicy.mayCount` is `runningTool.isEmpty() && !retryWaiting`. One tool call therefore
 * switched the stall clock off for the rest of the session, in every mode, because runTools is
 * shared by Ask, Edit and Agent. The clock is the only thing that notices a provider holding the
 * socket open and saying nothing.
 *
 * The batch path itself cannot run here: runTools refuses without an Android Context and the
 * Robolectric dependency was removed in G31's revert. So this drives the REAL session on the path
 * that is reachable (a turn), and pins the guard's consequence directly. The batch path is proven by
 * construction (the clear sits in the batch's finally) and by the device test.
 */
class ToolWindowClosesTest {

    private class PlainAnswer(private val text: String) : ChatTransport {
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> =
            flowOf(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"$text\"}]}]}}\n\n",
                "data: {\"candidates\":[{\"finishReason\":\"STOP\"}]}\n\n",
            )
    }

    private fun session(transport: ChatTransport) =
        ChatSession(
            "proj",
            { if (it == com.codespace.ide.chat.keys.SlotNaming.primarySlot("gemini")) "k-test" else null },
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            { transport },
        )

    private fun settle(s: ChatSession, ms: Long = 20_000) = runBlocking {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && s.ui.value.streaming) delay(20)
    }

    @Test
    fun aFinishedTurnLeavesNoToolWindowOpen() {
        val s = session(PlainAnswer("hello there"))
        s.send("hi")
        settle(s)
        assertEquals(
            "a closed turn must not claim a tool is running, or the stall clock never counts again",
            "",
            s.ui.value.runningTool,
        )
        assertTrue(
            "with the window shut the stall clock is allowed to count",
            StallPolicy.mayCount(s.ui.value.runningTool, retryWaiting = false),
        )
    }

    @Test
    fun aSecondTurnDoesNotInheritAWindow() {
        val s = session(PlainAnswer("again"))
        s.send("one")
        settle(s)
        s.send("two")
        settle(s)
        assertEquals("", s.ui.value.runningTool)
        assertTrue(StallPolicy.mayCount(s.ui.value.runningTool, retryWaiting = false))
    }

    @Test
    fun anOpenToolWindowSwitchesTheClockOff() {
        assertFalse(
            "this is the failure: one tool name disables the clock for the whole session",
            StallPolicy.mayCount("checkpoint", retryWaiting = false),
        )
        assertFalse(StallPolicy.mayCount("", retryWaiting = true))
        assertTrue(StallPolicy.mayCount("", retryWaiting = false))
    }
}
