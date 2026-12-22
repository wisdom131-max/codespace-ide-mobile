package com.codespace.ide.agent.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 2026-12-22 (owner): "online" was the phone engine's cloud voices, not the provider's own speech
 * model, and he ordered the rest implemented fully.
 *
 * This is the online half, built the way the picture tool is: the chat layer registers the live
 * provider, key and the audio model he set, and one POST to {base}/audio/speech returns the audio.
 * OpenAI's own shape is the reference (`response_format: "mp3"`), so any OpenAI-compatible endpoint
 * works, and a provider that is not shaped that way is refused with the reason rather than a guess.
 *
 * Nothing here holds a key: the values live in memory for the length of a turn, the same way
 * ImageGenBridge does it.
 */
object SpeechBridge {

    sealed class Result {
        class Ok(val bytes: ByteArray, val ext: String) : Result()
        class Failed(val reason: String) : Result()
    }

    @Volatile private var baseUrl: String = ""
    @Volatile private var apiKey: String = ""
    @Volatile private var model: String = ""

    /** Test seam: (url, key, body) -> status to response bytes. Null uses the real connection. */
    @Volatile var transport: (suspend (String, String, String) -> Pair<Int, ByteArray>)? = null

    fun configure(baseUrl: String, apiKey: String, model: String) {
        this.baseUrl = baseUrl
        this.apiKey = apiKey
        this.model = model
    }

    fun clear() {
        baseUrl = ""; apiKey = ""; model = ""
    }

    fun isReady(): Boolean = baseUrl.isNotBlank() && model.isNotBlank()

    /** The model the owner set for speech, or a refusal that names the slot to fill. */
    fun refusal(): String? = when {
        baseUrl.isBlank() -> "No provider is selected for this conversation, so there is no speech endpoint to call."
        model.isBlank() ->
            "No audio model is set. Open the model picker and put a speech model in the " +
                "\"Audio model (speech)\" field, then try again."
        else -> null
    }

    /**
     * The speech path for a chat base URL. Pure so the rule is testable: a chat URL ends in
     * /chat/completions, a bare version root ends in /v1, and anything that is not an
     * OpenAI-shaped API (Anthropic's Messages API, Gemini's generateContent) has no such path.
     */
    fun speechUrl(chatBaseUrl: String): String? {
        val raw = chatBaseUrl.trim().trimEnd('/')
        if (raw.isEmpty()) return null
        val lower = raw.lowercase()
        if (lower.contains("anthropic.com") || lower.contains("generativelanguage.googleapis.com")) return null
        if (lower.contains("/audio/speech")) return raw
        if (lower.endsWith("/chat/completions")) return raw.removeSuffix("/chat/completions") + "/audio/speech"
        if (lower.endsWith("/completions")) return raw.removeSuffix("/completions") + "/audio/speech"
        return raw + "/audio/speech"
    }

    fun body(text: String, model: String, voice: String = "alloy"): String =
        JSONObject()
            .put("model", model)
            .put("input", text.take(4000))
            .put("voice", voice)
            .put("response_format", "mp3")
            .toString()

    suspend fun speak(text: String, voice: String = "alloy"): Result = withContext(Dispatchers.IO) {
        refusal()?.let { return@withContext Result.Failed(it) }
        val url = speechUrl(baseUrl)
            ?: return@withContext Result.Failed(
                "This provider's address has no speech path (it is not an OpenAI-style API): " + baseUrl,
            )
        val payload = body(text, model, voice)
        val call = transport
        val (status, bytes) = try {
            if (call != null) call(url, apiKey, payload) else post(url, apiKey, payload)
        } catch (t: Throwable) {
            return@withContext Result.Failed("The speech request failed: " + (t.message ?: t.javaClass.simpleName))
        }
        if (status == 401 || status == 403) {
            return@withContext Result.Failed("The provider rejected the key for speech (HTTP " + status + ").")
        }
        if (status !in 200..299) {
            val said = String(bytes).trim().take(300)
            return@withContext Result.Failed("The provider answered HTTP " + status + (if (said.isNotBlank()) ": " + said else ""))
        }
        if (bytes.isEmpty()) return@withContext Result.Failed("The provider answered HTTP " + status + " with no audio.")
        Result.Ok(bytes, "mp3")
    }

    private fun post(url: String, key: String, payload: String): Pair<Int, ByteArray> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer " + key)
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray()) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            return status to (stream?.use { it.readBytes() } ?: ByteArray(0))
        } finally {
            conn.disconnect()
        }
    }

    /** Plays audio bytes through the platform player; the caller owns the temporary file. */
    fun tempFile(context: Context, ext: String): File =
        File(context.cacheDir, "speech-" + System.currentTimeMillis() + "." + ext)
}
