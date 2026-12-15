package com.codespace.ide.chat.panel

/**
 * 2026-12-15 (owner): "a normal message sent after the copilot finishes a turn must register the
 * switch, keep the old work as context rather than the plan, and act on the new direction". The
 * complaint was that a finished turn left the copilot still pointed at the old task, so a plain new
 * instruction read as a continuation of it.
 *
 * Research basis, from source rather than docs: Hermes treats "user sent a new message" as its own
 * interrupt reason with soft/hard stops and pending redirect queues (agent/interrupt_control.py),
 * and OpenClaw runs steering under an admission object with accepting/paused/closed phases that
 * hands withdrawn messages back to the composer (attempt-steering-admission.ts). Both solve the
 * mid-turn case; neither carries a task boundary across turns, so this is VN Code's own mechanism
 * and is deliberately small.
 *
 * It does one thing: when the new message is plainly a different task, the turn carries a block
 * saying the earlier work is context and not the plan. It never hides or deletes that work, and it
 * stays silent when the message is a continuation.
 */
internal object TaskSwitch {

    /** Marker so the model can tell this apart from the standing rules. */
    const val MARK = "TASK SWITCH (the owner has moved on)"

    /** Phrases that state a switch outright, so no scoring is needed. */
    private val EXPLICIT = listOf(
        "instead", "never mind", "nevermind", "forget it", "forget that", "drop that", "drop it",
        "stop that", "move on", "new task", "different task", "another task", "something else",
        "on second thought", "actually let's", "let's do something else", "change of plan",
        "different thing", "not that", "leave that", "park that", "later for that",
    )

    /** Words too common to prove two messages are about the same work. */
    private val STOP = setOf(
        "the", "a", "an", "and", "or", "but", "to", "of", "in", "on", "for", "with", "is", "are",
        "was", "were", "it", "its", "this", "that", "these", "those", "i", "we", "you", "me", "my",
        "do", "does", "did", "can", "could", "should", "would", "will", "please", "now", "then",
        "so", "just", "let", "lets", "us", "be", "have", "has", "had", "not", "no", "yes", "ok",
        "okay", "also", "from", "at", "as", "by", "if", "what", "how", "why", "when", "where",
    )

    private fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 && it !in STOP }

    /**
     * True when [current] is plainly a different task from [previous].
     *
     * Two ways in: an explicit switch phrase, or a message of at least three significant words that
     * shares no significant word with the previous ask. A short follow-up ("and the tests?", "why?")
     * therefore never counts, and neither does anything that reuses the old vocabulary.
     */
    fun detect(current: String, previous: String?): Boolean {
        val now = current.trim()
        if (now.isEmpty()) return false
        val lower = now.lowercase()
        if (EXPLICIT.any { lower.contains(it) }) return true
        val before = previous?.trim().orEmpty()
        if (before.isEmpty()) return false
        val nowWords = words(now)
        val beforeWords = words(before).toSet()
        if (nowWords.size < 3 || beforeWords.isEmpty()) return false
        return nowWords.none { it in beforeWords }
    }

    /** The block a switched turn carries. It keeps the old work, it only demotes it. */
    fun block(): String = MARK + ": the message below starts a different task from the one this " +
        "session was doing. Keep the earlier work as context - do not resume it, do not repeat it, " +
        "do not ask to finish it - and act on the new direction. If the new task needs something " +
        "from the earlier work, use it and say so."
}
