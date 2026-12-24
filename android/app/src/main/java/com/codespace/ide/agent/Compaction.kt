package com.codespace.ide.agent

import com.codespace.ide.engine.Compaction
import java.io.File
import org.json.JSONObject

/** The pinned summary, on disk, one file per conversation. Survives a restart; never grows. */
object CompactionStore {

    private fun file(filesDir: File, sessionId: String): File =
        File(filesDir, "compaction-" + sessionId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    fun load(filesDir: File, sessionId: String): Compaction.Pinned? = runCatching {
        val f = file(filesDir, sessionId)
        if (!f.isFile) return null
        val o = JSONObject(f.readText())
        val summary = o.optString("summary", "")
        if (summary.isBlank()) return null
        Compaction.Pinned(summary, o.optString("coveredThroughId", ""), o.optLong("atMs", 0L))
    }.getOrNull()

    fun save(filesDir: File, sessionId: String, pinned: Compaction.Pinned) {
        runCatching {
            file(filesDir, sessionId).writeText(
                JSONObject()
                    .put("summary", pinned.summary)
                    .put("coveredThroughId", pinned.coveredThroughId)
                    .put("atMs", pinned.atMs)
                    .toString()
            )
        }
    }

    fun clear(filesDir: File, sessionId: String) {
        runCatching { file(filesDir, sessionId).delete() }
    }
}
