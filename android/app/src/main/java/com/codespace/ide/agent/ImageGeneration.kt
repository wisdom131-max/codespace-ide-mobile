package com.codespace.ide.agent

import org.json.JSONObject

/**
 * 2026-12-21 (owner): image generation, the second of the two gaps against the competitors.
 *
 * Read from their source first, as ordered:
 * - Codex ships ext/image-generation (namespace `image_gen`, tool `imagegen`) and posts to
 *   `{base}/images/generations` and `{base}/images/edits`, expecting `{image_url, output_hint}`
 *   back; its prompt file imagegen_description.md tells the model to call it without asking, to
 *   use `transparent_background` only when the request wants one, and never to print base64.
 * - Antigravity has a first-class `generateImage` trajectory step with args `Prompt` and
 *   `ModelName` and a `media[]` result, rendered inline.
 *
 * This file is the pure half: where the request goes, what it says, and how the answer is read.
 * No Android types and no network, so every rule below is testable on a plain JVM.
 */
object ImageGeneration {

    /** One image the endpoint returned. Exactly one of [b64] and [url] is set. */
    data class Img(val b64: String?, val url: String?, val revisedPrompt: String?)

    /**
     * The picture endpoint for a chat base URL.
     *
     * Three real shapes, all seen in this app's own providers:
     * - `https://api.openai.com/v1/chat/completions` -> `.../v1/images/generations`
     * - a bare versioned base `https://host/v1` -> `https://host/v1/images/generations`
     * - an address that is already an images path -> unchanged
     * Null when the address is empty or is not an http(s) URL, because there is nothing honest to
     * post to and a guess would send the owner's key somewhere unexpected.
     */
    fun imagesUrl(chatBaseUrl: String): String? {
        val raw = chatBaseUrl.trim()
        if (raw.isEmpty()) return null
        val lower = raw.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val noSlash = raw.trimEnd('/')
        // Cloudflare Workers AI runs a model at the run path itself; there is no /images segment.
        if (noSlash.contains("/ai/run/")) return noSlash
        if (noSlash.contains("/images/generations") || noSlash.contains("/images/edits")) return noSlash
        if (noSlash.endsWith("/chat/completions")) {
            return noSlash.removeSuffix("/chat/completions") + "/images/generations"
        }
        if (noSlash.endsWith("/completions")) {
            return noSlash.removeSuffix("/completions") + "/images/generations"
        }
        if (noSlash.endsWith("/messages")) {
            // Anthropic's Messages API has no image endpoint at this address.
            return null
        }
        return noSlash + "/images/generations"
    }

    fun isCloudflareRun(baseUrl: String): Boolean = baseUrl.contains("/ai/run/")

    /**
     * 2026-12-27 (owner: "I had picked an image model too and the chat model to do the talking, just
     * check"). On Cloudflare the chat address IS the model's run path, so reusing it for a picture
     * posts the image request to the TEXT model and Cloudflare answers 400 "No route for that URI".
     * The picture model the owner picked was resolved correctly and then ignored, because only the
     * base address was used.
     *
     * The run path is `{base}/ai/run/{model}`, so the model decides the address. When the resolved
     * model is the one already in the base, the base is returned unchanged, which keeps every
     * working setup exactly as it was.
     */
    fun cloudflareRunUrl(baseUrl: String, model: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        val at = trimmed.indexOf("/ai/run/")
        if (at < 0) return trimmed
        val head = trimmed.substring(0, at + "/ai/run".length)
        val current = trimmed.substring(at + "/ai/run/".length)
        if (model.isBlank() || model == current) return trimmed
        // A model id may itself carry a slash (organisations do), so it is appended whole.
        return head + "/" + model.trim().trimStart('/')
    }

    /**
     * Codex's request body, minus the fields a provider may refuse. `n` is capped at 4 because a
     * phone cannot usefully show more and some endpoints reject larger values.
     */
    fun requestBody(prompt: String, model: String, size: String, n: Int): String {
        val o = JSONObject()
        o.put("prompt", prompt)
        if (model.isNotBlank()) o.put("model", model)
        if (size.isNotBlank()) o.put("size", size)
        o.put("n", n.coerceIn(1, 4))
        // Ask for the bytes rather than a link: a link can expire before the owner looks at it,
        // and the file has to be saved locally anyway.
        o.put("response_format", "b64_json")
        return o.toString()
    }

    /** Cloudflare Workers AI takes a flat prompt and answers with the image bytes. */
    fun cloudflareBody(prompt: String): String = JSONObject().put("prompt", prompt).toString()

    /** Reads both answer shapes: OpenAI `data[]`, and Cloudflare's `result.image` base64. */
    fun parse(body: String): List<Img> {
        val out = ArrayList<Img>()
        try {
            val root = JSONObject(body)
            root.optJSONArray("data")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val b64 = o.optString("b64_json").takeIf { it.isNotBlank() }
                    val url = o.optString("url").takeIf { it.isNotBlank() }
                    if (b64 != null || url != null) {
                        out.add(Img(b64, url, o.optString("revised_prompt").takeIf { it.isNotBlank() }))
                    }
                }
            }
            if (out.isEmpty()) {
                // Cloudflare Workers AI nests it: {"result":{"image":"<base64>"}}.
                val flat = root.optString("image").takeIf { it.isNotBlank() }
                val nested = root.optJSONObject("result")?.optString("image")?.takeIf { it.isNotBlank() }
                val b64 = flat ?: nested
                if (b64 != null) out.add(Img(b64, null, null))
            }
        } catch (_: Exception) {
            // Not JSON. The caller reports the body verbatim instead of pretending it was empty.
        }
        return out
    }

    /**
     * A safe file name for a generated image: the prompt's first few words, no separators, no
     * leading dot, and never longer than a phone filesystem likes.
     */
    fun fileName(prompt: String, index: Int, ext: String): String {
        val words = prompt.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(6)
            .joinToString("-")
        val stem = words.ifEmpty { "image" }.take(48).trimEnd('-')
        val suffix = if (index <= 0) "" else "-" + (index + 1)
        return stem + suffix + "." + ext.trimStart('.').lowercase().ifEmpty { "png" }
    }

    /** Extension from a data URL or a link's path; png when the answer does not say. */
    fun extensionOf(urlOrDataUrl: String?): String {
        val s = urlOrDataUrl?.lowercase() ?: return "png"
        return when {
            s.startsWith("data:image/jpeg") || s.contains(".jpg") || s.contains(".jpeg") -> "jpg"
            s.startsWith("data:image/webp") || s.contains(".webp") -> "webp"
            s.startsWith("data:image/gif") || s.contains(".gif") -> "gif"
            else -> "png"
        }
    }

    /** What to tell the owner when the endpoint answered with prose instead of a picture. */
    fun failureText(status: Int, body: String): String {
        val head = body.trim().replace(Regex("\\s+"), " ").take(240)
        return when {
            status == 401 || status == 403 ->
                "The provider rejected the key for picture generation (" + status + ")."
            status == 404 ->
                "The provider has no picture endpoint at this address (404). Its model list may be " +
                    "chat-only, or the address needs a different path."
            status == 429 -> "The provider is rate-limiting picture generation (429)."
            status >= 500 -> "The provider failed on its side (" + status + ")."
            head.isEmpty() -> "The provider answered " + status + " with an empty body."
            else -> "The provider answered " + status + ": " + head
        }
    }
}
