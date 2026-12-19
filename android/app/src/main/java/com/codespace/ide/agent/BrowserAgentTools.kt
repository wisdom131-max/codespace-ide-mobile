package com.codespace.ide.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume

/**
 * 2026-12-19 (owner): "build the tools too so my copilot can drive them".
 *
 * VS Code exposes its integrated browser to its agent as a named tool set,
 * `src/vs/platform/browserView/common/browserChatToolReferenceNames.ts`: openBrowserPage, readPage,
 * screenshotPage, navigatePage, clickElement, typeInPage, hoverElement, dragElement, handleDialog,
 * runPlaywrightCode. This is that surface for the app's own WebView, with two deliberate
 * differences that are stated rather than hidden:
 *
 *  - There is no openBrowserPage: the pane's browser is a UI surface this layer cannot create, so
 *    the tools refuse with the reason instead of pretending. The owner opens the Browser tab once
 *    and every tool then drives the SAME view he is looking at, which is the point.
 *  - There is no runPlaywrightCode on Android, so `browser_eval_js` is the escape hatch: it runs a
 *    real script in the page and returns the result. dragElement and handleDialog are not built
 *    yet, and are named as missing in the reply rather than faked here.
 *
 * Every call goes through the main thread because WebView is not thread-safe, and every call
 * returns a plain sentence: what happened, or exactly why it could not.
 */
object BrowserAgentTools {

    const val NO_BROWSER: String =
        "The browser is not open. The copilot drives the same view the owner sees, so ask them to " +
            "open the Preview pane's Browser tab, then try again."

    private fun live(): WebView? = com.codespace.ide.preview.BrowserSession.webView

    private fun q(value: String): String = JSONObject.quote(value)

    private fun normalise(raw: String): String {
        val url = raw.trim()
        if (url.isEmpty()) return url
        val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(url)
        return if (hasScheme) url else "https://$url"
    }

    private suspend fun evaluate(wv: WebView, js: String): String? =
        suspendCancellableCoroutine { cont ->
            try {
                wv.evaluateJavascript(js) { value -> if (cont.isActive) cont.resume(value) }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }

    /** evaluateJavascript hands back a JSON-encoded value, so a string arrives quoted and escaped. */
    private fun unquote(raw: String?): String {
        if (raw == null || raw == "null") return ""
        return try {
            val parsed = org.json.JSONTokener(raw).nextValue()
            parsed as? String ?: parsed.toString()
        } catch (_: Exception) {
            raw
        }
    }

    private fun result(raw: String?, limit: Int): String {
        val text = unquote(raw).trim()
        if (text.isEmpty()) return "(the page returned nothing)"
        return if (text.length <= limit) text else text.take(limit) + " …(" + (text.length - limit) + " more characters)"
    }

    suspend fun navigate(url: String): String = withContext(Dispatchers.Main) {
        val wv = live() ?: return@withContext NO_BROWSER
        val target = normalise(url)
        if (target.isEmpty()) return@withContext "No URL was given, so nothing was loaded."
        wv.loadUrl(target)
        "Loading $target in the browser. Call browser_read_page once it has loaded."
    }

    suspend fun readPage(maxChars: Int): String = withContext(Dispatchers.Main) {
        val wv = live() ?: return@withContext NO_BROWSER
        val js = "(function(){var t=document.body?document.body.innerText:'';" +
            "var ti=document.title||'';return ti+'\\n\\n'+t;})()"
        val raw = evaluate(wv, js)
        if (raw == null) return@withContext "The page did not answer, so nothing was read."
        val where = wv.url ?: ""
        "URL: $where\n\n" + result(raw, maxChars.coerceIn(500, 12_000))
    }

    suspend fun click(selector: String): String = withContext(Dispatchers.Main) {
        val wv = live() ?: return@withContext NO_BROWSER
        if (selector.isBlank()) return@withContext "No selector was given, so nothing was clicked."
        val js = "(function(){var el=document.querySelector(${q(selector)});" +
            "if(!el) return 'NOT_FOUND';" +
            "el.scrollIntoView({block:'center'});" +
            "el.click();" +
            "return 'CLICKED ' + el.tagName.toLowerCase() + (el.id ? '#' + el.id : '');})()"
        val out = unquote(evaluate(wv, js)).trim()
        if (out == "NOT_FOUND") {
            "Nothing on the page matches \"$selector\". Read the page first to see what is there."
        } else if (out.isEmpty()) {
            "The click did not report a result. The page may still have handled it; read it to check."
        } else {
            "Clicked: ${out.removePrefix("CLICKED ")}. Read the page to see what changed."
        }
    }

    suspend fun type(selector: String, text: String, submit: Boolean): String =
        withContext(Dispatchers.Main) {
            val wv = live() ?: return@withContext NO_BROWSER
            if (selector.isBlank()) return@withContext "No selector was given, so nothing was typed."
            val js = "(function(){var el=document.querySelector(${q(selector)});" +
                "if(!el) return 'NOT_FOUND';" +
                "el.focus();" +
                "el.value=${q(text)};" +
                "el.dispatchEvent(new Event('input',{bubbles:true}));" +
                "el.dispatchEvent(new Event('change',{bubbles:true}));" +
                (if (submit) {
                    "el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));" +
                        "if(el.form){if(el.form.requestSubmit){el.form.requestSubmit();}else{el.form.submit();}}" +
                        "return 'TYPED_AND_SUBMITTED';"
                } else {
                    "return 'TYPED';"
                }) + "})()"
            val out = unquote(evaluate(wv, js)).trim()
            when (out) {
                "NOT_FOUND" -> "Nothing on the page matches \"$selector\", so nothing was typed."
                "TYPED" -> "Typed into \"$selector\". The field was not submitted."
                "TYPED_AND_SUBMITTED" -> "Typed into \"$selector\" and submitted the form."
                else -> "The field did not report a result. Read the page to check what happened."
            }
        }

    suspend fun hover(selector: String): String = withContext(Dispatchers.Main) {
        val wv = live() ?: return@withContext NO_BROWSER
        if (selector.isBlank()) return@withContext "No selector was given, so nothing was hovered."
        val js = "(function(){var el=document.querySelector(${q(selector)});" +
            "if(!el) return 'NOT_FOUND';" +
            "el.scrollIntoView({block:'center'});" +
            "['mouseover','mouseenter','mousemove'].forEach(function(n){" +
            "el.dispatchEvent(new MouseEvent(n,{bubbles:true,cancelable:true,view:window}));});" +
            "return 'HOVERED';})()"
        val out = unquote(evaluate(wv, js)).trim()
        if (out == "NOT_FOUND") "Nothing on the page matches \"$selector\", so nothing was hovered."
        else "Hovered \"$selector\". Read the page to see whether it revealed anything."
    }

    suspend fun back(): String = withContext(Dispatchers.Main) {
        val wv = live() ?: return@withContext NO_BROWSER
        if (!wv.canGoBack()) return@withContext "There is no page behind this one, so it did not go back."
        wv.goBack()
        "Went back one page. Read it to see where that landed."
    }

    /**
     * A real picture of what the owner is looking at. WebView.draw is the only honest way to get
     * one on Android: it captures the live view, not a re-render of the HTML.
     */
    suspend fun screenshot(context: Context): String = withContext(Dispatchers.Main) {
        val wv = live() ?: return@withContext NO_BROWSER
        val width = wv.width
        val height = wv.height
        if (width <= 0 || height <= 0) {
            return@withContext "The browser has no size on screen, so there is nothing to capture."
        }
        val bitmap = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
                wv.draw(Canvas(bmp))
            }
        } catch (e: Exception) {
            return@withContext "The screenshot failed: " + (e.message ?: "the view refused to draw")
        }
        val dir = File(context.filesDir, "browser-shots").apply { mkdirs() }
        val file = File(dir, "shot-" + System.currentTimeMillis() + ".png")
        val saved = try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: Exception) {
            bitmap.recycle()
            return@withContext "The screenshot could not be saved: " + (e.message ?: "write failed")
        } finally {
            bitmap.recycle()
        }
        if (!saved) return@withContext "The screenshot could not be encoded."
        "Screenshot of " + (wv.url ?: "the page") + " saved to " + file.absolutePath +
            " (" + file.length() / 1024 + " KB)."
    }

    /**
     * The escape hatch VS Code calls runPlaywrightCode. It runs in the PAGE, as the owner's session,
     * so the approval card is the only thing standing between a script and his signed-in accounts.
     */
    suspend fun evalJs(code: String): String = withContext(Dispatchers.Main) {
        val wv = live() ?: return@withContext NO_BROWSER
        if (code.isBlank()) return@withContext "No script was given, so nothing ran."
        val wrapped = "(function(){try{var r=(function(){" + code + "})();" +
            "return (r===undefined)?'undefined':JSON.stringify(r);}catch(e){" +
            "return 'ERROR: ' + (e && e.message ?: e);}})()"
        result(evaluate(wv, wrapped), 4_000)
    }
}
