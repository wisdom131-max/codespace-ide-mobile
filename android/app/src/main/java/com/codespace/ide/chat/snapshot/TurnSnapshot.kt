package com.codespace.ide.chat.snapshot

import java.io.File
import java.security.MessageDigest

/**
 * STAGE 4 — THE SNAPSHOT PER TURN BOUNDARY (2026-12-05).
 *
 * WHAT THE RESEARCHED PROJECTS DO, verified from their source rather than recalled:
 *  - OpenCode binds a content-addressed workspace snapshot to the assistant message
 *    (`packages/core/src/session/message-updater.ts:275`, `snapshot: { start: ... }`) and can stage a
 *    revert to a message boundary (`packages/core/src/session/revert.ts:27` `stage`, restoring file
 *    trees from `Snapshot.capture`). The snapshot itself lives in `packages/core/src/snapshot.ts`.
 *  - Cline keeps a per-session git-stash checkpoint with a scratch index
 *    (`sdk/packages/core/src/hooks/checkpoint-hooks.ts`) and a restore plan that carries BOTH files
 *    and messages (`sdk/packages/core/src/session/checkpoint-restore.ts:23` `CheckpointRestorePlan`).
 *
 * WHAT VN CODE HAS, and what it does not: a checkpoint per finished turn
 * (`chat/checkpoint/Checkpoint.kt`) that records goal/state/next/blocked for the PROMPT, and a
 * thinking tree per turn (`ThinkingTreeStore`). Neither is a snapshot of the turn: nothing states,
 * in one place, that turn T consisted of these messages, these steps, this verdict and this
 * checkpoint. A restore therefore merges several independent files and can silently render a turn
 * that is missing a step, or show a checkpoint whose turn never finished.
 *
 * WHAT THIS FILE IS: the record and its integrity check. It is deliberately NOT a file-tree copy.
 * A phone cannot afford to duplicate a workspace per turn, and a half-copied tree that cannot be
 * restored would be worse than none. It stores IDENTIFIERS AND COUNTS ONLY - never message text,
 * never tool output, never the user's words a second time (the checkpoint hash is a fingerprint,
 * not a copy). File-level revert is a separate, larger decision and is not claimed here.
 *
 * Storage: one append-only file per conversation, one line per finished turn, oldest first, capped.
 * A corrupt line is skipped rather than thrown, so one bad write cannot make a conversation
 * unreadable. Same rule as `CheckpointStore`, for the same reason.
 */
internal data class TurnSnapshot(
    /** The turn this snapshot closes. Empty snapshots are refused, never written. */
    val turnId: String,
    /** When the boundary was recorded - an app event time, never the model's claim of a time. */
    val atMs: Long,
    /** The engine's own finish verdict name, or empty when the turn recorded none. */
    val finish: String = "",
    /** The state text the checkpoint recorded, so a reader can tell a finished turn from a capped one. */
    val state: String = "",
    /** Tool names this turn ran, in order, deduplicated and bounded. Names only, never arguments. */
    val steps: List<String> = emptyList(),
    /**
     * How many steps the turn actually ran (not how many DISTINCT tools). The tree stores a human
     * label per step, and a label is not a tool name, so the honest comparison is a count.
     */
    val stepCount: Int = 0,
    /** How long the assistant's own answer was. A drift signal that carries no content. */
    val outcomeChars: Int = 0,
    /** Fingerprint of the checkpoint written for this turn: detects drift without a second copy. */
    val checkpointHash: String = "",
    /**
     * 2026-12-06: the files this turn's own write tools named, in the order they were first written.
     *
     * Paths only, never content: the content already exists in `.versionhistory`, which is what a
     * revert would copy back. Bounded, because a turn that touched a thousand files must not turn
     * this record into a file of its own.
     */
    val files: List<String> = emptyList(),
    /**
     * 2026-12-06: what the provider reported for this turn, or nothing.
     *
     * [tokensReported] is the honest half: a turn that reported no usage is written with the flag
     * false, never as a turn that cost zero tokens. No price is derived from these, because the app
     * holds no price table.
     */
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    val tokensReported: Boolean = false,
) {
    /** A snapshot with no turn id cannot be reconciled against anything, so it is not written. */
    val isEmpty: Boolean
        get() = turnId.isBlank()

    fun encode(): String = listOf(
        VERSION,
        sanitise(turnId),
        atMs.toString(),
        sanitise(finish),
        sanitise(state),
        // Each name is sanitised on its own: sanitising the joined string would eat the separators
        // and every step would decode as one long name. The round-trip test caught exactly that.
        steps.take(MAX_STEPS).map { sanitise(it) }.joinToString(LIST),
        outcomeChars.coerceAtLeast(0).toString(),
        sanitise(checkpointHash),
        stepCount.coerceAtLeast(0).toString(),
        files.take(MAX_FILES).map { sanitise(it) }.joinToString(LIST),
        tokensIn.coerceAtLeast(0).toString(),
        tokensOut.coerceAtLeast(0).toString(),
        if (tokensReported) "1" else "0",
    ).joinToString(FIELD)

    /** A short, contentless fingerprint of a checkpoint's digest. */
    fun fingerprint(digest: String): String = fingerprintOf(digest)

    companion object {
        internal const val VERSION = "ts1"
        internal const val FIELD = "\u001F"
        internal const val LIST = "\u001E"
        internal const val MAX_STEPS = 12
        internal const val MAX_FILES = 20
        internal const val MAX_PATH = 240
        internal const val MAX_STATE = 120
        internal const val MAX_TURN = 80

        internal fun sanitise(text: String): String =
            text.replace(FIELD, " ").replace(LIST, " ").replace("\n", " ").replace("\r", " ").trim()

        internal fun hashOf(text: String): String = try {
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
                .joinToString("") { "%02x".format(it) }
        } catch (t: Throwable) {
            // No digest available means no fingerprint, never a fabricated one.
            ""
        }

        /** A short, contentless fingerprint of a checkpoint's digest. Blank digest, blank print. */
        fun fingerprintOf(digest: String): String = if (digest.isBlank()) "" else hashOf(digest).take(16)

        /** Null for a line this build does not understand; the caller skips it. */
        fun decode(line: String): TurnSnapshot? {
            val parts = line.split(FIELD)
            if (parts.size < 3) return null
            if (parts[0].trim() != VERSION) return null
            val turnId = parts[1].trim().take(MAX_TURN)
            if (turnId.isEmpty()) return null
            return TurnSnapshot(
                turnId = turnId,
                atMs = parts[2].trim().toLongOrNull() ?: 0L,
                finish = parts.getOrNull(3)?.trim()?.take(40) ?: "",
                state = parts.getOrNull(4)?.trim()?.take(MAX_STATE) ?: "",
                steps = parts.getOrNull(5)
                    ?.split(LIST)?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(MAX_STEPS)
                    ?: emptyList(),
                outcomeChars = parts.getOrNull(6)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                checkpointHash = parts.getOrNull(7)?.trim()?.take(32) ?: "",
                stepCount = parts.getOrNull(8)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                files = parts.getOrNull(9)
                    ?.split(LIST)?.map { it.trim().take(MAX_PATH) }?.filter { it.isNotEmpty() }
                    ?.take(MAX_FILES)
                    ?: emptyList(),
                tokensIn = parts.getOrNull(10)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                tokensOut = parts.getOrNull(11)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                tokensReported = parts.getOrNull(12)?.trim() == "1",
            )
        }
    }
}

/**
 * One restored turn as the conversation holds it: the labels its tree section carries and the
 * length of the answer it kept.
 */
internal data class RestoredTurn(
    val toolLabels: List<String> = emptyList(),
    val outcomeChars: Int = 0,
) {
    /** Steps of work, excluding the nodes this contract writes itself. */
    val workSteps: Int
        get() = toolLabels.count { it != CHECKPOINT_LABEL && it != SNAPSHOT_LABEL }
}

/** The two node labels that are this contract's own bookkeeping, not work the turn did. */
internal const val CHECKPOINT_LABEL = "Checkpoint"
internal const val SNAPSHOT_LABEL = "Snapshot check"

internal object TurnSnapshotStore {

    /** Bounded like the checkpoint store: a long conversation must not grow an unbounded file. */
    private const val MAX_KEPT = 60

    fun file(root: File, conversationId: String): File =
        File(File(root, "turn-snapshots"), sanitiseName(conversationId) + ".tsv")

    /** Append one boundary. Returns false when nothing was written, so a caller never assumes it was. */
    fun append(root: File, conversationId: String, snapshot: TurnSnapshot): Boolean {
        if (snapshot.isEmpty) return false
        return try {
            val f = file(root, conversationId)
            f.parentFile?.mkdirs()
            val existing = readLines(f)
            // Idempotent per turn: re-recording the same boundary must not duplicate it, and a
            // second, later write for the same turn replaces nothing that is already true.
            if (existing.any { it.turnId == snapshot.turnId }) return true
            val next = (existing + snapshot).sortedBy { it.atMs }.takeLast(MAX_KEPT)
            f.writeText(next.joinToString("\n") { it.encode() } + "\n")
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun load(root: File, conversationId: String, limit: Int = MAX_KEPT): List<TurnSnapshot> {
        val all = readLines(file(root, conversationId))
        return if (limit >= all.size) all else all.takeLast(limit.coerceAtLeast(1))
    }

    fun latest(root: File, conversationId: String): TurnSnapshot? = load(root, conversationId).lastOrNull()

    /**
     * Forget every boundary recorded after [boundaryMs]. Called only when the turn that followed
     * has been reverted, so the record cannot claim a turn the conversation no longer contains.
     */
    fun dropAfter(root: File, conversationId: String, boundaryMs: Long): Boolean {
        if (boundaryMs <= 0L) return false
        val f = file(root, conversationId)
        val all = readLines(f)
        val kept = all.filter { it.atMs <= boundaryMs }
        if (kept.size == all.size) return false
        return try {
            f.writeText(kept.joinToString("\n") { it.encode() } + (if (kept.isEmpty()) "" else "\n"))
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun forTurn(root: File, conversationId: String, turnId: String): TurnSnapshot? =
        load(root, conversationId).lastOrNull { it.turnId == turnId }

    private fun readLines(f: File): List<TurnSnapshot> {
        if (!f.isFile) return emptyList()
        return try {
            f.readLines().mapNotNull { if (it.isBlank()) null else TurnSnapshot.decode(it) }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    private fun sanitiseName(id: String): String =
        id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifBlank { "conversation" }
}

/**
 * The integrity half: does the turn as RESTORED still match the turn as RECORDED?
 *
 * This is the part that stops the panel quietly rendering a partial turn. It compares identifiers
 * and counts only, so it can never "repair" a turn by inventing the missing content: it reports.
 */
internal object TurnBoundary {

    /** Builds the record from what the turn actually did. Nothing here is guessed. */
    fun record(
        turnId: String,
        atMs: Long,
        finish: String = "",
        state: String = "",
        tools: Collection<String> = emptyList(),
        outcomeChars: Int = 0,
        checkpointDigest: String = "",
        stepCount: Int = tools.size,
        files: Collection<String> = emptyList(),
        tokensIn: Int = 0,
        tokensOut: Int = 0,
        tokensReported: Boolean = false,
    ): TurnSnapshot = TurnSnapshot(
        turnId = turnId,
        atMs = atMs,
        finish = finish,
        state = state,
        steps = tools.distinct().take(TurnSnapshot.MAX_STEPS),
        // Deduplicated in first-write order and bounded: a turn that saved the same file twice is
        // still one file to put back.
        files = files.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .take(TurnSnapshot.MAX_FILES),
        tokensIn = tokensIn.coerceAtLeast(0),
        tokensOut = tokensOut.coerceAtLeast(0),
        tokensReported = tokensReported,
        stepCount = stepCount.coerceAtLeast(0),
        outcomeChars = outcomeChars.coerceAtLeast(0),
        checkpointHash = TurnSnapshot.fingerprintOf(checkpointDigest),
    )

    /**
     * What the restored turn is missing, in plain words. Empty means it agrees with its record.
     *
     * [restoredTools] are the tool names the restored tree holds for this turn, [restoredOutcomeChars]
     * the length of the answer it restored, [restoredCheckpointDigest] the digest of the checkpoint it
     * found. A caller with no checkpoint for the turn passes "" and is told so rather than passed.
     */
    fun reconcile(
        snapshot: TurnSnapshot,
        restoredTools: Collection<String>,
        restoredOutcomeChars: Int,
        restoredCheckpointDigest: String,
        restoredStepCount: Int = -1,
        /** 2026-12-17 (owner): the tree store prunes by design, so a lower count is not evidence. */
        storePruned: Boolean = false,
        /** 2026-12-18 (owner): the checkpoint store is capped too, so absence is not loss either. */
        checkpointStorePruned: Boolean = false,
    ): List<String> {
        val notes = ArrayList<String>(3)
        // A negative count means "the caller did not count", which is not evidence of loss. A count
        // of zero with recorded steps IS evidence: the turn ran work and the restored tree has none.
        if (!storePruned && restoredStepCount >= 0 && snapshot.stepCount > restoredStepCount) {
            val lost = snapshot.stepCount - restoredStepCount
            notes.add(
                "this turn ran " + snapshot.stepCount + " steps when it finished; " + lost +
                    (if (lost == 1) " is" else " are") + " missing now" +
                    if (snapshot.steps.isEmpty()) "" else " (tools: " + snapshot.steps.joinToString(", ") + ")",
            )
        }
        if (snapshot.outcomeChars > 0 && restoredOutcomeChars > 0 &&
            snapshot.outcomeChars != restoredOutcomeChars
        ) {
            notes.add(
                "answer length differs: recorded " + snapshot.outcomeChars + " characters, restored " +
                    restoredOutcomeChars,
            )
        }
        // 2026-12-18 (owner): the checkpoint store keeps the newest 200 and prunes the rest, so an
        // old turn whose checkpoint aged out was being reported as a missing checkpoint. Pruning is
        // not loss, exactly as with the tree.
        if (snapshot.checkpointHash.isNotBlank() && !checkpointStorePruned) {
            val found = TurnSnapshot.fingerprintOf(restoredCheckpointDigest)
            if (found.isBlank()) notes.add("the checkpoint recorded for this turn was not found")
            else if (found != snapshot.checkpointHash) notes.add("the checkpoint no longer matches its record")
        }
        return notes
    }

    /**
     * The restore path's entry point: same check, but the checkpoint is FOUND rather than assumed.
     *
     * A snapshot's turn id and a checkpoint's turn id can differ (a turn that ran tools takes the
     * tree's id, a turn that ran none takes the checkpoint's own). Matching on the fingerprint means
     * the check cannot accuse a turn of losing a checkpoint that is sitting right there under
     * another id.
     */
    /**
     * Groups the restored conversation by turn, so a boundary can be checked against the turn it
     * belongs to. Kept here, pure and Context-free, because this grouping is the part that can be
     * wrong without anyone noticing: a turn id read from the wrong column, or a note's text counted
     * as an answer, would silently change every verdict.
     */
    fun groupRestoredTurns(
        messages: List<com.codespace.ide.chat.StoredMessage>,
        steps: List<Pair<String?, String>>,
    ): Map<String, RestoredTurn> {
        val labels = LinkedHashMap<String, MutableList<String>>()
        for ((turnId, label) in steps) {
            val key = turnId?.trim().orEmpty()
            if (key.isEmpty()) continue
            labels.getOrPut(key) { ArrayList() }.add(label)
        }
        val chars = HashMap<String, Int>()
        for (message in messages) {
            // Only a real assistant reply is an answer. A note, a user message or a row with no turn
            // is not evidence that the answer survived, and counting it would mask a lost reply.
            if (message.role != "assistant") continue
            val key = message.turnId.trim()
            if (key.isEmpty()) continue
            // 2026-12-18 (owner): the LAST reply for the turn is the answer. Summing every message
            // that shared the id counted a retried or continued attempt twice, so the restored length
            // exceeded the recorded one and the check reported drift that was never loss.
            chars[key] = message.text.length
        }
        val turns = LinkedHashMap<String, RestoredTurn>()
        for (key in labels.keys + chars.keys) {
            if (turns.containsKey(key)) continue
            turns[key] = RestoredTurn(labels[key].orEmpty(), chars[key] ?: 0)
        }
        return turns
    }

    fun checkRestoredTurn(
        snapshot: TurnSnapshot,
        restoredToolLabels: Collection<String>,
        restoredOutcomeChars: Int,
        checkpointDigests: Collection<String>,
        restoredStepCount: Int = -1,
        /** 2026-12-18 (owner): the checkpoint store is capped too, so absence is not loss either. */
        checkpointStorePruned: Boolean = false,
        /**
         * 2026-12-17 (owner): "the snapshot error showed when I expanded the thinking tree", and he
         * was right that I had fixed the wrong one - this is the check he saw.
         *
         * The tree store keeps the newest 120 steps for the whole conversation and prunes the rest.
         * That pruning is deliberate and bounded, so an old turn losing its steps is the store
         * working as designed, NOT work going missing. Counting it as a failure made every restore
         * of a long conversation report "Snapshot check" with missing steps, which is what he saw.
         * When the store has pruned, the step count is no longer evidence either way.
         */
        storePruned: Boolean = false,
    ): List<String> {
        val found = if (snapshot.checkpointHash.isBlank()) "" else {
            checkpointDigests.firstOrNull {
                TurnSnapshot.fingerprintOf(it) == snapshot.checkpointHash
            } ?: ""
        }
        // 2026-12-18 (owner): "the snapshot issues I think it worsened" - this is why. The flags
        // were accepted here and then DROPPED, because this call passed five positional arguments
        // and never forwarded storePruned or checkpointStorePruned. So the pruning suppression
        // added on 2026-12-17 never reached the rule in the path the app actually calls.
        return reconcile(
            snapshot = snapshot,
            restoredTools = restoredToolLabels,
            restoredOutcomeChars = restoredOutcomeChars,
            restoredCheckpointDigest = found,
            restoredStepCount = restoredStepCount,
            storePruned = storePruned,
            checkpointStorePruned = checkpointStorePruned,
        )
    }
}
