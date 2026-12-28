package com.codespace.ide.chat.panel

/**
 * L4 (owner approval 2026-11-11): the loaded set for the CURRENT task.
 *
 * Scoped deliberately: cleared when a new user message starts, survives every internal continuation
 * of that message, capped so a model cannot pull the whole registry back in one loop, and queried by
 * version so the session knows exactly when to rebuild the system instruction.
 */
internal object ToolLoadout {

    /**
     * G18 (2026-12-20, owner: "no artificial limits or caps ... when a limit of my own making is
     * found, fix it properly rather than explaining it away").
     *
     * The old rule was `MAX_EXTRA = 12` loaded tools per task - a number this app invented. Twelve
     * small tools and twelve huge ones cost wildly different amounts of context, and twelve is not
     * what Codex does: its deferred `tool_search` has no per-task count at all, it bounds each tool's
     * definition instead (tool_input_schema_max_bytes = 5,000, which G14 now matches) and lets the
     * model keep loading.
     *
     * So the cap is gone and the budget is the thing that actually costs: characters of tool
     * definition text for the current task. 60,000 characters is roughly 40 ordinary tools after
     * G14 compaction, it is measured, not counted, and one tool that is large on its own is still
     * allowed in - refusing it would be the old cap wearing a new name.
     */
    /**
     * 2026-12-28 (owner: "check if my tool loading core is filled up"). It WAS: the Agent catalogue
     * measured 61,569 definition characters against this 60,000 cap (Ask 26,901, Edit 50,997), so a
     * session that loaded most tools was refused the last ones with `atCap`. The budget exists to
     * bound the PROMPT, not to ration tools, so it is now set above the whole built-in catalogue
     * with room for MCP tools: no built-in tool can ever be refused for cost. ToolBudgetReportTest
     * prints the live numbers per mode and fails if the catalogue no longer fits.
     */
    const val MAX_LOADOUT_CHARS = 120_000

    /** Shorter fragments ("do", "it", "my") carry no capability signal, so they never match. */
    private const val MIN_WORD = 3

    /**
     * Words that carry no capability signal. "yes do it" must read as a follow-up, not as a task
     * about a tool whose name happens to contain one of these; the first test run proved the point
     * when "yes" was treated as a task word and cleared a load the follow-up depended on.
     */
    private val STOP = setOf(
        "yes", "yeah", "ok", "okay", "sure", "the", "and", "for", "that", "this", "what", "now",
        "then", "please", "you", "your", "our", "all", "just", "again", "more", "next", "also",
        "done", "did", "does", "how", "why", "when", "where", "who", "not", "but", "with", "from",
        "have", "has", "was", "were", "will", "would", "can", "could", "should", "about", "into",
    )

    data class LoadResult(
        val accepted: List<String>,
        val rejected: List<String>,
        /** True when the definition budget, not the mode, is what refused a name. */
        val atCap: Boolean,
        val version: Int,
        /** Characters of definition text the loaded set currently costs. */
        val usedChars: Int = 0,
    )

    private val loaded = LinkedHashSet<String>()
    private var versionCounter = 0
    private var currentMode: ChatMode = ChatMode.AGENT

    /** The conversation this loaded set belongs to. A session is a conversation, nothing wider. */
    private var sessionKey: String = ""

    /**
     * OWNER INSTRUCTION (2026-12-14): "for a1 I want it to be able to survive throughout that
     * session and with a reset to default switch (not UI) for the copilot if it's asked for an
     * unrelated task that doesn't involve the loaded tools (just for a session not other sessions)".
     *
     * This used to clear the set on every user message, which is why a tool loaded for one message
     * was unreachable on the next. It now survives the message and is trimmed only when the new
     * message shows no connection to a loaded tool.
     */
    @Synchronized
    fun beginTask(mode: ChatMode, request: String = "") {
        currentMode = mode
        if (retainRelated(request)) versionCounter++
    }

    /**
     * A conversation is the session. Switching conversations starts from the mode's default offer,
     * so a load in one chat can never widen another.
     */
    @Synchronized
    fun beginSession(conversationId: String) {
        if (sessionKey == conversationId) return
        sessionKey = conversationId
        if (loaded.isNotEmpty()) {
            loaded.clear()
            versionCounter++
        }
    }

    /**
     * The reset the owner asked for, internal rather than a switch in the UI: back to the mode's
     * default offer with nothing loaded.
     */
    @Synchronized
    fun resetToDefault(): Int {
        if (loaded.isNotEmpty()) {
            loaded.clear()
            versionCounter++
        }
        return versionCounter
    }

    /**
     * Keep a loaded tool while the request still points at it, drop it when the request has moved
     * to something else. Conservative on purpose: a follow-up ("yes", "go on", "do it") carries no
     * task words, and clearing on one of those would undo the load that made it possible.
     */
    private fun retainRelated(request: String): Boolean {
        if (loaded.isEmpty()) return false
        val words = wordsOf(request)
        if (words.isEmpty()) return false
        val before = loaded.size
        loaded.retainAll { name -> mentions(name, words) }
        return loaded.size != before
    }

    private fun wordsOf(request: String): Set<String> =
        request.lowercase().split(Regex("[^a-z0-9_]+"))
            .filter { it.length >= MIN_WORD && it !in STOP }
            .toSet()

    /** True when the tool's name or its keywords share a word with the request. */
    private fun mentions(name: String, words: Set<String>): Boolean {
        val spec = ToolRegistry.spec(name) ?: return true
        val meta = ToolMetaIndex.metaFor(spec)
        return (listOf(name) + meta.keywords)
            .flatMap { it.lowercase().split(Regex("[^a-z0-9_]+")) }
            .any { it.length >= MIN_WORD && it in words }
    }

    @Synchronized
    fun mode(): ChatMode = currentMode

    @Synchronized
    fun version(): Int = versionCounter

    @Synchronized
    fun extra(): Set<String> = LinkedHashSet(loaded)

    /**
     * Load names for this task. Mode is enforced HERE, not only at call time: a name the mode does
     * not allow is refused, so discovery can never widen what a mode may do.
     */
    @Synchronized
    fun load(
        mode: ChatMode,
        names: List<String>,
        mcpNames: List<String> = emptyList(),
        /** Cost of one tool's definition text. A caller that knows the schemas must pass this. */
        costOf: (String) -> Int = { 0 },
        budgetChars: Int = MAX_LOADOUT_CHARS,
    ): LoadResult {
        val accepted = ArrayList<String>()
        val rejected = ArrayList<String>()
        val allowed = ToolRegistry.exposed(mode).map { it.name }.toSet() + mcpNames
        var atCap = false
        var used = loaded.sumOf { costOf(it) }
        // POST-IMPLEMENTATION (2026-11-13): the version is a change stamp for the loaded SET, so a
        // replay of the same load (a retry, a continuation, a re-executed turn) must not bump it.
        // It used to bump whenever anything was accepted, including names already loaded, which
        // rebuilt the system instruction for a set that had not changed.
        var changed = false
        for (raw in names.map { it.trim() }.filter { it.isNotEmpty() }) {
            if (raw in loaded) { accepted.add(raw); continue }
            if (raw !in allowed) { rejected.add(raw); continue }
            val cost = costOf(raw)
            // The budget applies to what the set would cost AFTER this load. A single tool that is
            // larger than the whole budget on its own is still accepted when the set is empty: the
            // model asked for it, and an unloadable tool would be a dead end, not a saving.
            if (loaded.isNotEmpty() && used + cost > budgetChars) {
                atCap = true; rejected.add(raw); continue
            }
            loaded.add(raw); accepted.add(raw); changed = true; used += cost
        }
        if (changed) versionCounter++
        return LoadResult(accepted, rejected, atCap, versionCounter, used)
    }

    /** For tests and for a deliberate reset (new conversation). */
    @Synchronized
    fun clear() {
        loaded.clear(); versionCounter++
    }
}
