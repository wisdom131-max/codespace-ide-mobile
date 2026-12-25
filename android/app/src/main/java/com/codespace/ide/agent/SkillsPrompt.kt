package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.data.SkillStore

/**
 * 2026-12-23 (owner): "how the copilot gets there fast and using it without no one telling him".
 *
 * Codex answers that with a CATALOG in the system prompt plus a trigger rule, not with a tool the
 * model has to think to call: every skill is listed by name and description inside
 * <skills_instructions> ("A skill is a set of instructions ... Below is the list of skills that can
 * be used"), followed by its trigger rules (ext/skills/src/catalog_prompt.rs, source_usage_
 * instructions): a skill is used when the user names it OR "the task clearly matches a skill's
 * description shown above", several mentions mean use them all, and a skill is never carried across
 * turns unless it is mentioned again. The body is then read on demand, which is their "progressive
 * disclosure": read SKILL.md completely before acting, follow the files it points to, prefer running
 * the scripts it ships, and announce in one line which skill is being used and why.
 *
 * Ours had the store and the tools (create_skill, list_skills, read_skill) but no catalog, so a
 * skill only existed if the owner named it. This is that catalog, in the same shape.
 */
internal object SkillsPrompt {

    /**
     * Codex fits names first and spends what is left on descriptions. Same order here, with the one
     * difference the owner ordered on 2026-12-23: a skill NEVER disappears from the list. When the
     * budget runs out the row keeps its name and loses only the description, so the model can still
     * reach a skill it was not told about and read it with read_skill.
     */
    private const val MAX_CHARS = 4_000

    fun block(context: Context, projectRoot: String?): String {
        val all = when (val r = SkillStore.list(context, projectRoot)) {
            is SkillStore.ListResult.Ok -> r.skills
            is SkillStore.ListResult.Unreadable -> return ""
        }
        // 2026-12-24 (older gap: skill-to-server dependencies). A skill that declares servers it
        // needs is offered only when those servers are configured, so the model is never told to use
        // a skill whose tools cannot run. The count of withheld skills is stated, not silent.
        val configured = runCatching {
            com.codespace.ide.agent.McpClientManager.configuredServerNames(context).toSet()
        }.getOrDefault(emptySet())
        val listed = all.filter { it.enabled }
        val usable = listed.filter { s -> s.servers.all { it in configured } }
        val withheld = listed.size - usable.size
        if (usable.isEmpty()) return ""
        val rows = StringBuilder()
        for (s in usable) {
            val withDescription = "- " + s.name + ": " + s.description.replace('\n', ' ').trim()
            val nameOnly = "- " + s.name
            val line = if (rows.length + withDescription.length + 1 <= MAX_CHARS) withDescription
            else nameOnly
            if (rows.isNotEmpty()) rows.append('\n')
            rows.append(line)
        }
        if (rows.isEmpty()) return ""
        if (withheld > 0) {
            rows.append("\n(").append(withheld).append(" skill(s) not offered: they name an MCP ")
                .append("server that is not configured.)")
        }
        return "\n\n## SKILLS\n" +
            "A skill is a set of instructions stored in a SKILL.md file. Below is the list of " +
            "skills available in this session. Each entry is name: description.\n" +
            "<skills>\n" + rows + "\n</skills>\n" +
            "Trigger rules: if the owner names a skill (with a dollar sign and the name, or in plain " +
            "words) OR the task " +
            "clearly matches a skill's description above, you must use that skill for that turn. " +
            "Several mentions mean use them all. Do not carry a skill across turns unless it is " +
            "mentioned again.\n" +
            "How to use one: call read_skill with its name and read it completely before you take " +
            "any task action, then follow the files it points to and prefer running the scripts it " +
            "ships over retyping them. Say in one short line which skill you are using and why, and " +
            "if you skip an obvious one say why. If a named skill is missing or unreadable, say so " +
            "briefly and continue with the best fallback."
    }
}
