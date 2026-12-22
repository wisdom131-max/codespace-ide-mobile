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

    /**
     * 2026-12-22 (owner): "after sending messages thrice or more because of being rate limited or no
     * reply the copilot loses context of what you were discussing about... then gets back to it if
     * you give him a hint."
     *
     * The window kept an assistant message only when it was DONE, so every failed send deleted the
     * answer that carried the discussion and left the owner's three questions with three "(no reply
     * produced)" markers. The words he was talking about were gone from the request, which is why a
     * hint that mentioned them brought the subject back. Codex keeps every item of a rollout,
     * aborted ones included, and trims by budget rather than by state, so a cut-off answer stays in
     * the conversation. Ours now does the same: the text it did produce stays, marked as unfinished,
     * and the no-reply marker is only for a turn that produced nothing at all.
     */
    const val CUT_OFF_SUFFIX = "\n\n(That answer was cut off before it finished.)"

    fun withFailedTurnMarkers(all: List<ChatMessage>): List<ChatMessage> {
        val out = ArrayList<ChatMessage>(all.size)
        var i = 0
        while (i < all.size) {
            val m = all[i]
            if (m.role != ChatRole.USER) {
                // An assistant message with real text and a finished state is part of the dialogue.
                if (m.text.isNotEmpty()) out.add(kept(m))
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
                if (a.text.isNotEmpty()) { out.add(kept(a)); answered = true }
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

    /**
     * A finished answer goes in as it is. An unfinished one keeps the words it did produce, with a
     * line saying it stopped early, so the next turn knows both what was said and that it is not the
     * whole answer. Nothing else about the message is changed.
     */
    private fun kept(m: ChatMessage): ChatMessage =
        if (m.state == MessageState.DONE) m
        else m.copy(text = m.text + CUT_OFF_SUFFIX, state = MessageState.DONE)
}
