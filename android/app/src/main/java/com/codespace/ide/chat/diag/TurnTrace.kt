package com.codespace.ide.chat.diag

import com.codespace.ide.agent.CopilotDiag
import java.io.File
import java.security.MessageDigest

/**
 * 2026-12-17 (owner request): the per-TURN record, alongside the per-EVENT log.
 *
 * [CopilotDiag] already records what happened, event by event, and already persists it to
 * `diagnostics/copilot-events.jsonl`. What it cannot say is what a TURN was: what was asked, what
 * was decided, how it was proved. Reconstructing that from loose events is guesswork, and the owner
 * wants a record that can be compared against another agent's run field by field.
 *
 * So this is the same ten fields as the corpus, written once per turn:
 * ownerTurn, intentClass, stateCheck, investigation, decisionPoints, drift, verification,
 * blastRadius, cost, finish.
 *
 * A field that the app does not record is written as JSON `null`, never omitted and never invented.
 * A null is a FINDING ("this build does not record a blast radius"), and an omitted key would hide
 * it. That rule is the whole point: the gaps are the output.
 *
 * Each line carries its ledger name, run id, turn id and a SHA-256 of its own content, so an entry
 * cannot be quietly edited later and we always know which build produced it.
 */
data class TurnTrace(
    val runId: String,
    val turnId: String,
    val at: Long,
    val build: String,
    val ownerTurn: String,
    /** Null until the app classifies intent. Deliberately not guessed from keywords. */
    val intentClass: String? = null,
    val stateCheck: String,
    /** Tool names in the order they ran, each with its outcome. */
    val investigation: List<String>,
    val decisionPoints: String? = null,
    val drift: String? = null,
    val verification: String? = null,
    val blastRadius: String? = null,
    val cost: Cost,
    /** The turn's verdict, from FinishReason. This is the field the 7d5edbe work made honest. */
    val finish: String,
) {
    data class Cost(
        val toolCalls: Int,
        val providerRequests: Int,
        val replyChars: Int,
        val elapsedMs: Long,
    )

    /** The body, without the hash. The hash is taken over exactly this text. */
    fun body(): String {
        val sb = StringBuilder(512)
        sb.append('{')
        sb.append("\"ledger\":\"").append(LEDGER).append("\",")
        sb.append("\"run\":\"").append(esc(runId)).append("\",")
        sb.append("\"turn\":\"").append(esc(turnId)).append("\",")
        sb.append("\"at\":").append(at).append(',')
        sb.append("\"build\":\"").append(esc(build)).append("\",")
        sb.append("\"ownerTurn\":\"").append(esc(ownerTurn)).append("\",")
        sb.append("\"intentClass\":").append(nul(intentClass)).append(',')
        sb.append("\"stateCheck\":\"").append(esc(stateCheck)).append("\",")
        sb.append("\"investigation\":[")
        investigation.forEachIndexed { i, s ->
            if (i > 0) sb.append(',')
            sb.append('"').append(esc(s)).append('"')
        }
        sb.append("],")
        sb.append("\"decisionPoints\":").append(nul(decisionPoints)).append(',')
        sb.append("\"drift\":").append(nul(drift)).append(',')
        sb.append("\"verification\":").append(nul(verification)).append(',')
        sb.append("\"blastRadius\":").append(nul(blastRadius)).append(',')
        sb.append("\"cost\":{\"toolCalls\":").append(cost.toolCalls)
            .append(",\"providerRequests\":").append(cost.providerRequests)
            .append(",\"replyChars\":").append(cost.replyChars)
            .append(",\"elapsedMs\":").append(cost.elapsedMs).append("},")
        sb.append("\"finish\":\"").append(esc(finish)).append('"')
        sb.append('}')
        return sb.toString()
    }

    /** The stored line: the body plus its own hash. */
    fun line(): String {
        val body = body()
        return body.dropLast(1) + ",\"hash\":\"" + hashOf(body) + "\"}"
    }

    companion object {
        const val LEDGER = "copilot"

        /** SHA-256 as lowercase hex. Deterministic on the same content, by construction. */
        fun hashOf(s: String): String = try {
            val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            val out = StringBuilder(d.size * 2)
            for (b in d) out.append(String.format("%02x", b))
            out.toString()
        } catch (_: Throwable) {
            // A hash that cannot be computed must not silently look like a hash.
            "unhashed"
        }

        private fun esc(s: String): String =
            CopilotDiag.redact(s)
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ")
                .take(600)

        private fun nul(s: String?): String =
            if (s == null) "null" else "\"" + esc(s) + "\""
    }
}

/**
 * The turn ledger on disk: one JSON object per line, next to the event log.
 *
 * Same rules as [CopilotDiag]'s file: append-only, bounded, never throws. Bounded by size rather
 * than by parsing, because trimming must not depend on reading back a file that might be corrupt.
 */
object TurnTraceStore {

    const val FILE_NAME = "turns.jsonl"

    /** Trim when the file passes this, keeping the newest [KEEP_LINES]. */
    const val TRIM_AT_BYTES = 2_000_000L
    const val KEEP_LINES = 2_000

    fun fileIn(dir: File): File = File(dir, FILE_NAME)

    /** Appends one line. Returns false on any failure; never throws. */
    fun append(dir: File, line: String): Boolean = try {
        val f = fileIn(dir)
        f.parentFile?.mkdirs()
        f.appendText(line + "\n")
        if (f.length() > TRIM_AT_BYTES) trim(f)
        true
    } catch (_: Throwable) {
        false
    }

    /** Keeps the newest [KEEP_LINES] lines. A read failure leaves the file alone. */
    private fun trim(f: File) {
        runCatching {
            val kept = f.readLines().takeLast(KEEP_LINES)
            f.writeText(kept.joinToString("") { it + "\n" })
        }
    }

    /** Every stored line, oldest first. Empty when the file is missing or unreadable. */
    fun lines(dir: File): List<String> = try {
        val f = fileIn(dir)
        if (!f.isFile) emptyList() else f.readLines().filter { it.startsWith("{") && it.endsWith("}") }
    } catch (_: Throwable) {
        emptyList()
    }
}
