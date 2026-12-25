package com.codespace.ide.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24 (older gap: skill-to-server dependencies). A skill that names servers is offered only
 * when those servers are configured.
 */
class SkillServersTest {

    private fun record(servers: String? = null): String {
        val base = """{"slug":"deploy","name":"deploy","description":"ship it","body":"steps","enabled":true"""
        return if (servers == null) "$base}" else "$base,\"servers\":$servers}"
    }

    @Test
    fun aSkillWithNoServersNeedsNone() {
        val r = SkillFormat.decode(record(), "deploy")
        assertEquals(emptyList<String>(), r?.servers)
    }

    @Test
    fun declaredServersAreRead() {
        val r = SkillFormat.decode(record("""["github","linear"]"""), "deploy")
        assertEquals(listOf("github", "linear"), r?.servers)
    }

    @Test
    fun blanksInsideTheListAreDropped() {
        val r = SkillFormat.decode(record("""["github","","  "]"""), "deploy")
        assertEquals(listOf("github"), r?.servers)
    }

    @Test
    fun anEmptyListMeansNoneNotAll() {
        val r = SkillFormat.decode(record("[]"), "deploy")
        assertTrue(r?.servers?.isEmpty() == true)
    }
}
