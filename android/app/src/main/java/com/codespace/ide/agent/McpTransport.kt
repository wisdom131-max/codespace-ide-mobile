package com.codespace.ide.agent

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * 2026-12-19 (owner): "MCP HTTP and SSE transports with sampling and elicitation, all at once".
 *
 * The surface every MCP transport exposes, so the manager never has to care which wire a server
 * speaks. The stdio session and the HTTP session both implement this, and every call site keeps
 * asking for the same things: start, initialize, request, notify, stop, alive.
 */
interface McpTransport {
    val alive: Boolean
    val initialized: Boolean
    fun start(context: Context)
    suspend fun initialize()
    suspend fun request(method: String, params: JSONObject, timeoutMs: Long): JSONObject
    fun notify(method: String, params: JSONObject)
    fun stop()
}

/**
 * Sampling and elicitation are REQUESTS THAT COME BACK FROM THE SERVER, which is why they are
 * handlers rather than tools: sampling asks this app's model to complete something, elicitation
 * asks the human a question. Both are registered here so either transport answers identically,
 * and an unregistered handler is answered with the protocol's own method-not-found instead of
 * being left to hang.
 */
object McpServerRequests {

    /** server name + the sampling params -> the completion text, or null to refuse. */
    var sampling: (suspend (server: String, params: JSONObject) -> String?)? = null

    /** server name + message + optional schema -> the user's answer, or null to decline. */
    var elicitation: (suspend (server: String, message: String, schema: JSONObject?) -> String?)? = null

    private val scope = CoroutineScope(Dispatchers.IO)

    /**
     * One place that turns a server-initiated request into a JSON-RPC reply, used by both
     * transports. [send] writes the finished reply back over whichever wire is in use.
     *
     * Rules: roots and ping answer immediately; sampling and elicitation answer when their handler
     * finishes, never blocking the reader thread; anything else is refused by name so the server
     * knows the method is unsupported rather than unanswered.
     */
    fun answer(
        server: String,
        id: Any?,
        method: String,
        params: JSONObject?,
        send: (String) -> Unit,
    ) {
        fun reply(result: JSONObject) {
            send(JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result).toString())
        }

        fun refuse(message: String) {
            send(
                JSONObject().put("jsonrpc", "2.0").put("id", id)
                    .put("error", JSONObject().put("code", -32601).put("message", message))
                    .toString(),
            )
        }

        when (method) {
            "roots/list" -> reply(JSONObject().put("roots", JSONArray()))
            "ping" -> reply(JSONObject())
            "sampling/createMessage" -> {
                val handler = sampling
                if (handler == null) {
                    refuse("This app has no sampling handler registered, so it cannot complete for the server.")
                    return
                }
                scope.launch {
                    val text = try {
                        handler(server, params ?: JSONObject())
                    } catch (e: Exception) {
                        null
                    }
                    if (text == null) {
                        refuse("Sampling was declined for $server.")
                    } else {
                        reply(
                            JSONObject()
                                .put("role", "assistant")
                                .put("model", "codespace-ide")
                                .put(
                                    "content",
                                    JSONObject().put("type", "text").put("text", text),
                                ),
                        )
                    }
                }
            }
            "elicitation/create" -> {
                val handler = elicitation
                if (handler == null) {
                    refuse("This app has no elicitation handler registered, so it cannot ask the user.")
                    return
                }
                scope.launch {
                    val message = params?.optString("message").orEmpty()
                    val schema = params?.optJSONObject("requestedSchema")
                    val answer = try {
                        handler(server, message, schema)
                    } catch (e: Exception) {
                        null
                    }
                    if (answer == null) {
                        reply(JSONObject().put("action", "decline"))
                    } else {
                        reply(
                            JSONObject()
                                .put("action", "accept")
                                .put("content", JSONObject().put("value", answer)),
                        )
                    }
                }
            }
            else -> refuse("Method not supported by this client: $method")
        }
    }
}
