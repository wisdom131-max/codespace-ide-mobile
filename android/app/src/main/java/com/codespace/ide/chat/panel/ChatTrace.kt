package com.codespace.ide.chat.panel

import com.codespace.ide.diagnostics.AppOutputLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 2026-12-29 (owner: "connect the logs for the chat panel properly like every single thing
 * concerning that chat panel ... the output tab near the terminal has a chat tab that's supposed to
 * show logs but it doesn't").
 *
 * ONE funnel for the chat panel's timeline, written to the Output panel's own "chat" channel so the
 * reader can see what the panel actually did. Before this, the chat panel's facts were split three
 * ways and none of them was visible: CopilotDiag kept a 500-event ring in memory for tools, a
 * separate ledger kept one line per turn event, and the Output panel's chat channel stayed empty
 * because nothing wrote to it.
 *
 * Codex's shape: the event names the transition that actually happened, carries the turn's own id,
 * and never invents a state. The format is fixed and greppable so a pasted log can be read without
 * the app:
 *
 *   [hh:mm:ss.SSS] [chat] <TAG> <name> ok|FAILED - <detail>
 *
 * Nothing here can change behaviour: every write is wrapped, and a failure to log is never allowed
 * to fail the turn. Raw prompts and full tool output are never written, only names, counts, states
 * and sizes, matching CopilotDiag's rule.
 */
internal object ChatTrace {

    /** The Output panel channel this writes to. */
    const val CHANNEL = "chat"

    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** True once a line has been written this process, so the tab is never silently empty. */
    @Volatile
    var wroteSomething: Boolean = false
        private set

    /** The one line format. Pure, so the shape can be tested without Android. */
    fun format(tag: String, name: String, ok: Boolean, detail: String = ""): String {
        val head = "[" + clock.format(Date()) + "] [" + CHANNEL + "] " +
            tag.uppercase(Locale.US) + " " + name + " " + (if (ok) "ok" else "FAILED")
        val tail = detail.trim()
        return if (tail.isEmpty()) head else head + " - " + tail.take(240)
    }

    /** Record one chat-panel fact. Never throws, never blocks a turn. */
    fun record(tag: String, name: String, ok: Boolean = true, detail: String = "") {
        runCatching {
            AppOutputLog.log(format(tag, name, ok, detail), CHANNEL)
            wroteSomething = true
        }
    }

    /**
     * A turn lifecycle event, as the turn's own terminal record. Codex names the transition and
     * carries the reason; the id is included so one turn can be followed across a whole log.
     */
    fun turn(event: Any) {
        runCatching {
            val name = event::class.simpleName ?: "event"
            record("turn", name, true, event.toString().take(200))
        }
    }

    /** A decision the panel made about the model's reply. */
    fun decision(kind: String, textChars: Int, calls: Int) {
        record("decision", kind, true, "text=" + textChars + "ch calls=" + calls)
    }
}
