package com.codespace.ide.agent

/**
 * D6 (2026-12-20): the rollout token budget, copied from Codex's `rollout_budget.rs`.
 *
 * WHY THIS EXISTS AFTER ALL THE CAPS CAME OUT: every other cap I removed was invented by me and
 * measured nothing. This one is different in kind. Codex ships it (`core/src/rollout_budget.rs`,
 * `RolloutBudgetConfig` in `core/src/config/mod.rs`), it is measured in money rather than in
 * rounds, and their default is `enforce_limit = true`: "Stop when the shared budget is exhausted."
 *
 * MATCHED STEP FOR STEP from their source:
 *  - `remaining_units = limit - posted`, where posted is WEIGHTED: sampling (output) tokens count
 *    at full weight and prefill (input) tokens count lower, because the prefix is cacheable.
 *  - a reminder fires when the number of REMINDER THRESHOLDS already reached grows past the
 *    number already delivered (`reminder_index`), or when a new context window starts and
 *    `reminder_at_context_start` is set. Thresholds are counted, never compared by equality, so a
 *    burst that jumps two thresholds still produces one reminder and the index records both.
 *  - delivery is marked only AFTER the reminder was really inserted, so a turn cancelled between
 *    the two does not lose its warning.
 *  - enforcement DECLINES NEW WORK (`stop_new_work`) rather than killing what is running, so
 *    nothing is ever left half-written.
 *
 * DELIBERATE DIVERGENCE, and the reason it is safe to switch on: Codex takes its limit from
 * per-model defaults I cannot see. Ours defaults to a ceiling far above a real session (see
 * [DEFAULT_LIMIT_UNITS]) so normal work never meets it, and the reminders do the useful part.
 * The numbers are one constant each; nothing else in the app imposes a limit.
 */
object RolloutBudget {

    /** Weighted units. 20M is roughly 20M output tokens: a session of hundreds of turns. */
    const val DEFAULT_LIMIT_UNITS: Long = 20_000_000L

    /** Reminder thresholds, in remaining units, largest first: their `reminder_at_remaining_tokens`. */
    val DEFAULT_REMINDERS: List<Long> = listOf(1_000_000L, 250_000L, 50_000L)

    /** Prefill is mostly cacheable, so it weighs less than what the model writes. */
    const val PREFILL_WEIGHT: Double = 0.2
    const val SAMPLING_WEIGHT: Double = 1.0

    data class Config(
        val limitUnits: Long = DEFAULT_LIMIT_UNITS,
        val enforceLimit: Boolean = true,
        val reminders: List<Long> = DEFAULT_REMINDERS,
        val reminderAtContextStart: Boolean = true,
        val prefillWeight: Double = PREFILL_WEIGHT,
        val samplingWeight: Double = SAMPLING_WEIGHT,
    )

    private data class State(
        var posted: Double = 0.0,
        var deliveredIndex: Int = 0,
        var windowId: String? = null,
        var exhausted: Boolean = false,
    )

    private val states = HashMap<String, State>()
    private val lock = Any()
    private var config: Config = Config()

    fun configure(next: Config) {
        synchronized(lock) { config = next }
    }

    fun currentConfig(): Config = synchronized(lock) { config }

    /** What the model is told, in the app's voice. Empty when nothing is due. */
    fun reminderText(remaining: Long): String =
        "Token budget: about " + formatUnits(remaining) + " units left in this rollout. That is " +
            "enough to finish the step you are on, not to start a new task. When it runs out the " +
            "rollout stops on its own and says where the work stands."

    /** What the owner is told when the ceiling is reached. Never a mid-sentence cut. */
    fun exhaustedText(limit: Long): String =
        "This rollout has used its whole token budget (" + formatUnits(limit) + " units). I stopped " +
            "before starting new work rather than leave an answer half-written. The work so far is " +
            "saved; the plan says where it stands."

    fun formatUnits(units: Long): String {
        fun trim(v: Double): String {
            val oneDp = Math.round(v * 10.0) / 10.0
            return if (oneDp == Math.floor(oneDp)) oneDp.toLong().toString() else oneDp.toString()
        }
        return when {
            units >= 1_000_000L -> trim(units / 1_000_000.0) + "M"
            units >= 1_000L -> trim(units / 1_000.0) + "k"
            else -> units.toString()
        }
    }

    /** Their weighting, in one place so the tests can pin it. */
    fun weigh(inputTokens: Int, outputTokens: Int, cfg: Config = config): Double =
        inputTokens.toDouble() * cfg.prefillWeight + outputTokens.toDouble() * cfg.samplingWeight

    fun onUsage(sessionId: String, inputTokens: Int, outputTokens: Int, cfg: Config = config) {
        if (sessionId.isBlank()) return
        val add = weigh(inputTokens, outputTokens, cfg)
        synchronized(lock) {
            val s = states.getOrPut(sessionId) { State() }
            s.posted += add
            if (cfg.enforceLimit && s.posted > cfg.limitUnits) s.exhausted = true
        }
    }

    fun posted(sessionId: String): Long = synchronized(lock) {
        (states[sessionId]?.posted ?: 0.0).toLong()
    }

    fun remaining(sessionId: String, cfg: Config = config): Long =
        (cfg.limitUnits - posted(sessionId)).coerceAtLeast(0L)

    fun isExhausted(sessionId: String): Boolean = synchronized(lock) {
        states[sessionId]?.exhausted == true
    }

    /**
     * The pending reminder, or null. [windowId] changes when the context window is compacted or a
     * new turn starts, which is what makes `reminder_at_context_start` meaningful.
     */
    fun pendingReminder(sessionId: String, windowId: String, cfg: Config = config): String? {
        if (sessionId.isBlank()) return null
        val s = synchronized(lock) { states.getOrPut(sessionId) { State() } }
        val left = remaining(sessionId, cfg)
        val index = cfg.reminders.count { left <= it }
        val crossed = index > s.deliveredIndex
        val newWindow = cfg.reminderAtContextStart && s.windowId != windowId
        if (!crossed && !newWindow) return null
        return reminderText(left)
    }

    /** Marked only after the text really went into the instruction. */
    fun markReminderDelivered(sessionId: String, windowId: String, cfg: Config = config) {
        val left = remaining(sessionId, cfg)
        val index = cfg.reminders.count { left <= it }
        synchronized(lock) {
            val s = states.getOrPut(sessionId) { State() }
            s.deliveredIndex = maxOf(s.deliveredIndex, index)
            s.windowId = windowId
        }
    }

    fun reset(sessionId: String) {
        synchronized(lock) { states.remove(sessionId) }
    }

    /** Tests and a new conversation both need this: no budget state leaks between sessions. */
    fun clearAll() {
        synchronized(lock) { states.clear() }
    }
}
