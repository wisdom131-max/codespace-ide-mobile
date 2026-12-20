package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G19 (2026-12-21): the parts of the sign-in wiring that a JVM test can hold down.
 *
 * The protocol itself is covered by McpOAuthTest (29 cases) and the listener is exercised for real
 * over a loopback socket there. What is left is the join: the token must reach the request, a 401
 * must be reported as a sign-in problem rather than a broken server, and the panel must offer the
 * button. The transport needs an Android Context to start, so the join is pinned by reading the
 * source - the same approach this project already uses for MCP management wiring.
 */
class McpOAuthWiringTest {

    private fun source(path: String): String {
        val candidates = listOf(File(path), File("android/$path"), File("app/$path"))
        return candidates.firstOrNull { it.isFile }?.readText() ?: error("$path not found")
    }

    @Test
    fun aServerNameBecomesASafeStoreSlot() {
        assertEquals("mcp_oauth_rea", McpOAuthFlow.slotFor("rea"))
        assertEquals("mcp_oauth_my_server_2", McpOAuthFlow.slotFor("My Server-2"))
        assertEquals("mcp_oauth_rea_client", McpOAuthFlow.clientSlotFor("rea"))
        assertTrue("no spaces or punctuation can reach a prefs key", !McpOAuthFlow.slotFor("a b/c").contains(' '))
    }

    @Test
    fun theTransportSendsTheBearerTokenWhenThereIsOne() {
        val t = source("src/main/java/com/codespace/ide/agent/McpHttpTransport.kt")
        assertTrue(t.contains("""builder.header("Authorization", "Bearer ${'$'}it")"""))
        assertTrue("a typed Authorization header must win", t.contains("headers.keys.any { it.equals(\"Authorization\", ignoreCase = true) }"))
    }

    @Test
    fun a401IsASignInProblemNotABrokenServer() {
        val t = source("src/main/java/com/codespace/ide/agent/McpHttpTransport.kt")
        assertTrue(t.contains("if (resp.code == 401)"))
        assertTrue(t.contains("onUnauthorized(resp.header(\"WWW-Authenticate\"))"))
        assertTrue(t.contains("class McpUnauthorizedException"))
    }

    @Test
    fun theManagerFeedsTheTokenAndHandlesTheRefusal() {
        val m = source("src/main/java/com/codespace/ide/agent/McpClientManager.kt")
        assertTrue("the token is read fresh per request", m.contains("bearer = { McpOAuthFlow.storedTokens(context, cfg.name)?.accessToken }"))
        assertTrue("a refusal is routed to the handler", m.contains("onUnauthorized = { challenge -> handleUnauthorized(context, cfg, challenge) }"))
        assertTrue("one refresh is tried before asking the owner", m.contains("McpOAuthFlow.refresh(context, cfg.name)"))
        assertTrue("removing a server wipes its login", m.contains("McpOAuthFlow.clearTokens(context, name)"))
        assertTrue("and the panel gets a sign-in signal", m.contains("val needsLogin = androidx.compose.runtime.mutableStateOf"))
    }

    @Test
    fun thePanelOffersTheButtonAndOpensThePage() {
        val p = source("src/main/java/com/codespace/ide/ui/panes/McpServersSection.kt")
        assertTrue(p.contains("McpClientManager.needsLogin.value[cfg.name]"))
        assertTrue(p.contains("Text(\"Sign in\""))
        assertTrue("the authorization URL really opens", p.contains("android.content.Intent.ACTION_VIEW"))
        assertTrue("and the flow is given that launcher", p.contains("McpClientManager.signIn(context, cfg.name) { url ->"))
    }

    @Test
    fun theFlowNeverFollowsAMetadataPointerOffTheResourceOrigin() {
        val core = source("src/main/java/com/codespace/ide/agent/McpOAuth.kt")
        assertTrue(core.contains("if (resolved.host != resource.host) continue"))
        assertTrue(core.contains("if (portOf(resolved) != portOf(resource)) continue"))
        assertTrue("a server offering only plain PKCE is refused", core.contains("fun supportsS256()"))
    }
}
