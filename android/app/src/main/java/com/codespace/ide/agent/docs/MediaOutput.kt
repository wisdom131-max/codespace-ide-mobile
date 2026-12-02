package com.codespace.ide.agent.docs

import java.io.File

/**
 * OWNER REPORT (2026-12-02): "videos that are unplayable and images too" kept appearing in the
 * file manager and gallery.
 *
 * A media tool writes its output next to the source, and both writers caught the failure but left
 * the target on disk. A failed compress therefore produced a zero-byte or truncated .jpg/.png that
 * the gallery indexed as a real image and could not open. This is the one place that decides what
 * happens to a partial file, so the rule cannot drift between the two call sites.
 */
internal object MediaOutput {

    /**
     * Runs [write] and reports whether it completed. On any failure the target is deleted, because
     * a half-written media file is worse than no file: it looks like output and cannot be opened.
     * Returns null on success, or the throwable that failed so the caller can name it.
     */
    inline fun attempt(target: File, write: () -> Unit): Throwable? =
        try {
            write()
            null
        } catch (t: Throwable) {
            if (target.exists()) target.delete()
            t
        }
}
