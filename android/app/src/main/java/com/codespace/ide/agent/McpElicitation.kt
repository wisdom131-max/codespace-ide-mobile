package com.codespace.ide.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 2026-12-19 (owner, "fill up all the gaps"): elicitation.
 *
 * An MCP server can stop and ask the human something mid-call, for example which repository to
 * read or whether to continue. Nothing in the app could answer, so the server got a refusal and
 * gave up. This holds the question until the chat panel shows it, and the answer is what the
 * server receives. A question nobody answers inside the window is DECLINED rather than left
 * hanging, because a server waiting forever is worse than a server told no.
 */
object McpElicitation {

    class Ask(
        val server: String,
        val message: String,
        val reply: CompletableDeferred<String?>,
    )

    var pending: Ask? by androidx.compose.runtime.mutableStateOf(null)
        private set

    /**
     * Ask the owner. Returns their text, or null when they decline or nobody answers in time.
     * Only one question is held at a time: a second server asking while one is on screen waits its
     * turn, so an answer can never be attributed to the wrong question.
     */
    suspend fun ask(server: String, message: String, timeoutMs: Long = 180_000L): String? {
        val gate = Any()
        val mine: Ask
        synchronized(gate) {
            while (pending != null) {
                Thread.sleep(120L)
            }
            mine = Ask(server, message, CompletableDeferred())
            pending = mine
        }
        val answer = withTimeoutOrNull(timeoutMs) { mine.reply.await() }
        if (pending === mine) pending = null
        return answer
    }

    /** Called by the panel. Null declines; any text is the answer. */
    fun answer(text: String?) {
        pending?.reply?.complete(text)
        pending = null
    }
}
