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

    const val VERDICT = "No reply came back"

    const val DETAIL =
        "The model finished without any text, so there was nothing to show. " +
            "Nothing was changed. Send again to retry, or switch model if it keeps happening."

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
