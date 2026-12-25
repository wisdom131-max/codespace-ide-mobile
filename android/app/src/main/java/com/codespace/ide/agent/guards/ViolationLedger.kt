package com.codespace.ide.agent.guards

import java.io.File

/**
 * 2026-12-24 (owner: "close all the gaps"). Codex records every sandbox denial to a violation file;
 * ours refused with a sentence and forgot it, so nothing could answer "what has the copilot tried to
 * do that I stopped, and how often". This is that record: one JSON line per refusal, capped by
 * rotation, readable from the diagnostics screen and by the copilot itself.
 *
 * Deliberately not a gate: it only observes. A refusal is still decided by Guards, and recording
 * never changes the answer the model receives.
 */
object ViolationLedger {

    private const val FILE_NAME = "copilot-violations.jsonl"
    private const val MAX_LINES = 500

    @Volatile private var dir: File? = null
    private val memory = ArrayDeque<String>()

    /** Idempotent. Called from the tool door, which is the only place with a Context. */
    @Synchronized
    fun attach(filesDir: File) {
        if (dir == filesDir) return
        dir = filesDir
    }

    /** One refusal: which tool, which rule, and what it named. */
    @Synchronized
    fun record(tool: String, rule: String, detail: String, now: Long = System.currentTimeMillis()) {
        val line = buildString {
            append("{\"at\":").append(now)
            append(",\"tool\":\"").append(esc(tool)).append('"')
            append(",\"rule\":\"").append(esc(rule)).append('"')
            append(",\"detail\":\"").append(esc(detail.take(300))).append('"')
            append('}')
        }
        memory.addLast(line)
        while (memory.size > MAX_LINES) memory.removeFirst()
        val f = dir?.let { File(it, FILE_NAME) } ?: return
        runCatching {
            if (f.length() > 256L * 1024) f.delete()
            f.appendText(line + "\n")
        }
    }

    /** One refusal, parsed. */
    data class Entry(val at: Long, val tool: String, val rule: String, val detail: String)

    /** Newest first, for the diagnostics screen. */
    @Synchronized
    fun recent(limit: Int = 50): List<String> = memory.toList().asReversed().take(limit)

    /**
     * 2026-12-25 (older gap: "the violation file has no screen"). The in-memory deque dies with the
     * process, so the screen read only what this session had already refused. This reads the FILE,
     * newest first, and a line that cannot be parsed is skipped rather than shown as a broken row.
     */
    fun read(dir: File?, limit: Int = 200): List<Entry> {
        val f = dir?.let { File(it, FILE_NAME) } ?: return emptyList()
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines().asReversed().mapNotNull { line -> parse(line) }.take(limit)
        }.getOrDefault(emptyList())
    }

    private fun parse(line: String): Entry? = runCatching {
        val o = org.json.JSONObject(line)
        Entry(
            at = o.optLong("at"),
            tool = o.optString("tool"),
            rule = o.optString("rule"),
            detail = o.optString("detail"),
        )
    }.getOrNull()

    /** How many refusals the file holds, so the screen can say "3 of 812". */
    fun count(dir: File?): Int {
        val f = dir?.let { File(it, FILE_NAME) } ?: return 0
        if (!f.isFile) return 0
        return runCatching { f.readLines().count { it.isNotBlank() } }.getOrDefault(0)
    }

    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}
