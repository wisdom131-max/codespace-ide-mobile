package com.codespace.ide.agent.approval

import android.content.Context
import java.io.File

/**
 * 2026-12-06 - a pending approval is a DURABLE fact, not a dialog that dies with the process.
 *
 * The gate already published the pending call into `AgentFlowGate.pending`, a process-wide Compose
 * state, so a rotation was never the problem. What was lost is everything else: the record existed
 * only while a coroutine was suspended on a CompletableDeferred, so a process death, a crash or a
 * cancelled wait left nothing behind. The transcript then showed a turn that simply stopped, with no
 * statement that the app had been waiting for a decision on a named tool.
 *
 * This store is written when the card is published and removed when it settles, so the file's
 * existence means exactly one thing: a decision was pending when this process last stopped. On the
 * next session load the app says so in one line and clears it. Nothing is resumed and nothing is
 * re-run: the call was never executed, and claiming otherwise would be the lie this gate exists to
 * prevent.
 *
 * ONE SLOT is correct, not a limitation: the gate serialises approvals with a mutex, so at most one
 * card can be pending at a time.
 *
 * The format is a single line, pipe-separated, with newlines flattened, because the store must be
 * readable by a unit test on the JVM where `org.json` is a stub.
 */
object PendingApprovalStore {

    /** Older than this and the record is history rather than a live question. */
    const val MAX_AGE_MS = 24L * 60L * 60L * 1000L

    internal const val SEP = "|"
    internal const val FILE_NAME = "pending-approval.txt"

    data class Pending(
        val toolName: String,
        val argsSummary: String,
        val requestedAt: Long,
    )

    internal fun dir(context: Context): File = File(context.filesDir, "approval")

    internal fun file(context: Context): File = File(dir(context), FILE_NAME)

    /** Records the card that is about to be shown. Best effort: never fails a tool call. */
    fun record(
        context: Context,
        toolName: String,
        argsSummary: String,
        at: Long = System.currentTimeMillis(),
    ) = recordIn(dir(context), toolName, argsSummary, at)

    /** The card settled: approved, declined, timed out or cancelled. Nothing is pending now. */
    fun clear(context: Context) = clearIn(dir(context))

    // The *In half takes a directory so the rules are provable on the JVM without a Context, the
    // same shape FactsStore and ChatTranscript already use.

    fun recordIn(d: File, toolName: String, argsSummary: String, at: Long = System.currentTimeMillis()) {
        runCatching {
            if (!d.exists()) d.mkdirs()
            val line = listOf(at.toString(), flatten(toolName), flatten(argsSummary)).joinToString(SEP)
            File(d, FILE_NAME).writeText(line)
        }
    }

    fun clearIn(d: File) {
        runCatching { File(d, FILE_NAME).delete() }
    }

    /**
     * The pending record, or null when there is none, when it cannot be read, or when it is older
     * than [MAX_AGE_MS]. An unreadable record is treated as absent rather than guessed at.
     */
    fun load(context: Context, now: Long = System.currentTimeMillis()): Pending? =
        loadIn(dir(context), now)

    fun loadIn(d: File, now: Long = System.currentTimeMillis()): Pending? {
        val f = File(d, FILE_NAME)
        if (!f.exists()) return null
        val raw = runCatching { f.readText() }.getOrNull()?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val parts = raw.split(SEP)
        if (parts.size < 3) return null
        val at = parts[0].trim().toLongOrNull() ?: return null
        if (now - at > MAX_AGE_MS) return null
        val tool = parts[1].trim()
        if (tool.isEmpty()) return null
        return Pending(tool, parts[2].trim(), at)
    }

    /**
     * One sentence for the transcript. It says what was waiting, that nothing ran, and what the
     * user can do - it never claims the call happened or that a decision was made.
     */
    fun describe(p: Pending): String {
        val what = if (p.argsSummary.isBlank()) p.toolName else p.toolName + " - " + p.argsSummary
        return "The app closed while waiting for your approval of " + what + ". Nothing was run. " +
            "Send the request again if you still want it."
    }

    private fun flatten(text: String): String =
        text.replace('\n', ' ').replace('\r', ' ').replace(SEP, "/").trim().take(400)
}
