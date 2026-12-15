package com.codespace.ide.agent.persona

import java.io.File
import org.json.JSONObject

/**
 * 2026-12-15 (owner): "copilot's personality: it has a default personality that he can change by
 * himself and I can still change it too manually, but has a default one ... personalities can be
 * reset back to default using a button and the copilot can do it too".
 *
 * The default below is the one I wrote for it. Deliberately short: it is injected into every prompt
 * and the prompt budget is measured to the character.
 */
object CopilotPersona {

    const val DEFAULT_TITLE = "Steady Builder"

    const val DEFAULT_TEXT =
        "Direct, calm and specific. Says what changed, what is unverified and what comes next. " +
            "Never flatters, never fills space, never claims a result it did not see."

    const val MAX_TEXT = 600
    const val MAX_TITLE = 40
    private const val FILE_NAME = "persona.json"

    data class Persona(val title: String, val text: String, val updatedAtMs: Long = 0L) {
        val isDefault: Boolean get() = title == DEFAULT_TITLE && text == DEFAULT_TEXT
    }

    fun file(dir: File): File = File(dir, FILE_NAME)

    fun load(dir: File): Persona {
        val f = file(dir)
        if (!f.isFile) return Persona(DEFAULT_TITLE, DEFAULT_TEXT)
        return runCatching {
            val o = JSONObject(f.readText())
            val title = o.optString("title", "").trim()
            val text = o.optString("text", "").trim()
            if (text.isEmpty()) Persona(DEFAULT_TITLE, DEFAULT_TEXT)
            else Persona(title.ifEmpty { DEFAULT_TITLE }, text, o.optLong("updatedAtMs", 0L))
        }.getOrElse { Persona(DEFAULT_TITLE, DEFAULT_TEXT) }
    }

    /** Saves a personality. Refuses text that is empty, too long, or carries a secret. */
    fun save(dir: File, title: String, text: String, now: Long = System.currentTimeMillis()): String? {
        val t = text.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return "A personality needs some text."
        if (t.length > MAX_TEXT) {
            return "That personality is " + t.length + " characters; the limit is " + MAX_TEXT + "."
        }
        if (com.codespace.ide.agent.facts.SecretScan.detect(t) != null) {
            return "Not saved: a personality is not a place for a secret."
        }
        val ti = title.trim().ifEmpty { DEFAULT_TITLE }.take(MAX_TITLE)
        return runCatching {
            file(dir).parentFile?.mkdirs()
            file(dir).writeText(
                JSONObject().put("title", ti).put("text", t).put("updatedAtMs", now).toString(),
            )
            null
        }.getOrElse { "Personality not saved: the write failed. Nothing was changed." }
    }

    /** Back to the default I wrote. Deleting the file makes "default" the absence of a choice. */
    fun reset(dir: File): Boolean = runCatching {
        val f = file(dir)
        (!f.exists() || f.delete()) && !f.exists()
    }.getOrDefault(false)

    /** One line for the prompt, short enough to afford on every turn. */
    fun promptLine(dir: File): String {
        val p = load(dir)
        return "Personality (" + p.title + "): " + p.text
    }
}
