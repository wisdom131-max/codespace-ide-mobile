package com.codespace.ide.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/**
 * G19 (2026-12-21): MCP authorization, the last of the six Codex gaps.
 *
 * The challenge parsing rules are ported from codex-rs/rmcp-client/src/www_authenticate.rs (Bearer
 * only, resource_metadata and scope only, same-origin metadata pointer, relative resolved against
 * the resource). The discovery ORDER is the MCP authorization spec, because Codex's lives in the
 * rmcp crate which is not vendored here. Both are pinned below.
 */
class McpOAuthTest {

    private val resource = "https://mcp.example.com/rpc"

    // ── the 401 challenge ────────────────────────────────────────────────────

    @Test
    fun aBearerChallengeWithAPointerIsRead() {
        val c = McpOAuth.parseChallenge(
            "Bearer resource_metadata=\"https://mcp.example.com/.well-known/oauth-protected-resource\"",
            resource,
        )
        assertNotNull(c)
        assertEquals("https://mcp.example.com/.well-known/oauth-protected-resource", c!!.resourceMetadataUrl)
    }

    @Test
    fun scopeIsKeptBesideThePointer() {
        val c = McpOAuth.parseChallenge(
            "Bearer resource_metadata=\"https://mcp.example.com/meta\", scope=\"mcp:read mcp:write\"",
            resource,
        )
        assertEquals("mcp:read mcp:write", c!!.scope)
    }

    @Test
    fun aPointerToAnotherOriginIsRefused() {
        val c = McpOAuth.parseChallenge(
            "Bearer resource_metadata=\"https://attacker.example/meta\"",
            resource,
        )
        assertNull("a hostile pointer must not be followed", c?.resourceMetadataUrl)
    }

    @Test
    fun aRelativePointerIsResolvedAgainstTheResource() {
        val c = McpOAuth.parseChallenge("Bearer resource_metadata=\"/meta\"", resource)
        assertEquals("https://mcp.example.com/meta", c!!.resourceMetadataUrl)
    }

    @Test
    fun aDifferentPortIsADifferentOrigin() {
        val c = McpOAuth.parseChallenge(
            "Bearer resource_metadata=\"https://mcp.example.com:8443/meta\"",
            resource,
        )
        assertNull(c?.resourceMetadataUrl)
    }

    @Test
    fun aNonBearerChallengeIsNotOurLogin() {
        assertNull(McpOAuth.parseChallenge("Basic realm=\"x\"", resource))
        assertNull(McpOAuth.parseChallenge("", resource))
        assertNull(McpOAuth.parseChallenge(null, resource))
    }

    @Test
    fun anUnquotedPointerIsAcceptedBecauseRealServersSendOne() {
        val c = McpOAuth.parseChallenge("Bearer resource_metadata=https://mcp.example.com/meta", resource)
        assertEquals("https://mcp.example.com/meta", c!!.resourceMetadataUrl)
    }

    // ── discovery ────────────────────────────────────────────────────────────

    @Test
    fun resourceMetadataIsLookedForBeforeTheResourcePath() {
        val candidates = McpOAuth.resourceMetadataCandidates("https://mcp.example.com/v1/rpc")
        assertEquals("https://mcp.example.com/.well-known/oauth-protected-resource/v1/rpc", candidates[0])
        assertEquals("https://mcp.example.com/.well-known/oauth-protected-resource", candidates[1])
    }

    @Test
    fun aRootResourceHasOneCandidate() {
        assertEquals(
            listOf("https://mcp.example.com/.well-known/oauth-protected-resource"),
            McpOAuth.resourceMetadataCandidates("https://mcp.example.com"),
        )
    }

    @Test
    fun authorizationServerMetadataTriesRfc8414ThenOidc() {
        val c = McpOAuth.serverMetadataCandidates("https://auth.example.com/tenant1")
        assertEquals("https://auth.example.com/.well-known/oauth-authorization-server/tenant1", c[0])
        assertEquals("https://auth.example.com/.well-known/openid-configuration/tenant1", c[1])
        assertTrue("and the bare paths as a fallback", c.any { it.endsWith("/.well-known/oauth-authorization-server") })
    }

    @Test
    fun theProtectedResourceNamesItsAuthorizationServer() {
        val m = McpOAuth.parseResourceMetadata(
            """{"resource":"https://mcp.example.com/rpc","authorization_servers":["https://auth.example.com"],
               "scopes_supported":["mcp:read"]}""",
        )
        assertEquals(listOf("https://auth.example.com"), m!!.authorizationServers)
        assertEquals(listOf("mcp:read"), m.scopesSupported)
    }

    @Test
    fun aServerDocumentWithoutEndpointsIsUnusable() {
        assertNull(McpOAuth.parseServerMetadata("""{"issuer":"https://auth.example.com"}"""))
        assertNull(McpOAuth.parseServerMetadata("not json"))
    }

    @Test
    fun aServerOfferingOnlyPlainPkceIsRefused() {
        val m = McpOAuth.parseServerMetadata(
            """{"authorization_endpoint":"https://a/auth","token_endpoint":"https://a/token",
               "code_challenge_methods_supported":["plain"]}""",
        )!!
        assertFalse(m.supportsS256())
    }

    @Test
    fun aServerThatAdvertisesNothingIsGivenTheBenefitOfTheDoubts() {
        val m = McpOAuth.parseServerMetadata(
            """{"authorization_endpoint":"https://a/auth","token_endpoint":"https://a/token"}""",
        )!!
        assertTrue("an absent list means S256 is worth trying", m.supportsS256())
    }

    // ── registration and PKCE ────────────────────────────────────────────────

    @Test
    fun registrationIsANativePublicClientOnLoopback() {
        val body = JSONObject(McpOAuth.registrationBody("http://127.0.0.1:4321/callback", "VN Code", "mcp:read"))
        assertEquals("none", body.getString("token_endpoint_auth_method"))
        assertEquals("http://127.0.0.1:4321/callback", body.getJSONArray("redirect_uris").getString(0))
        assertEquals("mcp:read", body.getString("scope"))
    }

    @Test
    fun aRegisteredClientIsReadBack() {
        val r = McpOAuth.parseRegistration("""{"client_id":"abc","client_secret":"s3cret"}""")
        assertEquals("abc", r!!.clientId)
        assertEquals("s3cret", r.clientSecret)
        assertNull(McpOAuth.parseRegistration("""{"nope":1}"""))
    }

    @Test
    fun thePkceChallengeIsTheSha256OfTheVerifierInBase64Url() {
        val pkce = McpOAuth.newPkce()
        assertTrue("verifier length is within RFC 7636's window", pkce.verifier.length in 43..128)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(pkce.verifier.toByteArray())
        assertEquals(McpOAuth.b64url(digest), pkce.challenge)
        assertFalse("base64url never pads", pkce.challenge.contains('='))
    }

    @Test
    fun twoLoginsNeverShareAStateOrAVerifier() {
        assertFalse(McpOAuth.newState() == McpOAuth.newState())
        assertFalse(McpOAuth.newPkce().verifier == McpOAuth.newPkce().verifier)
    }

    @Test
    fun theAuthorizeUrlCarriesPkceStateAndTheResource() {
        val m = McpOAuth.ServerMetadata(
            "https://auth.example.com", "https://auth.example.com/authorize",
            "https://auth.example.com/token", null, emptyList(), emptyList(),
        )
        val url = McpOAuth.authorizeUrl(
            m, "client1", "http://127.0.0.1:4321/callback", McpOAuth.Pkce("v", "c"),
            "state1", "mcp:read", "https://mcp.example.com/rpc",
        )
        assertTrue(url.startsWith("https://auth.example.com/authorize?"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("code_challenge=c"))
        assertTrue(url.contains("state=state1"))
        assertTrue("RFC 8707 resource is sent", url.contains("resource=https%3A%2F%2Fmcp.example.com%2Frpc"))
    }

    @Test
    fun anAuthorizeEndpointThatAlreadyHasAQueryKeepsIt() {
        val m = McpOAuth.ServerMetadata(
            null, "https://auth.example.com/authorize?tenant=1",
            "https://auth.example.com/token", null, emptyList(), emptyList(),
        )
        val url = McpOAuth.authorizeUrl(m, "c", "http://127.0.0.1:1/callback", McpOAuth.Pkce("v", "ch"), "s", null, null)
        assertTrue(url.contains("?tenant=1&response_type=code"))
    }

    // ── tokens ───────────────────────────────────────────────────────────────

    @Test
    fun theTokenRequestIsFormEncodedWithTheVerifier() {
        val body = McpOAuth.tokenRequestBody("code1", "ver1", "http://127.0.0.1:1/callback", "client1", null, "https://r")
        assertTrue(body.contains("grant_type=authorization_code"))
        assertTrue(body.contains("code_verifier=ver1"))
        assertTrue(body.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A1%2Fcallback"))
        assertFalse("a public client sends no empty secret", body.contains("client_secret"))
    }

    @Test
    fun aTokenResponseGivesAnAbsoluteExpiry() {
        val t = McpOAuth.parseTokenResponse(
            """{"access_token":"at","refresh_token":"rt","expires_in":3600}""", 1_000L,
        )!!
        assertEquals("at", t.accessToken)
        assertEquals("rt", t.refreshToken)
        assertEquals(1_000L + 3_600_000L, t.expiresAtMs)
    }

    @Test
    fun aTokenWithNoLifetimeIsNotGivenAFakeOne() {
        val t = McpOAuth.parseTokenResponse("""{"access_token":"at"}""", 1_000L)!!
        assertNull(t.expiresAtMs)
        assertEquals(McpOAuth.TokenAction.USE, McpOAuth.decide(t, 9_999_999L))
    }

    @Test
    fun theTokenIsRefreshedThirtySecondsBeforeItExpires() {
        val t = McpOAuth.Tokens("at", "rt", 100_000L)
        assertEquals(McpOAuth.TokenAction.USE, McpOAuth.decide(t, 100_000L - McpOAuth.REFRESH_SKEW_MS - 1))
        assertEquals(McpOAuth.TokenAction.REFRESH, McpOAuth.decide(t, 100_000L - McpOAuth.REFRESH_SKEW_MS + 1))
    }

    @Test
    fun anExpiredTokenWithNoRefreshTokenMeansLogInAgain() {
        assertEquals(McpOAuth.TokenAction.LOGIN, McpOAuth.decide(McpOAuth.Tokens("at", null, 1L), 5_000L))
        assertEquals(McpOAuth.TokenAction.LOGIN, McpOAuth.decide(null, 0L))
    }

    @Test
    fun tokensSurviveTheEncryptedStoreRoundTrip() {
        val t = McpOAuth.Tokens("at", "rt", 123_456L)
        val back = McpOAuth.decodeTokens(McpOAuth.encodeTokens(t))!!
        assertEquals(t, back)
        assertNull(McpOAuth.decodeTokens(""))
        assertNull(McpOAuth.decodeTokens("{}"))
    }

    // ── the loopback callback ────────────────────────────────────────────────

    @Test
    fun theCallbackQueryIsReadIncludingItsError() {
        val ok = McpOAuth.parseCallback("code=abc&state=xyz")
        assertEquals("abc", ok.code)
        assertEquals("xyz", ok.state)
        val bad = McpOAuth.parseCallback("error=access_denied&error_description=user%20said%20no")
        assertNull(bad.code)
        assertEquals("access_denied", bad.error)
        assertEquals("user said no", bad.errorDescription)
    }

    @Test
    fun theListenerHandsBackTheCodeAndAnswersTheBrowser() {
        val server = McpOAuthCallbackServer()
        try {
            val port = server.start()
            assertTrue("an ephemeral port on loopback", port > 0)
            assertEquals("http://127.0.0.1:$port/callback", server.redirectUri)
            val url = URL("${server.redirectUri}?code=abc123&state=st")
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 3_000
            conn.readTimeout = 3_000
            assertEquals(200, conn.responseCode)
            val page = conn.inputStream.bufferedReader().readText()
            assertTrue("the browser is told it worked", page.contains("Signed in"))
            val result = server.await(3_000)
            assertEquals("abc123", result!!.code)
            assertEquals("st", result.state)
        } finally {
            server.stop()
        }
    }

    @Test
    fun aRequestForAnotherPathDoesNotCompleteTheLogin() {
        val server = McpOAuthCallbackServer()
        try {
            val port = server.start()
            val conn = URL("http://127.0.0.1:$port/favicon.ico").openConnection() as HttpURLConnection
            conn.connectTimeout = 3_000
            conn.readTimeout = 3_000
            assertEquals(404, conn.responseCode)
            assertNull("a stray request is not the redirect", server.await(300))
        } finally {
            server.stop()
        }
    }
}
