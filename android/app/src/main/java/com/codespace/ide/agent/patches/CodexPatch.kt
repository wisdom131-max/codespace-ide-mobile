package com.codespace.ide.agent.patches

import java.io.File

/**
 * E10 (2026-12-20): Codex's apply_patch format, matched from their source.
 *
 * WHY A SECOND FORMAT: the app's existing `apply_patch` is JSON, one file, one patch string. Codex's
 * is FREEFORM text and it is the tool their agent uses for almost every edit. Three differences
 * matter, and each is a real capability the JSON form cannot express:
 *
 *  1. ONE CALL, MANY FILES. A change that touches a caller and its test is one atomic edit.
 *  2. ADD AND DELETE, not only update. Their format has `*** Add File:` and `*** Delete File:`.
 *  3. ALL OR NOTHING. Every hunk is located and validated against the file on disk BEFORE anything
 *     is written, and a single mismatch refuses the whole patch. A half-applied multi-file patch is
 *     the worst possible outcome, so it is not reachable here.
 *
 * THE FORMAT, as their parser reads it:
 *
 *     *** Begin Patch
 *     *** Update File: app/src/Foo.kt
 *     @@ fun main(
 *      unchanged context
 *     -gone
 *     +added
 *     *** Add File: notes/new.md
 *     +first line
 *     *** Delete File: app/src/Dead.kt
 *     *** End Patch
 *
 * AUDITED AGAINST THEIR SOURCE (2026-12-20, apply-patch/src/{parser,seek_sequence,lib}.rs). What
 * the first version of this file claimed was a divergence turned out to be wrong in two places, and
 * both are now their behaviour rather than mine:
 *
 *  - HUNK LOCATION. Theirs is `seek_sequence`, three passes with decreasing strictness: exact, then
 *    ignoring trailing whitespace, then ignoring leading and trailing whitespace. Mine was exact
 *    only, which refused patches that are obviously right. Ported line for line, including their
 *    two rules: a chunk's lines must occur strictly AFTER its `@@` anchor, and the next chunk
 *    searches from where the previous one ended, so two identical blocks patch in order.
 *  - ABSOLUTE PATHS. Their own test (`test_apply_patch_hunks_accept_relative_and_absolute_paths`)
 *    proves absolute paths are accepted, and `resolve_path` is `cwd.join(path)`. Accepted here too.
 *  - A MISSING `*** End Patch`. Their parser REQUIRES the last line to be exactly that marker and
 *    errors "The last line of the patch must be '*** End Patch'". This file already refused, so the
 *    claim that it diverged was simply wrong.
 *
 * Two divergences remain, both deliberate:
 *  - a path that leaves the project root is refused rather than resolved. Their apply_patch is a CLI
 *    with a sandbox; every other write tool in this app is contained by the same boundary, and one
 *    escaping tool is exactly the leak this app must not have.
 *  - a failed write restores the files already written. They apply in order and return an error with
 *    a partial delta; a mobile editor that leaves half a multi-file change on disk is worse than one
 *    that says it could not.
 */
object CodexPatch {

    const val BEGIN = "*** Begin Patch"
    const val END = "*** End Patch"
    private const val UPDATE = "*** Update File:"
    private const val ADD = "*** Add File:"
    private const val DELETE = "*** Delete File:"

    sealed class Outcome {
        data class Ok(val changed: List<String>, val added: Int, val removed: Int) : Outcome()
        data class Refused(val reason: String) : Outcome()
    }

    internal data class Hunk(val anchor: String?, val lines: List<String>)

    internal sealed class Section {
        data class Update(val path: String, val hunks: List<Hunk>) : Section()
        data class Add(val path: String, val lines: List<String>) : Section()
        data class Delete(val path: String) : Section()
    }

    /** Parse only. Null means the text is not this format at all, so the caller can fall back. */
    internal fun parse(text: String): List<Section>? {
        val raw = text.replace("\r\n", "\n").lines()
        val start = raw.indexOfFirst { it.trim() == BEGIN }
        if (start < 0) return null
        val out = ArrayList<Section>()
        var i = start + 1
        var current: Section? = null
        var hunks = ArrayList<Hunk>()
        var anchor: String? = null
        var body = ArrayList<String>()

        fun flushHunk() {
            if (body.isNotEmpty() || anchor != null) {
                hunks.add(Hunk(anchor, body.toList()))
                body = ArrayList()
                anchor = null
            }
        }
        fun flushSection() {
            when (val s = current) {
                is Section.Update -> {
                    flushHunk()
                    out.add(Section.Update(s.path, hunks.toList()))
                    hunks = ArrayList()
                }
                is Section.Add -> out.add(Section.Add(s.path, body.toList()).also { body = ArrayList() })
                is Section.Delete -> out.add(s)
                null -> Unit
            }
            current = null
        }

        while (i < raw.size) {
            val line = raw[i]
            val trimmed = line.trim()
            when {
                trimmed == END -> { flushSection(); return out }
                trimmed.startsWith(UPDATE) -> {
                    flushSection()
                    current = Section.Update(trimmed.removePrefix(UPDATE).trim(), emptyList())
                }
                trimmed.startsWith(ADD) -> {
                    flushSection()
                    current = Section.Add(trimmed.removePrefix(ADD).trim(), emptyList())
                }
                trimmed.startsWith(DELETE) -> {
                    flushSection()
                    current = Section.Delete(trimmed.removePrefix(DELETE).trim())
                }
                trimmed.startsWith("@@") -> {
                    flushHunk()
                    anchor = trimmed.removePrefix("@@").trim().ifBlank { null }
                }
                trimmed.startsWith("***") -> return null // an unknown directive is not a patch we apply
                else -> when (current) {
                    is Section.Update -> if (trimmed != "\\ No newline at end of file") body.add(line)
                    is Section.Add -> body.add(line.removePrefix("+"))
                    else -> Unit
                }
            }
            i++
        }
        return null // no End marker: refuse rather than guess where it stopped
    }

    /**
     * Apply [text] under [root]. Everything is validated first; nothing is written until every
     * section is known to be applicable, and a failed write restores what was already written.
     */
    fun apply(root: File, text: String): Outcome {
        val sections = parse(text) ?: return Outcome.Refused(
            "That is not a patch: it needs " + BEGIN + " and " + END + ".",
        )
        if (sections.isEmpty()) return Outcome.Refused("The patch has no file sections.")
        val plan = ArrayList<Triple<File, String, String>>() // file, before, after
        var added = 0
        var removed = 0
        for (section in sections) {
            when (section) {
                is Section.Update -> {
                    val file = resolve(root, section.path) ?: return Outcome.Refused(escape(section.path))
                    if (!file.isFile) return Outcome.Refused("File not found: " + section.path)
                    val before = runCatching { file.readText() }.getOrNull()
                        ?: return Outcome.Refused("Could not read " + section.path)
                    val result = applyHunks(before, section.hunks)
                        ?: return Outcome.Refused(
                            "The context in " + section.path + " does not match the file, so nothing was " +
                                "changed. Read the file again and patch what is actually there.",
                        )
                    plan.add(Triple(file, before, result.first))
                    added += result.second
                    removed += result.third
                }
                is Section.Add -> {
                    val file = resolve(root, section.path) ?: return Outcome.Refused(escape(section.path))
                    if (file.exists()) return Outcome.Refused("File already exists: " + section.path)
                    val content = section.lines.joinToString("\n").let { if (it.isEmpty()) "" else it + "\n" }
                    plan.add(Triple(file, "", content))
                    added += section.lines.size
                }
                is Section.Delete -> {
                    val file = resolve(root, section.path) ?: return Outcome.Refused(escape(section.path))
                    if (!file.isFile) return Outcome.Refused("File not found: " + section.path)
                    val before = runCatching { file.readText() }.getOrNull().orEmpty()
                    plan.add(Triple(file, before, ""))
                    removed += before.lines().size
                }
            }
        }
        val done = ArrayList<Triple<File, String, String>>()
        for (step in plan) {
            val (file, before, after) = step
            val ok = runCatching {
                if (after.isEmpty() && !before.isEmpty()) file.delete() else {
                    file.parentFile?.mkdirs()
                    file.writeText(after)
                }
                true
            }.getOrDefault(false)
            if (!ok) {
                // Restore every file already written: a partial patch is never left on disk.
                for ((restored, original, _) in done.asReversed()) {
                    runCatching {
                        if (original.isEmpty()) restored.delete() else restored.writeText(original)
                    }
                }
                return Outcome.Refused("Could not write " + file.name + "; the whole patch was rolled back.")
            }
            done.add(step)
        }
        return Outcome.Ok(plan.map { it.first.name }, added, removed)
    }

    /**
     * Ported from their `seek_sequence.rs`, which is why this is line-based rather than a substring
     * search: matches are attempted with DECREASING strictness - exact, then ignoring trailing
     * whitespace, then ignoring leading and trailing whitespace. A model that indents a hunk
     * slightly differently still lands, and the file is never rewritten on a guess.
     *
     * Two of their rules ride along: a chunk's lines must occur strictly AFTER its `@@` anchor, and
     * the search for the next chunk starts where the previous one ended, so two identical blocks in
     * one file are patched in order instead of both hitting the first one.
     *
     * null when a hunk cannot be located at any strictness.
     */
    internal fun applyHunks(text: String, hunks: List<Hunk>): Triple<String, Int, Int>? {
        var lines = text.split("\n").toMutableList()
        var added = 0
        var removed = 0
        var searchFrom = 0
        for (hunk in hunks) {
            val oldLines = hunk.lines
                .filter { it.isEmpty() || it.startsWith("-") || it.startsWith(" ") }
                .map { it.removePrefix("-").removePrefix(" ") }
            val newLines = hunk.lines
                .filter { it.isEmpty() || it.startsWith("+") || it.startsWith(" ") }
                .map { it.removePrefix("+").removePrefix(" ") }
            var start = searchFrom
            if (hunk.anchor != null) {
                val anchorAt = lines.indexOfFirst { it.trim() == hunk.anchor.trim() }
                if (anchorAt < 0) return null
                start = anchorAt + 1
            }
            if (oldLines.isEmpty()) {
                // A pure insertion: the new lines go at the anchor, or at the start when there is none.
                val at = minOf(start, lines.size)
                lines = (lines.subList(0, at) + newLines + lines.subList(at, lines.size)).toMutableList()
                searchFrom = at + newLines.size
            } else {
                val at = seekSequence(lines, oldLines, start) ?: return null
                lines = (lines.subList(0, at) + newLines + lines.subList(at + oldLines.size, lines.size))
                    .toMutableList()
                searchFrom = at + newLines.size
            }
            added += hunk.lines.count { it.startsWith("+") }
            removed += hunk.lines.count { it.startsWith("-") }
        }
        return Triple(lines.joinToString("\n"), added, removed)
    }

    /** Their three passes, in their order: exact, rstrip, then trim both sides. */
    private fun seekSequence(lines: List<String>, pattern: List<String>, start: Int): Int? {
        if (pattern.isEmpty()) return start.coerceAtMost(lines.size)
        if (pattern.size > lines.size) return null
        val from = start.coerceIn(0, lines.size)
        val last = lines.size - pattern.size
        for (i in from..last) {
            if ((0 until pattern.size).all { lines[i + it] == pattern[it] }) return i
        }
        for (i in from..last) {
            if ((0 until pattern.size).all { lines[i + it].trimEnd() == pattern[it].trimEnd() }) return i
        }
        for (i in from..last) {
            if ((0 until pattern.size).all { lines[i + it].trim() == pattern[it].trim() }) return i
        }
        return null
    }

    private fun escape(path: String) = "Refused: " + path + " is outside the project."

    private fun resolve(root: File, path: String): File? {
        if (path.isBlank()) return null
        val rootPath = runCatching { root.canonicalFile }.getOrNull() ?: return null
        // An absolute path is taken as itself, not re-rooted: Kotlin's File(parent, child) folds an
        // absolute child UNDER the parent, which would silently point at the wrong file. Codex
        // accepts absolute paths in their own tests, so this matches them, and the containment
        // check below is what keeps it inside the project.
        val raw = File(path)
        val target = runCatching {
            if (raw.isAbsolute) raw.canonicalFile else File(rootPath, path).canonicalFile
        }.getOrNull() ?: return null
        val inside = target.path == rootPath.path || target.path.startsWith(rootPath.path + File.separator)
        return if (inside) target else null
    }
}
