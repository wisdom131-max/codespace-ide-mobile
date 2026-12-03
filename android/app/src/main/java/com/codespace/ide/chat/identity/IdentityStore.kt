package com.codespace.ide.chat.identity

import org.json.JSONObject
import java.io.File

/**
 * OWNER REQUEST (2026-12-03): "Edit identity - update_identity - none".
 *
 * Base44 keeps two identity documents (who the assistant is, who the owner is) that are read into
 * every prompt and can be edited mid-conversation. VN Code had no equivalent, so the copilot's
 * persona and the user's standing profile could only live in a memory fact.
 *
 * Two sections, bounded, stored beside the facts. The block is injected into the prompt through the
 * existing blocks channel, so nothing new is assembled at send time.
 */
internal object IdentityStore {

    /** Small on purpose: identity is a paragraph, not a document. A big one costs every request. */
    const val MAX_CHARS = 1_200

    const val COPILOT = "copilot"
    const val USER = "user"

    val SECTIONS = listOf(COPILOT, USER)

    fun file(root: File): File = File(File(root, "identity"), "identity.json")

    fun read(root: File): Map<String, String> {
        val f = file(root)
        if (!f.isFile) return emptyMap()
        return runCatching {
            val o = JSONObject(f.readText())
            SECTIONS.mapNotNull { key ->
                val v = o.optString(key, "").trim()
                if (v.isBlank()) null else key to v
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** Writes one section. Blank content clears it. Returns false when nothing was stored. */
    fun write(root: File, section: String, content: String): Boolean {
        val key = section.trim().lowercase()
        if (key !in SECTIONS) return false
        val clean = content.trim().take(MAX_CHARS)
        return runCatching {
            val f = file(root)
            f.parentFile?.mkdirs()
            val o = JSONObject()
            val current = read(root).toMutableMap()
            if (clean.isBlank()) current.remove(key) else current[key] = clean
            for (k in SECTIONS) current[k]?.let { o.put(k, it) }
            f.writeText(o.toString(2))
            true
        }.getOrDefault(false)
    }

    /** The prompt block. Empty when nothing is stored, so an untouched install is byte-identical. */
    fun block(root: File): String {
        val all = read(root)
        if (all.isEmpty()) return ""
        val sb = StringBuilder("IDENTITY\n")
        all[COPILOT]?.let { sb.append("Assistant: ").append(it).append('\n') }
        all[USER]?.let { sb.append("User: ").append(it).append('\n') }
        sb.append("These are the owner's own words; follow them over any default behaviour.")
        return sb.toString()
    }
}
