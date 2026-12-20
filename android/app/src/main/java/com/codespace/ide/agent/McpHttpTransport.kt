package com.codespace.ide.agent

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 2026-12-19 (owner): "MCP HTTP and SSE transports with sampling and elicitation, all at once".
 *
 * One class, two wire protocols that the ecosystem actually uses:
 *
 *  - Streamable HTTP: one POST per message. The reply is either `application/json` or an SSE
 *    stream carrying it, and a server may hand back `Mcp-Session-Id`, which later calls must
 *    repeat exactly.
 *  - Legacy SSE: one long GET stream. Its first event names the endpoint to POST to, and every
 *    reply arrives back on that same stream.
 *
 * The rules that matter here: a reply is matched by its JSON-RPC id and never by arrival order, a
 * session id is echoed on every later call, and a server-initiated request (roots, ping, sampling,
 * elicitation) is answered through the shared [McpServerRequests] handler rather than dropped.
 */
/** G19: a 401 from a remote MCP server, kept distinct so the UI can offer sign-in. */
class McpUnauthorizedException(val server: String, val challenge: String?) :
    IllegalStateException("MCP server '$server' needs you to sign in")

class McpHttpTransport(
    private val name: String,
    private val url: String,
    /** Header name to value, already resolved from SecureTokenStore by the manager. */
    private val headers: Map<String, String> = emptyMap(),
    /**
     * G19 (2026-12-21): the OAuth access token for this server, read fresh on every request so a
     * refresh lands without rebuilding the transport. Null means "not signed in".
     */
    private val bearer: () -> String? = { null },
    /** Called with the WWW-Authenticate header when the server refuses us, so the UI can offer sign-in. */
    private val onUnauthorized: (String?) -> Unit = {},
) : McpTransport {

    @Volatile override var alive = false
    @Volatile override var initialized = false

    private var nextId = 1
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private var sessionId: String? = null
    private var postUrl: String = url
    private var streamJob: Job? = null
    private var legacySse = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // An SSE stream stays open between events, so the read timeout cannot be a fixed number.
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    override fun start(context: Context) {
        val clean = url.trim()
        legacySse = clean.trimEnd('/').endsWith("/sse") || clean.contains("/sse?")
        postUrl = clean
        alive = true
        if (legacySse) openStream()
    }

    override suspend fun initialize() {
        val params = JSONObject()
            .put("protocolVersion", "2024-11-05")
            .put(
                "capabilities",
                JSONObject()
                    .put("roots", JSONObject().put("listChanged", false))
                    .apply {
                        // Declared only when a handler is registered. Claiming a capability we
                        // would then refuse is worse than a server knowing we cannot serve it.
                        if (McpServerRequests.sampling != null) put("sampling", JSONObject())
                        if (McpServerRequests.elicitation != null) put("elicitation", JSONObject())
                    },
            )
            .put("clientInfo", JSONObject().put("name", "codespace-ide").put("version", "1.0"))
        request("initialize", params, 30_000L)
        notify("notifications/initialized", JSONObject())
        initialized = true
    }

    override suspend fun request(method: String, params: JSONObject, timeoutMs: Long): JSONObject =
        withContext(Dispatchers.IO) {
            if (!alive) throw IllegalStateException("MCP server '$name' is not connected")
            val id = synchronized(this@McpHttpTransport) { nextId++ }
            val deferred = CompletableDeferred<JSONObject>()
            pending[id] = deferred
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("method", method)
                .put("params", params)
                .toString()
            try {
                // A streamable server may answer in the POST body; a legacy one answers 202 and
                // sends the reply down the stream. Either way the id decides, not the timing.
                post(payload)?.let { inline ->
                    if (inline.opt("id") == id) pending.remove(id)?.complete(inline)
                }
                val resp = withTimeoutOrNull(timeoutMs) { deferred.await() }
                if (resp == null) {
                    throw java.util.concurrent.TimeoutException(
                        "MCP request '$method' timed out after ${timeoutMs / 1000}s (server '$name')",
                    )
                }
                if (resp.has("error")) {
                    throw IllegalStateException(
                        resp.optJSONObject("error")?.optString("message") ?: "MCP protocol error",
                    )
                }
                resp
            } finally {
                pending.remove(id)
            }
        }

    override fun notify(method: String, params: JSONObject) {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", method)
            .put("params", params)
            .toString()
        scope.launch { runCatching { post(payload) } }
    }

    override fun stop() {
        alive = false
        streamJob?.cancel()
        streamJob = null
        pending.values.forEach { it.cancel() }
        pending.clear()
    }

    // ── the wire ────────────────────────────────────────────────────────────

    /** POST one message. Returns a JSON-RPC reply when the body carries one, else null. */
    private fun post(payload: String): JSONObject? {
        val builder = Request.Builder()
            .url(postUrl)
            .post(payload.toRequestBody(jsonType))
            .header("Accept", "application/json, text/event-stream")
        sessionId?.let { builder.header("Mcp-Session-Id", it) }
        // The owner's headers ride on every call, so a server that wants a key gets one.
        headers.forEach { (k, v) -> builder.header(k, v) }
        // G19: the OAuth token, when this server uses one. A configured Authorization header wins,
        // because an owner who typed one means it.
        if (!headers.keys.any { it.equals("Authorization", ignoreCase = true) }) {
            bearer()?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        }
        client.newCall(builder.build()).execute().use { resp ->
            resp.header("Mcp-Session-Id")?.let { sessionId = it }
            if (resp.code == 401) {
                // Say which server and that it is a sign-in problem, not a broken server.
                onUnauthorized(resp.header("WWW-Authenticate"))
                throw McpUnauthorizedException(name, resp.header("WWW-Authenticate"))
            }
            if (!resp.isSuccessful && resp.code != 202) {
                throw IllegalStateException("MCP server '$name' answered HTTP ${resp.code}")
            }
            val type = resp.header("Content-Type").orEmpty()
            val body = try { resp.body?.string().orEmpty() } catch (_: Exception) { "" }
            if (type.contains("text/event-stream")) {
                if (body.isNotBlank()) parseSse(body)
                return null
            }
            if (body.isBlank()) return null
            val obj = try { JSONObject(body) } catch (_: Exception) { return null }
            return obj
        }
    }

    /** Legacy SSE: one long GET whose events carry every reply. */
    private fun openStream() {
        streamJob = scope.launch {
            try {
                val req = Request.Builder()
                    .url(url.trim())
                    .get()
                    .header("Accept", "text/event-stream")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        alive = false
                        return@use
                    }
                    val source = resp.body?.source() ?: return@use
                    var event = ""
                    val data = StringBuilder()
                    while (isActive) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) dispatch(event.ifEmpty { "message" }, data.toString())
                                event = ""
                                data.clear()
                            }
                            line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> data.append(line.removePrefix("data:").trim())
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                alive = false
            }
        }
    }

    /** Parse a whole SSE body that arrived inside a POST response. */
    private fun parseSse(body: String) {
        var event = ""
        val data = StringBuilder()
        for (line in body.split("\n")) {
            val clean = line.trimEnd('\r')
            when {
                clean.isEmpty() -> {
                    if (data.isNotEmpty()) dispatch(event.ifEmpty { "message" }, data.toString())
                    event = ""
                    data.clear()
                }
                clean.startsWith("event:") -> event = clean.removePrefix("event:").trim()
                clean.startsWith("data:") -> data.append(clean.removePrefix("data:").trim())
            }
        }
        if (data.isNotEmpty()) dispatch(event.ifEmpty { "message" }, data.toString())
    }

    private fun dispatch(event: String, payload: String) {
        if (event == "endpoint") {
            postUrl = resolve(payload.trim())
            return
        }
        val obj = try { JSONObject(payload) } catch (_: Exception) { return }
        val id = obj.opt("id")
        val method = obj.optString("method")
        // A server-initiated REQUEST carries both an id and a method; answering it keeps the
        // server from waiting forever on sampling, elicitation or roots.
        if (method.isNotEmpty() && id != null) {
            McpServerRequests.answer(name, id, method, obj.optJSONObject("params")) { reply ->
                scope.launch { runCatching { post(reply) } }
            }
            return
        }
        if (id is Number) pending.remove(id.toInt())?.complete(obj)
    }

    private fun resolve(endpoint: String): String {
        if (endpoint.startsWith("http://") || endpoint.startsWith("https://")) return endpoint
        return try {
            okhttp3.HttpUrl.Companion.run { url.trim().toHttpUrlOrNull() }
                ?.resolve(endpoint)?.toString() ?: endpoint
        } catch (_: Exception) {
            endpoint
        }
    }
}
