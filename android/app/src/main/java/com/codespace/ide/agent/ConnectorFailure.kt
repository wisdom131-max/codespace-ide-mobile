package com.codespace.ide.agent

/**
 * 2026-12-15 (owner): "mine doesn't work at all, he always gets stuck while trying". The cause was
 * not the transport: `useConnector` answered a failure with one sentence, "Connector call failed:
 * <message>", so a cold start, an expired sign-in, a rate limit and an unconnected service all
 * looked identical to the model. Its only move was to call again, which is how a turn ends up
 * rate-limited and stuck.
 *
 * Hermes normalises every connector failure to `{code, message}` per entry
 * (`tools/connectors/dispatch.py`) and OpenClaw refuses a credential whose kind does not match the
 * provider's declared auth mode (`src/agents/auth-profiles/ambient-auth.ts`). This is the same idea,
 * sized for one tool: a code, whether a retry can help, and the next step that actually works.
 */
internal object ConnectorFailure {

    enum class Code {
        /** The service is not connected, or the stored credential was rejected. */
        NOT_CONNECTED,

        /** The credential is fine but the provider refused this call (scope, permission, plan). */
        FORBIDDEN,

        /** Too many calls. Waiting is the fix; retrying now makes it worse. */
        RATE_LIMIT,

        /** The backend did not answer: cold start, timeout or a 502/503/504. */
        UNREACHABLE,

        /** The provider rejected the request itself: bad path, bad body, unknown endpoint. */
        BAD_REQUEST,

        /** The provider failed on its side with a 5xx that is not a gateway one. */
        PROVIDER_ERROR,

        /** No code to go on. */
        UNKNOWN,
    }

    /** The HTTP code inside a client message, or null when there is none. */
    fun httpCode(message: String?): Int? =
        Regex("HTTP\\s+(\\d{3})").find(message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()

    fun classify(message: String?, ioFailure: Boolean = false): Code {
        if (ioFailure) return Code.UNREACHABLE
        val lower = message.orEmpty().lowercase()
        val code = httpCode(message)
        return when {
            code == 401 -> Code.NOT_CONNECTED
            code == 403 -> Code.FORBIDDEN
            code == 429 -> Code.RATE_LIMIT
            code == 502 || code == 503 || code == 504 -> Code.UNREACHABLE
            code == 400 || code == 404 || code == 422 ->
                if (lower.contains("not connected") || lower.contains("connect") && lower.contains("first")) {
                    Code.NOT_CONNECTED
                } else {
                    Code.BAD_REQUEST
                }
            code != null && code >= 500 -> Code.PROVIDER_ERROR
            lower.contains("not connected") || lower.contains("no credential") -> Code.NOT_CONNECTED
            lower.contains("did not answer") || lower.contains("timeout") ||
                lower.contains("timed out") || lower.contains("unable to resolve host") ||
                lower.contains("failed to connect") -> Code.UNREACHABLE
            else -> Code.UNKNOWN
        }
    }

    /** Whether calling the same thing again can succeed without the user doing something first. */
    fun retryable(code: Code): Boolean = code == Code.UNREACHABLE

    /** What the model should do next, in words it can act on. */
    fun next(code: Code): String = when (code) {
        Code.NOT_CONNECTED ->
            "It is not connected, or the stored credential was rejected. Call request_connector for " +
                "this service and wait for the owner to finish the sign-in; do not retry the call."
        Code.FORBIDDEN ->
            "The credential does not allow this call. Say what scope or permission is missing and " +
                "ask the owner; do not retry."
        Code.RATE_LIMIT ->
            "Too many calls. Wait before trying again and say so; retrying immediately makes it worse."
        Code.UNREACHABLE ->
            "The service did not answer, which is usually a cold start. One retry is reasonable; if " +
                "it fails again, say the backend is not responding rather than repeating the call."
        Code.BAD_REQUEST ->
            "The request itself was wrong: the path, the method or the body. Fix it from the error " +
                "text before calling again."
        Code.PROVIDER_ERROR ->
            "The provider failed on its side. Report that, with the code, instead of retrying."
        Code.UNKNOWN ->
            "The cause is not in the message. Say what was attempted and what came back instead of " +
                "calling again."
    }

    /** The sentence the tool returns, carrying the code so the model can decide. */
    fun report(service: String, message: String?, ioFailure: Boolean = false): String {
        val code = classify(message, ioFailure)
        val detail = message?.trim()?.takeIf { it.isNotEmpty() } ?: "no detail"
        return "Connector call failed on $service [$code]: $detail\n" +
            "Retryable now: ${if (retryable(code)) "yes, once" else "no"}. " + next(code)
    }
}
