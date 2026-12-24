package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-24. The browser tool: a real engine, an honest refusal when there is none. */
class BrowserToolTest {

    @Test
    fun theProbeFindsAnInstalledEngine() {
        assertEquals("chromium", BrowserTool.pickBinary("/usr/bin/chromium\n"))
        assertEquals("google-chrome-stable", BrowserTool.pickBinary("/usr/bin/google-chrome-stable\n"))
        assertNull(BrowserTool.pickBinary(""))
        assertNull(BrowserTool.pickBinary("not-found\n"))
    }

    @Test
    fun theReadRunAsksForTheRenderedDom() {
        val c = BrowserTool.command("chromium", "https://example.com")
        assertTrue(c.contains("--dump-dom"))
        assertTrue(c.contains("--headless=new"))
        assertTrue(c.contains("'https://example.com'"))
    }

    @Test
    fun theScreenshotRunNamesItsFileInsteadOfTheDom() {
        val c = BrowserTool.command("chromium", "https://example.com", screenshot = "/tmp/a.png")
        assertTrue(c.contains("--screenshot='/tmp/a.png'"))
        assertTrue(!c.contains("--dump-dom"))
    }

    @Test
    fun scriptsAndStylesNeverReachTheModel() {
        val html = """
            <html><head><style>.x{color:red}</style></head>
            <body><h1>Title</h1><script>var secret = 1;</script><p>Body text</p></body></html>
        """.trimIndent()
        val text = BrowserTool.textFromHtml(html)
        assertTrue(text.contains("Title"))
        assertTrue(text.contains("Body text"))
        assertTrue(!text.contains("color:red"))
        assertTrue(!text.contains("var secret"))
    }

    @Test
    fun entitiesAndBlankLinesAreTidied() {
        val text = BrowserTool.textFromHtml("<p>a &amp; b</p>\n\n\n<p>c&nbsp;d</p>")
        assertTrue(text.contains("a & b"))
        assertTrue(text.contains("c d"))
        assertTrue(!text.contains("\n\n\n"))
    }

    @Test
    fun aPageThatRendersNothingIsEmptyNotFake() {
        assertEquals("", BrowserTool.textFromHtml("<html><body><script>x</script></body></html>"))
    }

    @Test
    fun longTextIsCutAndSaysSo() {
        val text = BrowserTool.textFromHtml("<p>" + "a".repeat(50) + "</p>", limit = 10)
        assertTrue(text.startsWith("aaaaaaaaaa"))
        assertTrue(text.contains("truncated"))
    }

    @Test
    fun aBareHostGetsASchemeAndJunkIsRefused() {
        assertEquals("https://example.com", BrowserTool.usableUrl("example.com"))
        assertEquals("http://example.com", BrowserTool.usableUrl("http://example.com"))
        assertNull(BrowserTool.usableUrl("   "))
        assertNull(BrowserTool.usableUrl("not a url"))
    }

    @Test
    fun aScreenshotPathIsSafeAndDated() {
        val p = BrowserTool.screenshotPath("/files/browser", "https://example.com/a?b=c")
        assertTrue(p.startsWith("/files/browser/browser-https-example-com-a-b-c-"))
        assertTrue(p.endsWith(".png"))
    }
}
