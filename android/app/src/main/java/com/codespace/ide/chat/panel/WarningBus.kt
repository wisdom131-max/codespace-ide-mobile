package com.codespace.ide.chat.panel

import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The one producer channel the warning family was missing.
 *
 * Codex's WarningNotification carries `thread_id: Option<String>`
 * (app-server-protocol/src/protocol/v2/notification.rs:31-35): a warning may be scoped to one thread
 * or be global. AuthRecoveryCompleted (tui/src/chatwidget/protocol.rs:428-432) is the global kind and
 * renders as a plain history line, the tick plus the message. Ours had the rules and the row type but
 * no source, so nothing ever called emitWarning. This is that source, and it is deliberately dumb: a
 * global fact broadcasts to every attached sink, which is Codex's thread_id = None, and a sink that
 * throws cannot stop the others, because a warning must never break a turn.
 */
internal object WarningBus {

    private val sinks = CopyOnWriteArrayList<WeakReference<(String) -> Unit>>()

    fun attach(sink: (String) -> Unit) {
        // WEAK on purpose: the session holds the strong reference to its own sink, so a bus that
        // outlived a closed conversation cannot keep that conversation alive. This is why no detach
        // call is needed on a teardown path I would otherwise have to find in every host.
        sinks.add(WeakReference(sink))
    }

    fun detach(sink: (String) -> Unit) {
        sinks.removeAll { it.get() === sink }
    }

    /** How many sinks are attached; the only way a test can prove attach and detach balance. */
    fun size(): Int {
        sinks.removeAll { it.get() == null }
        return sinks.size
    }

    /** A sign-in recovered: Codex's AuthRecoveryCompleted, rendered as the tick plus the message. */
    fun authRecovered(message: String) {
        val line = WarningLines.authRecovered(message)
        sinks.removeAll { it.get() == null }
        sinks.mapNotNull { it.get() }.forEach { sink -> runCatching { sink(line) } }
    }
}
