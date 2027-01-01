package com.codespace.ide.chat

import android.content.Context
import com.codespace.ide.chat.ui.ChatRowModel
import com.codespace.ide.util.AtomicJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * STAGE 10 (2026-11-20) — Thinking Tree persistence.
 *
 * WHY A SEPARATE DOCUMENT. The transcript already carries the conversation, but it is bounded to
 * 300 messages and prunes the oldest, so tool steps stored only there would silently disappear from
 * a long conversation. The tree also has to survive a transcript rewrite. So the steps live in their
 * own bounded file next to the transcript: `chat/<project>/<conversation>.tree.json`.
 *
 * IDENTITY. A node id is the row id the executor already mints ("r<round>c<n>"), never a position.
 * Re-rendering, reordering or restoring cannot renumber a node, and a duplicate id UPDATES the
 * existing node instead of appending a second one.
 *
 * GROUPING IS NOT DUPLICATED. Nothing here groups anything: restored rows go back through the same
 * the live tree uses, so there is exactly one grouping rule in the app. (The old
 * `ActivityGrouping` model that this line used to name was deleted with the legacy tree UI.)
 */
object ThinkingTreeStore {

    /** Bounded storage: a runaway tool loop must not become a slow file. */
    const val MAX_STEPS = 120

    /**
     * 2026-12-27: the real bound. Two megabytes is thousands of steps at the excerpt sizes this
     * store writes, so a conversation has to be enormous before a turn is evicted, and when it is,
     * it goes as a whole turn (the old rule) so no message is left holding a fragment.
     */
    const val MAX_BYTES = 2_000_000

    private const val FILE_SUFFIX = ".tree.json"

    /** Where the tree for one conversation lives. Same root as the transcript, different file. */
    fun fileFor(root: File, projectId: String, conversationId: String): File {
        val safeProject = projectId.ifBlank { "_" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val safeConv = conversationId.ifBlank { "_" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return File(File(root, safeProject), safeConv + FILE_SUFFIX)
    }

    private fun rootOf(context: Context): File = File(context.filesDir, "chat")

    /**
     * OWNER FIX (2026-11-28): a tree belongs to exactly one conversation.
     *
     * A blank id used to be rewritten to "_", so every unidentified caller shared one file and a
     * new chat could read another conversation's work. There is no correct file for an
     * unidentified conversation, so these return empty/refuse instead of inventing one.
     */
    private fun identified(projectId: String, conversationId: String): Boolean =
        projectId.isNotBlank() && conversationId.isNotBlank()

    /** Schema marker for the tree this build writes. Older files are a different renderer's data. */
    const val SCHEMA = 2
    private const val SCHEMA_MARKER = ".tree-schema"

    /**
     * OWNER REQUEST (2026-11-28): the old thinking-tree data must not affect anything.
     *
     * The previous renderer wrote `.tree.json` files whose shape this build no longer owns, and
     * those files are what kept a stale tree appearing in new chats. The first run of this schema
     * deletes them once and records that it did. Idempotent: the marker means it never runs twice,
     * and new trees written after it are never touched.
     *
     * @return how many stale files were removed (0 when already migrated).
     */
    fun migrateOnce(root: File): Int {
        val marker = File(root, SCHEMA_MARKER)
        if (marker.isFile) return 0
        if (!root.isDirectory) {
            runCatching { root.mkdirs(); marker.writeText(SCHEMA.toString()) }
            return 0
        }
        var removed = 0
        root.walkTopDown().forEach { f ->
            if (f.isFile && f.name.endsWith(FILE_SUFFIX) && f.delete()) removed++
        }
        runCatching { marker.writeText(SCHEMA.toString()) }
        return removed
    }

    fun migrateOnce(context: Context): Int = migrateOnce(rootOf(context))

    /** One restored node. `state` is the executor verdict at the time it was written. */
    data class Step(
        val nodeId: String,
        val turnId: String? = null,
        /** Claude Code's link pair: this step's own identity and the step that produced it. */
        val uuid: String = "",
        val parentUuid: String? = null,
        val label: String = "",
        val detail: String = "",
        val ok: Boolean = true,
        val state: String = "DONE",
        val atMs: Long = 0L,
        /** True when the process ended while this step was still running. */
        val interrupted: Boolean = false,
        /**
         * 2026-12-07 (owner): "in yours you can see that it can also be expanded to see command and
         * output, I'd like that in mine too". The step recorded what it was called and nothing it
         * ran or received, so expanding it showed a restatement of the label.
         *
         * Both are excerpts, never the whole thing: [excerpt] bounds them and [redact] removes the
         * shapes a credential takes before they touch disk. An unbounded output would make the tree
         * file grow with every build log, and a raw one would persist a secret the tool happened to
         * print.
         */
        val command: String = "",
        val output: String = "",
        /**
         * T4 (2026-12-19, Wave 3): what kind of step this is.
         *
         * "command" for something the copilot ran in a shell, "tool" for everything else. The tree
         * drew both the same way, so a build and a file read were indistinguishable rows. The field
         * is additive: a tree written before this reads back as "tool", which is what it was.
         */
        val type: String = TYPE_TOOL,
    )

    /** T4: the two kinds of step the tree distinguishes. */
    const val TYPE_TOOL = "tool"
    const val TYPE_COMMAND = "command"

    /**
     * T4: the tools that RUN something. Kept here, beside the type constants, so the tree and the
     * caller cannot disagree about what a command is.
     */
    fun isCommandTool(name: String): Boolean = name in COMMAND_TOOLS

    private val COMMAND_TOOLS = setOf(
        "run_command", "run_in_terminal", "terminal_send", "create_terminal", "terminal_kill",
    )

    /** Longest excerpt kept for one field. Enough to read a command and its answer, not a log. */
    internal const val EXCERPT_MAX = 1_200

    private val SECRET_SHAPES = listOf(
        Regex("""(?i)(sk-[A-Za-z0-9_-]{12,})"""),
        Regex("""(?i)(ghp_[A-Za-z0-9]{20,})"""),
        Regex("""(?i)(gho_[A-Za-z0-9]{20,})"""),
        Regex("""(?i)(AKIA[0-9A-Z]{16})"""),
        Regex("""(?i)(xox[baprs]-[A-Za-z0-9-]{10,})"""),
        Regex("""(?i)(bearer\s+)[A-Za-z0-9._-]{16,}"""),
        Regex("""(?i)((?:api[_-]?key|token|password|secret)\s*[=:]\s*)[^\s"',]{8,}"""),
    )

    /** Masks credential shapes. Called before anything is written, not only before it is drawn. */
    internal fun redact(text: String): String {
        var out = text
        for (r in SECRET_SHAPES) {
            out = r.replace(out) { m ->
                // Keep the label of a "key=value" match, mask the value itself. A match with no
                // captured prefix is masked whole.
                val keep = m.groupValues.getOrNull(1).orEmpty()
                if (keep.isNotEmpty() && !keep.last().isLetterOrDigit()) keep + "[redacted]" else "[redacted]"
            }
        }
        return out
    }

    /** Redacted and bounded, with the cut stated rather than silent. */
    internal fun excerpt(text: String, max: Int = EXCERPT_MAX): String {
        val clean = redact(text).trim()
        if (clean.length <= max) return clean
        val dropped = clean.length - max
        return clean.take(max) + "\n... " + dropped + " more characters not kept"
    }

    /**
     * OWNER DIRECTIVE (2026-11-24): "I want a full wipe of the thinking tree". Every stored tree is
     * deleted, once, on the next start. The store keeps working afterwards - this is a clean slate,
     * not a removal of the feature.
     */
    fun wipeAll(context: Context): Int {
        val root = rootOf(context)
        if (!root.isDirectory) return 0
        var removed = 0
        root.walkTopDown().forEach { f ->
            if (f.isFile && f.name.endsWith(FILE_SUFFIX)) {
                if (f.delete()) removed++
            }
        }
        return removed
    }

    /**
     * OWNER REPORT (2026-12-22): "when I send the Fresh message the thinking tree stuff from the past
     * session I left crosses and starts with the new session".
     *
     * Clearing a conversation emptied the rows and the engine's history but left this conversation's
     * tree file on disk, and the panel renders the stored steps for the ACTIVE conversation - so the
     * abandoned turn's steps came back at the top of the empty chat. A clear is a clean slate, so the
     * tree goes with it. Scoped to one conversation: another session's tree is untouched.
     */
    fun wipe(context: Context, projectId: String, conversationId: String): Boolean {
        if (!identified(projectId, conversationId)) return false
        val f = fileFor(rootOf(context), projectId, conversationId)
        return !f.exists() || f.delete()
    }

    fun load(context: Context, projectId: String, conversationId: String): List<Step> =
        loadFrom(rootOf(context), projectId, conversationId)

    /**
     * Read the steps for one conversation. A missing or unreadable file is an EMPTY tree, never a
     * guessed one: nothing here invents a step, a state or a timestamp.
     */
    fun loadFrom(root: File, projectId: String, conversationId: String): List<Step> {
        val raw = loadRaw(root, projectId, conversationId)
        if (raw.isEmpty()) return raw
        // 2027-01-01: a legacy step with no turn id joins the turn its checkpoint shows it belongs to,
        // so the tree can be placed by identity instead of by counting.
        return LegacyIds.forSteps(order(raw, conversationId))
    }

    /**
     * The file in ARRIVAL order, before the chain walk. The append path needs this: eviction must
     * drop the turn that arrived first, and a chain walk reorders steps by link, so evicting by
     * list position would drop whichever turn happened to sort first.
     */
    internal fun loadRaw(root: File, projectId: String, conversationId: String): List<Step> {
        if (!identified(projectId, conversationId)) return emptyList()
        val file = fileFor(root, projectId, conversationId)
        if (!file.isFile) return emptyList()
        val arr = try {
            JSONArray(file.readText())
        } catch (_: Throwable) {
            return emptyList()
        }
        val out = ArrayList<Step>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("nodeId", "").trim()
            if (id.isEmpty()) continue
            val state = o.optString("state", "DONE").trim().ifBlank { "DONE" }
            // A step that was still ACTIVE when the app died did NOT finish. Saying so is the whole
            // point of persisting state: a restore must never upgrade an unfinished step to done.
            val interrupted = o.optBoolean("interrupted", false) ||
                state.equals("ACTIVE", true) || state.equals("QUEUED", true)
            out.add(
                Step(
                    nodeId = id,
                    turnId = o.optString("turnId", "").ifBlank { null },
                    uuid = o.optString("uuid", ""),
                    parentUuid = o.optString("parentUuid", "").ifBlank { null },
                    label = o.optString("label", ""),
                    detail = o.optString("detail", ""),
                    // Absent in trees written before 2026-12-07: an empty excerpt, not a crash.
                    command = o.optString("command", ""),
                    output = o.optString("output", ""),
                    // STAGE 11: an interrupted step is reported as UNKNOWN with ok=false, so no
                    // renderer can show it as running or as a success.
                    ok = if (interrupted) false else o.optBoolean("ok", true),
                    state = if (interrupted) "UNKNOWN" else state,
                    atMs = o.optLong("atMs", 0L),
                    interrupted = interrupted,
                    type = o.optString("type", TYPE_TOOL).ifBlank { TYPE_TOOL },
                ),
            )
        }
        return out
    }

    /**
     * 2026-12-27: place by LINK, not by position (TreeChain). A file whose links are broken keeps
     * every step and attaches the broken ones to their turn's root, so a corrupt or half-written
     * tree can never put a step under another message.
     */
    private fun order(out: List<Step>, conversationId: String): List<Step> {
        val placed = TreeChain.order(out)
        if (placed.cutEdges.isNotEmpty()) {
            runCatching {
                com.codespace.ide.agent.CopilotDiag.record(
                    com.codespace.ide.agent.CopilotDiag.Kind.TREE_CHAIN_REPAIRED,
                    conversationId, false, "cut=" + placed.cutEdges.size + " unlinked=" + placed.unlinked,
                )
            }
        }
        return placed.steps
    }

    fun append(context: Context, projectId: String, conversationId: String, step: Step): Boolean =
        appendTo(rootOf(context), projectId, conversationId, step)

    /**
     * Add or update one node. Idempotent by [Step.nodeId]: a retry, a re-render or a restore that
     * writes the same node again cannot create a second copy. Oldest nodes are dropped past
     * [MAX_STEPS]; that prunes TREE HISTORY only and never touches a fact or the transcript.
     */
    fun appendTo(root: File, projectId: String, conversationId: String, step: Step): Boolean {
        if (step.nodeId.isBlank()) return false
        if (!identified(projectId, conversationId)) return false
        val existing = loadRaw(root, projectId, conversationId).toMutableList()
        val at = existing.indexOfFirst { it.nodeId == step.nodeId }
        if (at >= 0) {
            // An update keeps the identity it already had: a rewritten label must not orphan the
            // steps that point at it.
            val had = existing[at]
            existing[at] = step.copy(
                uuid = step.uuid.ifBlank { had.uuid },
                parentUuid = step.parentUuid ?: had.parentUuid,
            )
        } else {
            existing.add(linked(step, existing))
            // 2026-12-14: prune a whole turn, oldest first. Dropping single steps from the front
            // left the oldest turn holding a fragment of its work, which reads as a turn that did
            // less than it did.
            // 2026-12-27 (owner: "no artificial limits"): the bound is the FILE, not a step count.
            // Claude keeps its whole transcript and Codex trims by token budget, so a fixed "120
            // steps" was a limit of our own making that made a long turn's tree disappear while its
            // message stayed. A turn is still evicted as a whole, never as a fragment.
            while (existing.size > 1 && estimateBytes(existing) > MAX_BYTES) {
                val oldestTurn = existing.first().turnId
                // A step with no turn cannot be pruned with a turn, and treating every such step as
                // one group would delete the whole store in a single pass (ThinkingTreeStoreTest
                // "storage is bounded and keeps the newest steps" caught exactly that). Grouped
                // steps go with their turn; ungrouped ones go one at a time.
                if (oldestTurn.isNullOrBlank()) existing.removeAt(0)
                else existing.removeAll { it.turnId == oldestTurn }
            }
        }
        return writeTo(root, projectId, conversationId, existing)
    }

    /**
     * 2026-12-18 (owner): the tree needs to be able to take a node back out. The snapshot check used
     * to write its verdicts in here as steps and could never withdraw one, so a failure written once
     * stayed in the turn for good. Removal is by id, so it can only ever delete the exact node asked
     * for.
     */
    fun remove(context: Context, projectId: String, conversationId: String, nodeId: String): Boolean =
        removeFrom(rootOf(context), projectId, conversationId, nodeId)

    fun removeFrom(root: File, projectId: String, conversationId: String, nodeId: String): Boolean {
        if (nodeId.isBlank()) return false
        if (!identified(projectId, conversationId)) return false
        val existing = loadFrom(root, projectId, conversationId).toMutableList()
        val at = existing.indexOfFirst { it.nodeId == nodeId }
        if (at < 0) return false
        existing.removeAt(at)
        return writeTo(root, projectId, conversationId, existing)
    }

    /** What a step costs on disk, so the bound is bytes and not an invented step count. */
    internal fun estimateBytes(steps: List<Step>): Int =
        steps.sumOf { it.label.length + it.detail.length + it.command.length + it.output.length + 80 }

    /**
     * The link a new step carries: its own id, and the last step of the same turn as its parent.
     * A turn's first step is a root, which is how the walk finds a place to start.
     */
    private fun linked(step: Step, existing: List<Step>): Step {
        if (step.uuid.isNotBlank()) return step
        val parent = step.parentUuid ?: existing
            .lastOrNull { it.turnId != null && it.turnId == step.turnId }
            ?.let { it.uuid.ifBlank { it.nodeId } }
        return step.copy(uuid = step.nodeId, parentUuid = parent)
    }

    fun writeTo(root: File, projectId: String, conversationId: String, steps: List<Step>): Boolean {
        if (!identified(projectId, conversationId)) return false
        val arr = JSONArray()
        // 2026-12-27: no silent tail-truncation here. This line kept the last 120 steps of whatever
        // it was handed, so a long turn's opening steps vanished on WRITE while the append-time
        // eviction believed the whole turn was still there - a fragment by a second route. The
        // append path already bounds by bytes and evicts whole turns, so writing keeps what it is
        // given.
        for (s in steps) {
            val o = JSONObject()
            o.put("nodeId", s.nodeId)
            if (!s.turnId.isNullOrBlank()) o.put("turnId", s.turnId)
            if (s.uuid.isNotBlank()) o.put("uuid", s.uuid)
            if (!s.parentUuid.isNullOrBlank()) o.put("parentUuid", s.parentUuid)
            o.put("label", s.label)
            o.put("detail", s.detail)
            if (s.command.isNotBlank()) o.put("command", s.command)
            if (s.output.isNotBlank()) o.put("output", s.output)
            o.put("ok", s.ok)
            o.put("state", s.state)
            o.put("atMs", s.atMs)
            if (s.interrupted) o.put("interrupted", true)
            if (s.type != TYPE_TOOL) o.put("type", s.type)
            arr.put(o)
        }
        val file = fileFor(root, projectId, conversationId)
        file.parentFile?.mkdirs()
        return AtomicJson.write(file, arr.toString(2))
    }

    /** The rows a restored tree contributes, in stored order. Grouping happens in the renderer. */
    fun toRows(steps: List<Step>): List<ChatRowModel> = steps.map { s ->
        ChatRowModel.ToolActivity(
            label = s.label,
            detail = if (s.interrupted && !s.detail.contains(INTERRUPTED_MARK))
                (s.detail + " " + INTERRUPTED_MARK).trim() else s.detail,
            id = s.nodeId,
            ok = s.ok && !s.interrupted,
        )
    }

    /**
     * Put restored tool rows back where they belong: immediately BEFORE the last assistant reply,
     * because that is the turn they served. A conversation with no assistant reply yet gets them at
     * the end. Nothing else about the restored rows is touched.
     */
    fun mergeRows(rows: List<ChatRowModel>, steps: List<Step>): List<ChatRowModel> {
        // OWNER DECISION (2026-11-24): "use exactly vs codes rendering for the tree". In VS Code the
        // turn's work lives inside ONE collapsed section and never becomes a transcript row, which is
        // why hidden work cannot leak into the chat there. This function used to splice ToolActivity
        // rows into the transcript; it now returns the rows untouched. The steps are still stored and
        // still rendered - inside the section, which is the only place they belong.
        return rows
    }

    /** Stated in the row itself so a restored step never looks like it finished. */
    const val INTERRUPTED_MARK = "(interrupted when the app closed)"
}
