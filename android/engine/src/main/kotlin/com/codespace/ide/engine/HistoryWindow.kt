package com.codespace.ide.engine

/**
 * OWNER FIX (2026-11-29): which messages the next request carries, and what a failed turn leaves.
 *
 * A turn is a user message followed by the model's answer. When that answer is missing, empty or
 * errored, the old filter dropped it and the user message was left standing next to the following
 * one, so the model could not tell the earlier request had been attempted. VS Code keeps the turn in
 * history and attaches the result to it. Here the turn stays, with a short marker where the answer
 * should be, so the model knows the request was made and did not get an answer.
 *
 * The marker is deliberately plain and carries no error text, status code or URL: nothing from a
 * provider response can reach a later request through it.
 */
internal object HistoryWindow {

    const val NO_REPLY_MARKER =
        "(No reply was produced for the previous message, so it was not completed.)"

    fun withFailedTurnMarkers(all: List<ChatMessage>): List<ChatMessage> {
        val out = ArrayList<ChatMessage>(all.size)
        var i = 0
        while (i < all.size) {
            val m = all[i]
            if (m.role != ChatRole.USER) {
                // An assistant message with real text and a finished state is part of the dialogue.
                if (m.state == MessageState.DONE && m.text.isNotEmpty()) out.add(m)
                i++
                continue
            }
            if (m.state != MessageState.DONE || m.text.isEmpty()) { i++; continue }
            out.add(m)
            // Look at the answer slot for this user message: every assistant message up to the next
            // user message belongs to this turn.
            var j = i + 1
            var answered = false
            while (j < all.size && all[j].role != ChatRole.USER) {
                val a = all[j]
                if (a.state == MessageState.DONE && a.text.isNotEmpty()) { out.add(a); answered = true }
                j++
            }
            // The newest user message is the one being sent right now; it has no answer YET and
            // must not be given a marker. Every earlier unanswered message does.
            val isNewest = j >= all.size
            if (!answered && !isNewest) {
                out.add(ChatMessage(id = m.id + "-noreply", role = ChatRole.ASSISTANT, text = NO_REPLY_MARKER, state = MessageState.DONE))
            }
            i = j
        }
        return out
    }
}
