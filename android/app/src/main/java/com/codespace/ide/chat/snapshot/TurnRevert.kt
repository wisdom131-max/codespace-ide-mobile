package com.codespace.ide.chat.snapshot

import com.codespace.ide.util.VersionHistoryV2
import java.io.File

/**
 * 2026-12-06 — reverting one turn, planned before anything is touched.
 *
 * HOW THE RESEARCHED PROJECTS DO IT (read from source, not recalled):
 *  - OpenCode stages the file half first and keeps it reversible (`session/revert.ts:23-70`,
 *    `clear` puts the original back), and only truncates messages on commit, where the projector
 *    deletes everything from the boundary message onwards (`session/projector.ts:1171-1200`). It
 *    refuses while the session is active (`session.ts:315-320`).
 *  - Cline builds ONE plan holding both halves, keeps the boundary user message
 *    (`slice(0, index + 1)`, `sdk/packages/core/src/session/checkpoint-restore.ts:246-251`), and
 *    refuses the workspace half rather than restoring it when it cannot verify
 *    (`checkpoint-restore.ts:414-425`).
 *
 * VN CODE takes Cline's single plan on OpenCode's safety: this file only PLANS. It copies nothing
 * and deletes nothing. Every refusal is a reason a caller can show, and a plan with any refusal is
 * not applicable at all, because a half-reverted workspace is worse than an untouched one.
 *
 * Where the content comes from: `.versionhistory/v2` already keeps a copy of each file taken before
 * a write (`VersionHistoryV2.captureSnapshot`, 20 kept per group). Nothing here duplicates a tree;
 * it picks the newest copy taken at or before the turn's own boundary time.
 */
internal data class FileRestore(
    /** Path as the turn's own tool call named it, relative to the project root. */
    val path: String,
    /** The snapshot file whose content is put back. */
    val snapshot: File,
)

internal data class RevertPlan(
    val turnId: String,
    val restores: List<FileRestore> = emptyList(),
    val refusals: List<String> = emptyList(),
    /**
     * How many stored messages to keep: the boundary ask and everything before it. -1 when the
     * boundary could not be located, in which case the conversation half is not planned either.
     */
    val keepMessages: Int = -1,
) {
    /** Applicable only when nothing refused: a partial revert is never applied. */
    val canApply: Boolean
        get() = refusals.isEmpty() && keepMessages >= 0

    /** One line for the approval card and the turn's tree. */
    fun describe(): String = when {
        !canApply -> "Revert refused: " + refusals.joinToString(" ")
        restores.isEmpty() -> "Revert turn " + turnId + ": no files to restore; keeps " +
            keepMessages + " messages."
        else -> "Revert turn " + turnId + ": restores " + restores.size +
            (if (restores.size == 1) " file" else " files") + ", keeps " + keepMessages + " messages."
    }
}

internal object TurnRevert {

    /**
     * Plan the revert of one turn. Read-only: it inspects files and returns a decision.
     *
     * @param messageTurnIds the turn id of each stored message, in conversation order.
     * @param busy true while a turn is running; OpenCode refuses in that case and so does this.
     */
    fun plan(
        snapshot: TurnSnapshot,
        projectRoot: File?,
        messageTurnIds: List<String>,
        busy: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): RevertPlan {
        if (snapshot.turnId.isBlank()) {
            return RevertPlan(snapshot.turnId, refusals = listOf("That turn has no boundary record."))
        }
        if (busy) {
            return RevertPlan(
                snapshot.turnId,
                refusals = listOf("A turn is still running, so nothing was reverted."),
            )
        }
        val boundary = messageTurnIds.indexOfLast { it == snapshot.turnId }
        if (boundary < 0) {
            return RevertPlan(
                snapshot.turnId,
                refusals = listOf("That turn is no longer in this conversation, so there is nothing to revert to."),
            )
        }
        if (snapshot.files.isEmpty()) {
            // A turn that wrote nothing still has a conversation half. Restoring no files is the
            // correct outcome here, not a refusal.
            return RevertPlan(snapshot.turnId, emptyList(), emptyList(), boundary + 1)
        }
        val restores = ArrayList<FileRestore>(snapshot.files.size)
        val refusals = ArrayList<String>()
        for (path in snapshot.files) {
            val copy = newestCopyBefore(projectRoot, path, snapshot.atMs)
            if (copy == null) {
                refusals.add("No copy of " + path + " from before that turn, so nothing was reverted.")
            } else {
                restores.add(FileRestore(path, copy))
            }
        }
        return RevertPlan(snapshot.turnId, restores, refusals, boundary + 1)
    }

    /**
     * The newest saved copy of [path] taken at or before [boundaryMs], or null.
     *
     * The bound is what makes this the state BEFORE the turn: a copy taken after the turn's own
     * write would put the write back. A clock that jumped backwards simply finds no copy, and a
     * missing copy is a refusal, never a guess.
     */
    fun newestCopyBefore(projectRoot: File?, path: String, boundaryMs: Long): File? {
        if (projectRoot == null || boundaryMs <= 0L) return null
        // The record stores the path the way the tool call named it, relative to the project. The
        // snapshot store keys on the canonical absolute path, so the two are joined here rather
        // than making the record carry a machine-specific absolute path.
        val target = if (File(path).isAbsolute) File(path) else File(projectRoot, path)
        val dir = VersionHistoryV2.v2DirFor(projectRoot, target.absolutePath) ?: return null
        return VersionHistoryV2.listSnapshots(dir).firstOrNull { it.lastModified() <= boundaryMs }
    }
}
