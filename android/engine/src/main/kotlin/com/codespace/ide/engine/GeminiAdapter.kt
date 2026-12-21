package com.codespace.ide.engine

/**
 * A(b) commit 2: Google Gemini native wire format (Generative Language API).
 * POST {base}/v1beta/models/{model}:streamGenerateContent?alt=sse; auth via the
 * x-goog-api-key header (key never in the URL); contents[] with user/model
 * roles; generationConfig carries a BOUNDED thinkingConfig.thinkingBudget
 * (default 1024 — the -1 "dynamic" value is never sent).
 * SSE chunks: candidates[0].content.parts[]; parts with "thought":true are
 * thinking summaries, NOT visible content. No [DONE] sentinel: the server
 * closes the stream (the engine's DONE-less completion path covers it).
 */
class GeminiAdapter : ProviderAdapter {

    /**
     * PROJECT EIGHT 8.2: Gemini nests declarations under tools[].functionDeclarations and calls the
     * schema `parameters` (an OpenAPI subset). One object, one array, same JSON Schema text.
     */
    override fun withTools(body: String, config: EngineConfig): String {
        if (config.toolDeclarations.isEmpty()) return body
        val sb = StringBuilder(",\"tools\":[{\"functionDeclarations\":[")
        config.toolDeclarations.forEachIndexed { i, t ->
            if (i > 0) sb.append(',')
            sb.append("{\"name\":\"")
                .append(escapeJson(t.name))
                .append("\",\"description\":\"")
                .append(escapeJson(t.description))
                .append("\",\"parameters\":")
                .append(t.schema)
                .append("}")
        }
        sb.append("]}]")
        return spliceTools(body, sb.toString())
    }

    override val providerId = "gemini"
    override val streamKind = StreamProvider.GEMINI

    override fun endpoint(config: EngineConfig): String =
        EndpointUrls.geminiStream(config.baseUrl, config.modelId)

    override fun headers(config: EngineConfig): Map<String, String> =
        mapOf(
            "Accept" to "application/json, text/event-stream",
            "x-goog-api-key" to config.apiKey,
        )

    override fun payload(window: List<ChatMessage>, userText: String, config: EngineConfig): String {
        val contents = StringBuilder()
        for (m in window) {
            if (contents.isNotEmpty()) contents.append(',')
            contents.append("{\"role\":\"").append(roleJson(m.role)).append("\",\"parts\":[{\"text\":\"")
                .append(escapeJson(m.text)).append("\"}]}")
        }
        return "{" + systemField(config) + "\"contents\":[" + contents + "],\"generationConfig\":" + generationConfigJson(config) + "}"
    }

    /**
     * WP8: final user turn carries the text part plus inline_data parts for
     * every staged attachment (REST accepts snake_case inline_data; images and
     * PDF both ride the SAME field per docs verified 2026-10-28).
     */
    override fun payload(
        window: List<ChatMessage>,
        userText: String,
        attachments: List<ChatAttachment>,
        config: EngineConfig,
    ): String {
        if (attachments.isEmpty()) return payload(window, userText, config)
        val contents = StringBuilder()
        for (m in window) {
            if (contents.isNotEmpty()) contents.append(',')
            contents.append("{\"role\":\"").append(roleJson(m.role)).append("\",\"parts\":[{\"text\":\"")
                .append(escapeJson(m.text)).append("\"}]}")
        }
        val parts = StringBuilder()
        val combined = userText + textBlocks(attachments)
        if (combined.isNotEmpty()) parts.append("{\"text\":\"").append(escapeJson(combined)).append("\"}")
        for (a in binaryAttachments(attachments)) {
            if (!attachmentSupported(a.mimeType)) {
                throw IllegalArgumentException(
                    "Attachment '" + a.name + "' (" + a.mimeType + ") is not supported by the Gemini wire format (images and PDF only)")
            }
            if (parts.isNotEmpty()) parts.append(',')
            parts.append("{\"inline_data\":{\"mime_type\":\"").append(a.mimeType)
                .append("\",\"data\":\"").append(a.base64Data).append("\"}}")
        }
        if (contents.isNotEmpty()) contents.append(',')
        contents.append("{\"role\":\"user\",\"parts\":[").append(parts).append("]}")
        return "{" + systemField(config) + "\"contents\":[" + contents + "],\"generationConfig\":" + generationConfigJson(config) + "}"
    }

    internal fun attachmentSupported(mimeType: String): Boolean =
        mimeType.startsWith("image/") || mimeType == "application/pdf"

    /** One reasoning control, bounded: 0 = off is allowed; -1 (dynamic) never sent. */
    /**
     * thinkingConfig is sent ONLY when thinking is actually on. Gemini rejects out-of-range budgets
     * per model (a 0 disables thinking on models that allow it, but several models cannot disable
     * thinking at all, and a 0 on those is a 400), so "off" must mean the field is ABSENT rather
     * than zero. The reference client omits the block the same way (endpoint-lab.html:470-475).
     * Source read 2026-11-09: https://ai.google.dev/gemini-api/docs/thinking — the per-model
     * thinkingBudget ranges and thinkingLevel (3.x) table is UNVERIFIED here and must be read
     * before any per-model rule is coded.
     */
    internal fun generationConfigJson(config: EngineConfig): String {
        val head = "{\"maxOutputTokens\":" + config.maxResponseTokens
        // 0 is the app's "thinking off". A NEGATIVE value means "unknown", which the existing
        // contract maps to the bounded default 1024, so it still travels.
        if (config.reasoningBudget == 0) return head + "}"
        return head + ",\"thinkingConfig\":{\"thinkingBudget\":" + thinkingBudget(config) + "}}"
    }

    internal fun thinkingBudget(config: EngineConfig): Int =
        if (config.reasoningBudget < 0) 1024 else config.reasoningBudget

    /** "finishReason":"MAX_TOKENS" arrives on the candidate, not the part. */
    override fun endReason(data: String): String? {
        val key = "\"finishReason\":\""
        val i = data.indexOf(key)
        if (i < 0) return null
        val rest = data.substring(i + key.length)
        val end = rest.indexOf('"')
        if (end <= 0) return null
        return rest.substring(0, end).lowercase()
    }

    override fun extractDelta(data: String): String? {
        if (data.length < 2 || data[0] != '{') return null
        if (!data.contains("\"parts\"")) return null
        val key = "\"text\":\""
        val sb = StringBuilder()
        var i = 0
        while (true) {
            val t = data.indexOf(key, i)
            if (t < 0) break
            val partStart = data.lastIndexOf('{', t)
            val partEnd = data.indexOf('}', t)
            val thought = partStart >= 0 && partEnd > t &&
                data.substring(partStart, partEnd).contains("\"thought\":true")
            if (!thought) sb.append(decodeJsonStringValue(data, t + key.length))
            i = t + key.length
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    /**
     * G38: the parts the line above skips. Gemini marks a thinking part with "thought":true, and the
     * text was being parsed only to be discarded; it is returned here instead, on its own channel.
     */
    override fun extractReasoning(data: String): String? {
        if (data.length < 2 || data[0] != '{') return null
        if (!data.contains("\"thought\":true")) return null
        val key = "\"text\":\""
        val sb = StringBuilder()
        var i = 0
        while (true) {
            val t = data.indexOf(key, i)
            if (t < 0) break
            val partStart = data.lastIndexOf('{', t)
            val partEnd = data.indexOf('}', t)
            val thought = partStart >= 0 && partEnd > t &&
                data.substring(partStart, partEnd).contains("\"thought\":true")
            if (thought) sb.append(decodeJsonStringValue(data, t + key.length))
            i = t + key.length
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    override fun isDoneSentinel(data: String): Boolean = false

    internal fun roleJson(role: ChatRole): String =
        if (role == ChatRole.USER) "user" else "model"

    /** Gemini's own system slot, emitted only when a mode set one. */
    internal fun systemField(config: EngineConfig): String =
        if (config.systemInstruction.isBlank() && config.volatileSystemTail.isBlank()) ""
        else "\"systemInstruction\":{\"parts\":[{\"text\":\"" + escapeJson(
            if (config.volatileSystemTail.isBlank()) config.systemInstruction
            else config.systemInstruction + "\n\n" + config.volatileSystemTail
        ) + "\"}]},"

    internal fun escapeJson(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(' ') else sb.append(c)
            }
        }
        return sb.toString()
    }

    /** STAGE 5.4: the same body, with this turn's tool call/result pairs spliced in. */
    override fun payloadWithHistory(
        window: List<ChatMessage>,
        userText: String,
        attachments: List<ChatAttachment>,
        config: EngineConfig,
        exchanges: List<ToolExchange>,
    ): String {
        val base = payload(window, userText, attachments, config)
        val rendered = ConversationContinuity.render(StreamProvider.GEMINI, exchanges)
        if (rendered !is RenderedHistory.Ok) return base
        return ConversationContinuity.splice(base, "contents", rendered.json)
    }
}
