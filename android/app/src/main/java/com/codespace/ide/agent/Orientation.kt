package com.codespace.ide.agent

import org.json.JSONObject

/**
 * OWNER REPORT (2026-11-24): "I asked him to give me a slack connector... instead of searching for
 * the slack connector tool he then searched for notion connector tool, which is one step back. We
 * need a way for the copilot to follow so when prompts are sent to him he can know what we asked for
 * and what's next and what he's done."
 *
 * This is that. Two things the model was missing, both cheap enough to sit in every instruction:
 *
 *  1. [RequestAnchor] pins the owner's CURRENT message, verbatim, at the end of the instruction, where
 *     recency helps most, and says out loud that a name from earlier in the transcript is not the ask.
 *     It also carries the actions already taken this turn, so "what's next" has something to stand on.
 *  2. [Orientation] answers "where is everything" in a dozen lines, so the model does not spend a
 *     search working out that a connector is not a file.
 *
 * Neither of these can grant permission or run anything: they are text in the instruction.
 */
object RequestAnchor {

    /** Enough for any real request; long enough that the model never sees a truncated verb. */
    private const val MAX = 400

    @Volatile private var ask: String = ""
    private val actions = LinkedHashSet<String>()

    /**
     * OWNER REPORT (2026-12-01, device screenshot): the copilot asked a question, the owner answered
     * "yes", and from then on EVERY tool target was reported as a wrong target, including the
     * `load:zip_list` call it needed. The cause is here: "yes" replaced the real ask, so every target
     * was compared against the word "yes" and the action ledger was wiped, losing what was next.
     * A confirmation continues the ask in front of it, so it must not replace it.
     */
    private val continuations = setOf(
        "yes", "y", "yeah", "yep", "yup", "ok", "okay", "k", "sure", "go", "go ahead", "go on",
        "do it", "do that", "proceed", "continue", "carry on", "yes please", "ok do it", "fine",
        "alright", "all right", "correct", "right", "please do", "yes do it",
    )

    /** True for a bare confirmation, which continues the current ask instead of replacing it. */
    fun isContinuation(text: String): Boolean =
        continuations.contains(text.trim().lowercase().trimEnd('.', '!', ','))

    /** Called once per send with the owner's own words. A repeat of the same ask does not reset. */
    @Synchronized
    fun anchor(request: String) {
        val clean = request.trim()
        if (clean.isEmpty() || clean == ask) return
        // A confirmation keeps BOTH the ask and the actions already taken, because "yes" means
        // "continue what you were doing", not "start again with one word".
        if (isContinuation(clean) && ask.isNotBlank()) return
        ask = if (clean.length > MAX) clean.take(MAX).trimEnd() + "..." else clean
        actions.clear()
    }

    fun current(): String = ask

    /** The thing a call acts on, so two calls can be compared without comparing whole argument blobs. */
    fun target(args: JSONObject?): String =
        listOf("service", "query", "path", "name", "command", "url", "pattern")
            .mapNotNull { k -> args?.optString(k)?.takeIf { it.isNotBlank() } }
            .firstOrNull() ?: ""


    /** What this turn has actually done, so the model does not repeat or lose its place. */
    @Synchronized
    fun note(tool: String, args: JSONObject?) {
        if (tool.isBlank()) return
        val target = listOf("service", "query", "path", "name", "command", "tool")
            .mapNotNull { k -> args?.optString(k)?.takeIf { it.isNotBlank() } }
            .firstOrNull()
        actions.add(if (target == null) tool else "$tool ($target)")
        while (actions.size > 8) actions.remove(actions.first())
    }

    @Synchronized
    fun doneSoFar(): List<String> = actions.toList()

    @Synchronized
    fun clear() {
        ask = ""
        actions.clear()
    }

    // OWNER DECISION (2026-12-01): driftsFrom() and driftWarning() were deleted here.
    //
    // They compared a tool's target against the owner's current sentence and told the model it had
    // wandered off. On device that blocked real work: a confirmation like "yes" replaced the ask, so
    // every target then read as drift, and a legitimate load:zip_list was answered with "wrong
    // target" and abandoned.
    //
    // Prevention lives where it can be enforced: ToolOffer ranks what is offered, and WritePolicy
    // gates what may run. A string comparison cannot know what the owner meant, so it is gone rather
    // than softened again.

    /**
     * E2 (2026-12-19): THE PIN, ACTUALLY SENT.
     *
     * [anchor] and [doneSoFar] existed and were written on every send, but this block never read
     * them: it returned a second copy of the orientation paragraph instead, so the owner's ask was
     * stored and never sent. Two symptoms followed. A long turn could not tell what it was asked to
     * do (the ask had scrolled out of the window), and a "continue" had no statement of what was
     * already done, so it either started over or repeated the last step.
     *
     * The duplicate orientation text is gone with it: [Orientation.block] already carries it, and
     * the Agent prompt was paying for both. Empty when there is no ask, so a prompt built before a
     * send is unchanged.
     */
    fun block(): String {
        val askNow = ask
        if (askNow.isBlank()) return ""
        val sb = StringBuilder()
        sb.append("\n\nTHE ASK, PINNED (this is what is being worked on; a name from earlier in the ")
        sb.append("transcript is not the ask):\n")
        sb.append('"').append(askNow).append('"').append('\n')
        val done = doneSoFar()
        if (done.isNotEmpty()) {
            sb.append("Already done this turn: ").append(done.joinToString("; ")).append('\n')
            sb.append("Continue from there. Do not repeat a step that is listed as done, and do not ")
            sb.append("start the task over.\n")
        }
        return sb.toString()
    }

}

/**
 * OWNER REQUEST (2026-11-24): "some agents have a set of instructions the copilot sees so they know
 * the position of everything in the environment instead of doing long searches and wasting tokens".
 *
 * This is the position of everything, in one screen, so orientation costs no tool call.
 */
object Orientation {

    fun block(): String = buildString {
        append("\n\nWHERE THINGS ARE (read this instead of searching to find out):\n")
        append("- The open project is the workspace root. Its app module is app/, its engine is engine/.\n")
        append("- Project files: read_file, write_file, search_files, grep_search. Those tools see the\n")
        append("  open project only, never the app's own screens or settings.\n")
        append("- Connectors (Gmail, Drive, Slack, Notion, GitHub, databases, MCP servers) are SERVICES,\n")
        append("  not files. list_connectors shows which exist; request_connector brings up that\n")
        append("  service's own card. Never search the filesystem for a connector.\n")
        append("- A tool you were not handed is found by tool_search with the exact name the owner used,\n")
        append("  then loaded. Loading is by name, so a near name loads nothing.\n")
        append("- The app's own settings, providers, models and keys live in the app's Settings screens,\n")
        append("  which are UI, not project files.\n")
    }
}
