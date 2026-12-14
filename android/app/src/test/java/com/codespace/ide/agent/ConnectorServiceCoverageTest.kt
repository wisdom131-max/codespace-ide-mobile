package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): "cover all connectors comprehensively". A per-service pass over every service
 * the copilot can name, checked against the two tables that decide whether a service is usable at
 * all: the display name the card shows and the recipe that tells the copilot what it can do.
 *
 * This is a source guard on purpose: it fails the build the moment a service is added to one table
 * and forgotten in another, which is exactly how a service ends up unreachable.
 */
class ConnectorServiceCoverageTest {

    private val manager = File("src/main/java/com/codespace/ide/agent/AgentConnectorManager.kt").readText()
    private val recipes = File("src/main/java/com/codespace/ide/agent/ConnectorRecipes.kt").readText()

    /**
     * Every quoted service name inside the three service lists, in declaration order.
     *
     * The first run of this guard reported supabase, n8n and firebase as orphans, which was the
     * guard being wrong rather than the code: the on-device services are declared in
     * LocalConnectorStore and referenced here by name, so their literals live in that file. Both
     * sources are read now, and the guard finally sees all three kinds of service.
     */
    private fun services(): List<String> {
        val block = manager.substringAfter("private val OAUTH_SERVICES").substringBefore("val SERVICES get()")
        val declared = Regex("\"([a-z0-9]+)\"").findAll(block).map { it.groupValues[1] }.toList()
        val local = File("src/main/java/com/codespace/ide/data/LocalConnectorStore.kt").readText()
            .substringAfter("val SERVICES = listOf(")
            .substringBefore(")")
        val onDevice = Regex("\"([a-z0-9]+)\"").findAll(local).map { it.groupValues[1] }.toList()
        return (declared + onDevice).distinct()
    }

    private fun recipeKeys(): Set<String> =
        Regex("\"([a-z0-9]+)\" to listOf\\(").findAll(recipes).map { it.groupValues[1] }.toSet()

    private fun displayNames(): Set<String> =
        Regex("\"([a-z0-9]+)\" to \"").findAll(manager).map { it.groupValues[1] }.toSet()

    @Test
    fun everyServiceTheCopilotCanNameHasADisplayName() {
        val names = displayNames()
        val missing = services().filterNot { it in names }
        assertEquals("services with no display name: " + missing, emptyList<String>(), missing)
    }

    @Test
    fun everyServiceHasARecipeSoTheCopilotKnowsWhatItCanDo() {
        val keys = recipeKeys()
        val missing = services().filterNot { it in keys }
        assertEquals("services with no recipe: " + missing, emptyList<String>(), missing)
    }

    @Test
    fun gmailIsCoveredLikeEveryOtherService() {
        assertTrue("gmail must be a service", "gmail" in services())
        assertTrue("gmail must have a display name", "gmail" in displayNames())
        assertTrue("gmail must have a recipe", "gmail" in recipeKeys())
    }

    @Test
    fun noRecipeDescribesAServiceThatDoesNotExist() {
        val orphan = recipeKeys().filterNot { it in services() }
        assertEquals("recipes for unknown services: " + orphan, emptyList<String>(), orphan)
    }
}
