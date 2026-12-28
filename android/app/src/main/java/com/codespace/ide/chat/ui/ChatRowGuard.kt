package com.codespace.ide.chat.ui

/**
 * OWNER FIX (2026-11-28): the one rule that stops a blank row from painting.
 *
 * A note with no text still drew its background chip, so it reached the screen as a full-width
 * grey bar with nothing in it. The cause was a note source handing over "" instead of null; this
 * guard means no future source can repaint the same bar. Text-bearing rows are untouched.
 */
internal object ChatRowGuard {

    /** True when this row carries no text at all and must not be appended. */
    fun isBlankNote(row: ChatRowModel): Boolean = when (row) {
        is ChatRowModel.InfoNote -> row.text.isBlank()
        is ChatRowModel.AssistantStream -> row.text.isBlank()
        is ChatRowModel.User -> row.text.isBlank()
        else -> false
    }

    /**
     * OWNER REPORT (2026-12-04, twice): "grey boxes ... containing information" and "done-work and
     * other grey-box content moved into the thinking tree and the separate grey boxes removed".
     *
     * A work note is drawn TWICE today: once as its own card, and once inside the turn's tree
     * section (ThinkingPlacement anchors the run of work notes to that turn, and liveThinkingSteps
     * feeds the live header). The tree is the permanent record the owner asked for, so the card is
     * the copy that goes. App notices and engine verdicts keep their card: a failure must be visible
     * without expanding a section.
     */
    fun isDrawnAsCard(row: ChatRowModel): Boolean = when (row) {
        // 2026-12-28 (owner, third time: "I said I didn't want the grey box at all and you only
        // removed it for ask mode I want it out of all", and "I don't want anything leaking or
        // unfunctional"). NO notice is drawn as a card in ANY mode any more, whatever its kind:
        // work notes live in the thinking tree, app notices and engine verdicts live in the
        // diagnostics log, and the conversation carries messages only. The FACT is never dropped -
        // appendRow records every non-work note in CopilotDiag as it arrives - so a failure is still
        // reported, in the place he asked for it, not as a bubble over his work.
        // 2026-12-30: both kinds are drawn, for two different reasons. WARNING is Codex's
        // warning family, drawn in history as its own cell (new_warning_event). OUTCOME is an
        // ending the reader must see, drawn as a plain line. Everything else stays in the log
        // and the tree.
        is ChatRowModel.InfoNote -> row.kind == ChatRowModel.NoticeKind.WARNING ||
            row.kind == ChatRowModel.NoticeKind.OUTCOME
        else -> true
    }
}
