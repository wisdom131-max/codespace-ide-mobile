package com.codespace.ide.chat.provider

import java.io.File

/**
 * 2026-12-06 - Hard item 18: a tool run that stops mid-step must say where it stopped.
 *
 * The turn boundary record (TurnSnapshot) answers "what did this turn end up doing". It cannot answer
 * the one question a crash leaves behind: which call was IN FLIGHT when the process died, and did it
 * land. Without that, the next session can only guess, and guessing on a side effect is the failure
 * this app already forbids: a possibly-successful operation must be verified, never repeated.
 *
 * So each step is journalled twice, once before the executor is reached and once after it returns,
 * and the journal is durable. A step left at STARTED, or finished as UNCERTAIN, is the honest answer
 * to "where did it stop". On the next load the app reports that step and settles it. It never re-runs
 * the call: the same rule that governs a lost provider response governs a lost process.
 *
 * Deliberate limits:
 *  - Only the tool name, the call id and a digest of the arguments are kept, never the arguments.
 *    An argument can carry a token or a file body, and a journal that persists either is a leak.
 *  - One turn's steps at a time: a new turn starts a new journal, because a half-finished turn from
 *    two days ago is history, not a question about right now.
 *  - The file is bounded and rewritten whole, so a long turn cannot grow it without limit on a phone.
 */
object ToolRunJournal {

    enum class Step {
        STARTED, OK, FAILED, UNCERTAIN,
        /**
         * The step is still unknown, and the app has already said so. Distinct from UNCERTAIN so the
         * finding is reported once instead of on every load, and distinct from every settled state
         * because nothing was learned: it records that the user was told, not what happened.
         */
        REPORTED,
    }

    data class Record(
        val turnId: String,
        val index: Int,
        val callId: String,
        val tool: String,
        val step: Step,
        val at: Long,
    )

    internal const val SEP = "\t"
    internal const val FILE_NAME = "tool-run.tsv"
    internal const val MAX_RECORDS = 200

    internal fun file(d: File): File = File(d, FILE_NAME)

    /**
     * How a finished call is journalled, read from the SAME text the user sees, so the journal and
     * the transcript cannot disagree about whether a call was unsure.
     */
    fun classify(output: String): Step = when {
        // Same rule the rest of the app uses: the unsure marker is matched without case, so a
        // lowercased result cannot be journalled as a success.
        output.startsWith(ToolResultNormaliser.UNCERTAIN_PREFIX, ignoreCase = true) -> Step.UNCERTAIN
        output.startsWith("FAILED") -> Step.FAILED
        // B4 (2026-12-19, owner: "it should know if a work is completed before it can continue").
        // A command that exited non-zero was journalled as OK, because the only failure signals were
        // the literal words "FAILED" and the unsure marker. The executor has always written
        // "Exit code N" as the first line of a failed run, and nothing read it.
        output.startsWith("Exit code ") -> {
            val code = output.removePrefix("Exit code ").lineSequence().first().trim().toIntOrNull()
            if (code != null && code != 0) Step.FAILED else Step.OK
        }
        else -> Step.OK
    }

    fun appendIn(d: File, record: Record) {
        runCatching {
            if (!d.exists()) d.mkdirs()
            val kept = loadIn(d).filterNot {
                it.turnId == record.turnId && it.index == record.index && it.callId == record.callId
            }
            val all = (kept + record).takeLast(MAX_RECORDS)
            file(d).writeText(all.joinToString("\n") { line(it) } + "\n")
        }
    }

    fun loadIn(d: File): List<Record> {
        val f = file(d)
        if (!f.exists()) return emptyList()
        val raw = runCatching { f.readText() }.getOrNull() ?: return emptyList()
        return raw.lineSequence().mapNotNull { parse(it) }.toList()
    }

    /** The newest turn in the journal, or null when it is empty. */
    fun lastTurnIdIn(d: File): String? = loadIn(d).lastOrNull()?.turnId

    /**
     * The step a stopped turn left behind, or null when the last turn finished every step it started.
     *
     * A step that is still STARTED never came back from the executor. An UNCERTAIN step came back
     * without a trustworthy answer. Both mean the same thing to a caller: do not repeat it blindly.
     */
    fun unfinishedIn(d: File): Record? {
        val all = loadIn(d)
        val turn = all.lastOrNull()?.turnId ?: return null
        val steps = all.filter { it.turnId == turn }
        // Last word per call wins: STARTED then OK is a finished call.
        val lastPerCall = steps.groupBy { it.callId }.mapValues { (_, v) -> v.last() }
        return lastPerCall.values
            .filter { it.step == Step.STARTED || it.step == Step.UNCERTAIN }
            .minByOrNull { it.index }
    }

    /** Settles a step after it has been reported, so the same finding is not repeated every load. */
    fun settleIn(d: File, record: Record, step: Step = Step.REPORTED) {
        appendIn(d, record.copy(step = step, at = System.currentTimeMillis()))
    }

    /**
     * One sentence for the transcript. It names the tool and the call, says the outcome is unknown,
     * and says nothing was repeated - it never claims the call failed or succeeded.
     */
    fun describe(record: Record): String {
        val what = if (record.tool.isBlank()) "a tool call" else record.tool
        val why = if (record.step == Step.STARTED) {
            "the app stopped while " + what + " was running"
        } else {
            "the app could not confirm what " + what + " did"
        }
        return "The previous turn ended because " + why + ". Nothing was repeated, because its " +
            "effect is unknown. Check the result before asking again."
    }

    private fun line(r: Record): String =
        listOf(r.turnId, r.index.toString(), r.callId, r.tool, r.step.name, r.at.toString())
            .joinToString(SEP) { flatten(it) }

    private fun parse(raw: String): Record? {
        if (raw.isBlank()) return null
        val p = raw.split(SEP)
        if (p.size < 6) return null
        val index = p[1].trim().toIntOrNull() ?: return null
        val step = Step.entries.firstOrNull { it.name == p[4].trim() } ?: return null
        val at = p[5].trim().toLongOrNull() ?: return null
        return Record(p[0].trim(), index, p[2].trim(), p[3].trim(), step, at)
    }

    private fun flatten(text: String): String =
        text.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim().take(120)
}
