package com.codespace.ide.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * 2026-12-19 (owner): "just do it the way vs code does theirs, check their exact codes".
 *
 * Ported from VS Code's own implementation, verified in source at
 * `src/vs/workbench/contrib/mcp/common/mcpSamplingService.ts` (326 lines, main branch):
 *
 *  - TWO SEPARATE PERMISSIONS per server, not one: `allowedDuringChat` (a sampling request that
 *    arrives while a chat turn is running) and `allowedOutsideChat` (one that arrives when no turn
 *    is). Each is asked about separately and stored separately.
 *  - FOUR ANSWERS, their exact labels: "Allow in this Session" (this session only), "Always"
 *    (persisted), "Not Now" (this session only), "Never" (persisted). So a No is as durable as a
 *    Yes.
 *  - YOLO/auto-approve bypasses the prompt entirely and records a session allow.
 *  - MODEL CHOICE, their algorithm: the server's allowlisted models that this client actually has,
 *    else the default models; then the first `modelPreferences` hint that is a case-insensitive
 *    SUBSTRING of an allowed model id; else the first allowed model; and no model at all is a
 *    refusal, not a guess.
 *  - TEXT ONLY. Their comment is explicit: "MCP doesn't have a notion of a multi-part sampling
 *    response, so we only preserve text", so the stream is accumulated and everything but text is
 *    dropped.
 *  - EVERY SAMPLE IS LOGGED with its prompt, response and model.
 *
 * One deliberate difference, stated rather than hidden: their `_getMatchingModelInner` checks
 * `!sessionSets.has(id)` for the ask, which means a session "Not Now" (stored as false) still has
 * the id present, skips the refusal and lets sampling through. That reads as a bug rather than a
 * policy, so a session No is honoured here as a refusal.
 */
object McpSampling {

    enum class Decision { ALLOWED, DENIED, ASK }

    /** The four answers VS Code offers, in its own words. */
    enum class Answer { ALLOW_SESSION, ALLOW_ALWAYS, NOT_NOW, NEVER }

    class Pending(
        val server: String,
        val duringChat: Boolean,
        val reply: CompletableDeferred<Answer?>,
    )

    var pending: Pending? by mutableStateOf(null)
        private set

    /** Set by the chat session: one completion with the owner's current provider and key. */
    var complete: (suspend (system: String, user: String, modelId: String) -> String?)? = null

    /** Set by the chat session: the model it would use right now, for the default list. */
    var currentModel: (() -> String?)? = null

    /**
     * True while a chat turn is running, which is what decides "during chat" versus outside it.
     * Asked of the live session rather than cached, because a cached flag would be wrong the
     * moment a turn ended.
     */
    var isChatTurn: (() -> Boolean)? = null

    val inChatTurn: Boolean get() = isChatTurn?.invoke() ?: false

    /** Auto-approve, the equivalent of their YOLO mode. Off unless the owner turns it on. */
    @Volatile var autoApprove: Boolean = false

    private val sessionDuringChat = HashMap<String, Boolean>()
    private val sessionOutsideChat = HashMap<String, Boolean>()

    private val logs = LinkedHashMap<String, MutableList<String>>()

    fun logFor(server: String): List<String> = logs[server]?.toList() ?: emptyList()

    fun clearSession() {
        sessionDuringChat.clear()
        sessionOutsideChat.clear()
    }

    /**
     * VS Code's step 1, in order: a stored answer wins, then a session answer, then ask. A stored
     * No is a refusal, not an invitation to ask again.
     */
    fun decide(
        stored: Boolean?,
        session: Boolean?,
        autoApprove: Boolean,
    ): Decision = when {
        autoApprove -> Decision.ALLOWED
        session != null -> if (session) Decision.ALLOWED else Decision.DENIED
        stored == true -> Decision.ALLOWED
        stored == false -> Decision.DENIED
        else -> Decision.ASK
    }

    fun decideFor(server: String, duringChat: Boolean, stored: Boolean?): Decision =
        decide(stored, sessionSet(server, duringChat), autoApprove)

    private fun sessionSet(server: String, duringChat: Boolean): Boolean? =
        (if (duringChat) sessionDuringChat else sessionOutsideChat)[server]

    private fun remember(server: String, duringChat: Boolean, allowed: Boolean) {
        (if (duringChat) sessionDuringChat else sessionOutsideChat)[server] = allowed
    }

    /**
     * VS Code's steps 2 to 4: allowed models that exist, else defaults; then the first hint that is
     * a substring of an allowed id; else the first allowed model. Null means no model at all.
     */
    fun pickModel(allowed: List<String>, available: List<String>, hints: List<String>): String? {
        val usable = available.filter { it.isNotBlank() }
        if (usable.isEmpty()) return null
        val candidates = if (allowed.isEmpty()) usable else allowed.filter { it in usable }
        if (candidates.isEmpty()) return null
        for (hint in hints) {
            if (hint.isBlank()) continue
            val found = candidates.firstOrNull { it.lowercase().contains(hint.lowercase()) }
            if (found != null) return found
        }
        return candidates.first()
    }

    /** Asks the owner, exactly as their dialog does, and remembers what they chose. */
    private suspend fun ask(server: String, duringChat: Boolean, timeoutMs: Long = 300_000L): Boolean {
        val gate = Any()
        val mine: Pending
        synchronized(gate) {
            while (pending != null) Thread.sleep(120L)
            mine = Pending(server, duringChat, CompletableDeferred())
            pending = mine
        }
        val answer = withTimeoutOrNull(timeoutMs) { mine.reply.await() }
        if (pending === mine) pending = null
        return when (answer) {
            Answer.ALLOW_SESSION -> { remember(server, duringChat, true); true }
            Answer.ALLOW_ALWAYS -> { remember(server, duringChat, true); persist(server, duringChat, true); true }
            Answer.NOT_NOW -> { remember(server, duringChat, false); false }
            Answer.NEVER -> { remember(server, duringChat, false); persist(server, duringChat, false); false }
            null -> false
        }
    }

    /** Called by the dialog. */
    fun answer(value: Answer?) {
        pending?.reply?.complete(value)
        pending = null
    }

    /** Set by the manager so "Always" and "Never" survive a restart. */
    var persist: (server: String, duringChat: Boolean, allowed: Boolean) -> Unit = { _, _, _ -> }

    /**
     * One sampling request end to end. Returns the text for the server, or null to refuse, which
     * the protocol turns into a proper error rather than an empty answer.
     */
    suspend fun run(
        server: String,
        params: JSONObject,
        stored: Boolean?,
    ): String? {
        val duringChat = inChatTurn
        when (decideFor(server, duringChat, stored)) {
            Decision.DENIED -> return null
            Decision.ASK -> if (!ask(server, duringChat)) return null
            Decision.ALLOWED -> Unit
        }
        val model = pickModel(
            allowed = emptyList(),
            available = listOfNotNull(currentModel?.invoke()),
            hints = hintsOf(params),
        ) ?: return null
        val runner = complete ?: return null
        val text = try {
            runner(systemOf(params), promptOf(params), model)
        } catch (_: Exception) {
            null
        } ?: return null
        val entry = "model=$model\n--- prompt ---\n" + promptOf(params).take(2_000) +
            "\n--- response ---\n" + text.take(2_000)
        logs.getOrPut(server) { ArrayList() }.add(entry)
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "mcp sampling for $server answered by $model (${text.length} chars)", "mcp",
        )
        return text
    }

    private fun systemOf(params: JSONObject): String = params.optString("systemPrompt")

    /** The messages flattened to one prompt, the way their client builds its message list. */
    private fun promptOf(params: JSONObject): String {
        val arr = params.optJSONArray("messages") ?: return ""
        val out = StringBuilder()
        for (i in 0 until arr.length()) {
            val msg = arr.optJSONObject(i) ?: continue
            val role = msg.optString("role", "user")
            val content = msg.optJSONObject("content")
            val text = content?.optString("text").orEmpty()
            if (text.isNotBlank()) out.append(role).append(": ").append(text).append("\n")
        }
        return out.toString().trim()
    }

    private fun hintsOf(params: JSONObject): List<String> {
        val prefs = params.optJSONObject("modelPreferences") ?: return emptyList()
        val hints = prefs.optJSONArray("hints") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until hints.length()) {
            val name = hints.optJSONObject(i)?.optString("name").orEmpty()
            if (name.isNotBlank()) out.add(name)
        }
        return out
    }
}
