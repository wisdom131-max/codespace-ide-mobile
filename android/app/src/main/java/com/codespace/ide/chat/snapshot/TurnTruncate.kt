package com.codespace.ide.chat.snapshot

import com.codespace.ide.chat.StoredMessage

/**
 * 2026-12-06 — the conversation half of a turn revert, decided without touching anything.
 *
 * Cline trims messages to the checkpoint and keeps the boundary user message
 * (`trimMessagesToCheckpoint`, `sdk/packages/core/src/session/checkpoint-restore.ts:246-251`);
 * OpenCode deletes from the boundary message onwards on commit, which removes the ask as well
 * (`session/projector.ts:1171-1200`). VN Code follows Cline, because the ask is what the user
 * typed to start the turn they are reverting, and losing it makes them retype it.
 *
 * Everything here is pure: it says which rows survive, and the caller does the writing.
 */
internal object TurnTruncate {

    /** How many stored messages survive a revert to [turnId]: the ask and everything before it. */
    fun keepCount(messages: List<StoredMessage>, turnId: String): Int {
        if (turnId.isBlank()) return -1
        // The ASK, not the last row of the turn: Cline's `findUserRunMessage` + `slice(0, index + 1)`
        // (`checkpoint-restore.ts:246-251`). Taking the last message of the turn would keep the
        // answer the revert is supposed to remove - the first version of this did exactly that and
        // the test caught it.
        val ask = messages.indexOfFirst { it.turnId == turnId && it.role == "user" }
        if (ask >= 0) return ask + 1
        // A turn with no user row (a continuation, or a row written before roles were stored) still
        // has a first message, and that is the boundary.
        val first = messages.indexOfFirst { it.turnId == turnId }
        return if (first < 0) -1 else first + 1
    }

    /** The messages that survive, in order. A boundary that cannot be found keeps everything. */
    fun survivors(messages: List<StoredMessage>, turnId: String): List<StoredMessage> {
        val keep = keepCount(messages, turnId)
        return if (keep < 0) messages else messages.take(keep)
    }

    /** The turn ids the surviving messages still reference, so the tree can drop the rest. */
    fun survivingTurns(messages: List<StoredMessage>): Set<String> =
        messages.mapNotNull { it.turnId.takeIf { id -> id.isNotBlank() } }.toSet()

    /**
     * Indices of the tree steps to keep: those whose turn survives, plus any step with no turn at
     * all (bookkeeping that belongs to the conversation rather than to a turn). A step of a
     * reverted turn is dropped, because its work has just been undone.
     */
    fun keptStepIndices(turnIds: List<String?>, survivingTurns: Set<String>): List<Int> {
        val out = ArrayList<Int>(turnIds.size)
        for (index in turnIds.indices) {
            val id = turnIds[index]?.trim().orEmpty()
            if (id.isEmpty() || survivingTurns.contains(id)) out.add(index)
        }
        return out
    }

    /** Boundaries at or before the reverted one survive; a later turn no longer exists. */
    fun survivingSnapshots(snapshots: List<TurnSnapshot>, boundaryMs: Long): List<TurnSnapshot> =
        if (boundaryMs <= 0L) snapshots else snapshots.filter { it.atMs <= boundaryMs }
}
