package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.agent.facts.Fact
import com.codespace.ide.agent.facts.FactCategory
import com.codespace.ide.agent.facts.FactScope
import com.codespace.ide.agent.facts.FactSource
import com.codespace.ide.agent.facts.FactStatus
import com.codespace.ide.agent.facts.FactsStore
import com.codespace.ide.agent.facts.MemoryTimeline
import com.codespace.ide.agent.facts.TimelineEventType
import java.io.File

/**
 * AgentMemory — the memory FACADE the tools and the model still call.
 *
 * FACTS (2026-11-11): the durable record is now [FactsStore] (structured, scoped, with provenance),
 * and this object keeps the `key -> value` contract every existing caller, test and prompt line was
 * written against. A key is simply the [Fact.legacyKey] of a USER-scoped fact, so:
 *
 *   - `save_memory/read_memory/delete_memory` address the same things they always did;
 *   - the old scope rule (M5: current session vs all sessions) is unchanged, now applied to
 *     [Fact.sessionOwner];
 *   - everything a save used to throw away - why it exists, where it came from, when it changed -
 *     is kept, because the store has somewhere to put it.
 *
 * There is exactly ONE memory database. Two would have meant two migrations, two scope rules and
 * eventually two different answers to the same question.
 *
 * Each entry point has a `*In(directory)` form so the behaviour is testable on plain files; the
 * Context form only resolves the directory.
 */
object AgentMemory {

    /** Same ceiling as before: one huge save must not bloat every future prompt. */
    const val MAX_STORE_BYTES = FactsStore.MAX_STORE_BYTES

    // ── legacy key API ──────────────────────────────────────────────────────────────

    fun save(
        key: String,
        value: String,
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        category: FactCategory? = null,
        citation: String? = null,
        conversationId: String? = null,
    ): String = saveIn(
        FactsStore.memoryDir(context), key, value, scope, sessionId, category, citation, conversationId,
    )

    /**
     * Saves (or corrects) a memory addressed by [key]. A key that already exists is a CORRECTION of
     * that fact, not a second memory: that is what the old store's overwrite semantics meant, and
     * changing it would turn every repeated save into a duplicate.
     */
    /**
     * 2026-12-17 (owner): the memory DECISION is recorded, not just the fact.
     *
     * What the copilot chose to remember, what it corrected instead of duplicating, and what it
     * refused are the behaviours under test. The store's own sentence is returned untouched, so a
     * save behaves exactly as before; only a diagnostic line is added, and a diagnostic fault can
     * never fail a save.
     */
    fun saveIn(
        d: File,
        key: String,
        value: String,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        category: FactCategory? = null,
        citation: String? = null,
        conversationId: String? = null,
        topic: String = "",
        kind: com.codespace.ide.agent.facts.FactKind = com.codespace.ide.agent.facts.FactKind.OBSERVATION,
    ): String {
        val out = saveInBody(d, key, value, scope, sessionId, category, citation, conversationId, topic, kind)
        runCatching {
            CopilotDiag.record(
                CopilotDiag.Kind.MEMORY_SAVE,
                key,
                out.startsWith("Memory saved") || out.startsWith("Memory updated"),
                out,
            )
        }
        return out
    }

    private fun saveInBody(
        d: File,
        key: String,
        value: String,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        category: FactCategory? = null,
        citation: String? = null,
        conversationId: String? = null,
        topic: String = "",
        kind: com.codespace.ide.agent.facts.FactKind = com.codespace.ide.agent.facts.FactKind.OBSERVATION,
    ): String {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) {
            return "A memory needs a key, e.g. {\"key\":\"build_command\",\"value\":\"...\"}."
        }
        val owner = MemoryScopeFilter.attributionFor(scope, sessionId)
        val all = FactsStore.loadFrom(d)
        val existing = all.firstOrNull { it.legacyKey == cleanKey }
        if (existing != null) {
            val err = FactsStore.updateIn(d, existing.id, content = value, category = category)
            if (err != null) return "Memory not saved: " + err
            return "Memory updated: '" + cleanKey + "'" + scopeSuffix(owner)
        }
        // 2026-12-06 (item 16): the same fact under a second key used to append a duplicate, which
        // then ranked twice in retrieval. mem0 consolidates on write; this does the narrow version:
        // an entry with the same normalised value in the SAME scope is the record, and this save
        // becomes a correction of it. Scope is respected, so a project fact never absorbs a user one.
        val sameValue = com.codespace.ide.agent.facts.MemoryConsolidation.decide(
            // This path writes a USER fact with no project, so only those are candidates: a project
            // fact with the same wording is a different record and must not be absorbed.
            existing = all.filter { it.scope == FactScope.USER && it.projectId == null }
                .map { Triple(it.id, it.legacyKey.orEmpty(), it.content) },
            key = cleanKey,
            value = value,
        )
        if (sameValue.decision == com.codespace.ide.agent.facts.MemoryConsolidation.Decision.UPDATE && sameValue.existingId != null) {
            val err = FactsStore.updateIn(d, sameValue.existingId, content = value, category = category)
            if (err != null) return "Memory not saved: " + err
            return "Memory updated: '" + (sameValue.existingKey ?: cleanKey) + "' already held this " +
                "value, so it was corrected instead of duplicated" + scopeSuffix(owner)
        }
        return when (val r = FactsStore.saveTo(
            d = d,
            content = value,
            scope = FactScope.USER,
            projectId = null,
            category = category ?: FactCategory.infer(cleanKey + ": " + value),
            source = FactSource.EXPLICIT_USER,
            citation = citation,
            conversationId = conversationId,
            sessionOwner = owner,
        )) {
            is FactsStore.SaveResult.Saved -> {
                attachLegacyKey(d, r.fact.id, cleanKey)
                attachLabels(d, r.fact.id, topic, kind)
                "Memory saved: '" + cleanKey + "'" + scopeSuffix(owner)
            }
            is FactsStore.SaveResult.Refused -> "Memory not saved: " + r.reason
            FactsStore.SaveResult.Full ->
                "Memory is full (" + FactsStore.MAX_FACTS + " facts). Delete a few and retry."
            FactsStore.SaveResult.WriteFailed ->
                "Memory saved nowhere: the store write failed. Nothing was changed."
        }
    }

    /** Records the key on the fact the store just wrote, so `get`/`delete` can address it. */
    /**
     * 2026-12-15 (owner): the topic is what lets "my app" and "my friend's app" be told apart inside
     * one project. Attached the same way the legacy key is, so no store write path changes.
     */
    private fun attachLabels(
        d: File,
        factId: String,
        topic: String,
        kind: com.codespace.ide.agent.facts.FactKind,
    ) {
        val t = topic.trim().take(60)
        if (t.isEmpty() && kind == com.codespace.ide.agent.facts.FactKind.OBSERVATION) return
        val all = FactsStore.loadFrom(d)
        val updated = all.map { if (it.id == factId) it.copy(topic = t, kind = kind) else it }
        FactsStore.writeTo(d, updated)
    }

    private fun attachLegacyKey(d: File, factId: String, key: String) {
        val all = FactsStore.loadFrom(d)
        val updated = all.map { if (it.id == factId) it.copy(legacyKey = key) else it }
        FactsStore.writeTo(d, updated)
        // 2026-12-05: the store writes its CREATED event before the key exists, so without this the
        // one event that proves the memory was ever saved had no key to look it up by - and after a
        // delete that id is all that is left. Backfilled here, where the key is finally known.
        MemoryTimeline.attachKey(d, factId, key)
    }

    private fun scopeSuffix(owner: String): String =
        if (owner.isBlank()) " (shared with all sessions)" else " (this session only)"

    fun readAll(
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        projectId: String? = null,
        query: String = "",
    ): String {
        // 2026-12-17 (owner): recall is a decision too. What memory offered for a question is the
        // other half of "how does it work", and the answer is returned untouched.
        val out = readAllIn(FactsStore.memoryDir(context), scope, sessionId, projectId, query)
        runCatching {
            CopilotDiag.record(
                CopilotDiag.Kind.MEMORY_RECALL,
                query.ifBlank { "(all)" },
                out.isNotBlank(),
                out.lineSequence().count().toString() + " lines",
            )
        }
        return out
    }

    fun readAllIn(
        d: File,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        projectId: String? = null,
        query: String = "",
    ): String {
        val all = com.codespace.ide.agent.MemoryLifecycle.visible(
            visibleFactsIn(d, scope, sessionId, projectId), MemorySuspensions.ids(d),
        )
        // 2026-12-15 (owner, Supermemory's router shape): a question gets the facts that answer it,
        // and an unrelated question gets none rather than the whole store.
        val visible = if (query.isBlank()) all else MemoryLifecycle.route(query, all)
        if (query.isNotBlank() && visible.isEmpty()) {
            return "No saved memory matches that request (" + all.size + " saved memories were " +
                "searched)."
        }
        if (visible.isEmpty()) {
            val total = FactsStore.loadFrom(d).size
            return if (total == 0) "No memories saved yet."
            else "No memories are visible in this scope (" + scope.label + "). " + total +
                " saved memor" + (if (total == 1) "y belongs" else "ies belong") + " elsewhere."
        }
        // 2026-12-23: Codex has TWO usage signals, not one - the citation block and the fact that a
        // memory file was read at all (memories/read/src/usage.rs classifies the read commands).
        // Reading a memory here is the same signal, so it counts.
        runCatching { FactsStore.markUsedIn(d, visible.map { it.id }) }
        val sb = StringBuilder("Saved memories (" + visible.size + "):\n")
        val nowMs = System.currentTimeMillis()
        for (f in visible) {
            val label = f.legacyKey ?: f.id
            val prov = f.provenanceLine(nowMs)
            sb.append("  ").append(label).append(": ").append(f.content.take(200))
            // 2026-12-23 (audit): every line now says WHERE it came from and WHEN. Two faults were
            // behind his report: the age was computed with a zero clock, which switched it off, and
            // the source chat was never printed, so a memory from another session read exactly like
            // something said in this one.
            val source = sourceClause(f, sessionId)
            val bits = listOf(prov, source).filter { it.isNotBlank() }
            if (bits.isNotEmpty()) sb.append("  [").append(bits.joinToString("; ")).append(']')
            sb.append('\n')
        }
        if (scope == MemoryScope.CURRENT_SESSION) sb.append("Scope: this session only.")
        return sb.toString().trim()
    }

    /**
     * 2026-12-23 (audit): "make recalled memories state when they came from another session".
     *
     * A fact knows the conversation that produced it. That is turned into a plain phrase here, and
     * a fact with no recorded conversation says so rather than claiming this chat.
     */
    fun sourceClause(f: com.codespace.ide.agent.facts.Fact, sessionId: String): String {
        val from = f.sourceConversationId
        return when {
            from.isNullOrBlank() -> "source not recorded"
            sessionId.isNotBlank() && from == sessionId -> "this chat"
            else -> "from another chat (" + from.take(8) + ")"
        }
    }

    fun delete(
        key: String,
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
    ): String = deleteIn(FactsStore.memoryDir(context), key, scope, sessionId)

    fun deleteIn(
        d: File,
        key: String,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
    ): String {
        // 2026-12-05: this used to take the FIRST fact whose key matched, then ask whether that
        // one happened to be visible. Two facts can share a key across scopes (a session fact and
        // a user fact), so the first match could be the invisible one and the reply was "no memory
        // found" while a visible one sat there - or, worse, the wrong scope's fact was deleted.
        // Now every match is considered, visibility decides, and an ambiguous key deletes nothing.
        val matches = FactsStore.loadFrom(d).filter { it.legacyKey == key || it.id == key }
        if (matches.isEmpty()) return "No memory found for key '" + key + "'"
        // M5: a scope that cannot SEE a memory cannot delete it either.
        val visible = matches.filter { sessionAllows(it.sessionOwner, scope, sessionId) }
        if (visible.isEmpty()) return "No memory found for key '" + key + "' in this scope."
        if (visible.size > 1) {
            // Deleting an arbitrary one of several would be a silent choice the user did not make.
            val list = visible.joinToString("\n") { f ->
                "  id=" + f.id + " scope=" + f.scope.id + " updated=" + f.updatedAt +
                    " value=" + f.content.take(80)
            }
            return "That key matches " + visible.size + " memories in this scope, so nothing was " +
                "deleted. Ask again with the exact id instead of the key:\n" + list
        }
        val target = visible.first()
        if (!FactsStore.deleteIn(d, target.id)) return "The delete write failed, so the memory is unchanged."
        // 2026-12-15 (owner, Cognee's find-read-confirm-delete): a forget states what it matched and
        // what survived, so a partial delete can never read as a completed one.
        MemorySuspensions.resume(d, target.id)
        val remaining = FactsStore.loadFrom(d).count { it.legacyKey == key || it.id == key }
        return "Memory '" + key + "': " + MemoryLifecycle.forgetReceipt(1, remaining)
    }

    /**
     * 2026-12-15 (owner): stop recalling a fact WITHOUT destroying it. The fact stays in the store,
     * so resuming restores exactly what was there rather than a re-typed approximation.
     */
    /**
     * One entry point for the forget family, so the tool gate keeps a single arm: the mode picks
     * delete, suspend or resume. A plain call with no mode deletes, exactly as before.
     */
    fun forget(
        key: String,
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        mode: String = "",
    ): String {
        val m = mode.trim().lowercase()
        if (m == "suspend") return suspendMemory(key, context, scope, sessionId)
        if (m == "resume") return resumeMemory(key, context, scope, sessionId)
        return delete(key, context, scope, sessionId)
    }

    fun suspendMemory(
        key: String,
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
    ): String = suspendIn(FactsStore.memoryDir(context), key, scope, sessionId, true)

    fun resumeMemory(
        key: String,
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
    ): String = suspendIn(FactsStore.memoryDir(context), key, scope, sessionId, false)

    fun suspendIn(
        d: File,
        key: String,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        suspend: Boolean,
    ): String {
        val visible = FactsStore.loadFrom(d)
            .filter { it.legacyKey == key || it.id == key }
            .filter { sessionAllows(it.sessionOwner, scope, sessionId) }
        if (visible.isEmpty()) return "No memory found for key '" + key + "'"
        if (visible.size > 1) {
            return "That key matches " + visible.size + " memories, so nothing changed. Ask again " +
                "with the exact id."
        }
        val target = visible.first()
        val ok = if (suspend) MemorySuspensions.suspend(d, target.id)
        else MemorySuspensions.resume(d, target.id)
        if (!ok) return "The write failed, so the memory is unchanged."
        return if (suspend) {
            "Memory '" + key + "' is suspended: it is still saved and no longer recalled. " +
                "Bring it back with delete_memory mode=resume."
        } else {
            "Memory '" + key + "' is active again and will be recalled."
        }
    }

    /**
     * 2026-12-05: what happened to a memory, from the timeline the app already writes.
     *
     * Source: mem0 `mem0/memory/main.py:1960` `history(memory_id)`, which returns the past values of
     * one memory so an edit or a delete is auditable. VN Code already records CREATED / UPDATED /
     * SUPERSEDED / DELETED events, but only the Facts screen could read them, so the model could
     * claim a memory "was never there" or "was never changed" with nothing able to contradict it.
     *
     * [key] matches either the key a fact was saved under or its id, because after a delete the id
     * is the only handle left in the store while the key is what the user remembers.
     */
    fun history(
        context: Context,
        key: String = "",
        limit: Int = 20,
        projectId: String? = null,
    ): String = historyIn(FactsStore.memoryDir(context), key, limit, projectId)

    fun historyIn(
        d: File,
        key: String = "",
        limit: Int = 20,
        projectId: String? = null,
    ): String {
        val want = key.trim()
        val capped = limit.coerceIn(1, 50)
        // Read the whole bounded document before filtering: taking [capped] first and then filtering
        // would answer "no history" whenever the key's events sat past the limit.
        val all = MemoryTimeline.events(d, projectId, MemoryTimeline.MAX_EVENTS)
        // A key can also be resolved through the live store: events written before the key was
        // attached carry only the fact id, and those must not vanish from the answer.
        val idsForWant = if (want.isEmpty()) emptySet()
                         else FactsStore.loadFrom(d)
                             .filter { it.legacyKey.equals(want, true) || it.id == want }
                             .map { it.id }.toSet()
        val matched = if (want.isEmpty()) all
                      else all.filter {
                          it.subjectKey.equals(want, true) || it.subjectId == want ||
                              it.subjectId in idsForWant
                      }
        if (matched.isEmpty()) {
            return if (want.isEmpty())
                "No memory events recorded yet. History starts at the first save, edit or delete."
            else "No history for '" + want + "'. Nothing was ever saved, edited or deleted under " +
                "that key or id, so it was never here."
        }
        val shown = matched.take(capped)
        val sb = StringBuilder()
        sb.append("Memory history")
        if (want.isNotEmpty()) sb.append(" for '").append(want).append('\'')
        sb.append(" (").append(shown.size).append(" of ").append(matched.size)
            .append(if (matched.size == 1) " event" else " events").append(", newest first):\n")
        for (e in shown) {
            sb.append("  ").append(when (e.type) {
                TimelineEventType.CREATED -> "CREATED   "
                TimelineEventType.ACCEPTED -> "ACCEPTED  "
                TimelineEventType.UPDATED -> "UPDATED   "
                TimelineEventType.SUPERSEDED -> "SUPERSEDED"
                TimelineEventType.DELETED -> "DELETED   "
                TimelineEventType.REJECTED -> "REJECTED  "
                TimelineEventType.RECONSIDERED -> "RECONSID."
            }).append(' ').append(whenMs(e.atMs))
            sb.append("  ").append(e.subjectKey.ifBlank { e.subjectId })
            val was = e.previousText?.take(100)
            val now = e.newText?.take(100)
            when {
                was != null && now != null && was != now -> sb.append("  \"").append(was).append("\" -> \"").append(now).append('"')
                now != null -> sb.append("  \"").append(now).append('"')
                was != null -> sb.append("  was \"").append(was).append('"')
            }
            if (!e.replacementId.isNullOrBlank()) sb.append("  (replaced by ").append(e.replacementId).append(')')
            sb.append('\n')
        }
        if (matched.size > shown.size) sb.append("Showing the newest ").append(shown.size)
            .append("; raise limit (max 50) to see more.\n")
        return sb.toString().trim()
    }

    /** A timestamp a person can read, in the device's own zone. Never a fabricated date. */
    private fun whenMs(atMs: Long): String {
        if (atMs <= 0L) return "date unknown"
        return try {
            java.time.Instant.ofEpochMilli(atMs)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        } catch (t: Throwable) {
            "date unknown"
        }
    }

    fun get(
        key: String,
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
    ): String? = getIn(FactsStore.memoryDir(context), key, scope, sessionId)

    fun getIn(
        d: File,
        key: String,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
    ): String? {
        val fact = FactsStore.loadFrom(d).firstOrNull { it.legacyKey == key } ?: return null
        if (!sessionAllows(fact.sessionOwner, scope, sessionId)) return null
        return fact.content.ifBlank { null }
    }

    fun visibleEntries(
        context: Context,
        sessionId: String = "",
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        projectId: String? = null,
    ): Map<String, String> =
        visibleEntriesIn(FactsStore.memoryDir(context), sessionId, scope, projectId)

    fun visibleEntriesIn(
        d: File,
        sessionId: String = "",
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        projectId: String? = null,
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (f in com.codespace.ide.agent.MemoryLifecycle.visible(
            visibleFactsIn(d, scope, sessionId, projectId), MemorySuspensions.ids(d),
        )) {
            out[f.legacyKey ?: f.id] = f.content
        }
        return out
    }

    fun visibleFacts(
        context: Context,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        projectId: String? = null,
        includeSuperseded: Boolean = false,
    ): List<Fact> = com.codespace.ide.agent.MemoryLifecycle.visible(
        visibleFactsIn(FactsStore.memoryDir(context), scope, sessionId, projectId, includeSuperseded),
        MemorySuspensions.ids(FactsStore.memoryDir(context)),
    )

    /**
     * The M5 visibility rule for ONE fact, kept in step with MemoryScopeFilter: a blank owner means
     * global/legacy and is visible everywhere.
     */
    fun sessionAllows(owner: String, scope: MemoryScope, sessionId: String): Boolean =
        scope == MemoryScope.ALL_SESSIONS || owner.isBlank() ||
            (sessionId.isNotBlank() && owner == sessionId)

    /** The facts form of the same query, for the ranker and the Facts screen. */
    fun visibleFactsIn(
        d: File,
        scope: MemoryScope = MemoryScope.ALL_SESSIONS,
        sessionId: String = "",
        projectId: String? = null,
        includeSuperseded: Boolean = false,
    ): List<Fact> {
        val all = FactsStore.loadFrom(d)
        if (all.isEmpty()) return emptyList()
        return all.filter { f ->
            sessionAllows(f.sessionOwner, scope, sessionId) &&
                (includeSuperseded || f.status != FactStatus.SUPERSEDED) &&
                f.belongsTo(projectId)
        }
    }
}
