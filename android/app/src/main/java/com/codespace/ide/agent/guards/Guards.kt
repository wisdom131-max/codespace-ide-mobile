package com.codespace.ide.agent.guards

/**
 * 2026-12-06 - the single place a pre-approval refusal is decided.
 *
 * Both halves of the guard are pure and take plain values, so they can be proved in a unit test
 * without an Android Context or a JSONObject stub. AgentTools calls this once, before the approval
 * gate, and returns whatever it says: a refusal here means the user is never asked, which is the
 * whole point. Everything else still goes through the normal gate.
 */
internal object Guards {

    /** Tools whose job is to change a file, so a protected path matters. */
    private val writeTools = setOf(
        "write_file", "create_file", "insert_edit_into_file", "replace_string_in_file",
        "multi_replace_string_in_file", "apply_patch", "move_path", "create_directory",
        "edit_notebook_file",
    )

    /** Tools that run a shell command, so the command audit applies. */
    private val commandTools = setOf("run_command", "run_in_terminal")

    internal fun isWriteTool(name: String): Boolean = name in writeTools

    internal fun isCommandTool(name: String): Boolean = name in commandTools

    /**
     * The refusal for this call, or null when it may go to the approval gate.
     *
     * `paths` are every candidate path the arguments named, already normalised by the caller: the
     * guard checks all of them, because a multi-file patch names several and one protected entry is
     * enough to stop the whole call.
     */
    internal fun refusal(name: String, paths: List<String> = emptyList(), command: String? = null): String? {
        if (isWriteTool(name)) {
            for (path in paths) {
                ProtectedPaths.refusal(path)?.let {
                    ViolationLedger.record(name, "protected-path", path)
                    return it
                }
            }
        }
        if (isCommandTool(name) && !command.isNullOrBlank()) {
            CommandAudit.refusal(command)?.let {
                ViolationLedger.record(name, "command-audit", command)
                return it
            }
            // 2026-12-24: the owner's policy file can forbid a command outright, ahead of the card.
            ExecPolicy.decide(command)?.let { (decision, why) ->
                if (decision == ExecPolicy.Decision.FORBIDDEN) {
                    ViolationLedger.record(name, "exec-policy", command)
                    val reason = if (why.isBlank()) "" else " Reason: $why."
                    return "Refused by policy: this session forbids commands starting with " +
                        "\"" + ExecPolicy.tokens(command).take(3).joinToString(" ") + "\"." + reason +
                        " Reach the same result another way, or ask the owner to change the policy."
                }
            }
        }
        return null
    }

    /**
     * 2026-12-24: the deny list used to stop EDITS only, so the copilot could still read a private
     * key and put it in a reply. Reads of the same paths are refused now. Scoped to copilot tool
     * calls: the app's own credential loads never pass through here.
     */
    internal fun readRefusal(path: String): String? {
        val why = ProtectedPaths.refusal(path) ?: return null
        ViolationLedger.record("read", "protected-path-read", path)
        return why
    }

    /** The warning that belongs on the approval card, or empty. Never blocks on its own. */
    internal fun warning(name: String, command: String? = null): String {
        if (!isCommandTool(name) || command.isNullOrBlank()) return ""
        val audit = CommandAudit.warning(command)
        // A "prompt" rule does not block; it explains itself on the card so the owner decides.
        val policy = ExecPolicy.decide(command)?.let { (decision, why) ->
            if (decision == ExecPolicy.Decision.PROMPT) why else null
        }
        return listOf(audit, policy ?: "").filter { it.isNotBlank() }.joinToString(" ")
    }
}
