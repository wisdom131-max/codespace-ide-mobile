package com.codespace.ide.terminal

import com.termux.terminal.TerminalSession

/**
 * U-W1c (2026-11-11, Wave 1 Group C): the app's OWN terminal sessions, described for tools.
 *
 * WHY A REGISTRY AND NOT A SCAN: a tool that listed `/proc` would be listing unrelated processes,
 * and a tool that killed a pid would be one argument away from killing the IDE. The terminal pane
 * is the only place that knows which shells this app started, which of them are still running and
 * what each one's working directory is. So the pane PUBLISHES that set here, and the tools may only
 * see - and stop - what was published. An id that is not in this registry cannot be killed by name.
 *
 * The pane owns the truth: it calls [publish] whenever its tabs change and [clear] when it goes
 * away. Nothing here starts, restarts or reaps a session; it is a view with ONE optional action.
 */
object TerminalSessionRegistry {

    /** One published session. [id] is the pane's tab id, stable for the life of the tab. */
    data class Session(
        val id: String,
        val name: String,
        val running: Boolean,
        val cwd: String?,
        val pid: Int,
        val lockedRoot: String?,
        val isActive: Boolean,
        val updatedAtMs: Long,
    )

    private val sessions = ArrayList<Session>()

    /** Stop one session. Supplied by the pane so the kill uses the SAME teardown as a tab close. */
    private var stopper: ((String) -> Boolean)? = null

    // 2026-12-18 (owner, "make the terminal to the fullest"): the registry published what a
    // terminal IS but not what it can DO, so the copilot could list and kill one and never read or
    // type into it. Both hooks come from the pane, so they use the pane's own session and client:
    // no second process, no replay of a command that already ran.
    private var writer: ((String, String) -> Boolean)? = null
    private var reader: ((String) -> String?)? = null

    /**
     * C1 (2026-12-19, owner: "I need to know if my Copilot can create a terminal that can be
     * visible"). It could list, read, type into and stop terminals, but it could not open one: the
     * only way a terminal existed was the owner tapping +. VS Code's run_in_terminal opens one. This
     * hook is the pane's own tab creation, so a terminal the copilot opens is the same kind of
     * terminal the owner opens, not a second hidden process.
     */
    private var creator: ((String?) -> String?)? = null

    /**
     * T1 (2026-12-19, Wave 3): the LIVE session behind a published row.
     *
     * The registry published a snapshot - id, name, cwd, running - and nothing that could be asked
     * a question. A command could not be run "in terminal 2" because there was no object to run it
     * in; there was a description of one. This is the pane's own TerminalSession, so the copilot's
     * command and the owner's keystrokes reach the same shell, and its shell integration is
     * readable, which is where the exit code and the working directory come from.
     */
    private var liveSession: ((String) -> TerminalSession?)? = null

    /**
     * T2 (2026-12-19): select and rename a tab by id.
     *
     * Closing by id already existed (stop). Selecting and renaming did not, so the copilot could
     * open a terminal and then be unable to show the owner the one it meant.
     */
    private var focuser: ((String) -> Boolean)? = null
    private var renamer: ((String, String) -> Boolean)? = null

    @Synchronized
    fun publish(
        next: List<Session>,
        write: ((String, String) -> Boolean)? = null,
        read: ((String) -> String?)? = null,
        // C1: declared BEFORE stop on purpose. stop is the trailing lambda at every existing call
        // site, so adding a parameter after it would silently re-bind those lambdas to the new one.
        create: ((String?) -> String?)? = null,
        // T1/T2 (2026-12-19): declared BEFORE stop, because stop is the trailing lambda at the
        // existing call sites and a new parameter after it would silently re-bind them.
        session: ((String) -> TerminalSession?)? = null,
        focus: ((String) -> Boolean)? = null,
        rename: ((String, String) -> Boolean)? = null,
        stop: ((String) -> Boolean)? = null,
    ) {
        sessions.clear()
        sessions.addAll(next)
        if (stop != null) stopper = stop
        if (write != null) writer = write
        if (read != null) reader = read
        if (create != null) creator = create
        if (session != null) liveSession = session
        if (focus != null) focuser = focus
        if (rename != null) renamer = rename
    }

    /**
     * C1: open a visible terminal. Null when no pane can do it (the pane is closed, or the Ubuntu
     * session is not installed yet), which the caller must report as "not done" rather than guess.
     */
    @Synchronized
    fun create(name: String? = null): String? {
        val c = creator ?: return null
        return try { c(name) } catch (_: Exception) { null }
    }

    /** True when a pane is attached and could open a terminal right now. */
    @Synchronized
    fun canCreate(): Boolean = creator != null

    @Synchronized
    fun clear() {
        sessions.clear()
        stopper = null
        creator = null
        liveSession = null
        focuser = null
        renamer = null
    }

    @Synchronized
    fun list(): List<Session> = sessions.toList()

    /** Type into a live terminal, exactly as a keystroke would. False when no pane can do it. */
    @Synchronized
    fun sendText(id: String, text: String): Boolean {
        val w = writer ?: return false
        if (find(id) == null) return false
        return try { w(id, text) } catch (_: Exception) { false }
    }

    /** What the terminal currently shows. Null when the pane cannot read it. */
    @Synchronized
    fun output(id: String): String? {
        val r = reader ?: return null
        if (find(id) == null) return null
        return try { r(id) } catch (_: Exception) { null }
    }

    @Synchronized
    fun find(id: String): Session? = sessions.firstOrNull { it.id == id }

    /** T1: the live terminal behind a row, or null when the pane cannot hand it over. */
    @Synchronized
    fun session(id: String): TerminalSession? {
        val g = liveSession ?: return null
        if (find(id) == null) return null
        return try { g(id) } catch (_: Exception) { null }
    }

    /** T2: bring a tab to the front. False when no pane can do it or the id is unknown. */
    @Synchronized
    fun focus(id: String): Boolean {
        if (find(id) == null) return false
        val f = focuser ?: return false
        return try { f(id) } catch (_: Exception) { false }
    }

    /** T2: rename a tab. False when no pane can do it or the id is unknown. */
    @Synchronized
    fun rename(id: String, name: String): Boolean {
        if (find(id) == null) return false
        if (name.isBlank()) return false
        val r = renamer ?: return false
        return try { r(id, name) } catch (_: Exception) { false }
    }

    /**
     * Stop a session the app itself started. Returns false when the id is unknown (nothing is
     * killed on a guess) or when the pane has no stopper wired (headless test / no pane open).
     */
    @Synchronized
    fun stop(id: String): Boolean {
        val known = sessions.firstOrNull { it.id == id } ?: return false
        if (!known.running) return true   // already stopped: idempotent, not an error
        val action = stopper ?: return false
        return try { action(id) } catch (_: Exception) { false }
    }
}
