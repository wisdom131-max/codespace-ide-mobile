package com.codespace.ide.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure models behind the remaining VS Code tools: notebooks, patch application, and the todo
 * board. No Android, no disk: every decision is provable in a JVM test, and the executor only
 * supplies text and writes it back.
 */

/** The outcome of a patch or notebook edit: applied, or refused with nothing changed. */
internal sealed class EditResult {
    data class Ok(val text: String, val detail: String) : EditResult()
    data class Refused(val reason: String) : EditResult()
}

/**
 * apply_patch. A strict, verified unified-diff applier.
 *
 * Strictness is the point. A patch tool that "mostly" applies is worse than none: it edits
 * lines the model never saw while reporting success. Every context and removal line must
 * match the file exactly, or the whole patch is refused.
 */
internal object PatchApplier {

    private data class Hunk(
        val oldStart: Int,
        val lines: List<Pair<Char, String>>,
    )

    fun apply(original: String, diff: String): EditResult {
        val hunks = parse(diff)
        if (hunks is HunkParse.Failed) return EditResult.Refused(hunks.reason)
        val parsed = (hunks as HunkParse.Parsed).hunks
        if (parsed.isEmpty()) return EditResult.Refused("The patch contained no hunks.")

        val source = original.split("\n").toMutableList()
        var delta = 0
        var applied = 0
        for (hunk in parsed) {
            val target = hunk.oldStart - 1 + delta
            if (target < 0) return EditResult.Refused("Hunk points before the first line.")
            // Verify the whole hunk against the ORIGINAL text at the target before touching it.
            var probe = target
            for ((kind, text) in hunk.lines) {
                when (kind) {
                    ' ' -> {
                        if (probe >= source.size || source[probe] != text) {
                            return EditResult.Refused(
                                "Context does not match at line " + (probe + 1) + ": expected \"" + text + "\".",
                            )
                        }
                        probe++
                    }
                    '-' -> {
                        if (probe >= source.size || source[probe] != text) {
                            return EditResult.Refused(
                                "Removed line does not match at line " + (probe + 1) + ": expected \"" + text + "\".",
                            )
                        }
                        probe++
                    }
                    '+' -> Unit
                    else -> Unit
                }
            }
            // Now apply: rebuild the region.
            val replacement = ArrayList<String>()
            var consumed = 0
            for ((kind, text) in hunk.lines) {
                when (kind) {
                    ' ' -> {
                        replacement.add(source[target + consumed]); consumed++
                    }
                    '-' -> consumed++
                    '+' -> replacement.add(text)
                }
            }
            repeat(consumed) { source.removeAt(target) }
            source.addAll(target, replacement)
            delta += replacement.size - consumed
            applied++
        }
        return EditResult.Ok(source.joinToString("\n"), "Applied " + applied + " hunk(s).")
    }

    private sealed class HunkParse {
        data class Parsed(val hunks: List<Hunk>) : HunkParse()
        data class Failed(val reason: String) : HunkParse()
    }

    private fun parse(diff: String): HunkParse {
        val hunks = ArrayList<Hunk>()
        var oldStart = -1
        var body = ArrayList<Pair<Char, String>>()
        fun flush() {
            if (oldStart >= 0 && body.isNotEmpty()) hunks.add(Hunk(oldStart, body))
            oldStart = -1
            body = ArrayList()
        }
        for (raw in diff.split("\n")) {
            when {
                raw.startsWith("---") || raw.startsWith("+++") || raw.startsWith("diff ") ||
                    raw.startsWith("index ") -> Unit
                raw.startsWith("@@") -> {
                    flush()
                    val digits = Regex("@+\\s*-([0-9]+)").find(raw)
                    if (digits == null) return HunkParse.Failed("Malformed hunk header: " + raw)
                    oldStart = digits.groupValues[1].toInt()
                }
                oldStart < 0 -> {
                    if (raw.isNotBlank()) return HunkParse.Failed("Patch has content before the first hunk header.")
                }
                raw.startsWith("+") -> body.add('+' to raw.substring(1))
                raw.startsWith("-") -> body.add('-' to raw.substring(1))
                raw.startsWith(" ") -> body.add(' ' to raw.substring(1))
                raw.isEmpty() -> Unit
                else -> return HunkParse.Failed("Unknown patch line: " + raw)
            }
        }
        flush()
        return HunkParse.Parsed(hunks)
    }
}

/**
 * The .ipynb model. Notebooks are JSON, so everything VS Code's notebook tools do can be done
 * here without a notebook runtime: read a cell, read its outputs, add, edit, delete.
 */
internal object NotebookModel {

    data class Cell(val index: Int, val kind: String, val source: String)

    fun isNotebook(json: String): Boolean =
        kotlin.runCatching { JSONObject(json).optJSONArray("cells") != null }.getOrDefault(false)

    fun cells(json: String): List<Cell>? {
        val root = kotlin.runCatching { JSONObject(json) }.getOrNull() ?: return null
        val arr = root.optJSONArray("cells") ?: return null
        val out = ArrayList<Cell>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            out.add(Cell(i, c.optString("cell_type", "code"), sourceOf(c)))
        }
        return out
    }

    private fun sourceOf(cell: JSONObject): String {
        val src = cell.opt("source") ?: return ""
        if (src is JSONArray) {
            val sb = StringBuilder()
            for (i in 0 until src.length()) sb.append(src.optString(i))
            return sb.toString()
        }
        return src.toString()
    }

    /** Outputs as text. Never invents content: a cell with no outputs says so. */
    fun outputsOf(json: String, index: Int): EditResult {
        val root = kotlin.runCatching { JSONObject(json) }.getOrNull()
            ?: return EditResult.Refused("This file is not valid JSON, so it is not a notebook.")
        val arr = root.optJSONArray("cells")
            ?: return EditResult.Refused("This file has no cells array: it is not an .ipynb notebook.")
        if (index < 0 || index >= arr.length()) {
            return EditResult.Refused("Cell " + index + " does not exist; the notebook has " + arr.length() + " cells.")
        }
        val cell = arr.optJSONObject(index)
            ?: return EditResult.Refused("Cell " + index + " is not an object.")
        val outs = cell.optJSONArray("outputs")
        if (outs == null || outs.length() == 0) {
            return EditResult.Ok("Cell " + index + " has no outputs.", "empty")
        }
        val sb = StringBuilder()
        for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            val text = o.optJSONArray("text") ?: o.optJSONObject("data")?.optJSONArray("text/plain")
            if (text != null) {
                for (j in 0 until text.length()) sb.append(text.optString(j))
            } else if (o.has("ename")) {
                sb.append(o.optString("ename")).append(": ").append(o.optString("evalue")).append('\n')
            }
            if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
        }
        return if (sb.isEmpty()) {
            EditResult.Ok("Cell " + index + " has outputs but none are text (image or interactive output).", "non-text")
        } else {
            EditResult.Ok(sb.toString().trim(), "text")
        }
    }

    fun summary(json: String): EditResult {
        val cells = cells(json) ?: return EditResult.Refused("This file is not an .ipynb notebook.")
        if (cells.isEmpty()) return EditResult.Ok("The notebook has no cells.", "empty")
        val sb = StringBuilder("Notebook: " + cells.size + " cell(s)\n")
        for (c in cells) {
            val first = c.source.lineSequence().firstOrNull()?.trim()?.take(90).orEmpty()
            sb.append(c.index).append(' ').append('[').append(c.kind).append("] ")
                .append(if (first.isEmpty()) "(empty)" else first).append('\n')
        }
        return EditResult.Ok(sb.toString().trim(), "summary")
    }

    /**
     * Add or replace a cell. [index] == -1 appends. Replacing keeps the cell's position, which
     * is what an editor expects; VS Code's edit_notebook_file does the same.
     */
    fun editCell(json: String, index: Int, kind: String, source: String): EditResult {
        val root = kotlin.runCatching { JSONObject(json) }.getOrNull()
            ?: return EditResult.Refused("This file is not valid JSON.")
        val arr = root.optJSONArray("cells")
            ?: return EditResult.Refused("This file has no cells array: it is not an .ipynb notebook.")
        val cell = JSONObject()
            .put("cell_type", kind)
            .put("metadata", JSONObject())
            .put("source", textToJsonArray(source))
        if (kind == "code") {
            cell.put("execution_count", JSONObject.NULL)
            cell.put("outputs", JSONArray())
        }
        return when {
            index < 0 -> {
                arr.put(cell)
                EditResult.Ok(root.toString(2), "Appended a " + kind + " cell at index " + (arr.length() - 1) + ".")
            }
            index >= arr.length() -> EditResult.Refused(
                "Cell " + index + " does not exist; the notebook has " + arr.length() + " cells. Use -1 to append.",
            )
            else -> {
                arr.put(index, cell)
                EditResult.Ok(root.toString(2), "Replaced cell " + index + " with a " + kind + " cell.")
            }
        }
    }

    /** Clear a cell's outputs, which is what re-running a cell means on disk. */
    fun clearOutputs(json: String, index: Int): EditResult {
        val root = kotlin.runCatching { JSONObject(json) }.getOrNull()
            ?: return EditResult.Refused("This file is not valid JSON.")
        val arr = root.optJSONArray("cells") ?: return EditResult.Refused("This is not a notebook.")
        if (index < 0 || index >= arr.length()) return EditResult.Refused("Cell " + index + " does not exist.")
        val cell = arr.optJSONObject(index) ?: return EditResult.Refused("Cell " + index + " is not an object.")
        cell.put("outputs", JSONArray())
        return EditResult.Ok(root.toString(2), "Cleared the outputs of cell " + index + ".")
    }

    fun newNotebook(cells: List<Pair<String, String>>): String {
        val root = JSONObject()
            .put("cells", JSONArray())
            .put("metadata", JSONObject().put("kernelspec", JSONObject().put("name", "python3").put("display_name", "Python 3")))
            .put("nbformat", 4)
            .put("nbformat_minor", 5)
        val arr = root.getJSONArray("cells")
        for ((kind, source) in cells) {
            val cell = JSONObject()
                .put("cell_type", if (kind == "markdown") "markdown" else "code")
                .put("metadata", JSONObject())
                .put("source", textToJsonArray(source))
            if (kind != "markdown") {
                cell.put("execution_count", JSONObject.NULL)
                cell.put("outputs", JSONArray())
            }
            arr.put(cell)
        }
        if (cells.isEmpty()) {
            arr.put(
                JSONObject().put("cell_type", "code").put("metadata", JSONObject())
                    .put("execution_count", JSONObject.NULL).put("outputs", JSONArray())
                    .put("source", textToJsonArray("")),
            )
        }
        return root.toString(2)
    }

    private fun textToJsonArray(text: String): JSONArray {
        val arr = JSONArray()
        val lines = text.split("\n")
        for ((i, line) in lines.withIndex()) {
            arr.put(if (i < lines.size - 1) line + "\n" else line)
        }
        return arr
    }
}

/**
 * manage_todo_list. A todo board is a small piece of state the model must be able to read back,
 * so it is written as JSON and rendered deterministically.
 */
/**
 * G36 (2026-12-21, owner: "It always gets stuck here and never past" - the chat frozen on
 * "Done - The todo list is empty." with `manage_todo_list {"items":"` in the transcript).
 *
 * THE BUG. This tool advertised its list as a STRING under the key "todos", while every model that
 * has ever seen this tool name sends the list as an ARRAY under "items": VS Code's own
 * manage_todo_list takes `items: [{id, title, status}]` with status not-started | in-progress |
 * completed, and Codex's update_plan takes `plan: [{step, status}]` with pending | in_progress |
 * completed (codex-rs/core/src/tools/handlers/plan_spec.rs:10-46, verified in source). So the
 * model's plan was silently DROPPED: args.optString("todos") came back blank, blank meant "read the
 * board", and the model was told "The todo list is empty." It tried again in a slightly different
 * shape, so the repeat tiers never fired either, and the turn spun for ever with the sign on.
 * Nothing was wrong with the model. The tool was deaf, and it answered a write with a read.
 *
 * THE RULE NOW. Accept every shape these agents actually send, and when a call carries a list this
 * tool cannot use, REFUSE it and say what arrived. A write is never answered with a read again.
 */
internal object TodoArgs {

    sealed interface Result {
        /** No list in the call: the documented read-back. */
        data object Read : Result

        /** A usable list, normalised to the board's own shape: [{id, text, status}]. */
        data class Write(val json: String) : Result

        /** A list was sent and cannot be used. The model is told exactly what was wrong. */
        data class Refused(val reason: String) : Result
    }

    /** Every key the three agents use for the same list, ours first-match by intent. */
    private val LIST_KEYS = listOf("items", "todos", "plan", "todoList", "todo_list", "steps", "list", "tasks")

    /** Every key an item's text has been called by. */
    private val TEXT_KEYS = listOf("title", "text", "step", "description", "task", "label")

    fun normalize(args: JSONObject?, existingBoard: String? = null): Result {
        if (args == null) return Result.Read
        val key = LIST_KEYS.firstOrNull { args.has(it) }
        if (key == null) {
            // No list key at all. A bare object reads the board back, but a call that carries
            // anything else is a list this tool did not understand - and answering THAT with a read
            // is the exact bug being fixed here. It is refused, and the keys are named.
            val unknown = args.keys().asSequence()
                .filterNot { it == "explanation" || it == "reason" }
                .toList()
            return if (unknown.isEmpty()) {
                Result.Read
            } else {
                Result.Refused(
                    "The call carried " + unknown.joinToString(", ") + " and no list this tool can " +
                        "read. Send items: [{title, status}], or call with no arguments to read the " +
                        "board back.",
                )
            }
        }
        val array = when (val raw = args.opt(key)) {
            null -> return Result.Read
            is JSONArray -> raw
            is JSONObject -> innerArray(raw) ?: return Result.Refused(
                "The list arrived as an object with no items array inside it. Send items: [{title, status}].",
            )
            is String -> {
                if (raw.isBlank()) {
                    // A blank list under a list key is a write that arrived empty, usually a cut-off
                    // argument. Answering it with a read is exactly what kept the model asking, so
                    // only the legacy "todos" key keeps the old read meaning.
                    return if (key == "todos") {
                        Result.Read
                    } else {
                        Result.Refused(
                            "The list arrived empty under '" + key + "'. Send the complete list as " +
                                "items: [{title, status}], or call with no arguments to read the board back.",
                        )
                    }
                }
                parseText(raw) ?: return Result.Refused(
                    "The list under '" + key + "' is not JSON. Send items: [{title, status}].",
                )
            }
            else -> return Result.Refused(
                "The list under '" + key + "' has an unexpected type. Send items: [{title, status}].",
            )
        }
        val out = JSONArray()
        for (i in 0 until array.length()) {
            val element = array.opt(i)
            val text: String
            val rawStatus: String
            val id: String
            when (element) {
                is JSONObject -> {
                    text = firstText(element)
                    rawStatus = element.optString("status").ifBlank { element.optString("state") }
                    id = element.optString("id").ifBlank {
                        element.optString("index").ifBlank { (i + 1).toString() }
                    }
                }
                is String -> {
                    text = element
                    rawStatus = ""
                    id = (i + 1).toString()
                }
                else -> return Result.Refused(
                    "Item " + (i + 1) + " is not an object or a title. Send items: [{title, status}].",
                )
            }
            if (text.isBlank()) {
                return Result.Refused(
                    "Item " + (i + 1) + " has no title. Every item needs a title and a status.",
                )
            }
            val status = statusOf(rawStatus) ?: return Result.Refused(
                "Item " + (i + 1) + " has status '" + rawStatus + "'. Use not-started, in-progress " +
                    "or completed.",
            )
            out.put(JSONObject().put("id", id).put("text", text).put("status", status))
        }
        if (out.length() == 0) {
            // Antigravity refuses this in its own words: "cannot clear todos while a task is in
            // progress". A cleared board mid-task loses the plan the copilot is working from, which
            // is the one thing this app's plan state exists to prevent.
            if (hasWorkInProgress(existingBoard)) {
                return Result.Refused(
                    "A step is in progress, so the list cannot be cleared. Mark it completed first, " +
                        "then send the new list.",
                )
            }
            return Result.Write("[]")
        }
        return Result.Write(out.toString())
    }

    /** The board's item array inside an object, whichever key it used. */
    private fun innerArray(o: JSONObject): JSONArray? =
        LIST_KEYS.firstNotNullOfOrNull { o.optJSONArray(it) }

    /** A list that arrived as text: a bare array, or an object holding one. */
    private fun parseText(raw: String): JSONArray? {
        runCatching { JSONArray(raw) }.getOrNull()?.let { return it }
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return innerArray(root)
    }

    private fun firstText(o: JSONObject): String =
        TEXT_KEYS.firstNotNullOfOrNull { k ->
            o.optString(k).trim().takeIf { it.isNotEmpty() }
        }.orEmpty()

    /**
     * One status vocabulary, from three: VS Code's not-started / in-progress / completed, Codex's
     * pending / in_progress / completed, and the plain words models also write. Unknown is refused
     * rather than guessed, which is what VS Code and Codex both do.
     */
    fun statusOf(raw: String): String? = when (
        raw.trim().lowercase().replace('_', '-').replace(' ', '-')
    ) {
        "", "pending", "not-started", "notstarted", "todo", "to-do", "open", "queued" -> "pending"
        "in-progress", "inprogress", "active", "working", "doing", "current", "started" -> "in_progress"
        "completed", "complete", "done", "finished" -> "completed"
        else -> null
    }

    private fun hasWorkInProgress(boardJson: String?): Boolean {
        val arr = TodoBoard.boardArray(boardJson) ?: return false
        return (0 until arr.length()).any {
            arr.optJSONObject(it)?.optString("status") == "in_progress"
        }
    }
}

internal object TodoBoard {

    fun render(json: String?): String {
        if (json.isNullOrBlank()) return "The todo list is empty."
        val root = kotlin.runCatching { JSONObject(json) }.getOrNull()
            ?: return "The todo list could not be read; it is not valid JSON."
        val arr = root.optJSONArray("todos") ?: return "The todo list could not be read."
        if (arr.length() == 0) return "The todo list is empty."
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val mark = when (t.optString("status")) {
                "completed" -> "x"
                "in_progress" -> ">"
                else -> " "
            }
            sb.append('[').append(mark).append("] ").append(t.optString("id", (i + 1).toString()))
                .append(". ").append(t.optString("text").ifBlank { "(no text)" }).append('\n')
        }
        return sb.toString().trim()
    }

    /** The prefix of the one line the app itself says about progress. */
    const val PROGRESS_PREFIX = "Plan \u00b7 "

    /**
     * I3 (2026-12-19): the progress sentence, written by the APP from the board.
     *
     * VS Code does this in its todo widget ("Completed: *title* (2/5)") rather than asking the model
     * to narrate. Ours is the same idea in one line: how many steps are done and what is being
     * worked on now. Null when the board says nothing worth reporting.
     */
    fun progressLine(json: String?): String? {
        if (json.isNullOrBlank()) return null
        // F1 (2026-12-19): THE BUG THIS FIXES. The board is STORED as {"todos":[...]} but this
        // function only ever parsed a bare array, so the real call site (manageTodoList, which
        // passes TodoBoard.write's own output) got null every time. The progress line therefore
        // never reached the tool result, the tree or the model: I3 was written and never ran. Both
        // shapes are accepted now, and the test uses the stored shape rather than a hand-built one.
        val arr = boardArray(json) ?: return null
        if (arr.length() == 0) return null
        fun textAt(i: Int): String = arr.optJSONObject(i)?.optString("text").orEmpty()
        fun statusAt(i: Int): String = arr.optJSONObject(i)?.optString("status").orEmpty()
        val done = (0 until arr.length()).count { statusAt(it) == "completed" }
        val current = (0 until arr.length()).firstOrNull { statusAt(it) == "in_progress" }
            ?: (0 until arr.length()).firstOrNull { statusAt(it) == "pending" }
        val head = PROGRESS_PREFIX + done + "/" + arr.length() + " done"
        val next = if (current == null) "" else ": " + textAt(current)
        return if (next.isBlank()) head else head + next
    }

    /**
     * The board's item array, whichever shape it arrives in: the stored {"todos":[...]} object or a
     * bare array. Null when it is neither.
     */
    /**
     * 2026-12-27: how many steps are still open, which is the only number the idle nudge needs.
     * "completed" is the only closed state, so an unknown status counts as open: a nudge that
     * undercounts is worse than one that asks again.
     */
    fun openSteps(json: String?): Int {
        val arr = boardArray(json) ?: return 0
        return (0 until arr.length()).count {
            arr.optJSONObject(it)?.optString("status") != "completed"
        }
    }

    fun boardArray(json: String?): JSONArray? {
        if (json.isNullOrBlank()) return null
        runCatching { JSONArray(json) }.getOrNull()?.let { return it }
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return root.optJSONArray("todos")
    }

    /**
     * F1 (2026-12-19, owner: "I think it'll be cool if it was built into the thinking tree that way
     * he never forgets"). The plan as a block of the request context, so the copilot sees its own
     * plan on every single request instead of having to remember to read it back. Null when there is
     * no plan worth carrying.
     *
     * Divergence, stated: VS Code and Codex keep the plan in the conversation as a tool result and
     * rely on the model re-reading it. Ours is in the request every turn, because a phone turn is
     * short and the history window drops old tool results, which is exactly how a plan gets lost.
     */
    fun contextBlock(boardJson: String?): String? {
        val arr = boardArray(boardJson) ?: return null
        if (arr.length() == 0) return null
        val rendered = render(JSONObject().put("todos", arr).toString())
        val progress = progressLine(JSONObject().put("todos", arr).toString())
        val sb = StringBuilder()
        sb.append("PLAN for the current task (the app's todo board, not prose):\n")
        sb.append(rendered).append('\n')
        if (progress != null) sb.append(progress).append('\n')
        sb.append("This is the plan. Keep it current with manage_todo_list as you finish each step ")
        sb.append("(mark it completed and put the next one in_progress), and do not restate the plan ")
        sb.append("as text.")
        return sb.toString()
    }

    /**
     * I4 (2026-12-19). The steps the board says are NOT finished, in order. This is what a completion
     * declaration is judged against: "done" over an open plan is not done.
     */
    fun openStepTexts(boardJson: String?): List<String> {
        val arr = boardArray(boardJson) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            if (t.optString("status") == "completed") continue
            val text = t.optString("text").trim()
            out.add(if (text.isEmpty()) "step " + (i + 1) else text)
        }
        return out
    }

    /** The progress line inside a tool result, so the panel can show what the board now says. */
    fun progressLineOf(toolResult: String?): String? =
        toolResult?.lineSequence()?.firstOrNull { it.startsWith(PROGRESS_PREFIX) }
            ?.takeIf { it.length > PROGRESS_PREFIX.length }

    /** Refuses silently-invalid input rather than storing a board that cannot be rendered. */
    fun write(rawTodos: String): EditResult {
        val arr = kotlin.runCatching { JSONArray(rawTodos) }.getOrNull()
            ?: return EditResult.Refused("todos must be a JSON array of {id, text, status} objects.")
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: return EditResult.Refused("Todo " + i + " is not an object.")
            val status = t.optString("status", "pending")
            if (status !in setOf("pending", "in_progress", "completed")) {
                return EditResult.Refused("Todo " + i + " has status '" + status + "' (pending, in_progress, completed).")
            }
            out.put(
                JSONObject()
                    .put("id", t.optString("id", (i + 1).toString()))
                    .put("text", t.optString("text"))
                    .put("status", status),
            )
        }
        // I2 (2026-12-19): the three agents we are matching all refuse this. VS Code's tool says
        // "in-progress: Currently working (max 1)", Codex's says "At most one step can be
        // in_progress at a time", Gemini's validator rejects a second one. Two items in progress
        // means the plan does not say what is being worked on, which is the whole point of it.
        val inProgress = (0 until out.length()).count {
            out.optJSONObject(it)?.optString("status") == "in_progress"
        }
        if (inProgress > 1) {
            return EditResult.Refused(
                "Only one todo can be in_progress at a time; " + inProgress +
                    " were sent. Mark the others pending or completed and write the board again.",
            )
        }
        return EditResult.Ok(JSONObject().put("todos", out).toString(2), "Saved " + out.length() + " todo(s).")
    }
}
