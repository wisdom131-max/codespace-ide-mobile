package com.codespace.ide.agent

import android.content.Context

/**
 * 2026-12-24 (owner: "implement the remaining 12"). Codex ships a DIFFERENT base instruction per
 * model family: gpt_5_1_prompt.md (331 lines), gpt_5_2_prompt.md (298), gpt_5_codex_prompt.md (68),
 * gpt-5.2-codex_prompt.md (80), gpt-5.1-codex-max_prompt.md (80). Each is the shared default.md plus
 * that family's own rules, so the app was sending one instruction to every model.
 *
 * What ships here is the DELTA - the lines each family file carries that default.md does not - taken
 * from Codex's own files at run time and appended only when that family is the selected model. The
 * shared base the app already sends is Codex's default.md verbatim, so base + delta is the family
 * file, without sending the base twice.
 *
 * Matching is longest-first so gpt-5.1-codex-max cannot be mistaken for gpt-5.1.
 */
object ModelFamilyPrompts {

    private val FAMILIES = listOf(
        "gpt_5_1_codex_max" to listOf("gpt-5.1-codex-max", "gpt5.1-codex-max"),
        "gpt_5_2_codex" to listOf("gpt-5.2-codex", "gpt5.2-codex"),
        "gpt_5_codex" to listOf("gpt-5-codex", "gpt-5.1-codex", "gpt5-codex"),
        "gpt_5_2" to listOf("gpt-5.2", "gpt5.2"),
        "gpt_5_1" to listOf("gpt-5.1", "gpt5.1"),
    )

    private val cache = HashMap<String, String>()

    /** Which family a model id belongs to, or "" when it belongs to none. */
    fun familyOf(modelId: String): String {
        val id = modelId.trim().lowercase()
        if (id.isEmpty()) return ""
        for ((family, needles) in FAMILIES) {
            if (needles.any { id.contains(it) }) return family
        }
        return ""
    }

    /** The family's delta text, or "" when the model has no family or the asset is missing. */
    fun forModel(context: Context?, modelId: String): String {
        val family = familyOf(modelId)
        if (family.isEmpty() || context == null) return ""
        cache[family]?.let { return it }
        val text = runCatching {
            context.assets.open("codex-prompts/model_$family.md").bufferedReader().use { it.readText() }
        }.getOrElse { "" }
        cache[family] = text
        return text
    }
}
