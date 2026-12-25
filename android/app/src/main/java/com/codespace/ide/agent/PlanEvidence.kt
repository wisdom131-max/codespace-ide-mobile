package com.codespace.ide.agent

/**
 * 2026-12-25 (owner, screenshot: the copilot said "the install the skills step was already marked
 * completed" while its own `list_skills` showed the folder empty).
 *
 * What went wrong is not a wrong sentence, it is a wrong SOURCE. A step is marked completed by the
 * model, and the model then read its own mark back as proof that the work happened. Codex cannot
 * make that mistake the same way: a completion there is a structured turn event and every tool
 * answer is a structured result, so "I marked it done" and "the tool succeeded" are two different
 * facts that never get confused.
 *
 * So the mark is now checked against the record the app already keeps. A step the copilot recorded
 * as DONE whose tool actually FAILED, or whose run was cut off, is evidence AGAINST completion, and
 * a "done" declaration is refused while any such step exists - named, so the next attempt knows
 * exactly which claim is unsupported.
 */
object PlanEvidence {

    /** A completed step whose recorded outcome is not a success. */
    data class Unsupported(val label: String, val detail: String)

    /** How many are named in one refusal: enough to act on, short enough to read. */
    const val MAX_NAMED = 5

    /**
     * The pure rule. [steps] are the tree's recorded steps; a step counts only when it claims DONE
     * (or any terminal state) and its outcome was not ok, or when the process ended mid-step.
     */
    fun unsupported(steps: List<com.codespace.ide.chat.ThinkingTreeStore.Step>): List<Unsupported> =
        steps.filter { it.state.equals("DONE", true) && (!it.ok || it.interrupted) }
            .map { Unsupported(it.label.ifBlank { "an unnamed step" }, it.detail) }
            .distinctBy { it.label }
            .take(MAX_NAMED)

    /** The refusal's own words: what was claimed, and what the record says instead. */
    fun refusal(items: List<Unsupported>): String = buildString {
        append("You declared the task complete, but these steps are marked done and their own tool ")
        append("result was a failure or was cut off: ")
        append(items.joinToString("; ") { it.label })
        append(". A step you marked done is not evidence that it worked. Check the real state now ")
        append("and either finish it, or say plainly which step is blocked and why.")
    }
}
