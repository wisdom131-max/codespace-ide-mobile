package com.codespace.ide.agent

/**
 * 2026-12-18 (owner, "make the terminal to the fullest"): the reduction VS Code applies before a
 * terminal's output reaches the model, which it does in terminalOutputCompressor.ts with separate
 * paths for test runner, build and linter output. Ours keeps the SHAPE that matters instead of
 * slicing off the tail: on a failing suite the failing lines survive and the passing noise does not.
 *
 * Three rules, all honest: every kept line is verbatim, nothing is invented, and the note always
 * says how many lines were dropped and how many the terminal really had. A digest that hid its own
 * losses would be worse than no digest.
 */
object TerminalOutputDigest {

    /** Lines worth keeping when the output is a test, build or lint run. */
    private val SIGNAL = Regex(
        "(?i)\\b(fail|failed|failure|error|errors|exception|assert|expected|actual|panic|" +
            "warning|traceback|cannot|not found|denied)\\b",
    )

    /** The verdict lines: how many passed, how many failed, whether the build worked. */
    private val VERDICT = Regex(
        "(?i)(tests? (run|passed|failed|completed)|build (successful|failed|complete)|" +
            "\\d+ (passed|failed|skipped)|\\d+%|elapsed|total time|FAILURE|SUCCESS)",
    )

    fun digest(raw: String, maxLines: Int): String {
        val lines = raw.split("\n").map { it.trimEnd() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return "(the terminal shows no output)"
        if (lines.size <= maxLines) return lines.joinToString("\n")

        val head = lines.take(4)
        val tail = lines.takeLast(4)
        val middle = lines.drop(4).dropLast(4)
        val signal = middle.filter { SIGNAL.containsMatchIn(it) || VERDICT.containsMatchIn(it) }
        val room = (maxLines - head.size - tail.size).coerceAtLeast(0)

        val kept = ArrayList<String>(head)
        if (signal.size <= room) {
            kept.addAll(signal)
        } else {
            // Keep the LAST of the signal lines when there is too much: a failing suite states its
            // verdict at the end, so the tail of the interesting lines is the part worth reading.
            kept.addAll(signal.takeLast(room))
        }
        kept.addAll(tail)

        val dropped = lines.size - kept.size
        return kept.joinToString("\n") +
            "\n[" + dropped + " of " + lines.size + " lines left out: the first 4 and last 4 are " +
            "verbatim, and the rest are the lines naming failures, errors, warnings or a verdict. " +
            "Ask again with a bigger lines value for more.]"
    }
}
