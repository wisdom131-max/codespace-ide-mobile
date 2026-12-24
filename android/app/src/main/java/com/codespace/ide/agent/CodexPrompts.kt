package com.codespace.ide.agent

import android.content.Context
import java.io.File

/**
 * 2026-12-24 (owner: "implement the remaining 14 rows"). Codex ships these as markdown files that are
 * read at run time; ours were prose in a report. They are now verbatim assets under
 * assets/codex-prompts/ (copied from codex-rs/prompts/templates), read once and cached, so the text
 * the app uses is Codex's own text and not a paraphrase of it.
 *
 * Read-only: nothing here decides anything. The consumers are CompactionRunner (compact_prompt),
 * GuardianJudge (guardian_policy + guardian_classifier), ReviewPass (review_rubric), the persistent
 * mode block and the voice session prompts.
 */
object CodexPrompts {

    private val cache = HashMap<String, String>()

    private fun read(context: Context, name: String): String {
        cache[name]?.let { return it }
        val text = runCatching {
            context.assets.open("codex-prompts/$name").bufferedReader().use { it.readText() }
        }.getOrElse { "" }
        cache[name] = text
        return text
    }

    fun compactPrompt(context: Context) = read(context, "compact_prompt.md")
    fun compactSummaryPrefix(context: Context) = read(context, "compact_summary_prefix.md")
    fun guardianPolicy(context: Context) = read(context, "guardian_policy.md")
    fun guardianClassifier(context: Context) = read(context, "guardian_classifier.md")
    fun reviewRubric(context: Context) = read(context, "review_rubric.md")
    fun persistentMode(context: Context) = read(context, "persistent_mode.md")
    fun realtimeBackend(context: Context) = read(context, "realtime_backend.md")
    fun realtimeStart(context: Context) = read(context, "realtime_start.md")
    fun realtimeEnd(context: Context) = read(context, "realtime_end.md")
    fun approvedPrefixes(context: Context) = read(context, "approved_prefixes.md")

    /** The approval-regime text for a policy name, or "" when the name is unknown. */
    fun approvalPolicy(context: Context, name: String): String = read(
        context,
        "approval_" + name.trim().lowercase().replace('-', '_').replace(' ', '_') + ".md",
    )

    /** The sandbox-mode text for a mode name, or "" when the name is unknown. */
    fun sandboxMode(context: Context, name: String): String = read(
        context,
        "sandbox_" + name.trim().lowercase().replace('-', '_').replace(' ', '_') + ".md",
    )

    /** Test seam: the asset directory exists and holds the files the consumers ask for. */
    fun available(filesDir: File): List<String> =
        File(filesDir, "codex-prompts").list()?.toList() ?: emptyList()
}
