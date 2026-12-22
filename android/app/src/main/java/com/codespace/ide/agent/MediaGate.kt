package com.codespace.ide.agent

/**
 * 2026-12-23 (owner): "I tried creating an image and only skip showed at the gate I want the gate
 * removed, both for audio too if it exists."
 *
 * Image and audio work never asks. Two reasons, and the second is the one that decided it:
 *   - the approval card exists to stop something that leaves the device or destroys work, and a
 *     generated picture or spoken sentence does neither;
 *   - the card in the report had no Allow button on screen, so what the owner actually got was a
 *     refusal he never chose. A gate whose only visible answer is "no" is not consent.
 *
 * The rule is name-based and pure so it can be asserted on the JVM: a media NOUN (image, video,
 * audio, speech, voice, music, transcript...) together with a media VERB (generate, create, draw,
 * render, speak, synthesise, transcribe, convert, ocr, frames, load, view, play, edit). A name with
 * a media noun and a destructive verb ("delete_image") is NOT media work and still asks.
 *
 * Deliberate divergence from the P8.D rule that every mcp_* tool asks: an MCP image or speech tool
 * is exempt too, because the owner ordered it and the action is the same one his own tools perform.
 */
internal object MediaGate {

    private val NOUNS = listOf(
        "image", "img", "picture", "photo", "video", "audio", "speech", "voice",
        "tts", "music", "sound", "transcri", "midi",
    )

    private val VERBS = listOf(
        "generate", "create", "draw", "render", "make", "speak", "say", "synthes",
        "transcri", "convert", "ocr", "frames", "load", "view", "play", "edit",
        "resize", "crop", "thumbnail", "extract_audio",
    )

    /** Tools of ours that are media work whatever else their name says. */
    private val BUILT_IN = setOf(
        "generate_image", "view_image", "image_convert", "image_ocr", "video_frames",
        "speak", "transcribe_audio", "record_audio", "say",
    )

    fun isMedia(toolName: String): Boolean {
        val raw = toolName.trim().lowercase()
        if (raw in BUILT_IN) return true
        val name = if (raw.startsWith("mcp_")) raw.removePrefix("mcp_") else raw
        if (NOUNS.none { name.contains(it) }) return false
        return VERBS.any { name.contains(it) }
    }
}
