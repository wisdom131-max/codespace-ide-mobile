package com.codespace.ide.chat.panel

/**
 * 2026-12-18 (owner): "I want to know if the work the copilot does can be made visible if I ask, and
 * also hidden on default so he can do work but I can't see it unless I ask him."
 *
 * So this is a visibility rule with a deliberate default, kept out of the settings object so it can
 * be unit-tested without an Android context. Two consequences worth stating, because they are the
 * whole point rather than an implementation detail:
 *
 *  - Hidden means the row is NOT BUILT. A collapsed section still announces that work happened, and
 *    he asked for work he cannot see. The transcript carries the answer and nothing else.
 *  - The work is still recorded and still runs. Hiding is a view, never a change to what the turn
 *    does, so nothing about a hidden turn is lost or skipped.
 */
internal object WorkVisibility {

    /** Hidden unless the owner asked. The one value this rule must never drift from. */
    const val DEFAULT = false

    /** A stored preference, or the default when nothing has been chosen yet. */
    fun show(stored: Boolean?): Boolean = stored ?: DEFAULT

    /** What the composer's /work command says, so the two states are never confused. */
    fun describe(on: Boolean): String = if (on) {
        "Work is visible: each turn's steps, commands and output appear above its reply. " +
            "Send /work again to hide them."
    } else {
        "Work is hidden: the copilot still runs and records what it does, but it stays out of the " +
            "transcript until you ask. Send /work to see it."
    }
}
