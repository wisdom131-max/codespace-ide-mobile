package com.codespace.ide.agent.goal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * PROJECT 3.2 (2026-11-15): the plan that outlives one tool call.
 *
 * [TaskPlanEngine] is pure and stateless; something has to hold the plan between the model's calls,
 * and that something must be scoped to a conversation rather than to the process, or two sessions
 * would overwrite each other's plan and both would look finished.
 *
 * WAVE 5 (2026-12-20) - THE RESUME PATH THIS FILE SAID IT WAS WAITING FOR.
 *
 * The old note here read: "Deliberately not persisted to disk yet: a plan describes work in flight,
 * and a plan restored after a restart would claim steps are running that nothing is running. When
 * the resume path lands it will save the plan alongside the transcript." That is this change. The
 * plan is now written per conversation under `filesDir/goal/plans/` and read back on the next turn,
 * so a bare "continue" - or the app being killed and reopened - resumes the SAME goal instead of the
 * copilot re-deriving it from nothing.
 *
 * The warning in that note is honoured rather than ignored: a step that was RUNNING when the process
 * ended is restored as PENDING with a note saying it was interrupted. Nothing is restored as running,
 * because nothing is. This is the same rule the thinking tree applies to an interrupted step, and it
 * is the difference between resuming a plan and lying about one.
 *
 * Every disk operation here is best effort: a plan that cannot be written is a plan held in memory,
 * which is exactly the old behaviour, and a plan that cannot be read is no plan at all. Neither may
 * fail a turn.
 */
object PlanState {

    private val plans = HashMap<String, TaskPlanEngine.Plan>()
    private var currentSession: String? = null

    /** Where plans are kept once [attach] has been called; null keeps everything in memory. */
    @Volatile
    private var dir: File? = null

    /**
     * Point the store at a directory. Called once at app start. Idempotent, and safe to skip:
     * without it this behaves exactly as it did before persistence existed.
     */
    fun attach(context: Context) {
        if (dir != null) return
        dir = runCatching { File(context.filesDir, "goal/plans").apply { mkdirs() } }.getOrNull()
    }

    /** For tests and for a headless surface that already has a directory. */
    fun attachTo(directory: File?) {
        dir = directory
    }

    /** The chat surface tells this store which conversation it is showing, once. */
    fun claim(sessionId: String) {
        // A blank claim is no claim: an unclaimed surface must land on the headless key rather than
        // on an empty string, or its plan is stored somewhere nothing ever reads.
        currentSession = sessionId.takeIf { it.isNotBlank() }
    }

    /**
     * The key used when no chat surface has claimed a conversation. The HTTP agent and any headless
     * caller used to store their plan under a null key, which meant `put` dropped it on the floor:
     * the plan tool reported a plan that nothing kept. A named default keeps it, and a claimed chat
     * session still reads only its own plan.
     */
    internal const val HEADLESS_SESSION = "headless"

    fun plan(sessionId: String? = currentSession): TaskPlanEngine.Plan? {
        val key = sessionId ?: HEADLESS_SESSION
        plans[key]?.let { return it }
        val restored = load(key) ?: return null
        plans[key] = restored
        return restored
    }

    fun put(sessionId: String?, plan: TaskPlanEngine.Plan) {
        val key = sessionId ?: currentSession ?: HEADLESS_SESSION
        plans[key] = plan
        save(key, plan)
    }

    fun clear(sessionId: String? = currentSession) {
        val key = sessionId ?: return
        plans.remove(key)
        runCatching { fileFor(key).delete() }
    }

    /** The visible lines for the transcript: what is done, what is next and what is dead. */
    fun lines(sessionId: String? = currentSession): List<String> =
        plan(sessionId)?.lines().orEmpty()

    fun summary(sessionId: String? = currentSession): String {
        val plan = plan(sessionId) ?: return "No plan is active."
        val progress = plan.progress()
        val milestones = plan.milestones()
            .joinToString(", ") { it.name + " " + it.done + "/" + it.total }
        return plan.objective + " — " + progress.summary() + " (revision " + plan.revision + ")" +
            (if (milestones.isBlank()) "" else "; milestones: " + milestones)
    }

    // ── persistence ─────────────────────────────────────────────────────────────

    private fun fileFor(sessionId: String): File =
        File(dir, "plan-" + sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")

    private fun save(sessionId: String, plan: TaskPlanEngine.Plan) {
        val d = dir ?: return
        runCatching {
            if (!d.exists()) d.mkdirs()
            fileFor(sessionId).writeText(toJson(plan).toString())
        }
    }

    private fun load(sessionId: String): TaskPlanEngine.Plan? {
        if (dir == null) return null
        val f = runCatching { fileFor(sessionId) }.getOrNull() ?: return null
        if (!f.isFile) return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        return runCatching { fromJson(JSONObject(text)) }.getOrNull()
    }

    internal fun toJson(plan: TaskPlanEngine.Plan): JSONObject {
        val steps = JSONArray()
        for (s in plan.steps) {
            steps.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("title", s.title)
                    put("status", s.status.name)
                    put("evidence", s.evidence)
                    put("note", s.note)
                    put("attempts", s.attempts)
                    if (s.dependsOn.isNotEmpty()) put("dependsOn", JSONArray(s.dependsOn))
                    s.milestone?.let { put("milestone", it) }
                },
            )
        }
        return JSONObject().apply {
            put("objective", plan.objective)
            put("revision", plan.revision)
            if (plan.revisions.isNotEmpty()) put("revisions", JSONArray(plan.revisions))
            put("steps", steps)
        }
    }

    internal fun fromJson(o: JSONObject): TaskPlanEngine.Plan? {
        val objective = o.optString("objective")
        val arr = o.optJSONArray("steps") ?: return null
        val steps = ArrayList<TaskPlanEngine.Step>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val id = s.optString("id")
            if (id.isBlank()) continue
            val stored = runCatching {
                TaskPlanEngine.Status.valueOf(s.optString("status", "PENDING"))
            }.getOrDefault(TaskPlanEngine.Status.PENDING)
            // RESTORE HONESTY: nothing is running in a plan that was just read off disk. A step
            // that was mid-flight is PENDING again, and says why, so the copilot picks it up rather
            // than reporting a step as in progress that no process is executing.
            val interrupted = stored == TaskPlanEngine.Status.RUNNING
            val deps = ArrayList<String>()
            s.optJSONArray("dependsOn")?.let { d ->
                for (j in 0 until d.length()) deps.add(d.optString(j))
            }
            steps.add(
                TaskPlanEngine.Step(
                    id = id,
                    title = s.optString("title"),
                    dependsOn = deps,
                    milestone = s.optString("milestone").ifBlank { null },
                    status = if (interrupted) TaskPlanEngine.Status.PENDING else stored,
                    evidence = s.optString("evidence"),
                    note = if (interrupted && s.optString("note").isBlank()) {
                        INTERRUPTED_NOTE
                    } else {
                        s.optString("note")
                    },
                    attempts = s.optInt("attempts", 0),
                ),
            )
        }
        if (steps.isEmpty()) return null
        val revisions = ArrayList<String>()
        o.optJSONArray("revisions")?.let { r ->
            for (j in 0 until r.length()) revisions.add(r.optString(j))
        }
        return TaskPlanEngine.Plan(
            objective = objective,
            steps = steps,
            revision = o.optInt("revision", 1),
            revisions = revisions,
        )
    }

    internal const val INTERRUPTED_NOTE = "was in progress when the app closed; not running now"
}
