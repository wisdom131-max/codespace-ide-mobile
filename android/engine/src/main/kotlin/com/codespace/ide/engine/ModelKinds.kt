package com.codespace.ide.engine

/**
 * 2026-12-21 (owner): "I want my providers selection in the chat panel be able to accept picture
 * generation and audio models because it doesn't as at now."
 *
 * The panel could hold exactly one model id and treated every id as a chat model, so an image or
 * audio id had nowhere to live: the picker listed chat ids, the request carried a chat model, and a
 * provider that serves pictures or speech was unusable even with a valid key.
 *
 * This is the naming rule, kept pure so the picker, the store and the tools all agree on what an id
 * is for. It is a HEURISTIC over the id, not a claim about the endpoint: the app cannot know what a
 * custom base URL serves, and the owner can always put an id in the picture or audio field himself,
 * which wins over this guess.
 */
enum class ModelKind(val label: String) {
    CHAT("chat"),
    IMAGE("pictures"),
    AUDIO("audio"),
}

object ModelKinds {

    /**
     * Id fragments that mean "this is not a chat model". Deliberately narrow: a false positive
     * would hide a chat model from the main list, which is worse than a false negative, because a
     * wrong kind is fixable by putting the id in the right field and a hidden model looks absent.
     */
    private val IMAGE = listOf(
        "dall-e", "dalle", "gpt-image", "imagen", "flux", "stable-diffusion", "sdxl", "sd3",
        "kolors", "recraft", "ideogram", "seedream", "qwen-image", "photon", "image-preview",
        "grok-2-image", "playground-v2",
    )
    private val AUDIO = listOf(
        "whisper", "tts", "audio", "speech", "voice", "transcribe", "eleven", "playai",
        "orpheus", "melotts", "kokoro", "chatterbox",
    )

    private val IMAGE_WORDS = setOf("image", "images", "imagine")
    private val AUDIO_WORDS = setOf("audio", "speech", "voice", "tts", "asr", "transcribe", "whisper")

    fun kindOf(modelId: String): ModelKind {
        val id = modelId.trim().lowercase()
        if (id.isEmpty()) return ModelKind.CHAT
        if (AUDIO.any { id.contains(it) }) return ModelKind.AUDIO
        if (IMAGE.any { id.contains(it) }) return ModelKind.IMAGE
        // 2026-12-22: a bare WORD also counts. "gpt-4o-image" is an image model and matches none of
        // the vendor prefixes, and guessing wrong means a picture request sent to a chat model.
        val tokens = id.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
        if (tokens.any { it in IMAGE_WORDS }) return ModelKind.IMAGE
        if (tokens.any { it in AUDIO_WORDS }) return ModelKind.AUDIO
        return ModelKind.CHAT
    }

    fun modelsOfKind(ids: List<String>, kind: ModelKind): List<String> =
        ids.map { it.trim() }
            .filter { it.isNotEmpty() && kindOf(it) == kind }
            .distinct()

    /** Every kind at once, chat first, so the main list is never pushed below the extras. */
    fun forPicker(ids: List<String>): Map<ModelKind, List<String>> =
        ModelKind.values().associateWith { modelsOfKind(ids, it) }
}
