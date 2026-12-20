package com.codespace.ide.agent

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * G19 (2026-12-21): the loopback redirect listener for MCP authorization (RFC 8252 section 7.3).
 *
 * Codex runs a shared listener on `http://127.0.0.1/callback` and appends a per-server callback id
 * to the redirect URI so one port can serve every server, then validates the id on the way back
 * (codex-rs/rmcp-client/src/oauth_callback.rs). This app is a phone app that signs in to one server
 * at a time, so it takes the other legal route in the same RFC: one listener per login attempt, on
 * an ephemeral port, so the PORT identifies the attempt and there is no id to forget to check.
 *
 * Plain JVM sockets, no Android and no browser: the caller launches the authorization URL however
 * it likes, and this collects the single redirect that comes back.
 */
internal class McpOAuthCallbackServer(private val path: String = McpOAuth.CALLBACK_PATH) {

    private val results = LinkedBlockingQueue<McpOAuth.CallbackResult>()
    private var server: ServerSocket? = null
    private var thread: Thread? = null

    @Volatile private var running = false

    /** The port the listener got, or 0 before [start]. */
    var port: Int = 0
        private set

    val redirectUri: String get() = "http://127.0.0.1:$port$path"

    /** Bind on loopback only: a redirect listener must never be reachable from the network. */
    fun start(): Int {
        if (running) return port
        val s = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        server = s
        port = s.localPort
        running = true
        thread = Thread({
            while (running) {
                val socket = try { s.accept() } catch (_: Exception) { break }
                try { handle(socket) } catch (_: Exception) { /* one bad request must not end the wait */ }
            }
        }, "mcp-oauth-callback").apply { isDaemon = true; start() }
        return port
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            val target = if (parts.size >= 2) parts[1] else ""
            val questionAt = target.indexOf('?')
            val requestPath = if (questionAt >= 0) target.substring(0, questionAt) else target
            val query = if (questionAt >= 0) target.substring(questionAt + 1) else ""
            if (requestPath != path) {
                respond(s.getOutputStream(), 404, "Not the callback path.")
                return
            }
            val result = McpOAuth.parseCallback(query)
            respond(s.getOutputStream(), 200, page(result))
            results.offer(result)
            running = false
            try { server?.close() } catch (_: Exception) { }
        }
    }

    private fun respond(out: OutputStream, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code ${if (code == 200) "OK" else "Not Found"}\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun page(r: McpOAuth.CallbackResult): String {
        val title = if (r.error != null) "Sign-in did not complete" else "Signed in"
        val detail = when {
            r.error != null -> r.errorDescription ?: r.error
            else -> "You can close this tab and return to VN Code."
        }
        return "<!doctype html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>$title</title><style>body{font-family:system-ui,sans-serif;margin:0;display:flex;" +
            "align-items:center;justify-content:center;min-height:100vh;background:#0d1117;color:#e6edf3;" +
            "text-align:center;padding:24px}h1{font-size:20px;margin:0 0 8px}p{color:#8b949e;margin:0}" +
            "</style></head><body><div><h1>$title</h1><p>$detail</p></div></body></html>"
    }

    /** Wait for the redirect. Null when nothing arrived in time, which is a cancelled sign-in. */
    fun await(timeoutMs: Long): McpOAuth.CallbackResult? =
        results.poll(timeoutMs, TimeUnit.MILLISECONDS)

    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) { }
        server = null
        thread?.interrupt()
        thread = null
    }
}
