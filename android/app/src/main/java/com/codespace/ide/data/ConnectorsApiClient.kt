package com.codespace.ide.data

import com.codespace.ide.BuildConfig

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Thin client for the real backend OAuth Connectors API (backend/src/connectors/ (TypeScript files) on
 * Railway). Replaces the old AgentConnectorManager OOB-flow logic, which never worked
 * (Google killed the OOB flow in 2022 and there was never a real code->token exchange).
 *
 * The backend holds client secrets and does the token exchange server-side — this client
 * only ever sends/receives the app's own JWT (from SecureTokenStore.lastAccessToken) and
 * short-lived provider tokens never touch the Android app directly.
 *
 * Deliberately blocking/synchronous (uses OkHttp's execute(), not enqueue()) so it can be
 * called both from suspend Compose code (wrap in withContext(Dispatchers.IO)) and from
 * AgentTools.executeTool(), which is a plain synchronous function already expected to run
 * off the main thread.
 */
object ConnectorsApiClient {

    /**
     * OG05 (2026-09-27): sentinel stored in the refresh-token slot when login fell
     * back to a raw Firebase ID token because the backend was unreachable. Such a
     * session can NEVER refresh — /auth/refresh only accepts real backend refresh
     * tokens. Recognized by [executeWithRefresh] to skip the doomed call and give
     * the one hint that actually fixes it: sign in again.
     */
    const val LOCAL_FALLBACK_REFRESH_TOKEN = "local-fallback-offline-login"

    // IG12 (2026-09-27): single source of truth — the backend URL was hardcoded in
    // SIX places and the Railway→Render migration already proved that drifts silently.
    // BuildConfig.API_BASE_URL (per-flavor: dev points at the emulator, prod at Render)
    // is now the ONLY authority; the other copies were deleted or now derive from it.
    val API_BASE = BuildConfig.API_BASE_URL

    data class ConnectorStatus(
        val id: String,
        val name: String,
        val connected: Boolean,
        val configured: Boolean,
        val scope: String?,
        /** Phase 1 (Item 4): 'oauth' = browser consent flow, 'pat' = paste an API token. */
        val authType: String = "oauth",
        val tokenHelpUrl: String? = null,
        val tokenHint: String? = null,
        /** G23: what it does and its shelf, the two listing fields Codex's AppInfo carries. */
        val description: String = "",
        val category: String = "",
    )

    /**
     * 2026-12-14 (owner): "I don't want it to timeout at first, I want it to be always available".
     * The auth-URL call is the FIRST thing a Connect tap does, against a backend that may be cold,
     * so 15s connect and 20s read was a cold-start coin toss on a mobile network. Bounds are now
     * generous, a transient failure is retried once (see [ConnectorsRetry]), and the URL is never
     * cached: an OAuth state/PKCE pair expires, so a cached link would fail later instead of sooner.
     */

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val JSON = "application/json; charset=utf-8".toMediaType()

    /**
     * FIX (Batch H 401): this client bypasses AppModule's auth interceptor, so an
     * expired access token surfaced as a hard 401 (Connectors Hub showed the red
     * UNAUTHORIZED error + fallback rows even while the user looked signed in —
     * the rest of the app silently refreshes, only this client didn't).
     * On HTTP 401, attempt ONE /auth/refresh with the stored refresh token, persist
     * the new pair to SecureTokenStore, and retry the original request.
     * context == null skips refresh (callers without a Context keep old behavior).
     */
    /**
     * One retry for a transient GET failure, with a short backoff. This is what makes a cold backend
     * stop being a timeout on the first tap: the second attempt usually lands on a warm instance.
     */
    private fun executeRetrying(request: Request): okhttp3.Response {
        var attempt = 0
        val isGet = request.method == "GET"
        while (true) {
            attempt++
            try {
                val resp = client.newCall(request).execute()
                if (ConnectorsRetry.shouldRetry(attempt, isGet, resp.code, false)) {
                    resp.close()
                    Thread.sleep(ConnectorsRetry.BACKOFF_MS * attempt)
                    continue
                }
                return resp
            } catch (io: java.io.IOException) {
                if (!ConnectorsRetry.shouldRetry(attempt, isGet, null, true)) throw ConnectorsUnreachable(io)
                Thread.sleep(ConnectorsRetry.BACKOFF_MS * attempt)
            }
        }
    }

    private fun executeWithRefresh(context: Context?, accessToken: String, request: Request): okhttp3.Response {
        val first = executeRetrying(request)
        if (first.code != 401 || context == null) return first
        first.close()

        // OG05: the offline-fallback sentinel can never be refreshed by /auth/refresh, because
        // it is not a real backend token. This check MUST stay OUTSIDE the try below: while it
        // lived inside it, the catch-all swallowed the error and the code replayed the dead
        // token, so the owner saw an endless 401 with no explanation instead of the one message
        // that actually fixes it. All five callers wrap this in runCatching, so throwing here
        // surfaces as a failed Result with this text, never a crash.
        val store = SecureTokenStore(context)
        val storedRefresh = store.refreshToken?.takeIf { it.isNotBlank() }
        if (storedRefresh == LOCAL_FALLBACK_REFRESH_TOKEN) {
            error("Signed in OFFLINE (backend unreachable at login) — Connectors need a fresh sign-in. Sign out, then sign in again.")
        }
        if (storedRefresh == null) return client.newCall(request).execute()

        var newAccess: String? = null
        try {
            val refreshReq = Request.Builder()
                .url("$API_BASE/auth/refresh")
                .post("{\"refreshToken\":\"$storedRefresh\"}".toRequestBody(JSON))
                .build()
            client.newCall(refreshReq).execute().use { rr ->
                if (!rr.isSuccessful) return client.newCall(request).execute()
                val o = JSONObject(rr.body?.string().orEmpty())
                val access = o.optString("accessToken").takeIf { it.isNotBlank() }
                val newRefresh = o.optString("refreshToken").takeIf { it.isNotBlank() }
                if (access != null) {
                    store.lastAccessToken = access
                    if (newRefresh != null) store.refreshToken = newRefresh
                    newAccess = access
                }
            }
        } catch (_: Exception) {
            // Refresh failed — fall through and replay with the original (stale) token
        }
        val token = newAccess ?: accessToken
        val retry = request.newBuilder().header("Authorization", "Bearer $token").build()
        return client.newCall(retry).execute()
    }

    /** GET /connectors — status per service (connected/configured/scope). */
    fun fetchStatus(accessToken: String, context: Context? = null): Result<List<ConnectorStatus>> = runCatching {
        val req = Request.Builder()
            .url("$API_BASE/connectors")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        executeWithRefresh(context, accessToken, req).use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: ${bodyStr.take(300)}")
            val arr = JSONArray(bodyStr)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ConnectorStatus(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    connected = o.optBoolean("connected", false),
                    configured = o.optBoolean("configured", false),
                    scope = if (o.isNull("scope")) null else o.optString("scope"),
                    description = o.optString("description"),
                    category = o.optString("category"),
                    authType = o.optString("authType", "oauth"),
                    tokenHelpUrl = if (o.isNull("tokenHelpUrl")) null else o.optString("tokenHelpUrl"),
                    tokenHint = if (o.isNull("tokenHint")) null else o.optString("tokenHint"),
                )
            }
        }
    }

    /**
     * GET the absolute OAuth callback URL (code + state) — OAUTH-CALLBACK-FIX
     * (2026-09-10): the in-app WebView used to intercept the callback with
     * shouldOverrideUrlLoading() returning true, which CANCELS the navigation —
     * the backend never received the authorization code, the token exchange never
     * ran, and the Hub row never flipped to Connected even though the consent
     * screen completed. No auth header: the callback is a public endpoint; the
     * signed `state` param identifies the user (minted by the backend in auth-url).
     * Returns the backend's {ok, message} so the Hub can toast real failures
     * instead of silently showing a still-disconnected row.
     */
    // IG07 (2026-09-27): completeOAuthCallback DELETED — it existed ONLY to deliver
    // the callback URL the in-app WebView canceled; the external-browser flow delivers
    // the callback to the backend directly. Zero callers remain.

    fun fetchAuthUrl(accessToken: String, service: String, context: Context? = null): Result<String> = runCatching {
        val req = Request.Builder()
            .url("$API_BASE/connectors/$service/auth-url")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        executeWithRefresh(context, accessToken, req).use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(bodyStr).optString("message") }.getOrNull()
                error(msg?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}: ${bodyStr.take(300)}")
            }
            JSONObject(bodyStr).getString("authUrl")
        }
    }

    /** POST /connectors/{service}/token — store a PAT-type connector's API token (encrypted server-side). */
    fun savePat(accessToken: String, service: String, pat: String, context: Context? = null): Result<Unit> = runCatching {
        val payload = JSONObject().put("pat", pat)
        val req = Request.Builder()
            .url("$API_BASE/connectors/$service/token")
            .header("Authorization", "Bearer $accessToken")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        executeWithRefresh(context, accessToken, req).use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(bodyStr).optString("message") }.getOrNull()
                error(msg?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}: ${bodyStr.take(300)}")
            }
        }
    }

    /** DELETE /connectors/{service} — disconnect + best-effort revoke. */
    fun disconnect(accessToken: String, service: String, context: Context? = null): Result<Unit> = runCatching {
        val req = Request.Builder()
            .url("$API_BASE/connectors/$service")
            .header("Authorization", "Bearer $accessToken")
            .delete()
            .build()
        executeWithRefresh(context, accessToken, req).use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.body?.string().orEmpty().take(300)}")
        }
    }

    /** POST /connectors/{service}/call — proxy an authenticated API call to the connected service. */
    fun proxyCall(
        accessToken: String,
        service: String,
        method: String,
        path: String,
        body: String?,
        context: Context? = null,
    ): Result<String> = runCatching {
        val payload = JSONObject().apply {
            put("method", method.uppercase())
            put("path", path)
            if (!body.isNullOrBlank()) {
                put("body", runCatching { JSONObject(body) }.getOrElse { JSONObject().put("raw", body) })
            }
        }
        val req = Request.Builder()
            .url("$API_BASE/connectors/$service/call")
            .header("Authorization", "Bearer $accessToken")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        executeWithRefresh(context, accessToken, req).use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: ${bodyStr.take(2000)}")
            bodyStr
        }
    }
}

/**
 * The retry rule, separated from the client so it is asserted without a server.
 *
 * One retry, GET only, and only for a transient failure: a connection error, a timeout, or
 * 502/503/504. A POST is never retried blind, because repeating a side effect whose answer was lost
 * is exactly what the uncertainty rule forbids.
 */
internal object ConnectorsRetry {
    const val MAX_ATTEMPTS = 2
    const val BACKOFF_MS = 700L

    fun shouldRetry(attempt: Int, isGet: Boolean, code: Int?, ioFailure: Boolean): Boolean {
        if (!isGet) return false
        if (attempt >= MAX_ATTEMPTS) return false
        if (ioFailure) return true
        return code == 502 || code == 503 || code == 504
    }
}

/** A connection that produced no answer, said plainly instead of surfacing as a bare timeout. */
class ConnectorsUnreachable(cause: Throwable) : java.io.IOException(
    "the connector service did not answer (" + (cause.message ?: "no response") + ")", cause,
)
