package com.codespace.ide.chat.ui

/**
 * 2026-12-25 (owner: "Do codex's shape ... match everything").
 *
 * Codex does NOT use inline citation tags. Its own base instruction forbids them: "NEVER output
 * inline citations like 【F:README.md†L5-L14】 in your outputs. The CLI is not able to render these
 * so they will just be broken in the UI. Instead, if you output valid filepaths, users will be able
 * to click on them to open the files in their editor." (default.md, shipped verbatim in CODING).
 *
 * So Codex's shape is the opposite of a tag protocol: the model writes an ordinary path, and the
 * client makes THAT path clickable. Ours had the ban but not the second half, so a path was visible
 * and dead. This is the second half.
 *
 * Deliberately conservative: a candidate becomes a link only when the file actually exists, so the
 * renderer never invents a target and never underlines prose that merely looks like a path.
 */
internal object FilePathRefs {

    data class Ref(val start: Int, val end: Int, val shown: String, val path: String, val line: Int?)

    /** Extensions that make a bare name (no slash) worth testing against the disk. */
    private val CODE_EXT = setOf(
        "kt", "kts", "java", "py", "ts", "tsx", "js", "jsx", "json", "md", "xml", "gradle",
        "sh", "yml", "yaml", "toml", "rs", "go", "c", "h", "cpp", "hpp", "txt", "html", "css",
        "sql", "properties", "ini", "conf", "pro", "mk", "dart", "swift", "rb", "php", "cs",
    )

    /** A token of path characters, optionally followed by :line or :line-line. */
    private val CANDIDATE = Regex(
        "(?<![\\w./-])([A-Za-z0-9_./\\\\-]+\\.[A-Za-z0-9]{1,8})(?::(\\d+)(?:-(\\d+))?)?",
    )

    /**
     * Every real file path in [text]. [exists] decides what is real; ranges already claimed by a URL
     * are skipped so a path inside a link is never double-annotated.
     */
    fun find(
        text: String,
        exists: (String) -> Boolean,
        claimed: List<IntRange> = emptyList(),
    ): List<Ref> {
        val out = mutableListOf<Ref>()
        for (m in CANDIDATE.findAll(text)) {
            val start = m.range.first
            if (claimed.any { start >= it.first && start <= it.last }) continue
            val raw = m.groupValues[1]
            val path = raw.trim('/')
            if (path.isEmpty()) continue
            // A bare name needs a code-ish extension; a path with a slash may have any extension.
            val ext = path.substringAfterLast('.', "").lowercase()
            if (!path.contains('/') && ext !in CODE_EXT) continue
            if (!exists(path)) continue
            val shown = m.value
            out += Ref(
                start = start,
                end = start + shown.length,
                shown = shown,
                path = path,
                line = m.groupValues[2].toIntOrNull(),
            )
        }
        return out
    }

    /** True when the whole span is one path, which is what a backticked path looks like. */
    fun asSinglePath(span: String, exists: (String) -> Boolean): Ref? {
        // Tolerate the backticks even though the parser normally strips them: a model that writes
        // its own ticks must not lose the link.
        val t = span.trim().trim('`').trim()
        if (t.isEmpty() || t.contains(' ')) return null
        val m = CANDIDATE.matchEntire(t) ?: return null
        val path = m.groupValues[1].trim('/')
        val ext = path.substringAfterLast('.', "").lowercase()
        if (!path.contains('/') && ext !in CODE_EXT) return null
        if (!exists(path)) return null
        return Ref(0, t.length, t, path, m.groupValues[2].toIntOrNull())
    }
}
