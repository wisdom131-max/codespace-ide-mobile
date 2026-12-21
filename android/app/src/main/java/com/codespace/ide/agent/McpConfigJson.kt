package com.codespace.ide.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * G16 (2026-12-20): the on-disk shape of one MCP server, as pure encode/decode.
 *
 * Every field this app has ever written is still read, and the fields that do not exist default the
 * way they behaved before they existed, so an existing mcp_servers.json keeps working unchanged.
 */
internal object McpConfigJson {

    fun decode(text: String): List<McpClientManager.McpServerConfig> {
        val arr = JSONArray(text)
        val out = ArrayList<McpClientManager.McpServerConfig>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val cfg = McpClientManager.McpServerConfig(
                o.getString("name"),
                o.getString("command"),
                o.optBoolean("enabled", true),
            )
            o.optJSONArray("disabledTools")?.let { a ->
                for (j in 0 until a.length()) cfg.disabledTools.add(a.getString(j))
            }
            o.optJSONArray("enabledTools")?.let { a ->
                for (j in 0 until a.length()) cfg.enabledTools.add(a.getString(j))
            }
            o.optJSONObject("envKeys")?.let { ek ->
                for (k in ek.keys()) cfg.envKeys[k] = ek.getString(k)
            }
            o.optJSONObject("headers")?.let { hd ->
                for (k in hd.keys()) cfg.headers[k] = hd.getString(k)
            }
            if (o.has("samplingDuringChat") && !o.isNull("samplingDuringChat")) {
                cfg.samplingDuringChat = o.getBoolean("samplingDuringChat")
            }
            if (o.has("samplingOutsideChat") && !o.isNull("samplingOutsideChat")) {
                cfg.samplingOutsideChat = o.getBoolean("samplingOutsideChat")
            }
            o.optJSONArray("samplingModels")?.let { a ->
                for (j in 0 until a.length()) cfg.samplingModels.add(a.optString(j))
            }
            if (o.has("startupTimeoutSec") && !o.isNull("startupTimeoutSec")) {
                cfg.startupTimeoutSec = o.optInt("startupTimeoutSec")
            }
            if (o.has("toolTimeoutSec") && !o.isNull("toolTimeoutSec")) {
                cfg.toolTimeoutSec = o.optInt("toolTimeoutSec")
            }
            // G20: absent in every config written before this existed, and absent reads as REVIEW.
            cfg.approvalMode = McpApproval.normalize(o.optString("approvalMode"))
            // G22: per-tool overrides, Codex's McpServerToolConfig.approval_mode.
            o.optJSONObject("toolApprovals")?.let { t ->
                for (tool in t.keys()) {
                    cfg.toolApprovals[tool] = McpApproval.normalize(t.optString(tool))
                }
            }
            out.add(cfg)
        }
        return out
    }

    fun encode(list: List<McpClientManager.McpServerConfig>): String {
        val arr = JSONArray()
        for (c in list) {
            val o = JSONObject()
                .put("name", c.name)
                .put("command", c.command)
                .put("enabled", c.enabled)
            o.put("disabledTools", JSONArray(c.disabledTools))
            o.put("enabledTools", JSONArray(c.enabledTools))
            val ek = JSONObject()
            c.envKeys.forEach { (k, v) -> ek.put(k, v) }
            o.put("envKeys", ek)
            val hd = JSONObject()
            c.headers.forEach { (k, v) -> hd.put(k, v) }
            o.put("headers", hd)
            c.samplingDuringChat?.let { o.put("samplingDuringChat", it) }
            c.samplingOutsideChat?.let { o.put("samplingOutsideChat", it) }
            val sm = JSONArray()
            c.samplingModels.forEach { sm.put(it) }
            o.put("samplingModels", sm)
            c.startupTimeoutSec?.let { o.put("startupTimeoutSec", it) }
            c.toolTimeoutSec?.let { o.put("toolTimeoutSec", it) }
            o.put("approvalMode", McpApproval.normalize(c.approvalMode))
            // G22: only written when set, so an untouched server's config stays byte-identical.
            if (c.toolApprovals.isNotEmpty()) {
                val t = JSONObject()
                for ((tool, mode) in c.toolApprovals) t.put(tool, McpApproval.normalize(mode))
                o.put("toolApprovals", t)
            }
            arr.put(o)
        }
        return arr.toString(2)
    }
}
