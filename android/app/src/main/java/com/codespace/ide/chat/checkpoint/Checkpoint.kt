package com.codespace.ide.chat.checkpoint

import java.io.File

/**
 * OWNER DECISION (2026-12-03): "Will the structured checkpoints be added and visible in the thinking
 * tree I'd like that."
 *
 * This is the record half of Stage A. A checkpoint is what survives when older turns leave the
 * prompt: the goal, where the work stands, what was decided and what is blocked. It is deliberately
 * STRUCTURED rather than prose, so the thinking tree can show it as a node and a reader can scan it
 * without re-reading the conversation.
 *
 * What this file does NOT do, on purpose:
 *  - it never calls a model. Base44 writes checkpoints with a model; we do not, because a phone
 *    cannot afford a summarising request per turn and a model summary can drop the detail that
 *    matters.
 *  - it never truncates the underlying transcript. The archive keeps the full text; this is the
 *    index over it.
 *
 * Storage is one append-only file per conversation, line per checkpoint, oldest first. A corrupt
 * line is skipped rather than throwing, so one bad write cannot make history unreadable.
 */
internal data class Checkpoint(
    /** Turn this checkpoint closes, so the tree can attach it to the right node. */
    val turnId: String,
    val createdAtMs: Long,
    val goal: String = "",
    val state: String = "",
    val progress: String = "",
    val nextSteps: List<String> = emptyList(),
    val decisions: List<String> = emptyList(),
    val blockers: List<String> = emptyList(),
) {
    /** True when there is nothing worth showing; an empty checkpoint is never written. */
    val isEmpty: Boolean
        get() = goal.isBlank() && state.isBlank() && progress.isBlank() &&
            nextSteps.isEmpty() && decisions.isEmpty() && blockers.isEmpty()

    /** One line for the prompt index: the smallest honest statement of where the work stands. */
    fun digest(): String = buildString {
        if (goal.isNotBlank()) append("goal=").append(goal)
        if (state.isNotBlank()) { if (isNotEmpty()) append("; "); append("state=").append(state) }
        if (nextSteps.isNotEmpty()) {
            if (isNotEmpty()) append("; ")
            append("next=").append(nextSteps.joinToString(" | "))
        }
        if (blockers.isNotEmpty()) {
            if (isNotEmpty()) append("; ")
            append("blocked=").append(blockers.joinToString(" | "))
        }
    }

    fun encode(): String = listOf(
        sanitise(turnId), createdAtMs.toString(), sanitise(goal), sanitise(state), sanitise(progress),
        // Each ELEMENT is cleaned before the list is joined: sanitising after the join replaced the
        // list separator with a space and collapsed every list to a single item.
        nextSteps.joinToString(LIST) { sanitise(it) },
        decisions.joinToString(LIST) { sanitise(it) },
        blockers.joinToString(LIST) { sanitise(it) },
    ).joinToString(FIELD)

    companion object {
        /** Unit separator and record separator: never appear in chat text, so no escaping is needed. */
        internal const val FIELD = "\u001F"
        internal const val LIST = "\u001E"

        internal fun sanitise(text: String): String =
            text.replace(FIELD, " ").replace(LIST, " ").replace("\n", " ").trim()

        fun decode(line: String): Checkpoint? {
            val parts = line.split(FIELD)
            if (parts.size < 8) return null
            return Checkpoint(
                turnId = parts[0],
                createdAtMs = parts[1].toLongOrNull() ?: return null,
                goal = parts[2],
                state = parts[3],
                progress = parts[4],
                nextSteps = splitList(parts[5]),
                decisions = splitList(parts[6]),
                blockers = splitList(parts[7]),
            )
        }

        private fun splitList(raw: String): List<String> =
            if (raw.isBlank()) emptyList() else raw.split(LIST).filter { it.isNotBlank() }
    }
}

/**
 * Append-only checkpoint log for one conversation. Writes are small and atomic enough for a single
 * writer (the turn that just finished), and reads tolerate a partial trailing line.
 */
internal object CheckpointStore {

    private const val MAX_KEPT = 40

    fun file(root: File, conversationId: String): File =
        File(File(root, "checkpoints"), sanitiseName(conversationId) + ".log")

    fun append(root: File, conversationId: String, checkpoint: Checkpoint): Boolean {
        if (checkpoint.isEmpty) return false
        return runCatching {
            val f = file(root, conversationId)
            f.parentFile?.mkdirs()
            f.appendText(checkpoint.encode() + "\n")
            trim(f)
            true
        }.getOrDefault(false)
    }

    fun load(root: File, conversationId: String, limit: Int = MAX_KEPT): List<Checkpoint> {
        val f = file(root, conversationId)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines()
                .mapNotNull { if (it.isBlank()) null else Checkpoint.decode(it) }
                .takeLast(limit.coerceAtLeast(1))
        }.getOrDefault(emptyList())
    }

    fun latest(root: File, conversationId: String): Checkpoint? =
        load(root, conversationId, 1).lastOrNull()

    /**
     * Every checkpoint under [root], newest first, across conversations. The recall tool has no
     * conversation id to key on, and "what were we doing" is a question about the whole history,
     * so it reads the tree rather than one file.
     */
    fun loadAll(root: File, limit: Int = 40): List<Checkpoint> {
        val dir = File(root, "checkpoints")
        if (!dir.isDirectory) return emptyList()
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.name.endsWith(".log") }
            .flatMap { f -> runCatching {
                f.readLines().mapNotNull { if (it.isBlank()) null else Checkpoint.decode(it) }
            }.getOrDefault(emptyList()).asSequence() }
            .sortedByDescending { it.createdAtMs }
            .take(limit.coerceAtLeast(1))
            .toList()
    }

    /** Keeps the log bounded without losing the newest entries. */
    private fun trim(f: File) {
        val lines = f.readLines()
        if (lines.size <= MAX_KEPT) return
        f.writeText(lines.takeLast(MAX_KEPT).joinToString("\n") + "\n")
    }

    private fun sanitiseName(id: String): String =
        id.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
}
