package com.codespace.ide.agent.facts

import java.io.File
import org.json.JSONObject

/**
 * C2 (2026-12-20): the whole-store consolidation pass, the second half of Codex's memory pipeline.
 *
 * Codex splits memory writing in two and the split is the point. Phase 1
 * (codex-rs/memories/write/src/phase1.rs) turns each rollout into a per-rollout record; Phase 2
 * (phase2.rs) is the only writer of the durable artifacts, and it is where duplicates die. Read
 * from their source and README (codex-rs/memories/README.md, verified):
 *
 *  - one GLOBAL lock, so two consolidations never touch the store at once;
 *  - a bounded SELECTION (top N by usage, then recency, with an age window) rather than the whole
 *    store, so the work stays cheap as memory grows;
 *  - a NO-OP GATE: "if the memory workspace has no changes after artifact sync/pruning, marks the
 *    job successful and exits", so a pass that finds nothing writes nothing;
 *  - newest wins: the consolidation prompt says to surface "the most useful and most recently
 *    updated validated memories" and to prefer the user-preference signal over procedural recap;
 *  - deletions are evidence-driven: "delete only memory supported by deleted inputs", and a block
 *    with mixed evidence keeps the supported half.
 *
 * HOW THIS SITS BESIDE [MemoryConsolidation], which already existed: that one is the SAVE-time
 * helper (decide CREATE/UPDATE/NOOP for one incoming key/value against existing entries). It only
 * ever sees a new fact. This is the other half Codex has and the app did not: a pass over what is
 * ALREADY stored, which is the only thing that can clean duplicates created before the save path
 * learned to merge, or written by an import, a migration or an older build.
 *
 * DELIBERATE DIVERGENCE, stated where it happens: Codex runs a model agent over a git workspace
 * diff of markdown files. There is no second model call here and memory is a structured fact store,
 * not a folder of markdown, so the merge is decided by the same similarity bar the save path
 * already uses ([FactText.SAME]) instead of by a model reading a diff. What is matched step for
 * step is the shape: global lock, bounded selection, grouping before merging, newest wins, no-op
 * gate, and supersession instead of deletion. Nothing here invents a fact or rewrites a statement:
 * the loser keeps its own words, gains a pointer to its replacement, and stays in the timeline.
 */
object MemoryConsolidationPass {

    /** Bounded work per run, mirroring Codex's startup scan/claim limit. */
    const val SELECT_LIMIT = 200

    /**
     * A fact nobody has used and nobody has touched in this long is not worth merging. Codex calls
     * this `max_unused_days`. It is a SELECTION window, never a deletion: the fact stays.
     */
    const val MAX_UNUSED_DAYS = 180

    /** One pass at a time, like Codex's global phase-2 lock. */
    const val LOCK_FILE = "consolidation.lock"

    /** A lock older than this is taken over, so a crash cannot wedge the pass forever. */
    const val LOCK_STALE_MS = 10 * 60_000L

    /** What the last run that actually merged something did. */
    const val LOG_FILE = "consolidation-log.jsonl"

    data class Receipt(
        val ranAt: Long,
        val considered: Int,
        val groups: Int,
        val merged: Int,
        val supersededIds: List<String> = emptyList(),
        /** True when there was nothing to merge. Codex's no-op gate: no write, no log line. */
        val noOp: Boolean = false,
        /** True when another run held the lock. Nothing was read as authoritative or written. */
        val skipped: Boolean = false,
    )

    /**
     * The app's equivalent of Codex's task group: facts that can even be about the same thing.
     *
     * Scope and project only, which is exactly the boundary the save path enforces
     * ([FactDedupe.classify] skips a fact whose scope differs, and a project fact from another
     * project). Category and topic are deliberately NOT boundaries here: the save path does not
     * treat them as boundaries either, so a stricter pass would leave duplicates alive that a
     * single save would have merged.
     */
    private data class GroupKey(
        val scope: FactScope,
        val projectId: String?,
    )

    fun consolidate(context: android.content.Context): Receipt =
        consolidateIn(FactsStore.memoryDir(context))

    fun consolidateIn(d: File, now: Long = System.currentTimeMillis(), limit: Int = SELECT_LIMIT): Receipt {
        if (!acquireLock(d, now)) {
            return Receipt(ranAt = now, considered = 0, groups = 0, merged = 0, skipped = true)
        }
        try {
            val all = runCatching { FactsStore.loadFrom(d) }.getOrDefault(emptyList())
            if (all.isEmpty()) return Receipt(ranAt = now, considered = 0, groups = 0, merged = 0, noOp = true)

            // Selection: only live facts, only ones still inside the age window, ranked the way
            // Codex ranks phase-2 inputs (usage first, then recency), then bounded.
            val eligible = all.filter { it.status == FactStatus.ACTIVE && it.content.isNotBlank() && inWindow(it, now) }
            val ranked = eligible
                .sortedWith(compareByDescending<Fact> { it.lastUsedAt }.thenByDescending { it.updatedAt })
                .take(limit)
            if (ranked.isEmpty()) {
                return Receipt(ranAt = now, considered = 0, groups = 0, merged = 0, noOp = true)
            }

            val groups = ranked.groupBy { GroupKey(it.scope, it.projectId) }
            val superseded = ArrayList<String>()
            for ((_, members) in groups) {
                // Newest first, then most used, then the fuller statement: the first survivor of a
                // cluster wins, which is Codex's "newest wins on contradictions".
                val ordered = members.sortedWith(
                    compareByDescending<Fact> { it.updatedAt }
                        .thenByDescending { it.lastUsedAt }
                        .thenByDescending { it.content.length },
                )
                val kept = ArrayList<Fact>()
                for (candidate in ordered) {
                    // A contradiction is not a duplicate. The store keeps both and marks the pair
                    // CONFLICTED so the owner sees it; merging here would destroy the disagreement,
                    // which is the one thing a consolidation pass must never do.
                    val twin = kept.firstOrNull {
                        !FactText.contradicts(it.content, candidate.content) &&
                            FactText.similarity(it.content, candidate.content) >= FactText.SAME
                    }
                    if (twin == null) {
                        kept.add(candidate)
                    } else if (FactsStore.supersedeIn(d, candidate.id, twin.id)) {
                        superseded.add(candidate.id)
                    }
                }
            }

            if (superseded.isEmpty()) {
                // The no-op gate. Codex: no changes means the job exits successfully and writes
                // nothing. A log full of "did nothing" lines is noise, so nothing is written.
                return Receipt(ranAt = now, considered = ranked.size, groups = groups.size, merged = 0, noOp = true)
            }

            val receipt = Receipt(
                ranAt = now,
                considered = ranked.size,
                groups = groups.size,
                merged = superseded.size,
                supersededIds = superseded,
            )
            log(d, receipt)
            return receipt
        } finally {
            releaseLock(d)
        }
    }

    /** Codex's `max_unused_days`, applied to whichever timestamp is the later evidence of life. */
    fun inWindow(f: Fact, now: Long): Boolean {
        val last = maxOf(f.lastUsedAt, f.updatedAt, f.createdAt)
        if (last <= 0L) return true // an undated fact is never excluded for being old
        return now - last <= MAX_UNUSED_DAYS * 24L * 60L * 60L * 1000L
    }

    private fun acquireLock(d: File, now: Long): Boolean = synchronized(this) {
        runCatching {
            val f = File(d, LOCK_FILE)
            if (f.exists()) {
                val held = f.readText().trim().toLongOrNull() ?: 0L
                if (now - held < LOCK_STALE_MS) return false
            }
            d.mkdirs()
            f.writeText(now.toString())
            true
        }.getOrDefault(true)
    }

    private fun releaseLock(d: File) {
        runCatching { File(d, LOCK_FILE).delete() }
    }

    private fun log(d: File, r: Receipt) {
        runCatching {
            val line = JSONObject()
                .put("at", r.ranAt)
                .put("considered", r.considered)
                .put("groups", r.groups)
                .put("merged", r.merged)
                .put("superseded", r.supersededIds.joinToString(","))
                .toString()
            File(d, LOG_FILE).appendText(line + "\n")
        }
    }

    /** What the last run that merged something did, for diagnostics and tests. */
    fun lastReceipt(d: File): Receipt? = runCatching {
        val f = File(d, LOG_FILE)
        if (!f.exists()) return null
        val last = f.readLines().lastOrNull { it.isNotBlank() } ?: return null
        val o = JSONObject(last)
        Receipt(
            ranAt = o.optLong("at"),
            considered = o.optInt("considered"),
            groups = o.optInt("groups"),
            merged = o.optInt("merged"),
            supersededIds = o.optString("superseded", "").split(",").filter { it.isNotBlank() },
        )
    }.getOrNull()
}
