package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-19 (owner): "build the tools too so my copilot can drive them".
 *
 * The eight tools are mapped one per VS Code browser reference name. This pins the wiring that the
 * generic registry invariants cannot see: that each name is offered to the model, that the executor
 * answers it, and that a missing browser is refused with the reason rather than a silent nothing.
 */
class BrowserToolsTest {

    private val tools = listOf(
        File("src/main/java/com/codespace/ide/agent/AgentTools.kt"),
        File("app/src/main/java/com/codespace/ide/agent/AgentTools.kt"),
    ).firstOrNull { it.isFile }?.readText() ?: error("AgentTools.kt not found")

    private val names = listOf(
        "browser_navigate", "browser_read_page", "browser_click", "browser_type",
        "browser_hover", "browser_back", "browser_screenshot", "browser_eval_js",
    )

    @Test
    fun everyBrowserToolIsOfferedToTheModel() {
        for (name in names) {
            assertTrue("$name must be in the offered set", tools.contains("\"$name\""))
        }
    }

    @Test
    fun everyBrowserToolIsAnsweredByTheExecutor() {
        for (name in names) {
            assertTrue("$name must have a dispatch branch", tools.contains("\"$name\" -> BrowserAgentTools."))
        }
    }

    @Test
    fun aMissingBrowserIsRefusedWithAReason() {
        assertTrue(
            "the refusal must tell the owner what to open",
            BrowserAgentTools.NO_BROWSER.contains("not open") &&
                BrowserAgentTools.NO_BROWSER.contains("Browser tab"),
        )
    }
}
