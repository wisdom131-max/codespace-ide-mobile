package com.codespace.ide.agent

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 2026-12-21 (owner): the live half of image generation. The rules live in [ImageGeneration]; this
 * object only carries the provider the panel is using RIGHT NOW and performs the call.
 *
 * Same registration pattern as MCP sampling (McpSampling.complete): the chat session sets the
 * address, key and model at each send, because an endpoint edit or a provider switch must not be
 * served by a stale copy. Nothing here is written to disk and the key is never logged.
 *
 * Stated divergence from Codex: its imagegen extension is a long-running extension with its own
 * storage policy (image_generation_storage) and a 120-second yield in code-mode. Our call is a
 * plain request inside the turn, saved into the workspace, with the same honest refusal when the
 * provider has no picture path.
 */
object ImageGenBridge {

    data class Request(
        val prompt: String,
        val model: String,
        val size: String = "1024x1024",
        val n: Int = 1,
    )

    sealed class Result {
        class Ok(val bytes: ByteArray, val ext: String, val revised: String?) : Result()
        class Failed(val reason: String) : Result()
    }

    @Volatile private var baseUrl: String = ""
    @Volatile private var apiKey: String = ""
    @Volatile private var defaultModel: String = ""
    @Volatile private var providerName: String = ""

    /** The picture model the owner set in the picker, which is NOT the chat model. */
    @Volatile private var ownerPicture: String = ""

    /** Test seam: (url, key, body) -> status to response text. Null uses the real connection. */
    @Volatile var transport: (suspend (String, String, String) -> Pair<Int, String>)? = null

    fun configure(
        providerId: String,
        baseUrl: String,
        apiKey: String,
        model: String,
        pictureModel: String = "",
    ) {
        this.providerName = providerId
        this.baseUrl = baseUrl
        this.apiKey = apiKey
        this.defaultModel = model
        this.ownerPicture = pictureModel
    }

    fun clear() {
        baseUrl = ""
        apiKey = ""
        defaultModel = ""
        ownerPicture = ""
        providerName = ""
    }

    fun isReady(): Boolean = baseUrl.isNotBlank()

    /**
     * 2026-12-22: one rule for which model draws, shared with the tool so the choice and the
     * refusal cannot disagree (engine ModelRoleRouting): the model the call named, then the
     * picture slot the owner pinned, then the chat model only when it can draw.
     */
    fun modelFor(explicit: String?, ownerPictureModel: String): String =
        com.codespace.ide.engine.ModelRoleRouting
            .resolve(
                com.codespace.ide.engine.ModelKind.IMAGE,
                explicit,
                ownerPictureModel,
                defaultModel,
            )
            .model

    /** The picture model the owner pinned for this provider, blank when none is set. */
    fun ownerPictureModel(): String = ownerPicture

    /** The conversation's own chat model, for the "it can do this itself" case. */
    fun chatModel(): String = defaultModel

    suspend fun generate(req: Request): Result = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) {
            return@withContext Result.Failed(
                "No provider is configured for this conversation, so there is nothing to send the " +
                    "picture request to."
            )
        }
        val cf = ImageGeneration.isCloudflareRun(baseUrl)
        // The picture model decides the run path on Cloudflare; posting to the chat model's path is
        // what produced "No route for that URI" with a picture model already selected.
        val url = if (cf) ImageGeneration.cloudflareRunUrl(baseUrl, req.model)
                  else ImageGeneration.imagesUrl(baseUrl)
            ?: return@withContext Result.Failed(
                "The current provider's address is not an OpenAI-style endpoint, so it has no " +
                    "picture path (" + baseUrl + "). Pick a provider that serves images, or set a " +
                    "picture model on this one."
            )
        val body = if (cf) ImageGeneration.cloudflareBody(req.prompt)
                   else ImageGeneration.requestBody(req.prompt, req.model, req.size, req.n)
        val (status, text) = try {
            transport?.invoke(url, apiKey, body) ?: post(url, apiKey, body)
        } catch (e: Exception) {
            return@withContext Result.Failed("Could not reach the provider for picture generation: " +
                (e.message ?: e.javaClass.simpleName))
        }
        if (status !in 200..299) return@withContext Result.Failed(ImageGeneration.failureText(status, text))
        val imgs = ImageGeneration.parse(text)
        if (imgs.isEmpty()) {
            // A Cloudflare run path answers with the PNG itself, not JSON.
            val raw = decodeBase64(text)
            if (cf && raw != null && raw.size > 8) return@withContext Result.Ok(raw, "png", null)
            return@withContext Result.Failed(ImageGeneration.failureText(status, text))
        }
        val first = imgs.first()
        first.b64?.let { b64 ->
            val raw = decodeBase64(b64)
                ?: return@withContext Result.Failed("The provider returned image data that could not be read.")
            return@withContext Result.Ok(raw, ImageGeneration.extensionOf(b64), first.revisedPrompt)
        }
        first.url?.let { link ->
            val raw = download(link)
                ?: return@withContext Result.Failed("The provider returned a picture link that could not be downloaded.")
            return@withContext Result.Ok(raw, ImageGeneration.extensionOf(link), first.revisedPrompt)
        }
        Result.Failed("The provider answered but returned no image.")
    }

    private fun decodeBase64(s: String): ByteArray? = try {
        val clean = s.substringAfter("base64,", s).trim()
        Base64.decode(clean, Base64.DEFAULT)
    } catch (_: Exception) {
        null
    }

    private fun post(url: String, key: String, body: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer " + key)
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun download(link: String): ByteArray? = try {
        val conn = (URL(link).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 60_000
        }
        try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                input.copyTo(out)
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    } catch (_: Exception) {
        null
    }
}
