package com.codespace.ide.agent

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 2026-12-14 (owner): "cover all connectors comprehensively". The registry is the list of services
 * the app claims, so each one must have a human name for its card and a recipe for the copilot to
 * know what it can do. A service added to the registry without either is a connector that cannot be
 * presented properly, which is the gap this catches before a user finds it.
 */
class ConnectorCoverageTest {

    @Test
    fun everyServiceHasAHumanName() {
        val missing = AgentConnectorManager.SERVICES.filter { service ->
            val name = AgentConnectorManager.displayNameFor(service)
            name.isBlank() || !AgentConnectorManager.hasExplicitName(service)
        }
        if (missing.isNotEmpty()) {
            fail("these connectors have no explicit display name: " + missing.joinToString(", "))
        }
    }

    @Test
    fun everyServiceHasARecipe() {
        val missing = AgentConnectorManager.SERVICES.filter { ConnectorRecipes.forService(it).isEmpty() }
        if (missing.isNotEmpty()) {
            fail("these connectors have no recipe, so the copilot cannot say what it can do: " +
                missing.joinToString(", "))
        }
    }

    @Test
    fun theRegistryIsNotEmpty() {
        assertTrue("the registry must name the services the app claims",
            AgentConnectorManager.SERVICES.size >= 10)
    }
}
