package com.codespace.ide.agent

/**
 * 2026-12-24 (owner: "Do the best match codex start the full implementations", board row "browser
 * tools"). Codex ships no browser tool at all (verified in source: codex-rs has no browser crate and
 * no page-driving tool), and the app had only web_fetch, which asks for a URL and gets bytes back.
 * That cannot read a page whose content is drawn by its own JavaScript, which is most of the modern
 * web, and it cannot show the owner what the copilot actually looked at.
 *
 * This drives a REAL browser engine: headless Chromium inside the Ubuntu runtime, asked for the
 * rendered DOM (not the raw response) or for a screenshot. It is honest about the two things it
 * cannot do: there is no live click session (each call is a fresh headless run), and with no engine
 * installed it says which command installs one instead of pretending to have read the page.
 */
object BrowserTool {

    const val MAX_TEXT = 12_000

    /** The engines we look for, in the order a distro is most likely to have them. */
    val BINARIES = listOf("chromium", "chromium-browser", "google-chrome", "google-chrome-stable")

    const val INSTALL_COMMAND =
        "sudo apt-get update && sudo apt-get install -y chromium-browser || sudo apt-get install -y chromium"

    /** One headless run. Fresh profile each time so a stale lock cannot hang the call. */
    fun command(binary: String, url: String, screenshot: String? = null, size: String = "1280,900"): String {
        val b = StringBuilder(binary)
        b.append(" --headless=new --no-sandbox --disable-gpu --disable-dev-shm-usage")
        b.append(" --hide-scrollbars --window-size=").append(size)
        b.append(" --user-data-dir=/tmp/vn-browser-").append(System.nanoTime())
        if (screenshot != null) {
            b.append(" --screenshot=").append(quote(screenshot))
        } else {
            b.append(" --virtual-time-budget=8000 --dump-dom")
        }
        b.append(' ').append(quote(url))
        return b.toString()
    }

    /** Which engine is present, from the output of a probe run. Null when none is. */
    fun pickBinary(probe: String): String? {
        val lines = probe.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (candidate in BINARIES) {
            if (lines.any { it == candidate || it.endsWith("/" + candidate) }) return candidate
        }
        return null
    }

    fun probeCommand(): String =
        "for b in " + BINARIES.joinToString(" ") + "; do command -v " + "\$b" + "; done"

    /**
     * Readable text from a rendered DOM: scripts, styles and comments removed, tags dropped,
     * entities decoded, whitespace collapsed. A page that renders to nothing returns "" and the
     * caller says so rather than handing the model an empty page as if it were content.
     */
    fun textFromHtml(html: String, limit: Int = MAX_TEXT): String {
        var s = html
        s = s.replace(Regex("(?is)<script.*?</script>"), " ")
        s = s.replace(Regex("(?is)<style.*?</style>"), " ")
        s = s.replace(Regex("(?is)<noscript.*?</noscript>"), " ")
        s = s.replace(Regex("(?s)<!--.*?-->"), " ")
        s = s.replace(Regex("(?i)<(br|/p|/div|/li|/h[1-6]|/tr)\\s*/?>"), "\n")
        s = s.replace(Regex("(?s)<[^>]+>"), " ")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        s = s.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        s = s.replace(Regex("\\n\\s*\\n+"), "\n")
        s = s.trim()
        return if (s.length > limit) s.take(limit) + "\n(page truncated at " + limit + " characters)" else s
    }

    /** A URL a headless run can actually be given. */
    fun usableUrl(raw: String): String? {
        val u = raw.trim()
        if (u.isEmpty()) return null
        val withScheme = if (u.startsWith("http://") || u.startsWith("https://")) u else "https://" + u
        return if (withScheme.length <= 2_048 && withScheme.contains(".")) withScheme else null
    }

    /** Where a screenshot lands, so the model can hand it straight to view_image. */
    fun screenshotPath(dir: String, url: String): String {
        val slug = url.replace(Regex("[^a-zA-Z0-9]+"), "-").trim('-').take(48).ifBlank { "page" }
        return dir.trimEnd('/') + "/browser-" + slug + "-" + (System.currentTimeMillis() / 1000) + ".png"
    }

    private fun quote(v: String): String = "'" + v.replace("'", "'\\''") + "'"
}
