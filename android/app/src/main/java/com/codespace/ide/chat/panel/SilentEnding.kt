package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel

/**
 * 2026-12-28 (owner: "I just sent hi and the copilot showed the streaming button for a split second
 * and didn't give a reply at all").
 *
 * A turn may not end in silence. Two of our own paths produced exactly that: an answer whose visible
 * text was empty (a reply that was nothing but protocol, or nothing at all) was appended as a blank
 * row and dropped, and an ending explained only by a notice was not painted at all.
 *
 * Codex's shape, read in its source: the terminal event carries the reason
 * (`TurnCompleteEvent.error`, "Terminal error details when the turn completed unsuccessfully",
 * protocol/src/protocol.rs:2523-2534), a failed or interrupted turn is a first-class status that the
 * transcript keeps rather than drops (`tui/src/app/history_completion.rs:30`), and errors are drawn
 * as their own cells (`history_cell::new_error_event`). So the ending here is a stated one: a verdict
 * the reader can see, with the reason, and the same reason on the turn's completion event.
 */
internal object SilentEnding {

    /**
     * 2026-12-28 (owner: "the no reply for previous message stuff is so annoying and since others
     * don't have it I don't want it"). The first wording was mine: a headline plus advice to send
     * again. Codex's shape is an error cell carrying the terminal error and nothing else, so this is
     * one factual line with no advice, no "send again", and no claim about a previous message.
     */
    const val VERDICT = "The turn ended without text"

    const val DETAIL = "The model finished without any text in its reply, so nothing was shown."

    /**
     * The reason string for a terminal answer that carries no visible text, or null when the ending
     * is a real answer.
     *
     * @param isAnswer the decision ends the turn as an answer (a refusal or a wrap-up is its own row)
     * @param visibleText the text that would reach the reader
     */
    fun errorFor(isAnswer: Boolean, visibleText: String): String? =
        if (isAnswer && visibleText.isBlank()) DETAIL else null

    /** The row that makes the ending visible. A failure row, never a grey note. */
    fun row(): ChatRowModel.Failed =
        ChatRowModel.Failed(VERDICT, DETAIL, canRetry = true)
}
