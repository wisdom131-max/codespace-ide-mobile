package com.codespace.ide.agent

/**
 * 2026-12-24 (owner: "Complete the remaining 8"). Codex isolates parallel work in a git worktree so
 * two agents editing the same repository cannot collide: each task gets its own checkout, its own
 * branch and its own files, and the owner's working tree is untouched until someone merges. The app
 * ran every delegated task in the one project directory, so two subagents writing the same file was
 * a race the owner would see as "it undid my edit".
 *
 * The rules are pure: a worktree lives under the project at .vncode/worktrees/<slug>, on a branch
 * named vncode/wt-<slug>, cut from HEAD. The commands are git's own, run through the visible
 * terminal, so nothing here invents a file layout git does not understand.
 */
object WorktreeIsolation {

    const val ROOT = ".vncode/worktrees"

    /** A name git will accept: lower-case, dashes, no spaces or slashes. */
    fun slug(name: String): String {
        val s = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return if (s.isBlank()) "task" else s.take(40)
    }

    fun branchFor(name: String): String = "vncode/wt-" + slug(name)

    fun pathFor(projectRoot: String, name: String): String =
        projectRoot.trimEnd('/') + "/" + ROOT + "/" + slug(name)

    /** Cut a worktree from HEAD on its own branch. */
    fun createCommand(projectRoot: String, name: String): String =
        "git -C " + quote(projectRoot) + " worktree add -b " + quote(branchFor(name)) + " " +
            quote(pathFor(projectRoot, name)) + " HEAD"

    fun listCommand(projectRoot: String): String = "git -C " + quote(projectRoot) + " worktree list"

    /**
     * Remove a worktree. The branch is deliberately NOT deleted: its commits are the work, and a
     * cleanup that throws away commits is the one mistake this must never make.
     */
    fun removeCommand(projectRoot: String, name: String): String =
        "git -C " + quote(projectRoot) + " worktree remove --force " + quote(pathFor(projectRoot, name))

    /** True when the tool output says git refused, so the caller can report it rather than claim success. */
    fun looksRefused(output: String): Boolean {
        val o = output.lowercase()
        return o.contains("fatal:") || o.contains("error:") || o.contains("not a git repository") ||
            o.contains("already exists")
    }

    private fun quote(v: String): String = "'" + v.replace("'", "'\\''") + "'"
}
