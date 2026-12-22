package com.codespace.ide.chat.panel

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * WP6/WP7: rebuilt-chat settings, persisted in plain SharedPreferences
 * ("chat_settings" - NOTHING here is a credential; keys stay in the
 * EncryptedSharedPreferences store). Lazy init - nothing runs at Application
 * start (owner rule). Holds:
 *  - failover opt-in (WP6; automatic key switching is OFF by default)
 *  - last applied provider/model selection (WP7)
 *  - per provider:model context-window overrides feeding ModelCatalog (WP7)
 * resetAll() clears every chat_settings row (the "reset chat settings" row).
 */

/** Pure: selection <-> JSON (JVM-testable, no Context). */
fun encodeSelection(sel: PanelSelection): String = JSONObject()
    .put("providerId", sel.providerId)
    .put("keySlot", sel.keySlot)
    .put("modelId", sel.modelId)
    .put("baseUrl", sel.baseUrl)
    .toString()

/** Pure: null on unreadable/incomplete JSON - caller falls back to defaults. */
/**
 * 2026-12-17 (owner): the custom-endpoint display order he sets by numbering rows and tapping the
 * check glyph. Pure so a JVM test can pin the round trip; a corrupt value must never scramble the
 * list, so [decodeOrder] yields an empty order and the store's own order is used instead.
 */
fun encodeOrder(ids: List<String>): String = JSONArray(ids).toString()

fun decodeOrder(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        val a = JSONArray(json)
        (0 until a.length()).mapNotNull { i ->
            a.optString(i, "").takeIf { it.isNotEmpty() }
        }
    } catch (_: Throwable) {
        emptyList()
    }
}

fun decodeSelection(json: String): PanelSelection? {
    return try {
        val o = JSONObject(json)
        val pid = o.optString("providerId")
        if (pid.isBlank()) null
        else PanelSelection(
            providerId = pid,
            keySlot = o.optString("keySlot"),
            modelId = o.optString("modelId"),
            baseUrl = o.optString("baseUrl").ifBlank { PanelSelection().baseUrl },
            // 2026-12-22: optional, so a settings file written before the roles existed reads back
            // with them empty instead of failing.
            imageModelId = o.optString("imageModelId"),
            audioModelId = o.optString("audioModelId"),
        )
    } catch (_: Exception) {
        null
    }
}

/** Pure: override map key - providerId + lowercase model id (matching is case-insensitive). */
fun overrideKey(providerId: String, modelId: String): String = providerId + ":" + modelId.lowercase()

/** Pure: overrides <-> JSON array of {k, ctx} rows. */
fun encodeOverrides(map: Map<String, Int>): String {
    val arr = JSONArray()
    for ((k, v) in map) arr.put(JSONObject().put("k", k).put("ctx", v))
    return arr.toString()
}

/** Pure: unreadable JSON -> empty map (all bundled capabilities stand). */
fun decodeOverrides(json: String): Map<String, Int> {
    val out = HashMap<String, Int>()
    return try {
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val k = o.optString("k")
            val ctx = o.optInt("ctx", -1)
            if (k.isNotBlank() && ctx > 0) out[k] = ctx
        }
        out
    } catch (_: Exception) {
        emptyMap()
    }
}

object ChatSettingsPrefs {
    private const val PREFS = "chat_settings"
    private const val KEY_FAILOVER = "failover_opt_in"
    private const val KEY_READ_ALOUD = "read_replies_aloud"
    private const val KEY_SELECTION = "last_selection"
    private const val KEY_OVERRIDES = "context_overrides"
    private const val KEY_ENDPOINT_ORDER = "custom_endpoint_order"
    private const val KEY_EMBEDDING_HIDDEN = "embedding_status_hidden"

    /**
     * M3 "Show View by Default": whether the chat panel is open when a project is opened.
     * A preference about the NEXT open, not a live visibility switch - the header's own
     * toggle still controls the current window.
     */
    private const val KEY_SHOW_BY_DEFAULT = "show_chat_by_default"

    /**
     * F1 (2026-12-20): how much of the transcript rides along on a send - COMPACT, BALANCED or FULL.
     * Stored as the mode NAME so the engine's own parser reads it, and defaulted to BALANCED so a
     * device that never touched the setting behaves exactly as before.
     */
    private const val KEY_HISTORY_MODE = "history_mode"

    /** M5: "current_session" | "all_sessions". Read at every memory access, not cached. */
    private const val KEY_MEMORY_SCOPE = "memory_scope"

    /** PROJECT EIGHT 8.1: per-provider reasoning effort, appended with the provider id. */
    private const val KEY_EFFORT_PREFIX = "reasoning_effort_"

    @Volatile private var prefs: SharedPreferences? = null

    fun ensure(ctx: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                }
            }
        }
    }

    fun failoverOptIn(): Boolean = prefs?.getBoolean(KEY_FAILOVER, false) ?: false

    /** F1: the history window, read on every send so a change takes effect on the next message. */
    fun historyMode(): String = prefs?.getString(KEY_HISTORY_MODE, "BALANCED") ?: "BALANCED"

    fun setHistoryMode(mode: String) {
        prefs?.edit()?.putString(KEY_HISTORY_MODE, mode)?.apply()
    }

    fun memoryScopeId(): String =
        prefs?.getString(KEY_MEMORY_SCOPE, com.codespace.ide.agent.MemoryScope.DEFAULT.id)
            ?: com.codespace.ide.agent.MemoryScope.DEFAULT.id

    fun setMemoryScopeId(id: String) {
        prefs?.edit()?.putString(KEY_MEMORY_SCOPE, id)?.apply()
    }

    fun showChatByDefault(): Boolean = prefs?.getBoolean(KEY_SHOW_BY_DEFAULT, false) ?: false

    /** P7.D: read each finished reply aloud. Off by default; a device without a speech engine says so. */
    fun readAloud(): Boolean = prefs?.getBoolean(KEY_READ_ALOUD, false) ?: false

    fun setReadAloud(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_READ_ALOUD, enabled)?.apply()
    }

    fun setShowChatByDefault(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SHOW_BY_DEFAULT, enabled)?.apply()
    }

    /**
     * DEVICE REPORT T6 (2026-11-23): the owner asked to see what the EMBEDDING model is doing, and
     * asked that the row can be hidden. Hidden is remembered, because a row that comes back on every
     * launch is not a choice the owner made - it is a row they keep dismissing.
     */
    fun embeddingStatusHidden(): Boolean = prefs?.getBoolean(KEY_EMBEDDING_HIDDEN, false) ?: false

    fun setEmbeddingStatusHidden(hidden: Boolean) {
        prefs?.edit()?.putBoolean(KEY_EMBEDDING_HIDDEN, hidden)?.apply()
    }

    fun setFailoverOptIn(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FAILOVER, enabled)?.apply()
    }

    /**
     * PROJECT EIGHT 8.1: the reasoning effort the user picked, per provider.
     *
     * Until this existed there was nowhere to store the choice, so the effort menu in the model
     * picker could not change anything: `ModelPickerData.effortFor` derived a display label from a
     * hardcoded 1024 and no setter was ever called. Stored per provider because "high" for a
     * Gemini model says nothing about what the user wants from a local Ollama model.
     *
     * Returns null when nothing has been chosen, which callers must treat as "use the provider's
     * default" rather than "off" — see ReasoningBudget.defaultFor.
     */
    fun reasoningEffort(providerId: String): String? =
        prefs?.getString(KEY_EFFORT_PREFIX + providerId.lowercase(), null)

    fun setReasoningEffort(providerId: String, effort: String?) {
        val key = KEY_EFFORT_PREFIX + providerId.lowercase()
        // Explicit editor variable rather than a scope function: `apply { }` and Editor.apply()
        // share a name, and the ambiguous form is a compile trap for no benefit.
        val editor = prefs?.edit() ?: return
        if (effort.isNullOrBlank()) editor.remove(key) else editor.putString(key, effort)
        editor.apply()
    }

    /** WP7: last applied selection, or null (panel falls back to defaults). */
    fun selection(): PanelSelection? =
        prefs?.getString(KEY_SELECTION, null)?.let { decodeSelection(it) }

    fun setSelection(sel: PanelSelection) {
        prefs?.edit()?.putString(KEY_SELECTION, encodeSelection(sel))?.apply()
    }

    /** WP7: user context-window override (tokens) for a provider:model, or null. */
    fun contextOverride(providerId: String, modelId: String): Int? {
        val m = overrides()
        return m[overrideKey(providerId, modelId)]
    }

    fun setContextOverride(providerId: String, modelId: String, tokens: Int?) {
        val m = HashMap(overrides())
        val k = overrideKey(providerId, modelId)
        if (tokens != null && tokens > 0) m[k] = tokens else m.remove(k)
        prefs?.edit()?.putString(KEY_OVERRIDES, encodeOverrides(m))?.apply()
    }

    /** The "reset chat settings" row: failover, selection, overrides. Keys are NOT touched. */
    /** The custom endpoints in the order the owner last committed, or empty for "the store's order". */
    fun endpointOrder(): List<String> = decodeOrder(prefs?.getString(KEY_ENDPOINT_ORDER, null))

    fun setEndpointOrder(ids: List<String>) {
        val editor = prefs?.edit() ?: return
        if (ids.isEmpty()) editor.remove(KEY_ENDPOINT_ORDER)
        else editor.putString(KEY_ENDPOINT_ORDER, encodeOrder(ids))
        editor.apply()
    }

    fun resetAll() {
        prefs?.edit()?.clear()?.apply()
    }

    private fun overrides(): Map<String, Int> =
        prefs?.getString(KEY_OVERRIDES, null)?.let { decodeOverrides(it) } ?: emptyMap()
}
