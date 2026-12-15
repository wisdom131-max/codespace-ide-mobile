package com.codespace.ide.agent

import com.codespace.ide.agent.facts.Fact
import com.codespace.ide.agent.facts.FactScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-15: the four mechanisms, asserted without a device. */
class MemoryLifecycleTest {

    private fun fact(id: String, content: String) =
        Fact(id = id, content = content, scope = FactScope.USER)

    private val build = fact("f1", "Build with ./gradlew :app:assembleDevDebug")
    private val buildish = fact("f2", "Build the app with ./gradlew :app:assembleDevDebug please")
    private val colour = fact("f3", "The user prefers dark theme in the editor")
    private val all = listOf(build, buildish, colour)

    @Test fun suspensionHidesWithoutDeleting() {
        val visible = MemoryLifecycle.visible(all, setOf("f1"))
        assertEquals(2, visible.size)
        assertTrue("the suspended fact still exists in the store", all.any { it.id == "f1" })
        assertTrue("and it is gone from recall", visible.none { it.id == "f1" })
        assertEquals("resuming restores it", 3, MemoryLifecycle.visible(all, emptySet()).size)
    }

    @Test fun routingOnlyCarriesWhatTheRequestNeeds() {
        val routed = MemoryLifecycle.route("how do I build the app", all, emptySet(), budget = 6)
        assertTrue("the build facts match", routed.any { it.id == "f1" || it.id == "f2" })
        assertTrue("the theme fact does not", routed.none { it.id == "f3" })
    }

    @Test fun anUnrelatedRequestCarriesNothing() {
        assertTrue(MemoryLifecycle.route("what is the weather", all).isEmpty())
        assertTrue("a zero budget carries nothing", MemoryLifecycle.route("build", all, budget = 0).isEmpty())
    }

    @Test fun routingRespectsTheBudgetAndSuspension() {
        assertEquals(1, MemoryLifecycle.route("build the app", all, budget = 1).size)
        val routed = MemoryLifecycle.route("build the app", all, setOf("f1", "f2"))
        assertTrue("suspended facts are never routed", routed.isEmpty())
    }

    @Test fun consolidationFindsTheNearDuplicate() {
        val pairs = MemoryLifecycle.mergeCandidates(all, threshold = 0.5)
        assertTrue("the two build facts are a pair", pairs.any { it.first.id == "f1" && it.second.id == "f2" })
        assertTrue("the theme fact pairs with neither", pairs.none { it.first.id == "f3" || it.second.id == "f3" })
        assertTrue("an identical pair is not offered twice", pairs.size == pairs.distinctBy { it.first.id + it.second.id }.size)
    }

    @Test fun aForgetReceiptNeverOverclaims() {
        assertTrue(MemoryLifecycle.forgetReceipt(0, 0).contains("Nothing matched"))
        assertTrue(MemoryLifecycle.forgetReceipt(2, 0).contains("verified 0 remain"))
        val partial = MemoryLifecycle.forgetReceipt(3, 1)
        assertTrue("a survivor must be admitted", partial.contains("NOT complete"))
        assertTrue(partial.contains("1 still remain"))
    }

    @Test fun theTermsAreDeterministicAndIgnoreStopwords() {
        assertEquals(MemoryLifecycle.terms("The build, the BUILD!"), setOf("build"))
        assertTrue(MemoryLifecycle.terms("").isEmpty())
    }
}
