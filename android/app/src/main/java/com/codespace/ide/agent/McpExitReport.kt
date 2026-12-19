package com.codespace.ide.agent

/**
 * D1 (2026-12-19, owner: "the mcp that the copilot installed doesn't work ... I need it diagnosed").
 *
 * One place that turns "the process ended" into a sentence a person can act on.
 *
 * The old sentence was always the same: "MCP server '<name>' closed the connection". It was written
 * without asking the process for its exit code and without reading a word it had printed, so every
 * cause looked identical: a missing package, a wrong command, a missing key, a crash and a clean exit
 * all read the same way. VS Code reports "Process exited with code N" and publishes every stderr
 * line; this is the same information, in one line, so the message itself carries the diagnosis.
 *
 * Kept free of Android types so the wording is pinned by tests.
 */
object McpExitReport {

    /**
     * @param name the server's name as the owner knows it
     * @param exitCode the process's exit code, or null when it is still running (no code to report)
     * @param tail the last thing the process printed, stderr or stdout noise, or null if silent
     */
    fun reason(name: String, exitCode: Int?, tail: String?): String {
        val head = if (exitCode != null) {
            "MCP server '" + name + "' exited with code " + exitCode
        } else {
            // Only used when the pipe closed but the process is still alive: a real connection loss
            // with no exit to report, so saying "closed the connection" here is the truth.
            "MCP server '" + name + "' closed the connection"
        }
        val line = tail?.trim()?.takeIf { it.isNotEmpty() } ?: return head
        return head + ": " + line
    }

    /** The same fact as a log line, for the Output channel. */
    fun logLine(name: String, exitCode: Int?, tail: String?): String {
        val head = "mcp server '" + name + "' exited" +
            (exitCode?.let { " with code " + it } ?: "")
        val line = tail?.trim()?.takeIf { it.isNotEmpty() } ?: return head
        return head + ": " + line
    }
}
