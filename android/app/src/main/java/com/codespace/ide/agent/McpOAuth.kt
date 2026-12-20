package com.codespace.ide.agent

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * G19 (2026-12-21): MCP authorization, the last of the six Codex gaps.
 *
 * Read first, in source, before writing any of this:
 *  - codex-rs/rmcp-client/src/www_authenticate.rs parses the 401 challenge. Only a `Bearer`
 *    challenge counts; only two parameters are kept, `resource_metadata` and `scope`; the
 *    metadata pointer must be http/https AND the SAME ORIGIN as the resource, resolved against
 *    the resource URL when it is relative, so a hostile server cannot send discovery to a
 *    third-party host.
 *  - codex-rs/rmcp-client/src/oauth_client_registration.rs does dynamic client registration
 *    against the authorization server's `registration_endpoint`, advertising the callback as a
 *    native redirect (http on 127.0.0.1 with a real port) and appending a per-server callback id.
 *  - codex-rs/rmcp-client/src/oauth.rs stores credentials per server, refreshes with a 30 second
 *    skew (REFRESH_SKEW_MILLIS = 30_000) and treats a token whose issuer does not match as
 *    unusable.
 *  - The metadata discovery ORDER itself lives in the rmcp crate, which is not vendored in this
 *    checkout, so that part follows the MCP authorization specification (2025-06-18, RFC 9728
 *    protected-resource metadata then RFC 8414 authorization-server metadata) rather than a file
 *    I could read. Stated here so the difference between ported and specified is on the record.
 *
 * Deliberate divergence, one: Codex appends a callback id to the redirect URI so a single shared
 * listener can serve many servers, and requires the authorization server to advertise RFC 9207
 * issuer identification when a shared listener is used. This app runs one loopback listener per
 * login attempt on its own port, so the port already identifies the attempt and no callback id is
 * needed. Same protection, one moving part fewer.
 *
 * Everything here is pure: no network, no Android, no clock. The caller passes the time.
 */
internal object McpOAuth {

    /** Codex's REFRESH_SKEW_MILLIS: refresh this long before the token actually expires. */
    const val REFRESH_SKEW_MS = 30_000L

    /** RFC 8252 native apps: loopback redirect. The port is chosen per login attempt. */
    const val CALLBACK_PATH = "/callback"

    data class Challenge(val resourceMetadataUrl: String?, val scope: String?)

    data class ResourceMetadata(
        val resource: String?,
        val authorizationServers: List<String>,
        val scopesSupported: List<String>,
    )

    data class ServerMetadata(
        val issuer: String?,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String?,
        val scopesSupported: List<String>,
        val codeChallengeMethods: List<String>,
    ) {
        /** The spec requires PKCE; a server that offers only `plain` is not usable safely. */
        fun supportsS256(): Boolean = codeChallengeMethods.isEmpty() || codeChallengeMethods.any {
            it.equals("S256", ignoreCase = true)
        }
    }

    data class Registration(val clientId: String, val clientSecret: String?)

    data class Tokens(
        val accessToken: String,
        val refreshToken: String?,
        val expiresAtMs: Long?,
    ) {
        fun usable(nowMs: Long): Boolean =
            accessToken.isNotBlank() && (expiresAtMs == null || nowMs < expiresAtMs - REFRESH_SKEW_MS)
    }

    data class Pkce(val verifier: String, val challenge: String)

    // ── the 401 challenge ────────────────────────────────────────────────────

    /**
     * Read `WWW-Authenticate` the way Codex reads it. Returns null when the header is absent or
     * carries no Bearer challenge with something usable in it.
     */
    fun parseChallenge(header: String?, resourceUrl: String): Challenge? {
        if (header.isNullOrBlank()) return null
        val resource = runCatching { URI(resourceUrl.trim()) }.getOrNull() ?: return null
        var metadata: String? = null
        var scope: String? = null
        var sawBearer = false
        for (raw in splitChallenges(header)) {
            val first = raw.trim().split(Regex("\\s+"), limit = 2)
            if (first.isEmpty() || !first[0].equals("Bearer", ignoreCase = true)) continue
            sawBearer = true
            val rest = if (first.size > 1) first[1] else ""
            for ((name, value) in params(rest)) {
                when {
                    name.equals("resource_metadata", ignoreCase = true) -> {
                        val v = value.trim()
                        if (v.isEmpty()) continue
                        // A pointer may be absolute or relative; a relative one is resolved
                        // against the resource (Codex's www_authenticate.rs does the same join).
                        val parsed = runCatching { URI(v) }.getOrNull() ?: continue
                        val resolved = if (parsed.isAbsolute) parsed else
                            runCatching { resource.resolve(parsed) }.getOrNull() ?: continue
                        val scheme = resolved.scheme?.lowercase()
                        if (scheme != "http" && scheme != "https") continue
                        // Same origin as the resource, or it is not our metadata to follow.
                        if (resolved.scheme != resource.scheme) continue
                        if (resolved.host != resource.host) continue
                        if (portOf(resolved) != portOf(resource)) continue
                        metadata = resolved.toString()
                    }
                    name.equals("scope", ignoreCase = true) -> scope = value.trim().ifBlank { null }
                }
            }
        }
        if (!sawBearer) return null
        if (metadata == null && scope == null) return null
        return Challenge(metadata, scope)
    }

    /** `Bearer a=1, b="x, y", Bearer c=2` becomes one segment per challenge. */
    private fun splitChallenges(header: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < header.length) {
            val c = header[i]
            when {
                c == '"' -> { quoted = !quoted; cur.append(c) }
                !quoted && (c == ' ' || c == '\t') -> {
                    val rest = header.substring(i).trimStart()
                    if (rest.startsWith("Bearer", ignoreCase = true) || rest.startsWith("Basic", ignoreCase = true) ||
                        rest.startsWith("Digest", ignoreCase = true)
                    ) {
                        if (cur.isNotBlank()) out.add(cur.toString())
                        cur.setLength(0)
                        while (i < header.length && (header[i] == ' ' || header[i] == '\t')) i++
                        continue
                    }
                    cur.append(c)
                }
                else -> cur.append(c)
            }
            i++
        }
        if (cur.isNotBlank()) out.add(cur.toString())
        return out
    }

    /** `a=1, b="x,y"` into pairs, quoted values unquoted, unquoted values taken whole. */
    private fun params(s: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var i = 0
        while (i < s.length) {
            while (i < s.length && (s[i] == ',' || s[i] == ' ' || s[i] == '\t')) i++
            val eq = s.indexOf('=', i)
            if (eq < 0) break
            val name = s.substring(i, eq).trim().substringAfterLast(' ')
            var j = eq + 1
            while (j < s.length && s[j] == ' ') j++
            val value: String
            if (j < s.length && s[j] == '"') {
                val sb = StringBuilder()
                j++
                while (j < s.length && s[j] != '"') {
                    if (s[j] == '\\' && j + 1 < s.length) { sb.append(s[j + 1]); j += 2 } else { sb.append(s[j]); j++ }
                }
                j++ // closing quote
                value = sb.toString()
            } else {
                val comma = s.indexOf(',', j).let { if (it < 0) s.length else it }
                value = s.substring(j, comma).trim()
                j = comma
            }
            if (name.isNotEmpty()) out.add(name to value)
            i = j
        }
        return out
    }

    private fun portOf(u: URI): Int = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80

    // ── discovery ────────────────────────────────────────────────────────────

    /**
     * Where to look for the protected resource metadata when the 401 carried no pointer.
     * RFC 9728: the well-known path goes BEFORE the resource path.
     */
    fun resourceMetadataCandidates(resourceUrl: String): List<String> {
        val u = runCatching { URI(resourceUrl.trim()) }.getOrNull() ?: return emptyList()
        val scheme = u.scheme ?: return emptyList()
        val host = u.host ?: return emptyList()
        val port = if (u.port > 0) ":${u.port}" else ""
        val base = "$scheme://$host$port"
        val path = (u.path ?: "").trimEnd('/')
        val out = ArrayList<String>()
        if (path.isEmpty()) {
            out.add("$base/.well-known/oauth-protected-resource")
        } else {
            out.add("$base/.well-known/oauth-protected-resource$path")
            out.add("$base/.well-known/oauth-protected-resource")
        }
        return out
    }

    /** RFC 8414 first, then OIDC discovery, each with the path-suffixed variant. */
    fun serverMetadataCandidates(issuer: String): List<String> {
        val u = runCatching { URI(issuer.trim()) }.getOrNull() ?: return emptyList()
        val scheme = u.scheme ?: return emptyList()
        val host = u.host ?: return emptyList()
        val port = if (u.port > 0) ":${u.port}" else ""
        val base = "$scheme://$host$port"
        val path = (u.path ?: "").trimEnd('/')
        val out = ArrayList<String>()
        out.add("$base/.well-known/oauth-authorization-server$path")
        out.add("$base/.well-known/openid-configuration$path")
        if (path.isNotEmpty()) {
            out.add("$base/.well-known/oauth-authorization-server")
            out.add("$base/.well-known/openid-configuration")
        }
        return out
    }

    fun parseResourceMetadata(json: String): ResourceMetadata? = runCatching {
        val o = JSONObject(json)
        val servers = ArrayList<String>()
        o.optJSONArray("authorization_servers")?.let { a ->
            for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { servers.add(it) }
        }
        ResourceMetadata(
            o.optString("resource").ifBlank { null },
            servers,
            strings(o.optJSONArray("scopes_supported")),
        )
    }.getOrNull()

    fun parseServerMetadata(json: String): ServerMetadata? = runCatching {
        val o = JSONObject(json)
        val auth = o.optString("authorization_endpoint")
        val token = o.optString("token_endpoint")
        if (auth.isBlank() || token.isBlank()) return@runCatching null
        ServerMetadata(
            issuer = o.optString("issuer").ifBlank { null },
            authorizationEndpoint = auth,
            tokenEndpoint = token,
            registrationEndpoint = o.optString("registration_endpoint").ifBlank { null },
            scopesSupported = strings(o.optJSONArray("scopes_supported")),
            codeChallengeMethods = strings(o.optJSONArray("code_challenge_methods_supported")),
        )
    }.getOrNull()

    private fun strings(a: org.json.JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>(a.length())
        for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
        return out
    }

    // ── dynamic client registration (RFC 7591) ───────────────────────────────

    fun registrationBody(redirectUri: String, clientName: String, scope: String?): String {
        val o = JSONObject()
            .put("client_name", clientName)
            .put("redirect_uris", org.json.JSONArray().put(redirectUri))
            .put("grant_types", org.json.JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", org.json.JSONArray().put("code"))
            // A native app cannot keep a secret, so it registers as a public client.
            .put("token_endpoint_auth_method", "none")
        if (!scope.isNullOrBlank()) o.put("scope", scope)
        return o.toString()
    }

    fun parseRegistration(json: String): Registration? = runCatching {
        val o = JSONObject(json)
        val id = o.optString("client_id")
        if (id.isBlank()) return@runCatching null
        Registration(id, o.optString("client_secret").ifBlank { null })
    }.getOrNull()

    // ── PKCE (RFC 7636) ──────────────────────────────────────────────────────

    fun newPkce(random: SecureRandom = SecureRandom()): Pkce {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        val verifier = b64url(bytes)
        return Pkce(verifier, b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
    }

    /** State is its own random value: it is what stops a swapped code being accepted. */
    fun newState(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return b64url(bytes)
    }

    fun b64url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun authorizeUrl(
        metadata: ServerMetadata,
        clientId: String,
        redirectUri: String,
        pkce: Pkce,
        state: String,
        scope: String?,
        resource: String?,
    ): String {
        val sb = StringBuilder(metadata.authorizationEndpoint)
        val params = ArrayList<Pair<String, String>>()
        params.add("response_type" to "code")
        params.add("client_id" to clientId)
        params.add("redirect_uri" to redirectUri)
        params.add("code_challenge" to pkce.challenge)
        params.add("code_challenge_method" to "S256")
        params.add("state" to state)
        if (!scope.isNullOrBlank()) params.add("scope" to scope)
        // RFC 8707: tell the authorization server which resource the token is for, so a token
        // minted here cannot be replayed against a different server.
        if (!resource.isNullOrBlank()) params.add("resource" to resource)
        sb.append(if (metadata.authorizationEndpoint.contains('?')) '&' else '?')
        sb.append(params.joinToString("&") { enc(it.first) + "=" + enc(it.second) })
        return sb.toString()
    }

    private fun enc(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    // ── tokens ───────────────────────────────────────────────────────────────

    fun tokenRequestBody(
        code: String,
        verifier: String,
        redirectUri: String,
        clientId: String,
        clientSecret: String?,
        resource: String?,
    ): String {
        val sb = StringBuilder()
        fun add(k: String, v: String) {
            if (sb.isNotEmpty()) sb.append('&')
            sb.append(enc(k)).append('=').append(enc(v))
        }
        add("grant_type", "authorization_code")
        add("code", code)
        add("code_verifier", verifier)
        add("redirect_uri", redirectUri)
        add("client_id", clientId)
        if (!clientSecret.isNullOrBlank()) add("client_secret", clientSecret)
        if (!resource.isNullOrBlank()) add("resource", resource)
        return sb.toString()
    }

    fun refreshRequestBody(refreshToken: String, clientId: String, clientSecret: String?, resource: String?): String {
        val sb = StringBuilder()
        fun add(k: String, v: String) {
            if (sb.isNotEmpty()) sb.append('&')
            sb.append(enc(k)).append('=').append(enc(v))
        }
        add("grant_type", "refresh_token")
        add("refresh_token", refreshToken)
        add("client_id", clientId)
        if (!clientSecret.isNullOrBlank()) add("client_secret", clientSecret)
        if (!resource.isNullOrBlank()) add("resource", resource)
        return sb.toString()
    }

    fun parseTokenResponse(json: String, nowMs: Long): Tokens? = runCatching {
        val o = JSONObject(json)
        val access = o.optString("access_token")
        if (access.isBlank()) return@runCatching null
        val expiresIn = if (o.has("expires_in")) o.optLong("expires_in") else -1L
        Tokens(
            accessToken = access,
            refreshToken = o.optString("refresh_token").ifBlank { null },
            // A server that sends no lifetime gets no expiry: it is used until it is refused,
            // which is honest, rather than being given a made-up lifetime.
            expiresAtMs = if (expiresIn > 0) nowMs + expiresIn * 1000L else null,
        )
    }.getOrNull()

    /** Persisted as one JSON object in the encrypted store, keyed per server. */
    fun encodeTokens(t: Tokens): String = JSONObject()
        .put("access_token", t.accessToken)
        .put("refresh_token", t.refreshToken ?: "")
        .put("expires_at", t.expiresAtMs ?: 0L)
        .toString()

    fun decodeTokens(json: String?): Tokens? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(json)
            val access = o.optString("access_token")
            if (access.isBlank()) return@runCatching null
            Tokens(
                access,
                o.optString("refresh_token").ifBlank { null },
                o.optLong("expires_at").takeIf { it > 0 },
            )
        }.getOrNull()
    }

    /**
     * What to do with a token we hold. `REFRESH` when it is missing, expired or inside the skew;
     * `USE` when it is good. A 401 from the server always wins over this and forces one refresh.
     */
    enum class TokenAction { USE, REFRESH, LOGIN }

    fun decide(tokens: Tokens?, nowMs: Long): TokenAction = when {
        tokens == null || tokens.accessToken.isBlank() -> TokenAction.LOGIN
        tokens.usable(nowMs) -> TokenAction.USE
        tokens.refreshToken.isNullOrBlank() -> TokenAction.LOGIN
        else -> TokenAction.REFRESH
    }

    /** Pull the code (or the error) out of the loopback callback's query string. */
    data class CallbackResult(val code: String?, val state: String?, val error: String?, val errorDescription: String?)

    fun parseCallback(query: String?): CallbackResult {
        val map = HashMap<String, String>()
        (query ?: "").split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val i = pair.indexOf('=')
            if (i <= 0) return@forEach
            val k = java.net.URLDecoder.decode(pair.substring(0, i), "UTF-8")
            val v = java.net.URLDecoder.decode(pair.substring(i + 1), "UTF-8")
            map[k] = v
        }
        return CallbackResult(
            map["code"]?.ifBlank { null },
            map["state"]?.ifBlank { null },
            map["error"]?.ifBlank { null },
            map["error_description"]?.ifBlank { null },
        )
    }
}
