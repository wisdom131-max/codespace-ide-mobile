package com.codespace.ide.preview

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2026-12-19 (owner): "you can now implement the multitab".
 *
 * The tab model cannot be unit-tested here without a device, because a tab owns a real WebView.
 * What CAN be pinned is the shape that keeps everything else working, which is the whole risk of
 * this change: [BrowserSession.webView] must stay a single computed property so the agent tools,
 * downloads and the user-agent switch never had to learn about tabs, and the pane must rebind on
 * the active tab rather than reload one view.
 */
class BrowserTabsTest {

    private fun source(rel: String): String {
        val candidates = listOf(File(rel), File("app/$rel"), File("android/app/$rel"))
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$rel not found from ${File(".").absolutePath}")
    }

    private val session = source("src/main/java/com/codespace/ide/preview/BrowserSession.kt")
    private val pane = source("src/main/java/com/codespace/ide/ui/panes/PreviewPane.kt")

    @Test
    fun `the tab model exists`() {
        listOf(
            "class Tab(val id: String, val view: WebView)",
            "fun tabs(): List<Tab>",
            "fun activeTab(): Tab?",
            "fun newTab(context: Context, url: String? = null): Tab",
            "fun switchTo(id: String): Boolean",
            "fun closeTab(id: String): Boolean",
            "fun noteTitle(view: WebView?, title: String)",
        ).forEach { assertTrue("missing from BrowserSession: $it", session.contains(it)) }
    }

    @Test
    fun `the browser stays one property for every existing caller`() {
        assertTrue(
            "webView must be a computed getter over the active tab, not a stored field",
            session.contains("val webView: WebView?\n        get() = activeTab()?.view"),
        )
        assertTrue(
            "a stored webView field would let a caller hold a tab that is no longer in front",
            !session.contains("var webView: WebView? = null"),
        )
    }

    @Test
    fun `closing a tab destroys only that tab`() {
        val close = session.substringAfter("fun closeTab(id: String): Boolean {")
            .substringBefore("\n    }")
        assertTrue("closeTab must destroy the tab it removed", close.contains("gone.view.destroy()"))
        assertTrue(
            "closeTab must pick a surviving tab, not leave nothing active while tabs remain",
            close.contains("activeTabId = openTabs.getOrNull"),
        )
    }

    @Test
    fun `the pane rebinds on the active tab instead of reloading one view`() {
        assertTrue(
            "BrowserPreview must be keyed on the active tab",
            pane.contains("key(com.codespace.ide.preview.BrowserSession.activeTabId)"),
        )
        assertTrue(
            "the strip must offer a new tab",
            pane.contains("com.codespace.ide.preview.BrowserSession.newTab(context)"),
        )
        assertTrue(
            "the strip must offer a close per tab",
            pane.contains("com.codespace.ide.preview.BrowserSession.closeTab(tab.id)"),
        )
        assertTrue(
            "the strip must switch tabs",
            pane.contains("com.codespace.ide.preview.BrowserSession.switchTo(tab.id)"),
        )
    }

    @Test
    fun `titles are recorded per tab, not onto whichever tab is in front`() {
        assertTrue(
            "noteTitle must match the tab by its own view",
            session.contains("openTabs.firstOrNull { it.view === view }?.let { it.title = title"),
        )
    }
}
