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

    fun normalize(mode: String?): String =
        if (mode?.trim()?.equals(AUTO, ignoreCase = true) == true) AUTO else REVIEW

    /** True when this server's tools must still ask. */
    fun requiresReview(mode: String?): Boolean = normalize(mode) != AUTO

    /** What the panel shows. */
    fun label(mode: String?): String =
        if (normalize(mode) == AUTO) "Runs without asking" else "Asks every time"
}
