package com.codespace.ide.agent.facts

/**
 * 2026-12-23 (owner: "Build it fully"). Codex's usage protocol, taken from its source rather than
 * approximated.
 *
 * Codex tells the model: "If ANY relevant memory files were used: append exactly one
 * `<oai-mem-citation>` block as the VERY LAST content of the final reply", with one
 * `<file>:<line_start>-<line_end>|note=[...]` line per file in `<citation_entries>` and the session
 * ids in `<rollout_ids>` (codex-rs/ext/memories/templates/memories/read_path.md). It parses that
 * block out of the reply (memories/read/src/citations.rs, parse_memory_citation) and the count feeds
 * usage, which is what consolidation keeps or prunes by (memories/README.md).
 *
 * This is that protocol for our store. Our memories are records with ids, not files with line
 * ranges, so an entry names `memory/<id>` instead of `file:start-end`; every other part is Codex's:
 * the same tag names, the same `|note=[...]` shape, one block, last in the reply, never inside a
 * code fence. The block is STRIPPED from the reply the owner sees, which is the step the word-overlap
 * heuristic existed to avoid; that heuristic is deleted.
 */
object MemoryCitation {

    const val OPEN = "<oai-mem-citation>"
    const val CLOSE = "</oai-mem-citation>"

    private val ENTRY = Regex("^memory/([A-Za-z0-9_-]{6,})\\s*\\|note=\\[", RegexOption.IGNORE_CASE)
    private val RANGE = Regex(":\\d+-\\d+$")

    data class Parsed(
        val text: String,
        val factIds: List<String> = emptyList(),
        val conversationIds: List<String> = emptyList(),
    ) {
        val used: Boolean get() = factIds.isNotEmpty() || conversationIds.isNotEmpty()
    }

    /**
     * The reply without its citation block, plus the memories it says were used. A block with no
     * closing tag is cut to the end of the text: a forgotten tag must never reach the owner.
     */
    fun parse(reply: String): Parsed {
        if (!reply.contains(OPEN)) return Parsed(reply)
        val factIds = LinkedHashSet<String>()
        val conversationIds = LinkedHashSet<String>()
        var out = StringBuilder(reply)
        var guard = 0
        while (guard++ < 8) {
            val open = firstOutsideFence(out.toString())
            if (open < 0) break
            val closeAt = out.indexOf(CLOSE, open)
            val end = if (closeAt < 0) out.length else closeAt + CLOSE.length
            val body = out.substring(open, if (closeAt < 0) out.length else closeAt)
            collect(body, factIds, conversationIds)
            out = StringBuilder(out.substring(0, open) + out.substring(end))
        }
        return Parsed(trimEnd(out.toString()), factIds.toList(), conversationIds.toList())
    }

    /**
     * What may be shown while the reply is still arriving. A complete block is removed, and so is a
     * half-written one ("<oai-mem", "<oai-mem-citation>"), so the tag never flickers into view.
     */
    fun display(text: String): String {
        val open = firstOutsideFence(text)
        if (open >= 0) {
            val closeAt = text.indexOf(CLOSE, open)
            return if (closeAt < 0) trimEnd(text.substring(0, open))
            else trimEnd(text.substring(0, open) + text.substring(closeAt + CLOSE.length))
        }
        // A partial opening tag at the very end has no complete prefix to match yet.
        for (n in OPEN.length - 1 downTo 4) {
            if (text.endsWith(OPEN.substring(0, n))) return trimEnd(text.dropLast(n))
        }
        return text
    }

    private fun collect(body: String, facts: MutableSet<String>, conversations: MutableSet<String>) {
        var section = ""
        for (raw in body.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("<citation_entries", true)) { section = "facts"; continue }
            if (line.startsWith("</citation_entries", true)) { section = ""; continue }
            if (line.startsWith("<rollout_ids", true) || line.startsWith("<conversation_ids", true) ||
                line.startsWith("<thread_ids", true)
            ) { section = "conversations"; continue }
            if (line.startsWith("</", ignoreCase = true)) { section = ""; continue }
            if (section == "conversations") {
                if (line.matches(Regex("[A-Za-z0-9_-]{8,}"))) conversations.add(line)
                continue
            }
            val m = ENTRY.find(line)
            if (m != null) { facts.add(m.groupValues[1]); continue }
            // A bare id or Codex's own file:line shape: keep only what names one of our memories.
            val loc = line.substringBefore("|note=[").trim()
            if (loc.isEmpty()) continue
            val bare = RANGE.replace(loc, "").substringAfterLast('/').substringAfterLast(':').trim()
            if (bare.matches(Regex("[A-Za-z0-9_-]{6,}")) && !bare.contains('.')) facts.add(bare)
        }
    }

    /**
     * The first opening tag that is not inside a code fence. Codex tells the model never to put the
     * block in a fence, so a fenced one is an example in the answer and must be left alone.
     */
    private fun firstOutsideFence(text: String): Int {
        var i = 0
        var fenced = false
        while (i <= text.length) {
            val nl = text.indexOf('\n', i)
            val end = if (nl < 0) text.length else nl
            val line = text.substring(i, end).trimStart()
            if (line.startsWith("```")) {
                fenced = !fenced
            } else if (!fenced) {
                val at = text.indexOf(OPEN, i)
                if (at in i until end) return at
            }
            if (nl < 0) break
            i = nl + 1
        }
        return -1
    }

    private fun trimEnd(s: String): String = s.trimEnd()
}
