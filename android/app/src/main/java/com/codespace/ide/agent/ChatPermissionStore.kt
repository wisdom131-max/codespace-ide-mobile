package com.codespace.ide.agent

import android.content.Context
import android.content.SharedPreferences

/**
 * ROUND 5 (2026-09-12) — VS Code-style agent permission levels + per-tool
 * auto-approve, replacing the flat MANUAL/AUTO FlowMode binary.
 *
 * Levels:
 *  - MANUAL    — every tool call pauses for approval (old "Manual").
 *  - AUTO_SAFE — read-only tools run immediately; anything that can change
 *                state still asks (VS Code "Assisted"-ish middle ground).
 *  - AUTO_ALL  — everything executes immediately (old "Auto", default).
 *
 * On top of the level, the user can auto-approve INDIVIDUAL tools from the
 * approval card ("Always allow <tool>") — remembered in a persisted set.
 * The allowlist applies in EVERY level (in AUTO_ALL it is redundant but kept
 * so the Settings chips still show what the user opted into).
 *
 * Migration: the first read copies the old ProjectSettingsStore "flow_mode"
 * pref (MANUAL -> MANUAL, AUTO -> AUTO_ALL) so existing users keep their
 * behavior. ProjectSettingsStore.flowMode keeps syncing for back-compat.
 */
enum class ChatFlowLevel { MANUAL, AUTO_SAFE, AUTO_ALL }

object ChatPermissionStore {
    private const val PREFS = "chat_permissions"
    private const val KEY_LEVEL = "flow_level"
    private const val KEY_AUTO_TOOLS = "auto_approved_tools"
    private const val OLD_PREFS = "project_settings" // ProjectSettingsStore prefs name
    private const val OLD_KEY_FLOW = "flow_mode"

    /**
     * Tools AUTO_SAFE lets through: read-only local + git inspection + memory
     * reads + connector listings. Anything that writes, executes, deletes,
     * spends money, or reaches the network as a mutation stays gated.
     *
     * R6-PENDING-EDITS (decision #1): `write_file` is NO LONGER GATED AT ANY
     * LEVEL in AGENT mode — it stages into PendingChangesStore (content that
     * cannot reach disk needs no approval gate; the human gate is the
     * user-initiated Apply). The tool loop skips awaitApproval() for staged
     * writes; everything else (run_command especially) is unchanged.
     */
    val SAFE_TOOLS: Set<String> = setOf(
        "read_file", "list_files", "search_files",
        "git_status", "git_diff",
        "read_memory", "read_entities", "list_tasks", "list_connectors",
        "detect_secrets",
        // Wave 1 Group B/D (2026-11-11): read-only and bounded, so they need no approval gate.
        // Deliberately NOT here: copy_path (writes) and terminal_kill (executes a stop).
        "file_stat", "disk_usage", "coverage_read", "entity_schema_read", "memory_search",
        // Wave 1 Group C: listing and reporting only - neither starts nor stops anything.
        "terminal_list", "job_status",
        // OWNER DECISION 2026-12-06: "I don't like that approval stuff for memory, it can save
        // memory without me using an approval card, so it works like others." A memory write is
        // local, does not execute anything, and is reversible through delete_memory, so it is the
        // same class as a read for gating purposes. Deletion is deliberately NOT added: removing a
        // fact the owner relies on still asks.
        "save_memory",
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun level(context: Context): ChatFlowLevel {
        try {
            val stored = prefs(context).getString(KEY_LEVEL, null)
            if (stored != null) return ChatFlowLevel.valueOf(stored)
            // First run after the R5 upgrade: inherit the old FlowMode pref.
            val old = context.applicationContext
                .getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)
                .getString(OLD_KEY_FLOW, null)
            // G39 (2026-12-21, owner: "Cover all the gaps"). Codex's own default is
            // AskForApproval::OnRequest for a trusted project and UnlessTrusted for an untrusted one
            // (core/src/config/mod.rs:4299-4304): it asks before an escalation, it does not run
            // everything. A fresh install here started at AUTO_ALL, which meant the copilot wrote
            // files with no diff while the Edit instruction told the owner "nothing is applied until
            // the user accepts". That contradiction was the gap, and the honest fix is the default,
            // not the promise: a first run now starts at AUTO_SAFE, which proposes an Edit-mode write
            // as a diff and runs only the tools that cannot damage anything. AUTO_ALL is still one
            // tap away and is unchanged once chosen.
            val migrated = freshInstallLevel(old)
            setLevel(context, migrated)
            return migrated
        } catch (_: Exception) { return freshInstallLevel(null) }
    }

    /**
     * G39: the level a session with no stored choice starts at, as a pure function so the rule can be
     * tested without an Android context.
     *
     * [oldFlowPref] is the pre-R5 FlowMode value being migrated: "MANUAL" is kept, and the old "AUTO"
     * becomes Safe rather than Auto All, because Auto All is the one that contradicted the Edit
     * instruction's promise that nothing is applied until the owner accepts.
     */
    fun freshInstallLevel(oldFlowPref: String?): ChatFlowLevel = when (oldFlowPref) {
        "MANUAL" -> ChatFlowLevel.MANUAL
        else -> ChatFlowLevel.AUTO_SAFE
    }

    fun setLevel(context: Context, level: ChatFlowLevel) {
        try {
            prefs(context).edit().putString(KEY_LEVEL, level.name).apply()
        } catch (_: Exception) { }
    }

    /** Tools the user explicitly marked "Always allow" from the approval card. */
    fun autoApprovedTools(context: Context): Set<String> =
        try {
            prefs(context).getString(KEY_AUTO_TOOLS, "")!!.split(',')
                .filter { it.isNotBlank() }.toSet()
        } catch (_: Exception) { emptySet() }

    fun allowTool(context: Context, toolName: String) {
        try {
            val cur = autoApprovedTools(context).toMutableSet()
            if (cur.add(toolName)) {
                prefs(context).edit().putString(KEY_AUTO_TOOLS, cur.joinToString(",")).apply()
            }
        } catch (_: Exception) { }
    }

    fun disallowTool(context: Context, toolName: String) {
        try {
            val cur = autoApprovedTools(context).toMutableSet()
            if (cur.remove(toolName)) {
                prefs(context).edit().putString(KEY_AUTO_TOOLS, cur.joinToString(",")).apply()
            }
        } catch (_: Exception) { }
    }

    /**
     * True when [toolName] may execute WITHOUT pausing for approval under the
     * current level + allowlist. Consulted by AgentFlowGate.awaitApproval.
     */
    fun isAutoApproved(context: Context, toolName: String): Boolean =
        decideAutoApproved(level(context), toolName, autoApprovedTools(context))

    /**
     * The same rule as a PURE function, so the policy can be tested without Android prefs.
     *
     * Order matters and is preserved exactly: MCP tools never inherit AUTO_ALL; AUTO_ALL approves
     * everything else; an explicit per-tool allow wins next; AUTO_SAFE only its own list.
     * `run_vncode_command` is therefore approved under AUTO_ALL (no extra prompt, as the owner
     * required) and gated under MANUAL / AUTO_SAFE, because it is not in SAFE_TOOLS.
     */
    fun decideAutoApproved(
        lvl: ChatFlowLevel,
        toolName: String,
        autoApproved: Set<String>,
        safeTools: Set<String> = SAFE_TOOLS,
    ): Boolean {
        if (toolName.startsWith("mcp_")) return false // external MCP tools always respect the level
        return when {
            lvl == ChatFlowLevel.AUTO_ALL -> true
            toolName in autoApproved -> true
            lvl == ChatFlowLevel.AUTO_SAFE && toolName in safeTools -> true
            else -> false
        }
    }
}
