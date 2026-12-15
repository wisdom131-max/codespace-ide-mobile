package com.codespace.ide.agent

import org.json.JSONArray
import java.io.File

/**
 * 2026-12-15 (owner): memctrl's third axis, "temporarily disregard".
 *
 * Deleting a fact is permanent and the copilot cannot undo it, so the only way to stop a fact
 * being recalled used to be to destroy it. This keeps a list of suspended fact ids beside the
 * memory store: a suspended fact stays saved, stops being recalled, and comes back intact.
 *
 * File-based on purpose: the memory store is already a directory, and this keeps the rule
 * testable without an Android Context.
 */
object MemorySuspensions {

    const val FILE_NAME = "suspended.json"

    fun file(d: File): File = File(d, FILE_NAME)

    fun ids(d: File): Set<String> {
        val f = file(d)
        if (!f.exists()) return emptySet()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { arr.getString(it) }.toSet()
        }.getOrDefault(emptySet())
    }

    fun isSuspended(d: File, id: String): Boolean = id in ids(d)

    fun suspend(d: File, id: String): Boolean {
        val now = ids(d)
        if (id in now) return true
        return write(d, now + id)
    }

    fun resume(d: File, id: String): Boolean = write(d, ids(d) - id)

    /** Best effort: a failed write leaves the fact visible, which is the safe direction. */
    private fun write(d: File, ids: Set<String>): Boolean = runCatching {
        if (!d.exists()) d.mkdirs()
        file(d).writeText(JSONArray(ids.sorted()).toString())
        true
    }.getOrDefault(false)
}
