package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.data.SecureTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * G19 (2026-12-21): the network half of MCP authorization.
 *
 * Shape, from the specification rather than a file I could read (Codex's discovery lives in the
 * unvendored rmcp crate): a request that comes back 401 tells us where the protected resource
 * metadata is, that document names the authorization server, that server's metadata names the
 * endpoints, we register as a native public client if we have no client id, then PKCE S256 plus a
 * loopback redirect gets a code, and the code buys a token. Tokens and the client registration are
 * kept in the app's encrypted store, per server, never in the MCP config file.
 *
 * Honest failure over silent guessing: every step that cannot be completed says which one and why,
 * and a server that needs a client id it will not register for gets told so instead of being
 * retried forever.
 */
internal object McpOAuthFlow {

    data class Outcome(val ok: Boolean, val message: String)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val formType = "application/x-www-form-urlencoded".toMediaType()

    /** Slot names are prefs keys, so they are reduced to a safe alphabet. */
    fun slotFor(server: String): String =
        "mcp_oauth_" + server.lowercase().replace(Regex("[^a-z0-9_]"), "_")

    fun clientSlotFor(server: String): String = slotFor(server) + "_client"

    private fun store(context: Context) = SecureTokenStore(context)

    fun storedTokens(context: Context, server: String): McpOAuth.Tokens? =
        runCatching { McpOAuth.decodeTokens(store(context).aiKey(slotFor(server))) }.getOrNull()

    fun clearTokens(context: Context, server: String) {
        runCatching { store(context).setAiKey(slotFor(server), null) }
        runCatching { store(context).setAiKey(clientSlotFor(server), null) }
    }

    private data class Client(val clientId: String, val clientSecret: String?, val tokenEndpoint: String, val resource: String?)

    private fun readClient(context: Context, server: String): Client? {
        val raw = runCatching { store(context).aiKey(clientSlotFor(server)) }.getOrNull() ?: return null
        return runCatching {
            val o = JSONObject(raw)
            val id = o.optString("client_id")
            val token = o.optString("token_endpoint")
            if (id.isBlank() || token.isBlank()) null
            else Client(id, o.optString("client_secret").ifBlank { null }, token, o.optString("resource").ifBlank { null })
        }.getOrNull()
    }

    private fun writeClient(context: Context, server: String, c: Client) {
        runCatching {
            store(context).setAiKey(
                clientSlotFor(server),
                JSONObject().put("client_id", c.clientId)
                    .put("client_secret", c.clientSecret ?: "")
                    .put("token_endpoint", c.tokenEndpoint)
                    .put("resource", c.resource ?: "")
                    .toString(),
            )
        }
    }

    private fun writeTokens(context: Context, server: String, t: McpOAuth.Tokens) {
        runCatching { store(context).setAiKey(slotFor(server), McpOAuth.encodeTokens(t)) }
    }

    /** GET returning status, body and the WWW-Authenticate header, never throwing on a 4xx. */
    private fun get(url: String, accept: String = "application/json"): Triple<Int, String, String?> {
        val req = Request.Builder().url(url).get().header("Accept", accept).build()
        return client.newCall(req).execute().use { resp ->
            val body = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
            Triple(resp.code, body, resp.header("WWW-Authenticate"))
        }
    }

    private fun postForm(url: String, body: String): Pair<Int, String> {
        val req = Request.Builder().url(url)
            .post(body.toRequestBody(formType))
            .header("Accept", "application/json")
            .build()
        return client.newCall(req).execute().use { resp ->
            Pair(resp.code, runCatching { resp.body?.string().orEmpty() }.getOrDefault(""))
        }
    }

    private fun postJson(url: String, body: String): Pair<Int, String> {
        val req = Request.Builder().url(url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")
            .build()
        return client.newCall(req).execute().use { resp ->
            Pair(resp.code, runCatching { resp.body?.string().orEmpty() }.getOrDefault(""))
        }
    }

    /**
     * Discover where to send the owner to sign in. Returns the metadata pointer the server itself
     * gave us, or the well-known document, and never follows a pointer off the resource's origin.
     */
    private fun discover(resourceUrl: String): Pair<McpOAuth.ResourceMetadata?, McpOAuth.Challenge?> {
        val (status, _, authHeader) = get(resourceUrl)
        val challenge = if (status == 401) McpOAuth.parseChallenge(authHeader, resourceUrl) else null
        val candidates = ArrayList<String>()
        challenge?.resourceMetadataUrl?.let { candidates.add(it) }
        candidates.addAll(McpOAuth.resourceMetadataCandidates(resourceUrl))
        for (u in candidates.distinct()) {
            val (code, body) = get(u)
            if (code in 200..299) {
                McpOAuth.parseResourceMetadata(body)?.let { return it to challenge }
            }
        }
        return null to challenge
    }

    private fun discoverServer(issuer: String): McpOAuth.ServerMetadata? {
        for (u in McpOAuth.serverMetadataCandidates(issuer)) {
            val (code, body) = get(u)
            if (code in 200..299) McpOAuth.parseServerMetadata(body)?.let { return it }
        }
        return null
    }

    /**
     * Sign in to one remote MCP server. [launch] opens the authorization URL however the caller
     * likes (the app's own browser or the system one); the redirect comes back to the loopback
     * listener this function starts first.
     */
    suspend fun signIn(
        context: Context,
        server: String,
        resourceUrl: String,
        launch: (String) -> Unit,
        timeoutMs: Long = 180_000L,
    ): Outcome = withContext(Dispatchers.IO) {
        try {
            val (resource, challenge) = discover(resourceUrl)
            val issuer = resource?.authorizationServers?.firstOrNull()
            val metadata = when {
                issuer != null -> discoverServer(issuer)
                // A server with no protected-resource document may still be its own issuer.
                else -> discoverServer(resourceUrl)
            } ?: return@withContext Outcome(
                false,
                "This server does not publish the OAuth metadata needed for sign-in " +
                    "(no protected-resource or authorization-server document). " +
                    "If it needs a key, add one as a header instead.",
            )
            if (!metadata.supportsS256()) {
                return@withContext Outcome(false, "The sign-in server offers no S256 PKCE, which MCP requires. Refusing to sign in insecurely.")
            }

            var c = readClient(context, server)
            if (c == null || c.tokenEndpoint != metadata.tokenEndpoint) {
                val endpoint = metadata.registrationEndpoint
                    ?: return@withContext Outcome(
                        false,
                        "This server needs a client id and does not support automatic registration. " +
                            "Create an OAuth client with redirect URI http://127.0.0.1/callback and add it to the server config.",
                    )
                val callback = McpOAuthCallbackServer()
                val port = callback.start()
                val redirect = callback.redirectUri
                callback.stop()
                val scope = challenge?.scope ?: resource?.scopesSupported?.joinToString(" ")
                val (code, body) = postJson(
                    endpoint,
                    McpOAuth.registrationBody(redirect, "VN Code Copilot", scope),
                )
                val reg = McpOAuth.parseRegistration(body)
                    ?: return@withContext Outcome(false, "Registration was refused by the sign-in server (HTTP $code).")
                c = Client(reg.clientId, reg.clientSecret, metadata.tokenEndpoint, resource?.resource ?: resourceUrl)
                writeClient(context, server, c)
            }

            val listener = McpOAuthCallbackServer()
            listener.start()
            try {
                val pkce = McpOAuth.newPkce()
                val state = McpOAuth.newState()
                val scope = challenge?.scope ?: resource?.scopesSupported?.joinToString(" ")
                val authUrl = McpOAuth.authorizeUrl(
                    metadata, c.clientId, listener.redirectUri, pkce, state, scope,
                    c.resource ?: resourceUrl,
                )
                launch(authUrl)
                val result = listener.await(timeoutMs)
                    ?: return@withContext Outcome(false, "Sign-in was not completed (no response from the browser).")
                if (result.error != null) {
                    return@withContext Outcome(false, "Sign-in was refused: ${result.errorDescription ?: result.error}")
                }
                val code = result.code
                    ?: return@withContext Outcome(false, "The sign-in response carried no code.")
                if (result.state != state) {
                    return@withContext Outcome(false, "The sign-in response did not match this attempt, so it was discarded.")
                }
                val (status, body) = postForm(
                    c.tokenEndpoint,
                    McpOAuth.tokenRequestBody(code, pkce.verifier, listener.redirectUri, c.clientId, c.clientSecret, c.resource),
                )
                val tokens = McpOAuth.parseTokenResponse(body, System.currentTimeMillis())
                    ?: return@withContext Outcome(false, "The token exchange was refused (HTTP $status).")
                writeTokens(context, server, tokens)
                Outcome(true, "Signed in. The token is stored encrypted and refreshes itself.")
            } finally {
                listener.stop()
            }
        } catch (e: Exception) {
            Outcome(false, "Sign-in failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Use the refresh token we hold. Returns null on success, or why it could not. */
    suspend fun refresh(context: Context, server: String): String? = withContext(Dispatchers.IO) {
        val tokens = storedTokens(context, server) ?: return@withContext "no token stored"
        val refresh = tokens.refreshToken ?: return@withContext "the token has no refresh token"
        val c = readClient(context, server) ?: return@withContext "no client registration stored"
        try {
            val (status, body) = postForm(
                c.tokenEndpoint,
                McpOAuth.refreshRequestBody(refresh, c.clientId, c.clientSecret, c.resource),
            )
            val fresh = McpOAuth.parseTokenResponse(body, System.currentTimeMillis())
                ?: return@withContext "refresh refused (HTTP $status)"
            // A refresh that does not return a new refresh token keeps the old one.
            writeTokens(context, server, fresh.copy(refreshToken = fresh.refreshToken ?: refresh))
            null
        } catch (e: Exception) {
            e.message ?: "refresh failed"
        }
    }
}
