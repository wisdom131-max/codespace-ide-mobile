package com.codespace.ide.agent.tasks

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 2026-12-27 (owner: "the Task tools (create, get, list, update)" from the comparison). Claude Code
 * ships TaskCreate, TaskGet, TaskList and TaskUpdate beside its todo list: the todo board is the
 * turn's plan, a task is a unit of work that outlives the turn and can be handed to another worker.
 *
 * Verified in its shipped binary (2.1.358): the four names, and a status vocabulary of pending,
 * in_progress, completed and deleted. This is that model, kept per conversation so one chat's tasks
 * cannot surface in another, and stored as plain JSON so a restore needs no database.
 */
object TaskStore {

    const val PENDING = "pending"
    const val IN_PROGRESS = "in_progress"
    const val COMPLETED = "completed"
    const val DELETED = "deleted"

    val STATUSES = listOf(PENDING, IN_PROGRESS, COMPLETED, DELETED)

    /** Hard cap on stored tasks per conversation, so a runaway loop cannot fill the disk. */
    const val MAX_TASKS = 500

    data class Task(
        val id: String,
        val subject: String,
        val description: String = "",
        val status: String = PENDING,
        val activeForm: String = "",
        val createdAtMs: Long = 0L,
        val updatedAtMs: Long = 0L,
    )

    private fun file(dir: File, conversationId: String): File =
        File(File(dir, "tasks"), conversationId.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json")

    fun load(dir: File?, conversationId: String): List<Task> {
        if (dir == null || conversationId.isBlank()) return emptyList()
        val f = file(dir, conversationId)
        if (!f.isFile) return emptyList()
        val arr = runCatching { JSONArray(f.readText()) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Task>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            if (id.isEmpty()) continue
            out.add(
                Task(
                    id = id,
                    subject = o.optString("subject", ""),
                    description = o.optString("description", ""),
                    status = o.optString("status", PENDING).ifBlank { PENDING },
                    activeForm = o.optString("activeForm", ""),
                    createdAtMs = o.optLong("createdAtMs", 0L),
                    updatedAtMs = o.optLong("updatedAtMs", 0L),
                )
            )
        }
        return out
    }

    fun save(dir: File?, conversationId: String, tasks: List<Task>): Boolean {
        if (dir == null || conversationId.isBlank()) return false
        val f = file(dir, conversationId)
        f.parentFile?.mkdirs()
        val arr = JSONArray()
        for (t in tasks.take(MAX_TASKS)) {
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("subject", t.subject)
                    .put("description", t.description)
                    .put("status", t.status)
                    .put("activeForm", t.activeForm)
                    .put("createdAtMs", t.createdAtMs)
                    .put("updatedAtMs", t.updatedAtMs)
            )
        }
        return runCatching { f.writeText(arr.toString()); true }.getOrDefault(false)
    }

    /** Create and return the new task, or null when the subject is blank. */
    fun create(dir: File?, conversationId: String, subject: String, description: String, activeForm: String): Task? {
        val name = subject.trim()
        if (name.isEmpty()) return null
        val now = System.currentTimeMillis()
        val task = Task(
            id = "task-" + UUID.randomUUID().toString().take(8),
            subject = name,
            description = description.trim(),
            status = PENDING,
            activeForm = activeForm.trim(),
            createdAtMs = now,
            updatedAtMs = now,
        )
        val all = load(dir, conversationId).toMutableList()
        all.add(task)
        return if (save(dir, conversationId, all)) task else null
    }

    fun get(dir: File?, conversationId: String, id: String): Task? =
        load(dir, conversationId).firstOrNull { it.id == id.trim() }

    /** Apply an update. Returns the updated task, or null when the id is unknown. */
    fun update(
        dir: File?,
        conversationId: String,
        id: String,
        status: String? = null,
        subject: String? = null,
        description: String? = null,
        owner: String? = null,
    ): Task? {
        val all = load(dir, conversationId).toMutableList()
        val at = all.indexOfFirst { it.id == id.trim() }
        if (at < 0) return null
        val now = System.currentTimeMillis()
        var t = all[at]
        if (status != null) {
            val want = normalise(status) ?: return null
            if (want == DELETED) {
                all.removeAt(at)
                return if (save(dir, conversationId, all)) t.copy(status = DELETED, updatedAtMs = now) else null
            }
            t = t.copy(status = want)
        }
        if (!subject.isNullOrBlank()) t = t.copy(subject = subject.trim())
        if (!description.isNullOrBlank()) t = t.copy(description = description.trim())
        if (!owner.isNullOrBlank()) t = t.copy(activeForm = owner.trim())
        t = t.copy(updatedAtMs = now)
        all[at] = t
        return if (save(dir, conversationId, all)) t else null
    }

    fun normalise(raw: String): String? = when (raw.trim().lowercase()) {
        "pending", "todo", "not-started", "not_started", "queued" -> PENDING
        "in_progress", "in-progress", "in progress", "active", "doing", "started" -> IN_PROGRESS
        "completed", "complete", "done", "finished" -> COMPLETED
        "deleted", "delete", "removed", "cancelled", "canceled" -> DELETED
        else -> null
    }

    /** The model-facing rendering, one line per task, the id first so it can be named back. */
    fun render(tasks: List<Task>): String {
        if (tasks.isEmpty()) return "No tasks for this conversation yet."
        val done = tasks.count { it.status == COMPLETED }
        val sb = StringBuilder()
        sb.append(done).append(" of ").append(tasks.size).append(" completed\n")
        for (t in tasks) {
            val box = when (t.status) {
                COMPLETED -> "[x]"
                IN_PROGRESS -> "[>]"
                else -> "[ ]"
            }
            sb.append(box).append(' ').append(t.id).append(' ').append(t.subject)
            if (t.description.isNotBlank()) sb.append(" - ").append(t.description)
            sb.append('\n')
        }
        return sb.toString().trimEnd()
    }

    fun renderOne(t: Task): String =
        t.id + " [" + t.status + "] " + t.subject +
            (if (t.description.isNotBlank()) "\n" + t.description else "")
}
