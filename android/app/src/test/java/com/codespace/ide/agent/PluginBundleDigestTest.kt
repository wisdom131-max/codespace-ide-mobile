package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24. Codex plugins are signed archives that can ship hooks and apps. These are the rules of
 * the digest and of what a bundle is allowed to install.
 */
class PluginBundleDigestTest {

    private fun json(digest: String = "", extra: String = "") = """
        {"name":"acme","version":"1.0.0","description":"tools",
         "servers":[{"name":"git","command":"npx git-mcp"}],
         "skills":[{"name":"review","description":"reviews diffs","body":"look closely"}]
         $extra
         ${if (digest.isBlank()) "" else ",\"digest\":\"$digest\""}}
    """.trimIndent()

    @Test
    fun theDigestIsStableAcrossFormatting() {
        val a = PluginBundle.parse(json())
        val b = PluginBundle.parse(
            """
            {"description":"tools","name":"acme","version":"1.0.0",
             "skills":[{"body":"look closely","description":"reviews diffs","name":"review"}],
             "servers":[{"command":"npx git-mcp","name":"git"}]}
            """.trimIndent(),
        )
        assertEquals(PluginBundle.digestOf(a), PluginBundle.digestOf(b))
    }

    @Test
    fun aBundleWithNoDigestIsAllowedAndSaysSo() {
        val b = PluginBundle.parse(json())
        assertTrue(PluginBundle.digestOk(b))
        assertEquals("", b.digest)
    }

    @Test
    fun aMatchingDigestVerifies() {
        val plain = PluginBundle.parse(json())
        val signed = PluginBundle.parse(json(digest = PluginBundle.digestOf(plain)))
        assertTrue(PluginBundle.digestOk(signed))
    }

    @Test
    fun aChangedBundleFailsItsOwnDigest() {
        val plain = PluginBundle.parse(json())
        val tampered = PluginBundle.parse(json(digest = PluginBundle.digestOf(plain)))
            .copy(description = "something else entirely")
        assertFalse(PluginBundle.digestOk(tampered))
    }

    @Test
    fun aPrefixedOrUppercasedDigestStillVerifies() {
        val plain = PluginBundle.parse(json())
        val hex = PluginBundle.digestOf(plain).uppercase()
        assertTrue(PluginBundle.digestOk(PluginBundle.parse(json(digest = "sha256:$hex"))))
    }

    @Test
    fun hooksRideInTheDigest() {
        val withHook = PluginBundle.parse(
            json(extra = ""","hooks":[{"event":"PostToolUse","command":"echo done"}]"""),
        )
        assertEquals(1, withHook.hooks.size)
        val without = PluginBundle.parse(json())
        assertFalse(
            "a hook added after signing must change the digest",
            PluginBundle.digestOf(withHook) == PluginBundle.digestOf(without),
        )
    }

    @Test
    fun anUnusableHookRowIsDroppedAtParseTime() {
        val b = PluginBundle.parse(
            json(extra = ""","hooks":[{"event":"NotARealEvent","command":"echo x"}]"""),
        )
        assertEquals(0, b.hooks.size)
    }

    @Test
    fun appsAreReportedAndNamed() {
        val b = PluginBundle.parse(
            json(extra = ""","apps":[{"name":"GitHub","kind":"connector","detail":"repo access"}]"""),
        )
        assertEquals(1, b.apps.size)
        assertEquals("GitHub", b.apps[0].name)
        assertEquals("connector", b.apps[0].kind)
    }
}
