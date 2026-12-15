package com.codespace.ide.agent.facts

import java.io.File

/**
 * 2026-12-15 (owner): codebase-memory-mcp keeps a persistent knowledge graph so the agent stops
 * re-grepping the repo. A full graph is too much to bolt on; this is the honest first step: the
 * project's structure is computed once and reused until the tree actually changes, judged by a
 * fingerprint of the directories and file count rather than by a timer.
 */
object StructureIndex {

    const val FILE_NAME = "structure_index.txt"

    /** Cheap identity of a tree: its directories and its file count, not its contents. */
    fun fingerprint(root: File): String {
        if (!root.isDirectory) return "missing"
        var files = 0
        var dirs = 0
        root.walkTopDown()
            // .vncode holds this cache, so counting it would invalidate the cache by writing it.
            .onEnter {
                if (it.name == ".git" || it.name == "build" || it.name == ".vncode") false
                else { dirs++; true }
            }
            .forEach { if (it.isFile) files++ }
        return root.absolutePath.hashCode().toString(36) + ":" + files + ":" + dirs
    }

    /** The cached structure when the tree is unchanged, else recomputed through [compute] and cached. */
    fun get(root: File, compute: () -> String): String {
        val print = fingerprint(root)
        val cache = File(root, ".vncode/" + FILE_NAME)
        val cached = runCatching {
            if (!cache.isFile) null else {
                val first = cache.readLines().firstOrNull().orEmpty()
                if (first == print) cache.readText().substringAfter('\n', "") else null
            }
        }.getOrNull()
        if (!cached.isNullOrBlank()) return cached
        val fresh = runCatching { compute() }.getOrElse { return "" }
        runCatching {
            cache.parentFile?.mkdirs()
            cache.writeText(print + "\n" + fresh)
        }
        return fresh
    }

    /** Drops the cache, so the next read recomputes. */
    fun invalidate(root: File) {
        runCatching { File(root, ".vncode/" + FILE_NAME).delete() }
    }
}
