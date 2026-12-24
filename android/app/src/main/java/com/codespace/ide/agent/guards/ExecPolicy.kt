package com.codespace.ide.agent.guards

import java.io.File
import org.json.JSONObject

/**
 * 2026-12-24 (owner: "complete the 19 rows"). Codex decides what a command MAY do from a policy
 * file of command prefixes with three decisions - allow, prompt, forbidden - instead of from a list
 * of dangerous regexes (codex-rs/execpolicy: prefix rules, longest match wins, a justification per
 * rule). Ours only had CommandAudit's block/warn patterns, which cannot say "git push is allowed but
 * always asks" or "anything under `rm -rf` outside the project is forbidden".
 *
 * Read from the same managed_policy.json the approval modes already come from, so an owner or an
 * administrator sets one file:
 *
 *   "exec": {
 *     "default": "allow",
 *     "rules": [
 *       { "prefix": ["git", "push"], "decision": "prompt", "justification": "publishing history" },
 *       { "prefix": ["rm", "-rf"], "decision": "forbidden", "justification": "unrecoverable" }
 *     ]
 *   }
 *
 * Deliberately narrow: prefix tokens only, no globs and no argument matching, because a rule that
 * is hard to predict is a rule the owner learns to ignore. No file, no policy, no change.
 */
internal object ExecPolicy {

    enum class Decision { ALLOW, PROMPT, FORBIDDEN }

    data class Rule(val prefix: List<String>, val decision: Decision, val justification: String)

    data class Policy(val rules: List<Rule>, val default: Decision)

    @Volatile private var policy: Policy? = null
    @Volatile private var loadedFrom: File? = null
    @Volatile private var loadedProject: File? = null

    /** Idempotent per directory. Called at the single tool door, the only place with a Context. */
    @Synchronized
    fun attach(filesDir: File, projectDir: File? = null) {
        if (loadedFrom == filesDir && loadedProject == projectDir) return
        loadedFrom = filesDir
        loadedProject = projectDir
        val managed = runCatching { parse(File(filesDir, "managed_policy.json")) }.getOrNull()
        // 2026-12-24 (owner: "no globs, and reads one file"): a project can carry its own
        // .vncode/policy.json. Managed rules come first and win ties, the way a managed
        // requirement beats a local setting.
        val local = projectDir?.let { runCatching { parse(File(it, ".vncode/policy.json")) }.getOrNull() }
        policy = when {
            managed == null && local == null -> null
            managed == null -> local
            local == null -> managed
            else -> Policy(managed.rules + local.rules, managed.default)
        }
    }

    /** Test seam and the only reader of the file shape. */
    fun parse(file: File): Policy? {
        if (!file.isFile) return null
        val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return null
        val exec = root.optJSONObject("exec") ?: return null
        val rules = ArrayList<Rule>()
        val arr = exec.optJSONArray("rules") ?: org.json.JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val raw = o.optJSONArray("prefix") ?: continue
            val prefix = (0 until raw.length()).mapNotNull { raw.optString(it).takeIf { t -> t.isNotBlank() } }
            if (prefix.isEmpty()) continue
            rules.add(
                Rule(
                    prefix = prefix,
                    decision = decisionOf(o.optString("decision"), Decision.PROMPT),
                    justification = o.optString("justification", ""),
                )
            )
        }
        return Policy(rules, decisionOf(exec.optString("default"), Decision.ALLOW))
    }

    private fun decisionOf(raw: String, fallback: Decision): Decision = when (raw.trim().lowercase()) {
        "allow", "allowed", "approved" -> Decision.ALLOW
        "prompt", "ask", "on-request", "on_request" -> Decision.PROMPT
        "forbidden", "deny", "block", "never" -> Decision.FORBIDDEN
        else -> fallback
    }

    /**
     * A pattern token: `*` matches any run of characters, everything else is literal. Codex's
     * execpolicy matches whole tokens; a glob is how it spells "any subcommand of this tool".
     */
    fun matches(pattern: String, word: String): Boolean {
        if (pattern == word) return true
        if ('*' !in pattern) return false
        val rx = StringBuilder("^")
        for (ch in pattern) {
            when (ch) {
                '*' -> rx.append(".*")
                in "\\.[](){}+^$|?" -> rx.append('\\').append(ch)
                else -> rx.append(ch)
            }
        }
        rx.append('$')
        return Regex(rx.toString()).matches(word)
    }

    /** The words of a command, in order. Quoting is kept simple on purpose. */
    fun tokens(command: String): List<String> =
        command.trim().split(Regex("\\s+")).filter { it.isNotBlank() }

    /**
     * The decision for one command, or null when there is no policy or the default allows it.
     * The LONGEST matching prefix wins, so a specific rule beats a general one.
     */
    fun decide(policy: Policy?, command: String): Pair<Decision, String>? {
        if (policy == null || command.isBlank()) return null
        val words = tokens(command)
        if (words.isEmpty()) return null
        val match = policy.rules
            .filter { rule ->
                rule.prefix.size <= words.size &&
                    rule.prefix.indices.all { i -> matches(rule.prefix[i], words[i]) }
            }
            .maxByOrNull { it.prefix.size }
        if (match != null) {
            return if (match.decision == Decision.ALLOW) null else match.decision to match.justification
        }
        return if (policy.default == Decision.ALLOW) null else policy.default to ""
    }

    /** The live decision for a command, using whatever policy the door last loaded. */
    fun decide(command: String): Pair<Decision, String>? = decide(policy, command)
}
