package com.codespace.ide.chat.panel

/**
 * L2 + L3 (owner approval 2026-11-11): which tools a turn OFFERS, and why.
 *
 * Kept beside the loadout but in its own file: the offer is a pure decision about a request, while
 * the loadout is per-task mutable state. One is tested by scoring, the other by lifecycle.
 */
internal object ToolRelevance {

    /** Words a request can use for a capability, mapped to the tool that provides it. */
    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "find" to listOf("grep_search", "file_search", "search_files"),
        "search" to listOf("grep_search", "file_search", "search_files"),
        "locate" to listOf("file_search", "list_files"),
        "compare" to listOf("diff_files", "git_diff"),
        "diff" to listOf("diff_files", "git_diff"),
        "replace" to listOf("grep_replace_all", "replace_string_in_file", "multi_replace_string_in_file"),
        "refactor" to listOf("grep_replace_all", "multi_replace_string_in_file"),
        "everywhere" to listOf("grep_replace_all"),
        "rename" to listOf("move_path", "grep_replace_all"),
        "move" to listOf("move_path"),
        "json" to listOf("json_query"),
        "jsonpath" to listOf("json_query"),
        "jq" to listOf("json_query"),
        "extract" to listOf("json_query"),
        "csv" to listOf("csv_parse"),
        "spreadsheet" to listOf("csv_parse"),
        "rows" to listOf("csv_parse"),
        "columns" to listOf("csv_parse"),
        "dataset" to listOf("csv_parse"),
        "base64" to listOf("base64_codec"),
        "b64" to listOf("base64_codec"),
        "decode" to listOf("base64_codec"),
        "encode" to listOf("base64_codec"),
        "hash" to listOf("checksum"),
        "verify" to listOf("checksum", "runTests"),
        "integrity" to listOf("checksum"),
        // POST-IMPLEMENTATION (2026-11-13): found by DynamicToolLoadingIntegrationTest. A request
        // that SAID "check git status" did not get git_status in ASK, because "status" is not a
        // synonym on its own and "git " only scores by category. Exact phrases are supported here
        // (contains), so the phrase is the precise fix rather than widening "status" to everything.
        "git status" to listOf("git_status", "git_diff"),
        "merge" to listOf("git_status", "git_diff", "git_conflict_resolve"),
        "zip" to listOf("zip_list", "zip_extract", "zip_create"),
        "unzip" to listOf("zip_extract", "zip_list"),
        "archive" to listOf("zip_list", "zip_extract"),
        "commit" to listOf("git_commit_push", "git_status"),
        "branch" to listOf("git_branch"),
        "stash" to listOf("git_stash"),
        "tag" to listOf("git_tag"),
        "release" to listOf("git_tag"),
        "history" to listOf("git_diff", "git_status", "github_repo"),
        "research" to listOf("web_search", "web_fetch"),
        "news" to listOf("web_search"),
        "latest" to listOf("web_search", "web_fetch"),
        "trending" to listOf("web_search"),
        "url" to listOf("web_fetch"),
        "page" to listOf("web_fetch"),
        "database" to listOf("read_entities", "create_entity"),
        "notebook" to listOf("copilot_getNotebookSummary", "edit_notebook_file"),
        "test" to listOf("runTests", "test_failure"),
        "build" to listOf("run_command", "install_package"),
        "install" to listOf("install_package"),
        "remember" to listOf("save_memory", "read_memory"),
        "forget" to listOf("delete_memory"),
        "summary" to listOf("read_project_structure", "read_file"),
        "overview" to listOf("read_project_structure"),
    )

    /** A coarse task kind. It exists to make the offer explainable, not to replace scoring. */
    enum class TaskKind { DISCOVER, COMPARE, MODIFY, GIT, RESEARCH, TEST, EXPLAIN, UNKNOWN }

    /**
     * 2026-12-14 (owner): "I could ask 'read my mail' he should know what to do", and the same for
     * every other connector without naming one. These are the plain words people use for the
     * services the Connectors Hub carries, and each resolves to the trio that lists, requests and
     * calls a connector. Before this, "mail" scored zero on all three, so the connector tools never
     * reached the offer and the copilot reported that they "weren't loaded".
     *
     * Deliberately narrow. Words that also describe ordinary work are left out ("message", "chat",
     * "drive" as a verb, "photo" as a file), because a false positive here costs a real tool its
     * slot. The service noun has to mean the service.
     */
    private val CONNECTOR_TOOLS: List<String> =
        listOf("list_connectors", "use_connector", "request_connector")

    private val SERVICE_SYNONYMS: Map<String, List<String>> = listOf(
        "mail", "email", "inbox", "gmail", "outlook", "calendar", "sheets", "spreadsheet",
        "slack", "notion", "jira", "trello", "asana", "contacts", "whatsapp", "telegram",
        "discord", "linkedin", "dropbox", "onedrive",
    ).associateWith { CONNECTOR_TOOLS }

    fun kindOf(request: String): TaskKind {
        val t = request.lowercase()
        fun has(vararg w: String) = w.any { t.contains(it) }
        return when {
            has("research", "news", "latest", "trending", "what is happening") -> TaskKind.RESEARCH
            has("commit", "branch", "stash", "tag", "rebase", "pull", "git ") -> TaskKind.GIT
            has("compare", "diff", "versus", " vs ") -> TaskKind.COMPARE
            has("test", "failing", "build fails", "verify") -> TaskKind.TEST
            has("find all", "search", "where is", "which files", "locate", "grep") -> TaskKind.DISCOVER
            has("fix", "add", "create", "change", "rename", "edit", "implement", "refactor") -> TaskKind.MODIFY
            has("explain", "how does", "why", "summarize", "summarise", "what does") -> TaskKind.EXPLAIN
            else -> TaskKind.UNKNOWN
        }
    }

    /**
     * Score one tool for one request. Bounded, additive, and stable: the same request always
     * produces the same order, which is what makes the behaviour explainable in a bug report.
     */
    fun score(spec: ToolSpec, meta: ToolMeta, request: String, kind: TaskKind): Int {
        val t = request.lowercase()
        val words = ToolMetaIndex.tokens(t).filter { it.length > 2 }.toSet()
        var s = 0
        if (t.contains(spec.name.lowercase())) s += 60
        (SYNONYMS.entries + SERVICE_SYNONYMS.entries).forEach { (word, tools) ->
            if (t.contains(word) && tools.contains(spec.name)) s += 40
        }
        // 2026-12-21 (owner): a substring match needs BOTH sides to be a real word. With 3-letter
        // words, "all" matched inside "install" and "this" inside "everything", so any tool whose
        // keywords contained them scored for any request using those everyday words. Adding the
        // picture and marketplace tools made a plugin installer outrank read_file for "find all
        // Kotlin files". Equality always counts; a substring only when both are 4+ letters.
        s += meta.keywords.count { k ->
            words.any { w -> k == w || (k.length >= 4 && w.length >= 4 && (k.contains(w) || w.contains(k))) }
        } * 10
        s += ToolMetaIndex.tokens(spec.name).count { it in words } * 12
        s += when (kind) {
            TaskKind.DISCOVER -> if (meta.category == ToolCategory.SEARCH || spec.name == "read_file") 18 else 0
            TaskKind.COMPARE -> if (spec.name == "diff_files" || spec.name == "read_file") 22 else 0
            TaskKind.MODIFY -> if (meta.category == ToolCategory.EDIT) 16 else 0
            TaskKind.GIT -> if (meta.category == ToolCategory.GIT) 20 else 0
            TaskKind.RESEARCH -> if (meta.category == ToolCategory.WEB) 22 else 0
            TaskKind.TEST -> if (meta.category == ToolCategory.TESTING || spec.name == "run_command") 16 else 0
            TaskKind.EXPLAIN -> if (meta.category == ToolCategory.FILES || meta.category == ToolCategory.SEARCH) 12 else 0
            TaskKind.UNKNOWN -> 0
        }
        // A cheap tool that answers the same question beats an expensive one.
        // A tool that has already failed twice in a row this session is a worse bet than a fresh
        // one, and this is the only place that knows it.
        s += ToolHealth.adjustment(spec.name)
        s += when (meta.cost) {
            ToolCost.CHEAP -> 4
            ToolCost.NORMAL -> 0
            ToolCost.HEAVY -> -6
        }
        return s
    }

    /** Ranked names for a request, best first, ties broken by registry order. */
    fun rank(mode: ChatMode, request: String, exclude: Set<String> = emptySet()): List<String> {
        val kind = kindOf(request)
        val exposed = ToolRegistry.exposed(mode).filter { it.name !in exclude }
        return exposed.mapIndexed { i, spec -> Triple(spec.name, score(spec, ToolMetaIndex.metaFor(spec), request, kind), i) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
    }
}

/**
 * Lean Tool Mode: the offer for one turn, and the reason for it.
 *
 * The note is user-visible, because an offer that cannot be explained is indistinguishable from a
 * bug when a tool "goes missing".
 */
/**
 * 2026-12-14 (owner): "I could ask: we're going to be doing only research for this task so let's get
 * to it; he could be able to drop off core tools and other unrelevant tools", with the tools back to
 * normal afterwards.
 *
 * Narrowed on purpose. Nothing is deleted: a focused message OFFERS fewer tools, and every
 * mode-allowed tool can still be loaded with tool_search, so a task that turns out to need one
 * cannot be blocked by the narrowing. The offer is recomputed for every message, so the next message
 * is back to the mode's normal set without any restore step to get wrong.
 */
internal object ToolFocus {

    enum class Kind { NONE, RESEARCH }

    private val RESEARCH_PHRASES = listOf(
        "only research", "research only", "just research", "research for this task",
        "only be doing research", "no code changes", "read only task",
    )

    /** Kept whatever the focus: the load path and memory are needed even in a narrowed message. */
    private val ALWAYS = setOf(
        "tool_search", "save_memory", "read_memory", "delete_memory", "memory_search",
    )

    private val RESEARCH_CATEGORIES = setOf(
        ToolCategory.WEB, ToolCategory.SEARCH, ToolCategory.FILES, ToolCategory.MEMORY,
        ToolCategory.CONNECTORS,
    )

    fun detect(request: String): Kind {
        val t = request.lowercase()
        return if (RESEARCH_PHRASES.any { t.contains(it) }) Kind.RESEARCH else Kind.NONE
    }

    fun allows(kind: Kind, name: String): Boolean {
        if (kind == Kind.NONE) return true
        if (name in ALWAYS) return true
        val spec = ToolRegistry.spec(name) ?: return true
        return ToolMetaIndex.metaFor(spec).category in RESEARCH_CATEGORIES
    }
}

internal object ToolOffer {

    /** How many zero-scoring core names a named match may displace. Small on purpose. */
    private const val MAX_SWAPS = 3


    data class Plan(
        val names: List<String>,
        /** One line for the transcript: what was offered and why. Null when nothing was limited. */
        val note: String?,
        val total: Int,
    )

    fun plan(mode: ChatMode, request: String, enabled: Boolean = true): Plan {
        val exposed = ToolRegistry.exposed(mode).map { it.name }
        if (!enabled) return Plan(exposed, null, exposed.size)
        val focus = ToolFocus.detect(request)
        val core = ToolMetaIndex.core(mode).filter { it in exposed }
            .filter { ToolFocus.allows(focus, it) }
        // 2026-12-04: this comment described targets of 10/16/25, one above each core set, and
        // said the contract was asserted by DynamicToolsTest. Both had gone stale. The owner raised
        // the targets on 2026-12-03 so relevance can admit more than one request-specific tool, and
        // the live numbers are core + 3 in Ask and core + 6 in Edit and Agent, asserted by
        // ToolOfferAllowanceTest: ASK 10 core / 13 target, EDIT 16 / 22, AGENT 25 / 31 (the counts
        // moved by one on 2026-12-06 when save_memory joined ASK_CORE). Limitation
        // L23 (a request needing two tools such as zip_extract and zip_list) is therefore resolved
        // in Edit and Agent and has three slots to work with in Ask. Read the numbers from
        // ToolMetaIndex.target rather than from this comment.
        val target = ToolMetaIndex.target(mode)
        val picked = LinkedHashSet(core)
        // 2026-12-14 (owner): "he saw the tools was able to list them/find them but wasn't able to
        // call them". A tool loaded earlier in the session was named in the instruction (visible =
        // offered + loaded) while the request carried no schema for it, because the offer never
        // re-admitted it. Loaded tools are offered again here; the target below still bounds how
        // much RELEVANCE can add on top.
        // Loaded tools are carried, but the offer still respects the target: a set larger than the
        // cap is the same token problem the cap exists to prevent. Core always fits (27 < 33 in the
        // widest mode), so the room left over is what loaded tools may use.
        picked.addAll(
            ToolLoadout.extra().filter { it in exposed }.take(maxOf(0, target - core.size)),
        )
        // 2026-12-15 (owner): "get mails, do stuff connectors are supposed to do". The connector
        // family is admitted together when the request names a service or an action a service
        // performs, so acting on a connected service costs no tool_search round. It is still not
        // core: an ordinary request ("commit this change and push it") admits none of them, which is
        // what ConnectorIntentTest guards, and the target below still bounds the whole offer.
        // 2026-12-15: Ask is read-only, so it never gains a state-changing connector tool from this
        // admission. DynamicToolLoadingIntegrationTest caught the first version handing Ask
        // request_connector (a card and an OAuth flow) on a research request; Ask already carries
        // list_connectors in its core, which is all a read-only mode may do.
        if (mode != ChatMode.ASK && ConnectorOffer.admits(request)) {
            for (name in ConnectorOffer.TOOLS) {
                if (picked.size >= target) break
                if (name in exposed) picked.add(name)
            }
        }
        var added = 0
        val ranked = ToolRelevance.rank(mode, request, exclude = picked)
        for (name in ranked) {
            if (picked.size >= target) break
            picked.add(name); added++
        }
        // 2026-11-11 (Wave 1 Group A): relevance may only use the slots the core set leaves free.
        // An earlier attempt let a named match displace a zero-scoring core name; ToolOfferTest
        // caught it immediately ("ASK lost core web_search for ''"), and it was right: evicting the
        // mode's own core makes the offer unreliable, which is worse than offering fewer matches.
        val names = exposed.filter { it in picked }
        // Coverage, not just ranking: if the request needs a capability this turn cannot reach, the
        // note says so now rather than after a refusal halfway through the work.
        val gap = ToolCapabilityPlan.note(
            ToolCapabilityPlan.assess(request, mode, names.toSet()),
        )
        val base = if (names.size < exposed.size) {
            "Offered " + names.size + " of " + exposed.size + " tools this turn" +
                (if (added > 0) " (" + added + " matched your request)" else "") +
                "; the rest can be loaded with tool_search."
        } else null
        val focusNote = if (focus == ToolFocus.Kind.NONE) null else
            "Focused offer for this message: " + names.size + " tools. Every mode-allowed tool can " +
                "still be loaded with tool_search, and the next message is back to the normal set."
        val note = listOfNotNull(base, gap.takeIf { it.isNotBlank() }, focusNote)
            .joinToString("; ").ifBlank { null }
        return Plan(names, note, exposed.size)
    }
}
