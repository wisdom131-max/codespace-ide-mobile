package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-21: the marketplace rules, pinned. The catalogue ships in the app instead of a signed
 * remote registry (stated divergence from Codex), so what matters is that a bad entry is skipped,
 * an installed command is never offered twice, and an ambiguous name finds nothing.
 */
class PluginMarketplaceTest {

    private val json = """
    {"plugins":[
      {"id":"memory","name":"Memory","category":"Knowledge","description":"A knowledge graph.",
       "command":"npx -y @modelcontextprotocol/server-memory","notes":"Stored in the guest."},
      {"id":"github","name":"GitHub","category":"Code","description":"Issues and PRs.",
       "command":"npx -y @modelcontextprotocol/server-github",
       "notes":"Needs a GitHub token in GITHUB_PERSONAL_ACCESS_TOKEN."},
      {"id":"broken","name":"Broken"},
      {"id":"","name":"No id","command":"x"},
      {"id":"filesystem","name":"Filesystem","category":"Files","description":"Files.",
       "command":"npx  -y   @modelcontextprotocol/server-filesystem /root","notes":""}
    ]}
    """

    @Test
    fun entriesWithoutAnIdOrCommandAreSkippedNotGuessed() {
        val list = PluginMarketplace.parse(json)
        assertEquals(3, list.size)
        assertTrue(list.none { it.id == "broken" })
    }

    @Test
    fun aKeyRequirementIsReadFromTheEntrysOwnWords() {
        val list = PluginMarketplace.parse(json)
        assertTrue(list.first { it.id == "github" }.needsKey)
        assertFalse(list.first { it.id == "memory" }.needsKey)
    }

    @Test
    fun aBrokenAssetIsAnEmptyCatalogueNotACrash() {
        assertEquals(0, PluginMarketplace.parse("{oops").size)
        assertEquals(0, PluginMarketplace.parse("{}").size)
    }

    @Test
    fun installedIsDecidedByTheCommandEvenWithDifferentSpacing() {
        val list = PluginMarketplace.parse(json)
        val merged = PluginMarketplace.merge(
            list,
            listOf("npx -y @modelcontextprotocol/server-filesystem /root"),
        )
        assertTrue(merged.first { it.plugin.id == "filesystem" }.installed)
        assertFalse(merged.first { it.plugin.id == "memory" }.installed)
    }

    @Test
    fun anIdOrNameFindsItsPluginAndAnAmbiguousPrefixDoesNot() {
        val list = PluginMarketplace.parse(json)
        assertEquals("memory", PluginMarketplace.find(list, "memory")?.id)
        assertEquals("memory", PluginMarketplace.find(list, "Memory")?.id)
        assertEquals("github", PluginMarketplace.find(list, "git")?.id)
        assertNull(PluginMarketplace.find(list, ""))
        assertNull(PluginMarketplace.find(list, "zzz"))
        // "n" would prefix nothing here, but two entries starting with "m"/"f" prove the rule:
        val two = list + CatalogPlugin("memory2", "Memory two", "x", "y", "cmd2", "", false)
        assertNull(PluginMarketplace.find(two, "mem"))
    }

    @Test
    fun searchLooksAtNameDescriptionAndCategory() {
        val list = PluginMarketplace.parse(json)
        assertEquals(1, PluginMarketplace.search(list, "knowledge").size)
        assertEquals(1, PluginMarketplace.search(list, "issues").size)
        assertEquals(list.size, PluginMarketplace.search(list, "").size)
    }

    @Test
    fun theRenderedListSaysWhatIsInstalledAndWhatNeedsAKey() {
        val list = PluginMarketplace.parse(json)
        val text = PluginMarketplace.render(PluginMarketplace.merge(list, emptyList()))
        assertTrue(text.contains("Memory"))
        assertTrue(text.contains("[needs a key]"))
        assertTrue(text.contains("command: npx -y @modelcontextprotocol/server-memory"))
    }
}
