package com.codespace.ide.agent

/**
 * READ-BEFORE-WRITE, STALENESS HALF.
 *
 * The failure this prevents: the model reads a file, something else changes it on disk (the user
 * editing in another tab, a build regenerating it, a formatter), and the model then writes a
 * version built from what it read - silently discarding the change it never saw.
 *
 * Precedent: Harness Engineering 101 `src/harness/harness.py:157` `gate()` keeps
 * `READ_STATE = {}` ("path -> mtime when the model last read it") and refuses an edit when
 * `os.path.getmtime(path) > READ_STATE[path]` with "BLOCKED: file changed on disk since you read it.
 * Re-read it first."
 *
 * What is deliberately NOT copied, and why:
 *  - Harness also refuses an edit to a file that was never read ("you have not read this file").
 *    VN Code does not: `replace_string_in_file` and `apply_patch` already refuse when the text they
 *    were given does not match what is on disk, so a blind edit cannot silently corrupt anything,
 *    and a whole-file write to a NEW path is the normal way a file is created. Enforcing "must read
 *    first" would refuse creation and every staged edit that never had a prior read.
 *  - Harness exempts whole-file writes from the staleness check because its `write_file` only
 *    creates. VN Code's `write_file` also overwrites, which is exactly the case where an unseen
 *    change is lost, so here the staleness check DOES cover whole-file writes.
 *
 * The check therefore has one rule: a path this session has read, whose modification time has moved
 * since that read, cannot be written until it is read again.
 *
 * Scope: in-process, bounded, and per session process. A read from a previous process is unknown,
 * so nothing is refused on the first write after a restart - failing open, like the source.
 */
object ReadBeforeWrite {

    /** Bounded so a long session cannot grow this without limit. Oldest entries go first. */
    private const val MAX = 512

    private val readAt = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > MAX
    }

    private val lock = Any()

    /** Records that this session read [path] while its modification time was [mtime]. */
    fun record(path: String, mtime: Long) = synchronized(lock) {
        if (path.isNotBlank() && mtime > 0L) readAt[path] = mtime
    }

    /** Forgets a path (used by tests and by a caller that deliberately wants a clean slate). */
    fun forget(path: String) = synchronized(lock) { readAt.remove(path) }

    /** When this session last saw [path], or null when it never did. */
    fun recordedMtime(path: String): Long? = synchronized(lock) { readAt[path] }

    fun clear() = synchronized(lock) { readAt.clear() }

    /**
     * The refusal to return, or null when the write may proceed.
     *
     * @param currentMtime the file's modification time right now (ignored when [exists] is false).
     */
    fun refusal(path: String, currentMtime: Long, exists: Boolean): String? {
        if (!exists) return null
        val seen = recordedMtime(path) ?: return null
        if (currentMtime <= seen) return null
        return "Refused: " + path + " changed on disk after you read it, so writing now would " +
            "throw away a change you have not seen. Read it again, re-apply your change to what " +
            "is actually there, and write once more."
    }
}
