package com.codespace.ide.agent

/**
 * 2026-12-14 (owner): "do both". Consent that cannot tell a read from a write is not consent,
 * and a card that says only "use_connector" makes the owner approve a blank. This is the rule
 * both halves depend on, kept pure so it is asserted without Android or a network.
 *
 * A connector call is a read only when its method says so. Anything unknown, missing or
 * unparseable is treated as a write, because guessing wrong in that direction is the safe one.
 */
internal object ConnectorConsent {

    private val READ_METHODS = setOf("GET", "HEAD", "OPTIONS")

    /** True only for a method that cannot change anything on the provider's server. */
    fun isReadOnly(method: String?): Boolean =
        method?.trim()?.uppercase() in READ_METHODS

    /** 2026-12-17 (owner): which connector a call is for. The session grant is scoped to it. */
    fun service(argumentsJson: String?): String? = arg(argumentsJson, "service")

    private fun arg(argumentsJson: String?, key: String): String? =
        Regex("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            .find(argumentsJson ?: "")
            ?.groupValues?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /**
     * "gmail GET /messages" - what the card shows and what the model is told it is asking for.
     * A missing service or endpoint degrades to what is known rather than inventing a blank.
     */
    fun describe(argumentsJson: String?): String {
        val service = arg(argumentsJson, "service") ?: "connector"
        val method = arg(argumentsJson, "method")?.uppercase() ?: "CALL"
        val endpoint = arg(argumentsJson, "endpoint") ?: ""
        return (service + " " + method + " " + endpoint).trim()
    }

    /** The sentence the approval card leads with, so the verb is never hidden. */
    fun intent(argumentsJson: String?): String {
        val method = arg(argumentsJson, "method")
        return if (isReadOnly(method)) "Read from" else "Change through"
    }
}
