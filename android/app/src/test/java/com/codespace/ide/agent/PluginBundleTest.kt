package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * G24: the hand-imported bundle. Pure parse only, because install needs a Context and this project
 * has no Robolectric; the install half goes through addServerChecked and SkillStore, which have
 * their own tests.
 */
class PluginBundleTest {

    private fun refusal(json: String): String {
        try {
            PluginBundle.parse(json)
        } catch (e: PluginBundle.Invalid) {
            return e.message.orEmpty()
        }
        fail("that bundle should have been refused")
        return ""
    }

    @Test fun aBundleWithAServerAndASkillParses() {
        val b = PluginBundle.parse(
            """
            {"name":"research-kit","version":"1.2.0","description":"search and notes",
             "mcpServers":{"tavily":{"command":"npx -y tavily-mcp","env":{"TAVILY_API_KEY":"x"}}},
             "skills":[{"name":"cite","description":"cite sources","body":"Always cite."}]}
            """.trimIndent(),
        )
        assertEquals("research-kit", b.name)
        assertEquals("1.2.0", b.version)
        assertEquals(1, b.servers.size)
        assertEquals("tavily", b.servers[0].name)
        assertEquals("npx -y tavily-mcp", b.servers[0].command)
        assertEquals("x", b.servers[0].env["TAVILY_API_KEY"])
        assertEquals(1, b.skills.size)
        assertEquals("Always cite.", b.skills[0].body)
    }

    @Test fun aHostedServerMayGiveAUrlInsteadOfACommand() {
        val b = PluginBundle.parse(
            """{"name":"p","mcpServers":{"docs":{"url":"https://mcp.example.com/mcp",
                "headers":{"Authorization":"Bearer t"}}}}""",
        )
        assertEquals("https://mcp.example.com/mcp", b.servers[0].command)
        assertEquals("Bearer t", b.servers[0].headers["Authorization"])
    }

    @Test fun aBundleWithoutANameIsRefusedAndSaysWhy() {
        assertTrue(refusal("""{"mcpServers":{"a":{"command":"x"}}}""").contains("name"))
    }

    @Test fun aServerWithNeitherCommandNorUrlIsRefused() {
        assertTrue(refusal("""{"name":"p","mcpServers":{"a":{}}}""").contains("command or a url"))
    }

    @Test fun aSkillWithoutABodyIsRefused() {
        assertTrue(refusal("""{"name":"p","skills":[{"name":"s"}]}""").contains("body"))
    }

    @Test fun anEmptyBundleIsRefusedRatherThanInstallingNothing() {
        assertTrue(refusal("""{"name":"p"}""").contains("at least one"))
    }

    @Test fun textThatIsNotJsonIsRefused() {
        assertTrue(refusal("not a bundle").contains("JSON"))
    }

    @Test fun contentIsAcceptedAsTheBodyForABundleThatUsesThatName() {
        val b = PluginBundle.parse("""{"name":"p","skills":[{"name":"s","content":"Body."}]}""")
        assertEquals("Body.", b.skills[0].body)
    }
}
