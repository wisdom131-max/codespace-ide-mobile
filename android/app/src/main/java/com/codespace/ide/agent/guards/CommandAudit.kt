package com.codespace.ide.agent.guards

/**
 * 2026-12-06 - a static read of a shell command before it runs.
 *
 * Source: Hermes' audit rules and Harness' gate inspect the command, not just the tool name. VN Code
 * asked the user to approve "run_command: ..." and left the judgement entirely to them. The audit
 * does not replace that approval; it puts the finding in front of it, and for the handful of
 * commands that cannot be undone it refuses outright.
 *
 * Deliberately conservative: patterns match whole-token shapes, not substrings, because a rule that
 * fires on `grep rm` teaches the user to ignore the warning.
 */
internal object CommandAudit {

    internal enum class Severity { BLOCK, WARN }

    internal data class Finding(val ruleId: String, val severity: Severity, val reason: String)

    private val blockRules: List<Pair<String, Pair<Regex, String>>> = listOf(
        "rm-root" to (Regex(
            """(^|[;&|]\s*|\n)rm\s+(-[a-zA-Z]+\s+)*-[a-zA-Z]*[rR][a-zA-Z]*[f]?[a-zA-Z]*\s+(-[a-zA-Z]+\s+)*(/|/\*|~|~/)(\s|$|[;&|])"""
        ) to "recursive delete of the filesystem root or the home directory"),
        "raw-device-write" to (Regex(
            """(^|[;&|]\s*|\n)dd\s+[^;&|]*of=/dev/(sd|mmcblk|nvme|block)"""
        ) to "raw write to a block device"),
        "format-filesystem" to (Regex(
            """(^|[;&|]\s*|\n)mkfs(\.[a-z0-9]+)?\s"""
        ) to "formatting a filesystem"),
        "pipe-to-shell" to (Regex(
            """(curl|wget)\s[^;&|]*\|\s*(sudo\s+)?(ba|z|k|)sh"""
        ) to "piping a download straight into a shell"),
        "fork-bomb" to (Regex(
            """:\(\)\s*\{[^}]*:\s*\|\s*:"""
        ) to "fork bomb"),
        "world-writable-root" to (Regex(
            """(^|[;&|]\s*|\n)chmod\s+(-[a-zA-Z]+\s+)*777\s+/(\s|$|[;&|])"""
        ) to "world-writable filesystem root"),
    )

    private val warnRules: List<Pair<String, Pair<Regex, String>>> = listOf(
        "force-push" to (Regex(
            """git\s+push\s[^;&|]*(--force|-f)(\s|$)"""
        ) to "force push rewrites published history"),
        "reset-hard" to (Regex("""git\s+reset\s+--hard""") to "discards uncommitted work"),
        "clean-untracked" to (Regex(
            """git\s+clean\s+-[a-zA-Z]*[fdx]"""
        ) to "deletes untracked files"),
        "history-rewrite" to (Regex(
            """git\s+(filter-branch|rebase\s+-i)"""
        ) to "rewrites commits"),
        "power" to (Regex(
            """(^|[;&|]\s*|\n)(shutdown|reboot|halt|poweroff)(\s|$)"""
        ) to "restarts or powers off the device"),
        "sudo-delete" to (Regex("""(^|[;&|]\s*|\n)sudo\s+rm\s""") to "deletes as root"),
    )

    /** Every finding for this command, blocks first. Empty means nothing recognised. */
    internal fun inspect(command: String): List<Finding> {
        val text = command.replace('\n', ' ').trim()
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Finding>()
        for ((id, pair) in blockRules) {
            if (runCatching { pair.first.containsMatchIn(text) }.getOrDefault(false)) {
                out.add(Finding(id, Severity.BLOCK, pair.second))
            }
        }
        for ((id, pair) in warnRules) {
            if (runCatching { pair.first.containsMatchIn(text) }.getOrDefault(false)) {
                out.add(Finding(id, Severity.WARN, pair.second))
            }
        }
        return out
    }

    /** A refusal for a blocked command, or null when the command may be offered for approval. */
    internal fun refusal(command: String): String? {
        val blocked = inspect(command).firstOrNull { it.severity == Severity.BLOCK } ?: return null
        return "Refused: this command is blocked before approval (rule " + blocked.ruleId + "): " +
            blocked.reason + ". Nothing was run. Ask the user to run it themselves if it is " +
            "genuinely wanted."
    }

    /** The warning line shown next to an approval card, or empty. */
    internal fun warning(command: String): String {
        val warns = inspect(command).filter { it.severity == Severity.WARN }
        if (warns.isEmpty()) return ""
        return warns.joinToString("; ") { it.reason + " (" + it.ruleId + ")" }
    }
}
