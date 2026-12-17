package com.codespace.ide.chat.panel

/**
 * The display order of the owner's custom endpoints in the provider picker.
 *
 * 2026-12-17 (owner): "a nice placed toggle ... check boxes all shows up for all the providers ...
 * when you tap on one of the providers the check box marks [1] ... and when you tap the checkmark
 * glyph all their positions resets to match the numbers that showed in the box and the ones that
 * didn't get marked all shows below the marked".
 *
 * So the rule is exactly two lines: the ids the owner numbered come first in the order he numbered
 * them, and every id he did not number keeps the relative order the endpoint store already had.
 *
 * Pure on purpose. The dialog renders and [ChatSettingsPrefs] persists; this decides, so a JVM test
 * can pin both halves without a device. Two defensive rules matter more than the happy path:
 * - an id that was numbered but no longer exists is ignored rather than rendered, so deleting an
 *   endpoint cannot leave a gap or a phantom row;
 * - a duplicate can never appear twice, whatever a stored order claims.
 */
internal object EndpointOrder {

    /**
     * @param ids the endpoints that exist right now, in the store's own order.
     * @param stored the committed order (what the owner numbered), most significant first.
     */
    fun arrange(ids: List<String>, stored: List<String>): List<String> {
        val present = ids.toSet()
        val ranked = stored.filter { it in present }.distinct()
        val rest = ids.filter { it !in ranked }
        return ranked + rest
    }
}
