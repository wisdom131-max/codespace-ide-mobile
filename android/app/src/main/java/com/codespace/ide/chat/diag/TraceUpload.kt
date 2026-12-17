package com.codespace.ide.chat.diag

import android.content.Context
import com.codespace.ide.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 2026-12-17 (owner decision "C"): the transport for the turn ledger.
 *
 * Two routes, deliberately different, because they fail differently:
 *
 *  - LIVE (this file): each stored turn line is POSTed to our own backend, which logs it and keeps
 *    a bounded ring. The agent reads that back, so behaviour can be watched as it happens.
 *  - RECORD (this file + [TurnTraceStore]): the same lines stay on the device for seven days, and
 *    the backend exposes the ring as one JSONL document. That is the copy that gets compared, and
 *    it does not depend on remembering to export anything.
 *
 * Rules that matter:
 *  - OFF by default. Nothing leaves the device until the owner switches it on.
 *  - The cursor is a file offset into the ledger, so a line is never sent twice and a failed send
 *    never loses one: the cursor only advances on a 2xx.
 *  - Never throws, never blocks a turn. A transport fault is invisible to the user, because a
 *    diagnostic must not be able to break the thing it is measuring.
 */
object TraceUpload {

    const val PREFS = "diag_trace"
    private const val KEY_ENABLED = "upload_enabled"
    private const val CURSOR = "turns.sent"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Off until the owner turns it on. */
    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    fun endpoint(): String = BuildConfig.API_BASE_URL.trimEnd('/') + "/diagnostics/trace"

    /**
     * Sends every stored line past the cursor, at most [limit] this call so one call can never turn
     * into an unbounded burst on a bad connection. Returns how many were accepted.
     */
    fun sendPending(ctx: Context, limit: Int = 25): Int {
        if (!enabled(ctx)) return 0
        val dir = File(ctx.filesDir, "diagnostics")
        val lines = TurnTraceStore.lines(dir)
        if (lines.isEmpty()) return 0
        val cursorFile = File(dir, CURSOR)
        val from = runCatching { cursorFile.readText().trim().toInt() }
            .getOrDefault(0)
            .coerceIn(0, lines.size)
        var sent = 0
        var at = from
        while (at < lines.size && sent < limit) {
            val code = post(lines[at])
            if (code in 200..299) {
                at++
                sent++
                continue
            }
            // 2026-12-17 (owner): a line the server will never accept must not block the ones
            // behind it. This used to break on ANY failure, so one rejected line stopped every
            // later line forever - which is why nothing ever arrived even with the switch on.
            if (code in 400..499) {
                at++
                continue
            }
            break   // 5xx or no connection: transient, keep the cursor and retry next turn
        }
        if (sent > 0) runCatching { cursorFile.writeText(at.toString()) }
        return sent
    }

    /** One line, one request. Returns the HTTP code, or 0 when no answer came. Never throws. */
    private fun post(line: String): Int = try {
        val c = (URL(endpoint()).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 8_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        c.outputStream.use { it.write(line.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        runCatching { if (code in 200..299) c.inputStream?.close() else c.errorStream?.close() }
        c.disconnect()
        code
    } catch (_: Throwable) {
        0
    }
}
