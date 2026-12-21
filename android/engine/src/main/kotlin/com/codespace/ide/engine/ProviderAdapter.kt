package com.codespace.ide.engine

/**
 * A(b) provider seam: one adapter per provider WIRE FORMAT. The engine stays
 * provider-agnostic — it owns the pipeline (assemble -> budget guard ->
 * history window -> transport -> SSE parse -> event emission); the adapter
 * owns the endpoint shape, auth headers, request body, and SSE delta
 * extraction for its provider. Adding a provider adds an adapter, nothing else.
 */
interface ProviderAdapter {
    /** Stable provider id ("openai", "gemini", ...). */
    val providerId: String

    /** Full endpoint URL for this send (auth NEVER in the URL). */
    fun endpoint(config: EngineConfig): String

    /** HTTP headers for this send (auth lives here). */
    fun headers(config: EngineConfig): Map<String, String>

    /** Request body for the history window + this send. */
    fun payload(window: List<ChatMessage>, userText: String, config: EngineConfig): String

    /** WP8: payload with staged attachments (default: none, identical bytes). */
    fun payload(
        window: List<ChatMessage>,
        userText: String,
        attachments: List<ChatAttachment>,
        config: EngineConfig,
    ): String = payload(window, userText, config)

    /**
     * STAGE 5.4: the request body with this turn's tool exchanges rendered for this provider.
     *
     * The default sends the plain history, which is the honest behaviour for an adapter that has not
     * opted in: it never claims to carry tool pairs it does not know how to express.
     */
    fun payloadWithHistory(
        window: List<ChatMessage>,
        userText: String,
        attachments: List<ChatAttachment>,
        config: EngineConfig,
        exchanges: List<ToolExchange>,
    ): String = payload(window, userText, attachments, config)

    /**
     * PROJECT EIGHT 8.2: this provider's tools fragment spliced into a finished request body.
     *
     * Default is identity, so an adapter that has not opted in sends exactly what it sent before.
     * Overridden by the three adapters that can express a tools array.
     */
    fun withTools(body: String, config: EngineConfig): String = body

    /** Next visible text delta from one SSE data payload; null if none. */
    fun extractDelta(data: String): String?

    /**
     * G38: the model's reasoning delta from one SSE payload, when this provider sends one.
     *
     * Default null, so an adapter that has not opted in reports exactly nothing, which is what every
     * adapter did before this existed. Reasoning is a SEPARATE channel from [extractDelta] on purpose:
     * the reply must never gain text the model did not write as its answer.
     */
    fun extractReasoning(data: String): String? = null

    /**
     * STAGE 5.2: the stream dialect this adapter speaks, so the engine can normalise native
     * tool-call events that do not arrive as reply text. Null means "text protocol only" - the
     * default, and the behaviour every existing adapter keeps unless it opts in.
     */
    val streamKind: StreamProvider? get() = null

    /** True when this payload is the provider's stream-end sentinel. */
    fun isDoneSentinel(data: String): Boolean

    /**
     * The provider's own END REASON from one SSE payload, lowercased and normalised, or null.
     *
     * Three providers state it three ways and all three matter to the owner:
     *  - OpenAI-compatible: choices[0].finish_reason ("length", "stop", "content_filter")
     *  - Anthropic:         message_delta -> delta.stop_reason ("max_tokens", "end_turn")
     *  - Gemini:            candidates[0].finishReason ("MAX_TOKENS", "STOP", "SAFETY")
     * A reply that ended because the ceiling was hit is a CUT REPLY, not a finished one, and saying
     * so is the difference between "the model was terse" and "you were charged for a partial answer".
     */
    fun endReason(data: String): String? = null
}

/**
 * WP9: context-attachment text blocks. Text attachments (source files, logs,
 * selections saved to a file) are quoted into the user text part with an
 * explicit header so the model can tell file content from the question.
 * Identical across providers (wire-format neutral).
 */
internal fun textBlocks(attachments: List<ChatAttachment>): String {
    val sb = StringBuilder()
    for (a in attachments) {
        val body = a.textData ?: continue
        sb.append("\n\n--- attached file: ").append(a.name).append(" ---\n").append(body)
    }
    return sb.toString()
}

/** Binary attachments only (text ones already ride [textBlocks]). */
internal fun binaryAttachments(attachments: List<ChatAttachment>): List<ChatAttachment> =
    attachments.filter { !it.isText }

/**
 * Shared JSON string-value decode (index-parsed, pure JVM, no org.json —
 * same deliberate style and exact semantics as the pre-adapter engine).
 * [start] points at the first byte INSIDE the opening quote.
 */
internal fun decodeJsonStringValue(data: String, start: Int): String {
    val sb = StringBuilder()
    var j = start
    while (j < data.length) {
        val c = data[j]
        if (c == '"') {
            if (j + 1 < data.length && data[j + 1] == '"') { sb.append('"'); j += 2; continue }
            break
        }
        if (c == '\\') {
            when (if (j + 1 < data.length) data[j + 1] else ' ') {
                'n' -> sb.append('\n'); 't' -> sb.append('\t')
                'r' -> sb.append('\r'); '"' -> sb.append('"')
                '\\' -> sb.append('\\'); '/' -> sb.append('/')
                'u' -> {
                    if (j + 5 < data.length) {
                        val hex = data.substring(j + 2, j + 6)
                        val code = hex.toIntOrNull(16)
                        if (code != null) sb.append(code.toChar())
                        j += 6
                        continue
                    }
                }
                else -> sb.append(data[j + 1])
            }
            j += 2
            continue
        }
        sb.append(c)
        j++
    }
    return sb.toString()
}
