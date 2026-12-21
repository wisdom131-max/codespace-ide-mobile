package com.codespace.ide.chat.panel

import java.io.File

/**
 * 2026-12-15 (owner): "the recently selected providers I did reset somehow on its own i want that
 * fixed so they will be persistent across all sessions". Every ChatSession started from the
 * PanelSelection defaults (gemini / ai_GEMINI), so a new or continued session silently went back to
 * Gemini even when the owner had chosen another provider and model. The choice is now written to disk
 * whenever it changes and read back when a session is built, so it survives a new session, a
 * continuation and a restart.
 */
internal object SelectionStore {

    private const val SEP = "\u001f"

    fun file(dir: File): File = File(dir, "panel-selection.txt")

    fun encode(sel: PanelSelection): String =
        listOf(
            sel.providerId, sel.keySlot, sel.modelId, sel.baseUrl,
            // 2026-12-21: appended, so a file written by an older build still decodes.
            sel.imageModelId, sel.audioModelId,
        ).joinToString(SEP)

    fun decode(raw: String): PanelSelection? {
        val p = raw.trim().split(SEP)
        if (p.size < 4) return null
        val provider = p[0].trim()
        val slot = p[1].trim()
        val model = p[2].trim()
        val base = p[3].trim()
        // A half-written file must never produce a selection that cannot send.
        if (provider.isEmpty() || slot.isEmpty() || model.isEmpty() || base.isEmpty()) return null
        val picture = p.getOrNull(4)?.trim().orEmpty()
        val audio = p.getOrNull(5)?.trim().orEmpty()
        return PanelSelection(
            providerId = provider, keySlot = slot, modelId = model, baseUrl = base,
            imageModelId = picture, audioModelId = audio,
        )
    }

    /** The saved choice, or the defaults when nothing valid was ever written. */
    fun load(dir: File): PanelSelection {
        val f = file(dir)
        if (!f.isFile) return PanelSelection()
        val raw = runCatching { f.readText() }.getOrNull() ?: return PanelSelection()
        return decode(raw) ?: PanelSelection()
    }

    fun save(dir: File, sel: PanelSelection): Boolean = runCatching {
        dir.mkdirs()
        file(dir).writeText(encode(sel))
        true
    }.getOrDefault(false)
}
