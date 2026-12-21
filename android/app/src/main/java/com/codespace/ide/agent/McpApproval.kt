package com.codespace.ide.agent

/**
 * G20 (2026-12-21): per-server approval, the last MCP capability Codex and Antigravity have and this
 * app did not.
 *
 * What they do, verified: Codex's `mcp_types.rs` carries a per-server approval mode (its `auto`,
 * `read-only` and `prompt` family), and Antigravity's `mcp_config.json` carries a per-server
 * DISABLED / REQUEST_REVIEW mode. This app had ONE answer for every MCP tool: always ask. That was
 * the right default when the rule was written (P8.D: AUTO_ALL must not silently grant a remote
 * server's tool), but it means an owner who connects a server he trusts is asked the same question
 * every single call, which is exactly how consent stops being read.
 *
 * The rule here, deliberately conservative:
 *  - REVIEW is the default and is what every existing server already has, so nothing changes for
 *    anyone until the owner turns a server's approval off BY HAND.
 *  - AUTO is opt-in per server, chosen in the MCP panel, and it never widens anything else: the
 *    tool still goes through the gate, still runs under the tool budget, and the owner's own
 *    "Always allow"/AUTO_ALL settings are unchanged.
 *  - A mode this app does not recognise reads as REVIEW, never as AUTO: a corrupted or hand-edited
 *    config can only ever make the app ask more, not less.
 */
internal object McpApproval {

    /** Ask every time. The default, and what every server had before this existed. */
    const val REVIEW = "review"

    /** Run without asking, because the owner said so for THIS server. */
    const val AUTO = "auto"

    /**
     * G29 (2026-12-21): the third mode, which is the one Codex actually has.
     *
     * Codex's per-server family is auto / read-only / prompt (read in mcp_types.rs and reported in
     * the G20 notes). This app had only two, so an owner who trusts a server to READ his notes but
     * not to rewrite them had no setting between "asked every single time" and "never asked".
     * READ_ONLY is that setting: a tool the server declares read-only runs; anything that may change
     * something still asks. A server that declares nothing is treated as able to change things, so
     * the mode can only ever be as wide as the server's own declaration.
     */
    const val READ_ONLY = "read-only"

    fun normalize(mode: String?): String {
        val m = mode?.trim()?.lowercase() ?: return REVIEW
        return when {
            m == AUTO || m == "approve" -> AUTO
            // Codex writes it "read-only"; a hand-edited file may write it either of these ways.
            m == READ_ONLY || m == "readonly" || m == "read_only" || m == "read" -> READ_ONLY
            else -> REVIEW
        }
    }

    /**
     * True when this call must still ask.
     *
     * [readOnlyHint] is what the SERVER said about the tool (MCP's annotations.readOnlyHint), not a
     * guess from its name: null means it declared nothing, and nothing is not a promise.
     */
    fun requiresReview(mode: String?, readOnlyHint: Boolean? = null): Boolean =
        when (normalize(mode)) {
            AUTO -> false
            READ_ONLY -> readOnlyHint != true
            else -> true
        }

    /** What the panel shows. */
    fun label(mode: String?): String = when (normalize(mode)) {
        AUTO -> "Runs without asking"
        READ_ONLY -> "Reads run, changes ask"
        else -> "Asks every time"
    }

    /** G29: the order the panel cycles through, so one tap target walks all three. */
    fun next(mode: String?): String = when (normalize(mode)) {
        REVIEW -> READ_ONLY
        READ_ONLY -> AUTO
        else -> REVIEW
    }
}
