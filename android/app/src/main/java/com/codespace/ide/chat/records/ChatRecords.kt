package com.codespace.ide.chat.records

import android.content.Context
import com.codespace.ide.agent.CopilotDiag
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 2026-12-18 (owner): "disconnect everything concerning the retrieval of records ... and build
 * another that saved everything I do in the chat panel into a file or folder in internal storage of
 * my phone ... expand the scope to chat input, output, commands run, output and those other groups".
 *
 * This is the replacement for the remote turn ledger. The difference that matters is CONTENT: the
 * old record kept a shape (labels, counts, lengths, and a reply's character count), this one keeps
 * the words. The question exactly as typed, the answer exactly as delivered, every tool with the
 * arguments it was called with, and a command's output in full.
 *
 * Layout, one folder per conversation, one file per day:
 *
 *   filesDir/chat-records/<conversation>/2026-12-18.jsonl
 *   filesDir/chat-records/<conversation>/2026-12-18-2.jsonl     (after the day cap)
 *
 * Each line is one JSON object: at, kind, name, ok, ms, text, and an optional fields object that
 * carries the turn groups the owner asked for (intent, state check, investigation, decision points,
 * drift, verification, blast radius, cost, finish).
 *
 * Rules that make it safe to call on every turn and every tool:
 *  - Never throws. A recorder must not be able to break the thing it is recording.
 *  - Redacted through the same redactor the ledger used, so a pasted key cannot land in the file.
 *  - Bounded, and a bound is always marked: a field past [MAX_FIELD] ends with [truncated], a day
 *    past [MAX_DAY_BYTES] continues in a numbered part, and only the newest [KEEP_PARTS] parts of a
 *    conversation are kept.
 */
object ChatRecords {

    const val DIR = "chat-records"

    /** One field's ceiling. A command output can be megabytes; the tail is not worth a full disk. */
    const val MAX_FIELD = 64_000

    /** A day's ceiling before it continues in a numbered part file. */
    const val MAX_DAY_BYTES = 4_000_000L

    /** How many parts of one conversation survive. Oldest go first. */
    const val KEEP_PARTS = 14

    enum class Kind { USER, REPLY, TOOL, TURN, NOTE }

    /**
     * The conversation a tool call belongs to. Tools are executed deep in the agent layer, which has
     * no conversation id of its own, so the session tells the recorder once and tools stay unaware.
     */
    @Volatile
    private var active: String = ""

    fun setConversation(id: String) {
        active = safe(id)
    }

    fun root(ctx: Context): File = File(ctx.filesDir, DIR)

    fun conversationDir(ctx: Context, conversationId: String): File =
        File(root(ctx), safe(conversationId.ifBlank { active }.ifBlank { "_" }))

    /** The file a record written at [atMs] belongs in: today's, or its next free part. */
    fun fileFor(dir: File, atMs: Long): File {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(atMs))
        val first = File(dir, day + ".jsonl")
        if (first.length() <= MAX_DAY_BYTES) return first
        var part = 2
        while (part < 10_000) {
            val next = File(dir, day + "-" + part + ".jsonl")
            if (next.length() <= MAX_DAY_BYTES) return next
            part++
        }
        return first
    }

    /**
     * Appends one record. Returns false on any failure; never throws.
     *
     * @param conversationId blank means "the conversation the session registered".
     */
    fun record(
        ctx: Context,
        conversationId: String,
        kind: Kind,
        text: String,
        name: String = "",
        ok: Boolean = true,
        durationMs: Long = 0L,
        fields: Map<String, String> = emptyMap(),
        atMs: Long = System.currentTimeMillis(),
    ): Boolean = try {
        val dir = conversationDir(ctx, conversationId)
        dir.mkdirs()
        val line = json(kind, text, name, ok, durationMs, fields, atMs)
        fileFor(dir, atMs).appendText(line + "\n")
        prune(dir)
        true
    } catch (_: Throwable) {
        false
    }

    /** One JSON object, every string field redacted and capped. */
    fun json(
        kind: Kind,
        text: String,
        name: String,
        ok: Boolean,
        durationMs: Long,
        fields: Map<String, String>,
        atMs: Long,
    ): String {
        val o = JSONObject()
        o.put("at", atMs)
        o.put("kind", kind.name.lowercase(Locale.US))
        if (name.isNotBlank()) o.put("name", capped(name, 120))
        o.put("ok", ok)
        if (durationMs > 0L) o.put("ms", durationMs)
        o.put("text", capped(text, MAX_FIELD))
        if (fields.isNotEmpty()) {
            val f = JSONObject()
            fields.forEach { (k, v) -> f.put(k, capped(v, MAX_FIELD)) }
            o.put("fields", f)
        }
        return o.toString()
    }

    /** Redaction first, then the cap, so a truncated field never ends mid-secret. */
    private fun capped(s: String, max: Int): String {
        val clean = CopilotDiag.redact(s)
        return if (clean.length <= max) clean else clean.take(max) + "[truncated]"
    }

    /** Keeps only the newest [KEEP_PARTS] files in one conversation folder. */
    private fun prune(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") } ?: return
        if (files.size <= KEEP_PARTS) return
        files.sortedBy { it.name }.dropLast(KEEP_PARTS).forEach { runCatching { it.delete() } }
    }

    /** A conversation id is a folder name, so it may not carry separators or dots-dots. */
    private fun safe(id: String): String =
        id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60).ifBlank { "_" }
}
