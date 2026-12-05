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
        is ChatRowModel.InfoNote -> row.kind != ChatRowModel.NoticeKind.WORK_STEP
        else -> true
    }
}
