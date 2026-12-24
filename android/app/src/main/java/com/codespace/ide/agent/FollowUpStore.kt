package com.codespace.ide.agent

import android.content.Context

/**
 * 2026-12-24 (owner: "complete the remaining 8", and his standing rule that a new copilot behaviour
 * must be persistent state rather than prompt-only narration). Codex's persistent mode
 * (prompts/templates/persistent_mode.md) requires a follow-up to carry its scope, the outcome it
 * wants, the evidence needed, a stopping condition and the next check, and to survive sleep and
 * context resets. The app had the PROACTIVITY prompt lines and nothing that survived a restart, so a
 * long follow-up was remembered only as long as the window held it.
 *
 * This is the state. One follow-up per conversation, on disk, rendered into every turn beside the
 * goal, so the copilot cannot forget what it is waiting on between turns.
 */
object FollowUpStore {

    data class FollowUp(
        val target: String,
        val outcome: String,
        val evidence: String,
        val stopping: String,
        val nextCheckAtMs: Long,
        val lastKnownState: String,
        val active: Boolean,
    )

    private fun file(dir: java.io.File, conversationId: String): java.io.File =
        java.io.File(java.io.File(dir, "followups"), conversationId.replace('/', '_') + ".txt")

    private fun clean(v: String): String = v.replace('\n', ' ').trim()

    fun read(dir: java.io.File?, conversationId: String): FollowUp? {
        if (dir == null || conversationId.isBlank()) return null
        val f = file(dir, conversationId)
        if (!f.isFile) return null
        return runCatching {
            val fields = f.readLines().mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
            }.toMap()
            val target = fields["target"].orEmpty()
            if (target.isBlank()) return null
            FollowUp(
                target = target,
                outcome = fields["outcome"].orEmpty(),
                evidence = fields["evidence"].orEmpty(),
                stopping = fields["stopping"].orEmpty(),
                nextCheckAtMs = fields["nextCheckAtMs"]?.toLongOrNull() ?: 0L,
                lastKnownState = fields["lastKnownState"].orEmpty(),
                active = fields["active"] == "true",
            )
        }.getOrNull()
    }

    fun write(dir: java.io.File?, conversationId: String, f: FollowUp): Boolean {
        if (dir == null || conversationId.isBlank() || f.target.isBlank()) return false
        val target = file(dir, conversationId)
        return runCatching {
            target.parentFile?.mkdirs()
            target.writeText(
                buildString {
                    append("target=").append(clean(f.target)).append('\n')
                    append("outcome=").append(clean(f.outcome)).append('\n')
                    append("evidence=").append(clean(f.evidence)).append('\n')
                    append("stopping=").append(clean(f.stopping)).append('\n')
                    append("nextCheckAtMs=").append(f.nextCheckAtMs).append('\n')
                    append("lastKnownState=").append(clean(f.lastKnownState)).append('\n')
                    append("active=").append(f.active).append('\n')
                },
            )
            true
        }.getOrDefault(false)
    }

    fun clear(dir: java.io.File?, conversationId: String): Boolean {
        if (dir == null || conversationId.isBlank()) return false
        val f = file(dir, conversationId)
        return runCatching { !f.exists() || f.delete() }.getOrDefault(false)
    }

    /** The block that rides a turn. Empty when no follow-up is active, so nothing changes otherwise. */
    fun block(context: Context?, conversationId: String): String {
        val dir = context?.filesDir ?: return ""
        return render(read(dir, conversationId))
    }

    /** The pure half of [block]: no follow-up or an inactive one renders nothing at all. */
    fun render(f: FollowUp?): String {
        if (f == null || !f.active) return ""
        return buildString {
            append("\n<codex_internal_context source=\"follow_up\">\n")
            append("Follow-up target: ").append(f.target).append('\n')
            if (f.outcome.isNotBlank()) append("Outcome that ends it: ").append(f.outcome).append('\n')
            if (f.evidence.isNotBlank()) append("Evidence needed: ").append(f.evidence).append('\n')
            if (f.stopping.isNotBlank()) append("Stopping condition: ").append(f.stopping).append('\n')
            if (f.lastKnownState.isNotBlank()) append("Last known state: ").append(f.lastKnownState).append('\n')
            if (f.nextCheckAtMs > 0) append("Next check due at: ").append(f.nextCheckAtMs).append('\n')
            append("This is active work. A pending, running, inconclusive or unchanged result is not ")
            append("completion, and an unchanged observation is not a reason to stop early.\n")
            append("</codex_internal_context>\n")
        }
    }
}
