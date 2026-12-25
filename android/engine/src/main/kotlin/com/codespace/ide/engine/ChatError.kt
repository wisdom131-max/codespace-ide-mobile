package com.codespace.ide.engine

/**
 * Error taxonomy for the rebuilt engine (ports the shipped plain-words
 * verdicts: dedicated 402 out-of-credits branch, 429 Retry-After wait card,
 * honest network classification; the 402/429 wording split shipped as
 * classifyHttpError in the archived chat and is re-established here from
 * scratch as the engine's canonical classifier).
 */
sealed class ChatError(val userVerdict: String, val retryable: Boolean) {

    /**
     * STAGE 5.3b: the evidence behind this verdict — status, provider code/type, Retry-After,
     * sanitized message and which shape it came from.
     *
     * It is written once, by [ErrorTaxonomy], at the moment the provider's answer is read, and only
     * read afterwards. It exists because the verdict alone cannot answer questions the app legitimately
     * has: a 400 may be a context overrun or a malformed request, and "out of quota" is not a
     * temporary rate limit. Null means the classifier had no provider body to read, in which case
     * nothing may be invented from the verdict.
     */
    var facts: ProviderErrorFacts? = null
        private set

    /** Called by the classifier only. Later stages must never rewrite what the provider said. */
    internal fun attachFacts(f: ProviderErrorFacts): ChatError = also { facts = f }


    /**
     * 429: wait card with the provider's Retry-After when present. The earlier copy said
     * "Wait 30" - the raw number, no unit - whenever the header was present.
     */
    class RateLimited(val retryAfterSec: Int?) :
        ChatError(
            if (retryAfterSec != null && retryAfterSec > 0)
                "The AI provider is busy. Try again in $retryAfterSec seconds."
            else
                "The AI provider is busy. Try again in a few seconds.",
            true,
        )

    /** 402: plain out-of-credits verdict — never shared with 429 wording. */
    class OutOfCredits(val providerHint: String) :
        ChatError("AI provider out of credits. $providerHint", false)

    /**
     * 401/403. P0-1 (owner report 2026-11-08: "AI key rejected. Check the key in the settings" on
     * EVERY message, while Settings > Test listed the models fine): the shipped verdict named
     * neither the provider nor the slot, so a provider-side rejection was indistinguishable from
     * the app refusing a key it never sent, and the one sentence covered both.
     *
     * Split, per owner ruling: this class is ONLY for "the request carried a key and the provider
     * answered 401/403". [providerLabel] is the provider or endpoint the request went to,
     * [slotName] the slot that was read (a NAME, never a value), [detail] the provider's own
     * sanitized message. A missing or blank key never reaches here - ChatSession returns
     * [MISSING_KEY_VERDICT] before any request is made.
     */
    class Auth(
        val providerLabel: String = "",
        val slotName: String = "",
        val detail: String = "",
    ) : ChatError(
        buildString {
            if (providerLabel.isNotBlank()) append(providerLabel) else append("The provider")
            append(" rejected the key (HTTP 401)")
            if (detail.isNotBlank()) append(": ").append(detail)
            if (slotName.isNotBlank()) append(" [slot ").append(slotName).append("]")
        },
        false,
    ) {
        companion object {
            /**
             * The local case: no request was sent at all. Deliberately a different sentence from
             * [Auth], because the fix is different (add a key vs fix a key).
             */
            fun missingKeyVerdict(providerLabel: String, slotName: String): String {
                val who = if (providerLabel.isNotBlank()) providerLabel else "this provider"
                val slot = if (slotName.isNotBlank()) " (looked for slot $slotName)" else ""
                return "No key found for $who$slot. Add one in Settings > AI keys."
            }
        }
    }

    /**
     * 404. Two very different causes share this status: the model id is not served by this
     * endpoint, or the endpoint path itself is wrong (a base URL missing /v1 was the
     * classic one). The verdict names the requested PATH so the user can tell which -
     * path only, never the query string, because a key can live there.
     */
    /**
     * The request itself was too big - a 413, or a 400 that says so - split from a generic
     * BadRequest because the fix is completely different: nothing about the key, the model name or
     * the body SHAPE is wrong, the payload is simply larger than the account or the model allows.
     *
     * Six providers say it six ways, and all of them put the numbers in the text:
     *  - Groq / OpenAI TPM:  "Request too large for model `m` in organization `o` on tokens per
     *                         minute (TPM): Limit 6000, Requested 6980"
     *  - OpenAI context:     "This model's maximum context length is 128000 tokens. However, your
     *                         messages resulted in 130000 tokens"
     *  - Anthropic:          "prompt is too long: 210000 tokens > 200000 maximum"
     *  - Gemini:             "The input token count (1048577) exceeds the maximum number of tokens
     *                         allowed (1048576)"
     *  - OpenRouter:         "This endpoint's maximum context length is N tokens"
     *  - Cloudflare / misc:  HTTP 413 without numbers
     * The numbers are lifted out and shown; the provider's own sentence stays as the detail.
     */
    class PromptTooLarge(
        val limit: Int?,
        val requested: Int?,
        val scope: String,
        val providerDetail: String,
    ) : ChatError(
        buildString {
            append("This request is bigger than the ").append(scope).append(" allows.")
            if (limit != null && requested != null) {
                append(" Limit ").append(limit).append(" tokens, request is ").append(requested)
                append(" (about ").append((requested - limit).coerceAtLeast(0)).append(" over).")
            } else if (limit != null) {
                append(" Limit ").append(limit).append(" tokens.")
            }
            append(" Start a new session, or switch to a model with a bigger window.")
        },
        false,
    )

    class ModelNotFound(val modelId: String, val endpointPath: String? = null) :
        ChatError(
            if (endpointPath.isNullOrBlank())
                "Model not found: $modelId. Pick another model."
            else
                "Model not found: $modelId - or that path is wrong. The request went to " +
                    "$endpointPath. Check the model id and the endpoint's base URL.",
            false,
        )

    class BadRequest(val detail: String) :
        ChatError("The request was rejected: $detail", false)

    class Server(val status: Int) :
        ChatError("The AI provider had a server problem ($status). Try again shortly.", true)

    /** Transport/connection failures, incl. mid-stream drops. */
    class Network(val detail: String) :
        ChatError("Could not reach the AI provider: $detail", true)

    /** Cooperative cancellation — surfaced, never treated as a failure. */
    class Cancelled : ChatError("Stopped.", false)

    /** Over-budget payload refusal (BudgetGuard) — honest, no silent trim. */
    class OverBudget(val detail: String) :
        ChatError("Message too large to send. $detail", false)

    /**
     * 2026-12-25 (Codex shape, verified): Codex's `ServerOverloaded` says "Selected model is at
     * capacity. Please try a different model." A 503 or an "overloaded" body is a CAPACITY fact with
     * its own advice, not a generic server fault, and telling them apart is what makes the advice
     * actionable.
     */
    class Capacity(val providerDetail: String = "") : ChatError(
        buildString {
            append("The model is at capacity right now. Try again in a moment, or switch to a ")
            append("different model.")
            if (providerDetail.isNotBlank()) append(" The provider said: ").append(providerDetail)
        },
        true,
    )

    /**
     * Codex splits the spend limits by SCOPE, because the fix differs: `APISpendLimitExceeded`
     * names the key, the project or the organisation. Ours merged all three into one sentence, so
     * the owner could not tell which ceiling he had hit.
     */
    class SpendLimit(val scope: String, val providerDetail: String = "") : ChatError(
        "Your API " + scope + " has reached its spend limit." +
            (if (providerDetail.isNotBlank()) " The provider said: " + providerDetail else ""),
        false,
    ) {
        companion object {
            const val API_KEY = "key"
            const val PROJECT = "project"
            const val ORGANIZATION = "organization"

            /** Which ceiling the provider's own words name, or null when they name none. */
            fun scopeFrom(text: String): String? {
                val t = text.lowercase()
                return when {
                    t.contains("organization") || t.contains("organisation") -> ORGANIZATION
                    t.contains("project") -> PROJECT
                    t.contains("api key") || t.contains("api_key") || t.contains("this key") -> API_KEY
                    else -> null
                }
            }
        }
    }

    /**
     * Codex names the policy that refused: CyberPolicy, BioPolicy, MisalignmentPolicyViolation,
     * ContentPolicyViolation, InferenceHookDenied. Ours said "stopped" without saying by what, so a
     * refusal could not be told apart from a fault.
     */
    class PolicyRefused(val policy: String, val detail: String = "") : ChatError(
        "The provider's " + policy + " policy refused this request" +
            (if (detail.isNotBlank()) ": " + detail else "."),
        false,
    )

    /**
     * Codex's `ResponseIncomplete(reason)`: the provider answered and STOPPED EARLY, with a reason.
     * Terminal on purpose - a retry is a new generation and cannot finish the previous answer.
     */
    class ResponseIncomplete(val reason: String) : ChatError(
        "The provider stopped before finishing the answer (" + reason + "). " +
            "Send again to retry it.",
        false,
    )
}

object ErrorTaxonomy {

    /**
     * Retry-After header lookup by common names (case-insensitive).
     *
     * RFC 7231 allows TWO forms and providers use both: delta-seconds ("30") and an HTTP-date
     * ("Wed, 21 Oct 2026 07:28:00 GMT"). Only the first was understood, so every date-form header
     * silently became "no wait given" and the card asked for a wait it did not name. A date in the
     * past is a zero wait, not a missing one.
     */
    fun retryAfterSec(headers: Map<String, String>, nowMs: Long = System.currentTimeMillis()): Int? {
        for ((k, v) in headers) {
            if (!k.equals("Retry-After", ignoreCase = true)) continue
            val raw = v.trim()
            raw.toIntOrNull()?.let { return if (it < 0) 0 else it }
            val at = parseHttpDate(raw) ?: continue
            val delta = ((at - nowMs) / 1000L).toInt()
            return if (delta < 0) 0 else delta
        }
        return null
    }

    private fun parseHttpDate(value: String): Long? =
        HTTP_DATE_FORMATS.firstNotNullOfOrNull { fmt ->
            try {
                fmt.parse(value)?.time
            } catch (_: java.text.ParseException) {
                null
            }
        }

    private val HTTP_DATE_FORMATS = listOf(
        java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US),
        java.text.SimpleDateFormat("EEEE, dd-MMM-yy HH:mm:ss zzz", java.util.Locale.US),
        java.text.SimpleDateFormat("EEE MMM d HH:mm:ss yyyy", java.util.Locale.US),
    ).onEach { it.isLenient = false }

    /**
     * Classify an HTTP response status (+ headers/body) into the taxonomy.
     * Body is only skimmed for the provider hint on 402 and detail on 400;
     * raw body text never reaches the verdict as-is.
     */
    fun classify(
        status: Int,
        headers: Map<String, String> = emptyMap(),
        body: String = "",
        endpointPath: String? = null,
        providerLabel: String = "",
        keySlotName: String = "",
        providerId: String = "",
        modelId: String = "",
    ): ChatError {
        // The evidence is extracted FIRST, so even the branches that only use the status carry the
        // provider's own code, type and sanitized message into the app.
        val facts = ProviderErrors.extract(providerId, status, body, headers, modelId)
        val verdict = verdictFor(status, headers, body, endpointPath, providerLabel, keySlotName)
        return verdict.attachFacts(facts)
    }

    private fun verdictFor(
        status: Int,
        headers: Map<String, String>,
        body: String,
        endpointPath: String?,
        providerLabel: String,
        keySlotName: String,
    ): ChatError {
        return when {
            status == 429 -> ChatError.RateLimited(retryAfterSec(headers))
            status == 402 -> ChatError.OutOfCredits(providerHint(body))
            // P0-1: name the provider and the slot, and carry the provider's own sanitized words.
            status == 401 || status == 403 -> ChatError.Auth(
                providerLabel = providerLabel,
                slotName = keySlotName,
                detail = authDetail(body),
            )
            status == 404 -> ChatError.ModelNotFound(modelIdHint(body), endpointPath)
            // A limit complaint is not a shape complaint: split it before the generic 400.
            status == 413 -> ChatError.PromptTooLarge(
                limit = tokensAfter(body, LIMIT_MARKERS),
                requested = tokensAfter(body, REQUESTED_MARKERS),
                scope = scopeOf(body),
                providerDetail = brief(redactSecrets(body)),
            )
            status in 400..422 && looksLikeTooLarge(body) -> ChatError.PromptTooLarge(
                limit = tokensAfter(body, LIMIT_MARKERS),
                requested = tokensAfter(body, REQUESTED_MARKERS),
                scope = scopeOf(body),
                providerDetail = brief(redactSecrets(body)),
            )
            status in 400..499 -> ChatError.BadRequest(brief(body))
            else -> ChatError.Server(status)
        }
    }

    /** Network-layer failures (connect/read timeouts, mid-stream EOF). */
    fun network(detail: String): ChatError =
        ChatError.Network(brief(detail)).attachFacts(ProviderErrors.fromThrowable(java.io.IOException(detail)))

    /**
     * The provider's own sentence for a 401/403, sanitized. OpenRouter-shaped bodies carry
     * {"error":{"message":"..."}}; OpenAI and Groq use {"error":{"message":"..."}} too, Anthropic
     * {"error":{"message":"..."}}, so one regex covers them. Anything that looks like a key is
     * redacted before the text can reach a card, a log, or a screenshot.
     */
    /**
     * Only phrases the providers actually use. Deliberately tight: "too large" alone would catch a
     * complaint about one field, and a wrong split here sends the owner to the wrong fix.
     */
    private fun looksLikeTooLarge(body: String): Boolean {
        val b = body.lowercase()
        return b.contains("request too large") ||
            b.contains("context_length_exceeded") ||
            b.contains("maximum context length") ||
            b.contains("prompt is too long") ||
            b.contains("exceeds the maximum number of tokens") ||
            b.contains("too many tokens") ||
            b.contains("context length exceeded") ||
            b.contains("token limit") ||
            (b.contains("tokens per minute") && b.contains("limit"))
    }

    /** "tokens per minute" is a rate budget; anything else here is the model's window. */
    private fun scopeOf(body: String): String {
        val b = body.lowercase()
        return when {
            b.contains("tokens per minute") || b.contains("tpm") -> "account's per-minute token budget"
            b.contains("output") && b.contains("max") -> "model's output limit"
            else -> "model's context window"
        }
    }

    private val LIMIT_MARKERS = listOf(
        Regex("""limit[^0-9]{0,12}([0-9][0-9,]{2,})""", RegexOption.IGNORE_CASE),
        Regex("""maximum (?:context length|number of tokens(?: allowed)?) is ([0-9][0-9,]{2,})""", RegexOption.IGNORE_CASE),
        Regex("""exceeds the maximum number of tokens allowed \(([0-9][0-9,]{2,})\)""", RegexOption.IGNORE_CASE),
        Regex(""">\s*([0-9][0-9,]{2,})\s*maximum""", RegexOption.IGNORE_CASE),
    )

    private val REQUESTED_MARKERS = listOf(
        Regex("""requested[^0-9]{0,12}([0-9][0-9,]{2,})""", RegexOption.IGNORE_CASE),
        Regex("""resulted in ([0-9][0-9,]{2,}) tokens""", RegexOption.IGNORE_CASE),
        Regex("""(?:prompt is too long|input token count)\D{0,12}([0-9][0-9,]{2,})""", RegexOption.IGNORE_CASE),
        Regex("""request is ([0-9][0-9,]{2,})""", RegexOption.IGNORE_CASE),
    )

    private fun tokensAfter(body: String, markers: List<Regex>): Int? {
        for (r in markers) {
            val v = r.find(body)?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()
            if (v != null && v > 0) return v
        }
        return null
    }

    private fun authDetail(body: String): String {
        val m = Regex(""""(?:message|detail)"\s*:\s*"([^"]{1,200})"""").find(body)?.groupValues?.get(1)
        if (m.isNullOrBlank()) return ""
        return brief(redactSecrets(m))
    }

    private fun providerHint(body: String): String {
        val m = Regex("""(out of credits|quota|balance|insufficient[^"{}]*)""", RegexOption.IGNORE_CASE)
            .find(body)?.value ?: return "Check the provider account."
        return brief(m)
    }

    private fun modelIdHint(body: String): String {
        // Handles JSON ("model": "gpt-4"), key=value (model=gpt-4) AND prose
        // error messages like: model 'gemini-x' not found. The separator is
        // optional so the quoted-prose form also matches.
        val m = Regex("""model["']?\s*[:=]?\s*["']?([A-Za-z0-9._\-/]+)""", RegexOption.IGNORE_CASE)
            .find(body)?.groupValues?.get(1) ?: return "the selected model"
        return m
    }

    /**
     * P0-1 SECURITY: a provider's error body can quote the key it disliked. Nothing that looks
     * like a credential survives this, so the sentence is safe in a card, a log line, a crash
     * dump or a screenshot.
     */
    internal fun redactSecrets(s: String): String {
        var out = s
        out = out.replace(Regex("""(?i)(sk|gsk|pk|org)[-_][A-Za-z0-9_\-]{8,}"""), "[redacted]")
        out = out.replace(Regex("""(?i)bearer\s+[A-Za-z0-9._\-]{8,}"""), "Bearer [redacted]")
        out = out.replace(Regex("""AIza[0-9A-Za-z_\-]{20,}"""), "[redacted]")
        return out
    }

    private fun brief(s: String): String {
        val t = s.replace('\n', ' ').trim()
        // 2026-12-25 (Codex shape): 120 chars cut from the END lost exactly the part of a provider's
        // message that says what to do. Codex caps at 2 KB and truncates in the MIDDLE.
        return ErrorShape.middleTruncate(t)
    }
}

/**
 * PROJECT EIGHT 8.14 (catalog 99): the taxonomy NAMED failures; nothing counted them.
 *
 * A cluster is the smallest set of buckets that answers "what is actually going wrong", and it is
 * deliberately coarser than the taxonomy: two different 429 bodies are one problem, and knowing
 * that a run of failures was all rate limiting is more useful than knowing which sentence the
 * provider used. Clusters are stable strings so they can be counted over time without a migration.
 *
 * Mapping is EXHAUSTIVE over the sealed type: adding a ChatError without deciding its cluster is a
 * compile error, not a silent "other".
 */
enum class FailureCluster(val id: String) {
    AUTH("auth"),
    CREDITS("credits"),
    RATE_LIMIT("rate_limit"),
    PAYLOAD("payload"),
    MODEL("model"),
    REQUEST("request"),
    PROVIDER_DOWN("provider_down"),
    NETWORK("network"),
    BUDGET("budget"),
    USER_STOP("user_stop"),
    // 2026-12-25 (Codex shape): capacity, a spend ceiling, a policy refusal and a provider that
    // stopped early are four different causes, so counting them as "provider down" or "request"
    // hid the one that actually repeats.
    CAPACITY("capacity"),
    SPEND_LIMIT("spend_limit"),
    POLICY("policy"),
    INCOMPLETE("incomplete"),
}

fun ChatError.cluster(): FailureCluster = when (this) {
    is ChatError.Auth -> FailureCluster.AUTH
    is ChatError.OutOfCredits -> FailureCluster.CREDITS
    is ChatError.RateLimited -> FailureCluster.RATE_LIMIT
    is ChatError.PromptTooLarge -> FailureCluster.PAYLOAD
    is ChatError.ModelNotFound -> FailureCluster.MODEL
    is ChatError.BadRequest -> FailureCluster.REQUEST
    is ChatError.Server -> FailureCluster.PROVIDER_DOWN
    is ChatError.Network -> FailureCluster.NETWORK
    is ChatError.OverBudget -> FailureCluster.BUDGET
    is ChatError.Cancelled -> FailureCluster.USER_STOP
    is ChatError.Capacity -> FailureCluster.CAPACITY
    is ChatError.SpendLimit -> FailureCluster.SPEND_LIMIT
    is ChatError.PolicyRefused -> FailureCluster.POLICY
    is ChatError.ResponseIncomplete -> FailureCluster.INCOMPLETE
}

/**
 * Counts clusters across a session so a repeated cause is visible instead of a list of symptoms.
 * Bounded: the map holds at most one entry per cluster, so this cannot grow with traffic.
 */
class FailureTally {
    private val counts = LinkedHashMap<FailureCluster, Int>()

    @Synchronized
    fun record(error: ChatError): FailureCluster {
        val cluster = error.cluster()
        counts[cluster] = (counts[cluster] ?: 0) + 1
        return cluster
    }

    @Synchronized
    fun count(cluster: FailureCluster): Int = counts[cluster] ?: 0

    @Synchronized
    fun snapshot(): Map<FailureCluster, Int> = LinkedHashMap(counts)

    /** The cluster seen most often, ties broken by first appearance. Null before any failure. */
    @Synchronized
    fun worst(): FailureCluster? =
        counts.entries.maxByOrNull { it.value }?.key

    @Synchronized
    fun clear() = counts.clear()
}
