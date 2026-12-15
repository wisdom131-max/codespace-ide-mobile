package com.codespace.ide.agent.facts

/**
 * 2026-12-15 (owner): Base44 detects a secret and offers to store it safely instead of keeping it
 * in a document. VN Code's FactGuard only refused a few prefixes. This names the kind of secret so
 * the refusal is actionable, and it is the single list the rest of memory asks.
 */
object SecretScan {

    /** Longest first, so a specific token is never reported as a generic one. */
    private val PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----") to "a private key",
        Regex("sk-ant-[A-Za-z0-9_\\-]{20,}") to "an Anthropic API key",
        Regex("sk-proj-[A-Za-z0-9_\\-]{20,}") to "an OpenAI project key",
        Regex("sk-[A-Za-z0-9]{32,}") to "an API key",
        Regex("gh[pousr]_[A-Za-z0-9]{36,}") to "a GitHub token",
        Regex("github_pat_[A-Za-z0-9_]{20,}") to "a GitHub fine-grained token",
        Regex("AKIA[0-9A-Z]{16}") to "an AWS access key",
        Regex("ASIA[0-9A-Z]{16}") to "an AWS temporary access key",
        Regex("AIza[0-9A-Za-z_\\-]{35}") to "a Google API key",
        Regex("AQ\\.[0-9A-Za-z_\\-]{25,}") to "a Gemini auth key",
        Regex("xox[baprs]-[A-Za-z0-9\\-]{10,}") to "a Slack token",
        Regex("hf_[A-Za-z0-9]{20,}") to "a Hugging Face token",
        Regex("glpat-[A-Za-z0-9_\\-]{20,}") to "a GitLab token",
        Regex("(?i)bearer\\s+[A-Za-z0-9._\\-]{20,}") to "a bearer token",
        Regex("eyJ[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{10,}") to "a JWT",
        Regex("(?i)(api[_\\-]?key|secret|password|passwd|token)\\s*[:=]\\s*[A-Za-z0-9_\\-\\.]{16,}") to
            "a labelled credential",
        Regex("mongodb(\\+srv)?://[^\\s]+:[^\\s]+@") to "a database URI with a password",
        Regex("postgres(ql)?://[^\\s]+:[^\\s]+@") to "a database URI with a password",
        Regex("redis://[^\\s]*:[^\\s@]+@") to "a Redis URI with a password",
    )

    /**
     * 2026-12-15 (owner): "make only the secret in the message I sent blurry". These are the exact
     * spans, merged so two patterns matching one token do not produce overlapping ranges.
     */
    fun spans(text: String): List<IntRange> {
        val found = PATTERNS.flatMap { (re, _) -> re.findAll(text).map { it.range } }
        if (found.isEmpty()) return emptyList()
        val sorted = found.sortedBy { it.first }
        val merged = ArrayList<IntRange>(sorted.size)
        for (r in sorted) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) {
                merged[merged.size - 1] = last.first..maxOf(last.last, r.last)
            } else {
                merged.add(r)
            }
        }
        return merged
    }

    /** [text] with every secret span replaced by dots of the same length. Length is preserved, so
     *  the message keeps its shape and the copilot's own copy is untouched. */
    fun mask(text: String, spans: List<IntRange>): String {
        if (spans.isEmpty()) return text
        val sb = StringBuilder(text)
        for (r in spans) for (i in r) if (i in text.indices) sb.setCharAt(i, '\u2022')
        return sb.toString()
    }

    /** What kind of secret [text] contains, or null. Never returns the secret itself. */
    fun detect(text: String): String? =
        PATTERNS.firstOrNull { it.first.containsMatchIn(text) }?.second

    /** The refusal a save should return, naming the kind and where the value belongs instead. */
    fun refusal(text: String): String? {
        val kind = detect(text) ?: return null
        return "Not saved as a memory: that looks like " + kind + ", and memory is not a safe place " +
            "for a secret. Put it in the app's Secrets screen and remember only where it lives."
    }

    /** True when the text carries no secret. Used by guards that only need a yes or no. */
    fun clean(text: String): Boolean = detect(text) == null
}
