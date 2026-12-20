package com.codespace.ide.agent

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * E8 (2026-12-20): what a task has actually cost, counted as state rather than narrated.
 *
 * The owner asked for one thing repeatedly: the copilot must not forget between turns. The same is
 * true of the numbers. Before this, the only counters were per-turn (TokenAccounting) and they died
 * with the turn, so a task that took twelve turns and two hundred steps looked identical to one that
 * took two. These counters are per conversation, written to disk, and shown to the OWNER in the tree
 * at the start of a turn. They are never injected into the model's prompt, because a model that is
 * told how expensive it has been starts writing shorter answers, which is not the point.
 *
 * A counter is only ever incremented by the event that happened. Nothing here estimates.
 */
internal object TaskCounters {

    private const val DIR = "chat/counters"

    data class Counts(
        val turns: Int = 0,
        val steps: Int = 0,
        val tokensIn: Long = 0L,
        val tokensOut: Long = 0L,
        val updatedAt: Long = 0L,
    )

    fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    /** A conversation id is used as a file name, so it is reduced to safe characters first. */
    fun fileFor(context: Context, conversationId: String): File =
        File(dir(context), conversationId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80) + ".json")

    fun load(context: Context, conversationId: String): Counts = loadFrom(fileFor(context, conversationId))

    fun loadFrom(file: File): Counts {
        if (!file.isFile) return Counts()
        return runCatching {
            val o = JSONObject(file.readText())
            Counts(
                turns = o.optInt("turns", 0),
                steps = o.optInt("steps", 0),
                tokensIn = o.optLong("tokensIn", 0L),
                tokensOut = o.optLong("tokensOut", 0L),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }.getOrDefault(Counts())
    }

    fun noteTurn(context: Context, conversationId: String, now: Long = System.currentTimeMillis()) {
        update(context, conversationId, now) { it.copy(turns = it.turns + 1) }
    }

    fun noteStep(context: Context, conversationId: String, now: Long = System.currentTimeMillis()) {
        update(context, conversationId, now) { it.copy(steps = it.steps + 1) }
    }

    fun noteUsage(
        context: Context,
        conversationId: String,
        inputTokens: Int,
        outputTokens: Int,
        now: Long = System.currentTimeMillis(),
    ) {
        if (inputTokens <= 0 && outputTokens <= 0) return
        update(context, conversationId, now) {
            it.copy(tokensIn = it.tokensIn + inputTokens, tokensOut = it.tokensOut + outputTokens)
        }
    }

    fun reset(context: Context, conversationId: String) {
        runCatching { fileFor(context, conversationId).delete() }
    }

    private fun update(
        context: Context,
        conversationId: String,
        now: Long,
        change: (Counts) -> Counts,
    ) {
        if (conversationId.isBlank()) return
        runCatching {
            val file = fileFor(context, conversationId)
            val next = change(loadFrom(file)).copy(updatedAt = now)
            val o = JSONObject()
                .put("turns", next.turns)
                .put("steps", next.steps)
                .put("tokensIn", next.tokensIn)
                .put("tokensOut", next.tokensOut)
                .put("updatedAt", next.updatedAt)
            file.parentFile?.mkdirs()
            file.writeText(o.toString())
        }
    }

    /** The one line the owner sees. Empty before anything has happened, so a fresh chat is silent. */
    fun summaryLine(counts: Counts): String {
        if (counts.turns == 0 && counts.steps == 0) return ""
        val parts = ArrayList<String>(3)
        parts.add(if (counts.turns == 1) "1 turn" else counts.turns.toString() + " turns")
        if (counts.steps > 0) parts.add(if (counts.steps == 1) "1 step" else counts.steps.toString() + " steps")
        val tokens = counts.tokensIn + counts.tokensOut
        if (tokens > 0) parts.add(RolloutBudget.formatUnits(tokens) + " tokens")
        return "This task: " + parts.joinToString(" \u00b7 ")
    }
}
