package com.codespace.ide.agent

import com.codespace.ide.terminal.TerminalSessionRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2026-12-18 (owner, "make the terminal to the fullest").
 *
 * Two things are pinned here. The digest must reduce output without lying about what it dropped,
 * because a summary that hides its own losses is worse than no summary. And the registry must
 * refuse what it cannot do rather than pretend: no pane, no hooks, unknown id, all false or null.
 */
class TerminalToolsTest {

    private fun source(path: String): String {
        val candidates = listOf(File(path), File("android/$path"), File("app/$path"))
        return candidates.firstOrNull { it.isFile }?.readText() ?: error("$path not found")
    }

    private val tools = source("src/main/java/com/codespace/ide/agent/AgentTools.kt")
    private val registry = source("src/main/java/com/codespace/ide/chat/panel/ToolRegistry.kt")
    private val meta = source("src/main/java/com/codespace/ide/chat/panel/ToolMeta.kt")

    // ── the digest ──────────────────────────────────────────────────────────

    @Test
    fun shortOutputIsReturnedWholeAndUnannotated() {
        val raw = "line one\nline two\nline three"
        assertEquals(raw, TerminalOutputDigest.digest(raw, 80))
    }

    @Test
    fun anEmptyTerminalSaysSoInsteadOfReturningNothing() {
        assertEquals("(the terminal shows no output)", TerminalOutputDigest.digest("\n \n\n", 80))
    }

    @Test
    fun failingLinesSurviveALongRun() {
        val noise = (1..400).map { "passing test $it ... ok" }
        val raw = (listOf("> Task :app:test") + noise + listOf(
            "MyTest > itFails FAILED",
            "expected:<1> but was:<2>",
            "BUILD FAILED in 12s",
        )).joinToString("\n")
        val digest = TerminalOutputDigest.digest(raw, 80)
        assertTrue("the failing test must survive", digest.contains("MyTest > itFails FAILED"))
        assertTrue("the reason must survive", digest.contains("expected:<1> but was:<2>"))
        assertTrue("the verdict must survive", digest.contains("BUILD FAILED in 12s"))
        assertTrue("the command must survive", digest.contains("> Task :app:test"))
    }

    @Test
    fun theDigestNeverHidesWhatItDropped() {
        val raw = (1..400).joinToString("\n") { "line $it" }
        val digest = TerminalOutputDigest.digest(raw, 40)
        assertTrue("the note must name the real total", digest.contains("400"))
        assertTrue("the note must say lines were left out", digest.contains("left out"))
    }

    @Test
    fun theDigestRespectsItsBudget() {
        val raw = (1..400).joinToString("\n") { "line $it" }
        val body = TerminalOutputDigest.digest(raw, 40).substringBefore("\n[")
        assertTrue("at most the budget of lines", body.lines().size <= 40)
    }

    // ── the registry refuses what it cannot do ──────────────────────────────

    @Test
    fun anUnknownTerminalIsRefusedRatherThanInvented() {
        TerminalSessionRegistry.clear()
        assertFalse(TerminalSessionRegistry.sendText("nope", "ls\n"))
        assertNull(TerminalSessionRegistry.output("nope"))
    }

    // ── the tools agree with each other ─────────────────────────────────────

    @Test
    fun bothToolsAreAdvertisedDispatchedSpecifiedAndDescribed() {
        for (name in listOf("terminal_output", "terminal_send")) {
            assertTrue("$name advertised", tools.contains("\"$name\""))
            assertTrue("$name dispatched", tools.contains("\"$name\" ->"))
            assertTrue("$name spec", registry.contains("name = \"$name\""))
            assertTrue("$name meta", meta.contains("\"$name\" to ToolMeta("))
        }
    }

    @Test
    fun readingGoesThroughTheRegistryAndIsReduced() {
        assertTrue(tools.contains("TerminalSessionRegistry.output(target)"))
        assertTrue(tools.contains("TerminalOutputDigest.digest(raw, maxLines)"))
    }

    @Test
    fun typingGoesThroughThePaneSessionAndEmptyTextSendsEnter() {
        assertTrue(tools.contains("TerminalSessionRegistry.sendText(target, payload)"))
        assertTrue("an empty text must still send Enter", tools.contains("if (text.isEmpty()) \"\\n\""))
    }

    @Test
    fun theHideSwitchPersistsAndDefaultsToShowing() {
        val pane = source("src/main/java/com/codespace/ide/ui/panes/TerminalPane.kt")
        assertTrue(
            "the switch must default to showing work",
            pane.contains("prefs.getBoolean(\"KEY_AGENT_WORK\", true)"),
        )
        assertTrue(
            "the switch must persist the choice",
            pane.contains("putBoolean(\"KEY_AGENT_WORK\", showAgentWork)"),
        )
        assertTrue(
            "the strip must respect the switch",
            pane.contains("if (showAgentWork) TerminalAgentRunStrip("),
        )
    }
}
