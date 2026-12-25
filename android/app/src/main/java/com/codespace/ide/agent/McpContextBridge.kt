package com.codespace.ide.agent

/**
 * 2026-12-24 (older gap: conversation history for MCP tools). Codex passes thread context to a
 * server that asks for it. The transcript lives with the panel, not with the MCP client, so the
 * panel registers the excerpt here and the client asks for it at call time.
 *
 * A server receives it ONLY when its own tool schema declares a `context` property, so nothing is
 * handed out on a guess.
 */
object McpContextBridge {

    /** The recent conversation, already trimmed, or null when no conversation is open. */
    @Volatile
    var excerpt: (() -> String?)? = null
}
