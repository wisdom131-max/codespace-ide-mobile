package com.codespace.ide.agent

/**
 * VS Code parity: `replace_string_in_file` (verified against microsoft/vscode-copilot-chat
 * `ToolName.ReplaceString` / `MultiReplaceString`).
 *
 * The matching rules live here, away from any Android type, because they are the whole
 * safety story of a targeted edit:
 *  - an empty needle would match everywhere and rewrite the file from the top, so it is refused;
 *  - a needle that matches nothing is a stale copy of the file, and saying so is better than
 *    silently writing an identical file and reporting success;
 *  - an AMBIGUOUS needle is refused rather than resolved by picking the first hit, because
 *    "it changed something" and "it changed the right thing" are different claims.
 */
internal sealed interface ReplaceOutcome {
    /**
     * [count] occurrences replaced; [updated] is the full new file content. [via] names the matcher
     * that found it, so a result can say an edit needed a fallback instead of pretending the exact
     * text matched.
     */
    data class Ok(val updated: String, val count: Int, val via: String = MATCH_EXACT) : ReplaceOutcome
    data class Refused(val reason: String) : ReplaceOutcome
}

/** The matchers, in the order they are tried. Named so a result can report which one worked. */
internal const val MATCH_EXACT = "exact"
internal const val MATCH_LINE_ENDINGS = "line endings normalised"
internal const val MATCH_TRAILING_SPACE = "trailing spaces ignored"

internal object ReplaceText {

    fun apply(current: String, oldText: String, newText: String, replaceAll: Boolean): ReplaceOutcome {
        if (oldText.isEmpty()) {
            return ReplaceOutcome.Refused("old_string is empty. Pass the exact text to replace.")
        }
        if (oldText == newText) {
            return ReplaceOutcome.Refused("old_string and new_string are identical, so nothing would change.")
        }
        // 2026-12-06 (edit fallback): an exact match first, then two narrow fallbacks that can only
        // rescue a real edit. Aider's lesson is that a single exact match makes a model unusable on
        // a file with different line endings; Cline's is that guessing is worse than refusing. So
        // the fallbacks normalise only what cannot change meaning - line ending style and trailing
        // spaces on each line - and each is accepted only when it matches EXACTLY ONCE.
        var count = countOf(current, oldText)
        if (count == 0) {
            fallback(current, oldText)?.let { fb ->
                val updated = if (replaceAll) current.replace(fb.matched, newText)
                else current.replaceFirst(fb.matched, newText)
                val n = if (replaceAll) countOf(current, fb.matched) else 1
                if (n > 0) return ReplaceOutcome.Ok(updated, n, fb.via)
            }
            return ReplaceOutcome.Refused(
                "No match for old_string. The file may have changed since it was read; read it again " +
                    "and copy the exact text, including indentation. Tried exact text, normalised " +
                    "line endings and ignored trailing spaces.",
            )
        }
        if (count > 1 && !replaceAll) {
            return ReplaceOutcome.Refused(
                "old_string appears $count times. Include more surrounding text so the match is " +
                    "unique, or pass replace_all=true to change every occurrence.",
            )
        }
        val updated = if (replaceAll) current.replace(oldText, newText)
        else current.replaceFirst(oldText, newText)
        return ReplaceOutcome.Ok(updated, if (replaceAll) count else 1)
    }

    /**
     * A unique, meaning-preserving match for [oldText] in [current], or null.
     *
     * Returns the ACTUAL substring of the file that should be replaced, so the caller never has to
     * reconstruct the file's own line endings: it replaces what is really there with the model's new
     * text, and the untouched lines keep their original style.
     */
    internal fun fallback(current: String, oldText: String): Match? {
        if (oldText.isBlank()) return null
        // A fallback is only for when the exact text failed. Saying otherwise would let a caller
        // believe the model's copy of the file was wrong when it was right.
        if (countOf(current, oldText) > 0) return null
        // 1. Line ending style: the model writes \n, the file may use \r\n.
        if (current.contains("\r\n") && !oldText.contains("\r\n")) {
            val wanted = oldText.replace("\n", "\r\n")
            if (countOf(current, wanted) == 1) return Match(wanted, MATCH_LINE_ENDINGS)
        }
        // 2. Trailing spaces at the end of a line, in either ending style. Built as a pattern so the
        //    match is the file's OWN text, not a reconstruction: the lines around it keep whatever
        //    endings they already had. A pattern is used rather than a normalised copy because
        //    normalising both sides and then mapping back is where this kind of edit goes wrong.
        val body = oldText.split("\n").joinToString("[ \\t]*\\r?\\n") { Regex.escape(it.trimEnd()) }
        val hits = runCatching { Regex(body).findAll(current).map { it.value }.toList() }
            .getOrDefault(emptyList())
        if (hits.size == 1) return Match(hits[0], MATCH_TRAILING_SPACE)
        return null
    }

    internal data class Match(val matched: String, val via: String)

    /** Non-overlapping occurrences, so "aa" in "aaa" counts once. */
    fun countOf(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var from = 0
        var n = 0
        while (true) {
            val i = haystack.indexOf(needle, from)
            if (i < 0) return n
            n++
            from = i + needle.length
        }
    }
}
