package com.codespace.ide.agent

/**
 * 2026-12-24 (owner: "implement the remaining 12"). Codex's hooks can change the environment for the
 * work that follows. Ours could only run a command. This is the overlay an `environment` hook writes
 * and every command hook reads, so a hook that exports a toolchain path is honoured by the next hook
 * in the same session.
 *
 * Deliberately not the app's own process environment: only hook commands see these values, so a hook
 * cannot change how the app itself behaves.
 */
object HookEnv {

    private val values = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun put(name: String, value: String) {
        if (name.isBlank()) return
        values[name] = value
    }

    fun snapshot(): Map<String, String> = HashMap(values)

    fun get(name: String): String? = values[name]

    fun clear() = values.clear()

    /** Test seam: how many names an environment hook has set. */
    fun size(): Int = values.size
}
