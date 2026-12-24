package com.codespace.ide.agent

/**
 * 2026-12-24: the door between the copilot and the conversation store.
 *
 * Fork and replay live in different places: a fork needs the session index and the transcript
 * store, which the manager owns; a replay needs the panel's send path, which the session owns. So
 * the door has two halves rather than one implementation nobody can hold. Each is registered where
 * its state actually is, and a half that is not registered says so instead of pretending.
 */
object ThreadForkBridge {

    /** Copy a conversation up to [upto] into a new one. Returns what to tell the model. */
    @Volatile
    var fork: (suspend (Int?, String?) -> String)? = null

    /**
     * Re-run the user message at [upto]. A replay cannot start while a turn is running, so the
     * panel QUEUES it and the turn-end event starts it: no polling, no second turn in flight.
     */
    @Volatile
    var replay: ((Int?) -> String)? = null

    /**
     * The conversation a fork copies from. Published by the panel with the conversation id, because
     * the manager owns the stores but not the project the user has open.
     */
    @Volatile
    var activeProjectId: String = ""

    fun isReady(): Boolean = fork != null || replay != null
}
