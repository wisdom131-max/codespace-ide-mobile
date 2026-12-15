package com.codespace.ide.chat.panel

import com.codespace.ide.agent.AgentConnectorManager

/**
 * 2026-12-15 (owner): "I want the copilot to be able to use those tools get mails, do stuff
 * connectors are supposed to do". `list_connectors` was core in Ask while `use_connector` and
 * `request_connector` sat in no core set, so the copilot could list a service and then had no way to
 * call one without a `tool_search` round first, which in practice it rarely took.
 *
 * Making them core was tried and rejected: the two declarations push Agent's prompt past its cap,
 * and core membership contradicts the guard that connectors never take a slot in ordinary work. So
 * admission is intent-driven instead. When the request names a service or an action a service
 * performs, the connector family is admitted as a group, exactly as a request naming a zip admits
 * the archive tools. Nothing is admitted when the request is ordinary work.
 */
internal object ConnectorOffer {

    /**
     * Actions a connected service performs. Kept to words that mean a service is involved: "message"
     * alone is too broad ("fix the error message"), so it is matched only with a service word around
     * it by [admits].
     */
    private val ACTIONS = setOf(
        "mail", "email", "emails", "inbox", "gmail", "outlook",
        "calendar", "event", "events", "meeting", "meetings",
        "sheet", "sheets", "spreadsheet", "spreadsheets", "drive", "docs", "document",
        "slack", "notion", "jira", "linear", "figma", "canva", "discord", "gitlab",
        "github", "repo", "repos", "repository", "repositories",
        "issue", "issues", "ticket", "tickets", "pull", "pr", "prs",
        "channel", "channels", "dm", "dms", "thread", "threads",
        "notion", "atlassian", "stripe", "vercel", "cloudflare", "sentry", "render", "railway",
    )

    /** Words that only mean a service when something service-shaped is also in the request. */
    private val WEAK = setOf("message", "messages", "send", "read", "post", "comment", "task", "tasks")

    private fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }

    /**
     * True when this request is asking the copilot to act on a connected service. [services] is
     * injected so the decision is testable without the device registry.
     */
    fun admits(request: String, services: List<String> = AgentConnectorManager.SERVICES): Boolean {
        val w = words(request)
        if (w.isEmpty()) return false
        val set = w.toSet()
        val named = services.any { it in set } || set.any { it in ACTIONS }
        if (named) return true
        // "send a message" / "read the thread": a weak verb only counts beside a service noun.
        return set.any { it in WEAK } && set.any { it in ACTIONS }
    }

    /** The family, in the order it should be offered: inventory, then acting, then asking. */
    val TOOLS: List<String> = listOf("list_connectors", "use_connector", "request_connector")
}
