package com.codespace.ide.agent

import com.codespace.ide.data.SkillStore

/**
 * 2026-12-23 (owner): "I don't want any limitations so close the gaps." The gap left open after the
 * catalog landed was Codex's SECOND path to a skill: the mechanical one.
 *
 * Codex does not rely on the model remembering the catalog. In core/src/skills.rs,
 * maybe_emit_implicit_skill_invocation runs after a command and compares it against the locations of
 * the known skills; when the work touched a skill's own folder it emits an implicit invocation, and
 * the skill's instructions are injected into the turn with no decision by the model. That is why an
 * agent there "just knows" the rules of a folder it happens to be working in.
 *
 * Ours: a tool call whose arguments name a skill's folder or its SKILL.md does the same. The rules are
 * pure so they are asserted on the JVM, and the body is injected once per turn per skill, so a long
 * turn cannot re-inject the same instructions on every round.
 */
internal object SkillInvocation {

    /** Ceiling for one injected body. The file stays on disk and the model is told where. */
    const val MAX_BODY_CHARS = 12_000

    /** The paths a skill can be reached by, whatever the project root is. */
    private fun markers(skill: SkillStore.Skill): List<String> = listOf(
        "skills/" + skill.slug,
        skill.slug + "/SKILL.md",
        skill.slug + "/skill.md",
    )

    /**
     * Which known skills the call just worked inside. [alreadyLoaded] is the set injected this turn;
     * a skill already in it is not returned again.
     */
    fun detect(
        toolName: String,
        argumentsJson: String,
        skills: List<SkillStore.Skill>,
        alreadyLoaded: Set<String>,
    ): List<SkillStore.Skill> {
        if (argumentsJson.isBlank()) return emptyList()
        // read_skill returns the body itself, so injecting it again would duplicate it.
        if (toolName == "read_skill") return emptyList()
        val haystack = argumentsJson.lowercase()
        return skills.filter { skill ->
            skill.slug.isNotBlank() &&
                skill.slug !in alreadyLoaded &&
                markers(skill).any { haystack.contains(it) }
        }
    }

    /** The text appended to the tool results, in Codex's shape: the name, why, then the body. */
    fun injection(skill: SkillStore.Skill): String {
        val body = if (skill.body.length > MAX_BODY_CHARS) {
            skill.body.take(MAX_BODY_CHARS) +
                "\n\n(The rest of this skill is in its SKILL.md file; read it with read_skill.)"
        } else skill.body
        return "\n## SKILL: " + skill.name + "\n" +
            "You are working inside this skill's folder, so its instructions apply now. " +
            skill.description + "\n\n" + body + "\n"
    }
}
