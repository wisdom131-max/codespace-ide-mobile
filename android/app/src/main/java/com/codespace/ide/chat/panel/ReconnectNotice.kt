package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel

/**
 * 2026-12-27 (owner: "I love them but I don't want them to count separately I want just one box and
 * updates the numbers and also it should be able to clear off when the network is back not permanent
 * but the information is permanent though").
 *
 * One row, not one per attempt. Codex shows a single "Reconnecting... n/max" line and replaces it as
 * the count moves; a transcript that keeps every attempt turns a two-second blip into five boxes the
 * reader has to scroll past. The FACT stays: every attempt is still written to CopilotDiag by the
 * caller, so the log keeps what the chat no longer repeats.
 *
 * Pure, so the row surgery is testable without a composition.
 */
internal object ReconnectNotice {

    /** The prefix every reconnect row starts with, and the only thing this object matches on. */
    const val PREFIX = "Reconnecting..."

    private fun isNotice(row: ChatRowModel): Boolean =
        row is ChatRowModel.InfoNote && row.text.startsWith(PREFIX)

    /**
     * The rows after this update. [text] null means the connection is back: the notice is removed
     * rather than left behind as history, because it described a state and that state has ended.
     */
    fun apply(rows: List<ChatRowModel>, text: String?): List<ChatRowModel> {
        // 2026-12-29: this used to ADD the notice row, which is what made "Reconnecting... n/5" behave
        // like a dialog that outlived its turn. It can no longer add anything: its only remaining job
        // is to remove a row written by an older build, so a restored transcript heals instead of
        // showing a stale attempt number.
        return rows.filterNot { isNotice(it) }
    }
}
