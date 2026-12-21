package com.codespace.ide.agent

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * G21 (2026-12-21): approval PER CONNECTOR, the way Codex carries it.
 *
 * Verified in source: Codex keeps `AppToolPolicy { enabled, approval }` for every connector app
 * (codex-rs/connectors/src/app_tool_policy.rs), judged per tool and layered over a managed default.
 * This app had one answer for every connector: a read went through the gate and could be allowed,
 * a write was always forced. That is still the default here - REVIEW - so nothing changes for any
 * connector the owner has not touched.
 *
 * The only way to change it is one explicit tap per connector in the connectors sheet, and the
 * setting is read from disk on every gate decision rather than trusted from a stale in-memory copy
 * after a restart, which is the failure mode a cache-only design would have.
 */
internal object ConnectorApproval {

    const val REVIEW = "review"
    const val AUTO = "auto"

    private const val PREFS = "connector_approval"
    private const val KEY_PREFIX = "mode_"

    /** Mirrors what is on disk, so the gate can answer without a Context on the hot path. */
    private val cached = ConcurrentHashMap<String, String>()

    /**
     * A mode this app does not recognise reads as REVIEW, never as AUTO: a hand-edited or corrupted
     * preference must not be able to widen what runs without asking.
     */
    fun normalize(mode: String?): String =
        if (mode?.trim()?.lowercase() == AUTO) AUTO else REVIEW

    fun label(mode: String?): String = when (normalize(mode)) {
        AUTO -> "automatic"
        else -> "ask before it changes anything"
    }

    /** True when a call to this connector must still be put in front of the owner. */
    fun requiresReview(service: String?): Boolean {
        val id = service?.trim()?.lowercase().orEmpty()
        if (id.isEmpty()) return true
        // G22: the managed policy is the first link, exactly as in Codex's chain. A policy that a
        // tap can override is not a policy, so it is not combined with the setting below.
        ManagedPolicy.connectorMode(id)?.let { return normalize(it) == REVIEW }
        return normalize(cached[id]) == REVIEW
    }

    fun modeOf(context: Context, service: String): String {
        val id = service.trim().lowercase()
        ManagedPolicy.connectorMode(id)?.let { return normalize(it) }
        return normalize(prefs(context).getString(KEY_PREFIX + id, REVIEW))
    }

    fun set(context: Context, service: String, mode: String) {
        val id = service.trim().lowercase()
        if (id.isEmpty()) return
        val clean = normalize(mode)
        prefs(context).edit().putString(KEY_PREFIX + id, clean).apply()
        cached[id] = clean
    }

    fun cycle(context: Context, service: String): String {
        val next = if (modeOf(context, service) == AUTO) REVIEW else AUTO
        set(context, service, next)
        return next
    }

    /** Called once at startup so the gate's cache matches the disk. */
    fun load(context: Context) {
        val all = prefs(context).all
        cached.clear()
        for ((key, value) in all) {
            if (!key.startsWith(KEY_PREFIX)) continue
            cached[key.removePrefix(KEY_PREFIX)] = normalize(value as? String)
        }
    }

    /** Test seam: the gate's view of one connector, without an Android Context. */
    internal fun primeForTest(service: String, mode: String?) {
        val id = service.trim().lowercase()
        if (mode == null) cached.remove(id) else cached[id] = normalize(mode)
    }

    internal fun clearForTest() = cached.clear()

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
