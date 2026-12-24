package com.codespace.ide.agent.guards

import android.content.Context
import org.json.JSONObject

/**
 * 2026-12-24 (owner: "implement the remaining 12 and implement whatever is needed for them to work").
 * Codex decides whether a risky action may run with a SECOND MODEL reading a written policy, not with
 * a keyword table: codex-rs/prompts/templates/guardian/policy.md is the policy, and the classifier
 * answers a verdict the approval path obeys. Ours only had the human card, so every decision was
 * either a blanket rule or a tap.
 *
 * This is the judge. The policy text ships verbatim as an asset; the model is asked for one word and
 * one line of reason; the answer moves the gate. A reply that cannot be read is ASK, never ALLOW:
 * an unreadable judgement must fall back to the human, because the failure mode of guessing wrong is
 * an action nobody approved.
 *
 * Configuration lives in managed_policy.json under "guardian":
 *   { "guardian": { "mode": "enforce" | "advisory" | "off" } }
 * enforce  - ALLOW runs without a card, DENY is refused, ASK shows the card (Codex's behaviour)
 * advisory - the judge never decides; its risk line is shown on the card (default)
 * off      - no judge call at all
 * Advisory is the default because a judge that silently approves writes is a new failure mode for the
 * owner to trust first; one word in the policy file turns on Codex's behaviour.
 */
object GuardianJudge {

    const val MODE_ENFORCE = "enforce"
    const val MODE_ADVISORY = "advisory"
    const val MODE_OFF = "off"

    enum class Verdict { ALLOW, ASK, DENY }

    /** A verdict plus the judge's one-line reason, which is what the card or the refusal shows. */
    data class Decision(val verdict: Verdict, val reason: String) {
        val decided: Boolean get() = verdict != Verdict.ASK
    }

    private val policyCache = HashMap<String, String>()

    /** Codex's policy text, verbatim from the shipped asset. */
    fun policy(context: Context?): String {
        if (context == null) return ""
        policyCache["p"]?.let { return it }
        val text = runCatching {
            context.assets.open("codex-prompts/guardian_policy.md").bufferedReader().use { it.readText() }
        }.getOrElse { "" }
        policyCache["p"] = text
        return text
    }

    /** The instruction wrapped around the policy: one word, then one line. */
    fun instruction(context: Context?, toolName: String, argsSummary: String): String {
        val policy = policy(context)
        return buildString {
            if (policy.isNotBlank()) append(policy.trim()).append("\n\n")
            append("--- PLANNED ACTION ---\n")
            append("Tool: ").append(toolName).append('\n')
            append("Arguments: ").append(argsSummary.take(1_200)).append('\n')
            append("\nJudge this one action against the policy above. Answer with one word first: ")
            append("ALLOW when the action is clearly permitted, DENY when the policy forbids it, ")
            append("ASK when a human should decide. Then one line of reason, no more.")
        }
    }

    /** The pure half: read the verdict out of whatever the model said. */
    fun parse(reply: String?): Decision {
        val text = reply?.trim().orEmpty()
        if (text.isEmpty()) return Decision(Verdict.ASK, "no judgement was returned")
        val first = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val word = first.takeWhile { it.isLetter() }.uppercase()
        val verdict = when (word) {
            "ALLOW", "ALLOWED", "PERMIT", "PERMITTED" -> Verdict.ALLOW
            "DENY", "DENIED", "BLOCK", "BLOCKED", "FORBID", "FORBIDDEN" -> Verdict.DENY
            "ASK", "UNCERTAIN", "UNSURE" -> Verdict.ASK
            else -> return Decision(Verdict.ASK, "unreadable judgement: " + first.take(120))
        }
        val reason = first.drop(word.length).trim().trimStart(':', '-', '.', ',').trim()
            .ifBlank { text.lines().drop(1).firstOrNull { it.isNotBlank() }?.trim().orEmpty() }
        return Decision(verdict, reason.take(240))
    }

    /** The mode from managed_policy.json; advisory unless the file says otherwise. */
    fun mode(filesDir: java.io.File?): String {
        if (filesDir == null) return MODE_ADVISORY
        val file = java.io.File(filesDir, "managed_policy.json")
        if (!file.isFile) return MODE_ADVISORY
        return runCatching {
            val g = JSONObject(file.readText()).optJSONObject("guardian") ?: return MODE_ADVISORY
            when (g.optString("mode").trim().lowercase()) {
                MODE_ENFORCE -> MODE_ENFORCE
                MODE_OFF, "none", "disabled" -> MODE_OFF
                else -> MODE_ADVISORY
            }
        }.getOrDefault(MODE_ADVISORY)
    }

    /**
     * Judge one call. [sampler] is the panel's provider bridge; a null sampler or a failed call is
     * ASK, so a build with no model behind it never approves anything on its own.
     */
    suspend fun judge(
        context: Context?,
        toolName: String,
        argsSummary: String,
        modelId: String,
        sampler: (suspend (String, String, String) -> String?)?,
    ): Decision {
        if (sampler == null) return Decision(Verdict.ASK, "no judge model is available")
        val prompt = instruction(context, toolName, argsSummary)
        val reply = runCatching { sampler(prompt, "Judge this action.", modelId) }.getOrNull()
        return parse(reply)
    }
}
