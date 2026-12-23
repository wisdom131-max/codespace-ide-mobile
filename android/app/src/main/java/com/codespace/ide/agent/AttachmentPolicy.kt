package com.codespace.ide.agent

/**
 * 2026-12-23 (owner): "For the file type I don't want any gate at all, the old builder built that
 * gate when I was still using a free model of Gemini and that's only what they supported."
 *
 * So there is no type refusal left. A file is routed by what the SELECTED model can actually take:
 *
 *   TEXT      - a text kind (any text subtype, json, xml, yaml, or sniffed text): sent as a
 *               quoted text block.
 *   BINARY    - an image or PDF the selected model says it accepts: sent as a binary part.
 *   REFERENCE - anything else, INCLUDING an image or PDF the selected model cannot take: the bytes
 *               are written to disk and the model is told the path, the type and the size, so it can
 *               read, convert or unpack it with its own tools (run_command, image_ocr,
 *               image_convert, video_frames) and install whatever a conversion needs.
 *
 * 2026-12-23 later (owner): "I don't want any limitations so close the gaps." The size cap is no
 * longer a refusal either. A file bigger than one request can carry is handed over as a path, which
 * is the same route a binary already takes, so nothing is turned away for its size. The one guard
 * left is the credential-file refusal, and it is not a cap on what he can attach: it stops a private
 * key from being sent to a third-party provider.
 */
internal object AttachmentPolicy {

    enum class Route { TEXT, BINARY, REFERENCE, CREDENTIAL }

    fun isTextKind(mime: String, hasText: Boolean): Boolean =
        hasText || mime.startsWith("text/") ||
            mime == "application/json" || mime == "application/xml" ||
            mime == "application/yaml" || mime == "application/x-yaml"

    /**
     * [takesImages] and [takesPdf] are the capability estimate for the SELECTED model, or null when
     * it is not known. Unknown means "let the provider answer": the file goes as a binary part, and
     * a provider that refuses it is one failure the copilot can see and route around, rather than a
     * gate that stops the owner before anything was tried.
     */
    fun route(
        mime: String,
        sizeBytes: Long,
        maxBytes: Long,
        hasText: Boolean,
        credential: Boolean,
        takesImages: Boolean?,
        takesPdf: Boolean?,
    ): Route = when {
        credential -> Route.CREDENTIAL
        // Too large for one request: same answer as a binary, hand over the path. A cap that
        // refuses is a limit of ours, and he ordered limits gone.
        sizeBytes > maxBytes -> Route.REFERENCE
        isTextKind(mime, hasText) -> Route.TEXT
        mime.startsWith("image/") -> if (takesImages == false) Route.REFERENCE else Route.BINARY
        mime == "application/pdf" -> if (takesPdf == false) Route.REFERENCE else Route.BINARY
        else -> Route.REFERENCE
    }

    /** Why a file travels as a path instead of a payload, in the model's words. */
    fun referenceReason(mime: String, sizeBytes: Long, maxBytes: Long, modelId: String, takesImages: Boolean?, takesPdf: Boolean?): String = when {
        sizeBytes > maxBytes -> "It is larger than one request can carry, so it was saved for you to " +
            "read in pieces with your own tools."
        mime.startsWith("image/") && takesImages == false ->
            modelId + " (capability estimate) does not take images directly, so it was saved for " +
                "you to read or convert."
        mime == "application/pdf" && takesPdf == false ->
            modelId + " (capability estimate) does not take PDF directly, so it was saved for you " +
                "to read or convert."
        else -> "No provider takes this kind directly, so it was saved for you to read or unpack."
    }

    /** What the model reads when a file arrives as a path instead of as a payload. */
    fun referenceText(name: String, mime: String, sizeBytes: Long, path: String, why: String): String =
        "Attached file: " + name + " (" + mime.ifBlank { "unknown type" } + ", " +
            humanSize(sizeBytes) + ").\n" +
            "It is on disk at: " + path + "\n" +
            why + "\n" +
            "Read it with your own tools: run_command to inspect or unpack it (tar -tzf, gunzip -c, " +
            "unzip -l, python3), image_ocr or image_convert for pictures, video_frames for video. " +
            "If the tool or package you need is missing, install it in the Ubuntu session and " +
            "continue; do not ask the owner to convert the file by hand unless nothing works."

    fun humanSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> (bytes / (1024L * 1024L)).toString() + " MB"
        bytes >= 1024L -> (bytes / 1024L).toString() + " KB"
        else -> bytes.toString() + " bytes"
    }
}
