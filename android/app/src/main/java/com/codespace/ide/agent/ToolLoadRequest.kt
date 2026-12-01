package com.codespace.ide.agent

/**
 * OWNER REPORT (2026-12-01, device screenshot): the copilot was blocked from loading zip_list.
 *
 * The transcript shows it calling tool_search with the QUERY set to `load:zip_list`, then
 * `load:["zip_list"]`. Both are the documented loading syntax written into the wrong field, and the
 * old code searched them as text, judged them unrelated to the ask, and answered with a wrong-target
 * warning. Nothing was loaded, so the tool it needed never became callable.
 *
 * A `load:` prefix is a load request wherever it appears, so it is parsed as one and never treated
 * as a search string.
 */
internal object ToolLoadRequest {

    private val PREFIX = Regex("^\\s*load\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val NAME = Regex("[A-Za-z0-9_][A-Za-z0-9_.\\-]*")

    /**
     * Splits a `load:` query into an empty search query plus the names to load, merged with any
     * names already given in the structured `load` argument. Anything without the prefix is returned
     * untouched, so an ordinary search behaves exactly as before.
     */
    fun parse(query: String, explicit: List<String>): Pair<String, List<String>> {
        val match = PREFIX.find(query) ?: return query.trim() to explicit
        val rest = query.substring(match.range.last + 1)
        val names = NAME.findAll(rest)
            .map { it.value.trim('.', '-', '_') }
            .filter { it.isNotBlank() && !it.equals("load", true) }
            .toList()
        return "" to (explicit + names)
    }
}
