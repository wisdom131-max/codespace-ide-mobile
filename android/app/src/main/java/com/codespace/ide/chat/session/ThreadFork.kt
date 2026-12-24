package com.codespace.ide.chat.session

/**
 * 2026-12-24 (owner: "Complete the remaining 8", board row "thread fork and replay").
 *
 * Codex can fork a thread at a point and replay a turn (codex-rs app-server thread/fork,
 * thread/replay). The app had TurnRevert and TurnTruncate, which CHANGE the one conversation, and
 * SessionLineage, which records that one chat came from another, but no way to branch: trying a
 * different approach meant destroying the one you had.
 *
 * These are the rules, pure and testable. A fork copies messages 0..cut INCLUSIVE into a new
 * conversation and leaves the original untouched; a replay re-runs the user message at a row,
 * dropping everything after it in THIS conversation, because a discarded branch must never be
 * sent to the model again.
 */
object ThreadFork {

    /** Added to the copied title so the list shows two chats, not two of the same name. */
    const val SUFFIX = " (fork)"

    const val MAX_TITLE = 60

    /**
     * The last message a fork copies, or -1 when there is nothing to copy. [upto] is a message
     * index from the model's point of view; out-of-range values clamp rather than throw, because a
     * model asking for 999 messages means "all of them".
     */
    fun cutIndex(count: Int, upto: Int?): Int {
        if (count <= 0) return -1
        val asked = upto ?: (count - 1)
        return asked.coerceIn(0, count - 1)
    }

    /** The messages a fork copies: everything up to and including [cut]. */
    fun <T> messagesToCopy(all: List<T>, upto: Int?): List<T> {
        val cut = cutIndex(all.size, upto)
        return if (cut < 0) emptyList() else all.subList(0, cut + 1).toList()
    }

    /** "Plan the release" -> "Plan the release (fork)". Blank stays blank rather than "null". */
    fun titleFor(original: String?): String {
        val base = original?.trim().orEmpty()
        if (base.isEmpty()) return "Forked chat"
        val room = (MAX_TITLE - SUFFIX.length).coerceAtLeast(1)
        val trimmed = if (base.length > room) base.take(room).trimEnd() else base
        return trimmed + SUFFIX
    }

    /**
     * Which row a replay re-runs. [upto] is honoured only when it IS a user row; otherwise the
     * nearest earlier user row is used, so asking to replay an assistant row does the obvious thing
     * instead of refusing. -1 means there is nothing to replay.
     */
    fun replayTarget(count: Int, upto: Int?, isUser: (Int) -> Boolean): Int {
        if (count <= 0) return -1
        val start = (upto ?: (count - 1)).coerceIn(0, count - 1)
        var i = start
        while (i >= 0) {
            if (isUser(i)) return i
            i--
        }
        return -1
    }
}
