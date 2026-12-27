package com.codespace.ide.resolver

import com.codespace.ide.util.CanonicalPaths
import java.io.File

/**
 * V0-a (resolver architecture, 2026-10-05 owner-approved): HOST resolution —
 * "what host file does this raw tool/AI/editor path actually mean?"
 *
 * Lifted VERBATIM from ToolPathResolver.resolve into PURE Kotlin (Android
 * dependencies passed as plain values) so the JVM suite covers every branch:
 *
 *   - RELATIVE paths join the active project root (root spelled host OR guest —
 *     a guest-spelled root is translated through [PathDialects.guestToHost] first,
 *     the exact ToolPathResolver behavior); no project root = IllegalArgumentException
 *     ("nothing was written" — fail closed, never guess cwd).
 *   - ABSOLUTE paths that EXIST on disk canonicalize as-is.
 *   - ANDROID prefixes (/storage/..., filesDir/..., /data/user/0/<pkg>/...,
 *     /data/data/<pkg>/...) canonicalize as-is — NEW and EXISTING files alike,
 *     never prefixed with the guest rootfs.
 *   - everything else is a GUEST spelling (/etc/..., /root/... — includes NEW
 *     guest files and nested directories; never rely on target.exists()) and
 *     resolves through [PathDialects.guestToHost] before canonicalizing.
 *
 * ToolPathResolver keeps its public signature (thin forwarder, V0-e).
 */
object HostResolution {

    /**
     * One host-path identity for direct file tools, staged edits, Apply and
     * Force apply. Throws [IllegalArgumentException] on an empty path or a
     * relative path with no project root — same contract as ToolPathResolver.
     */
    fun toHostPath(
        raw: String,
        projectRoot: String?,
        hostFilesDir: String,
        packageName: String,
        rootfsPath: String,
    ): String {
        // 2026-12-27 (owner's device log): the copilot sent {"path": ""} twice and got "A file path
        // is required here" both times, then the repeat guard ended its turn. An empty path is not a
        // malformed call, it is "the place I am working in", which every file tool already knows.
        // Blank now means the active project root, and only a blank with no project is an error.
        val trimmed = raw.trim()
        val path = if (trimmed.isEmpty()) {
            projectRoot?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException(
                    "No file path was given and no project is open, so there is nothing to read. " +
                        "Ask the user which folder to use, or open one, then call again.",
                )
        } else trimmed
        require(path.isNotEmpty()) { "A file path is required here; nothing was read or written." }
        val file = File(path)
        if (!file.isAbsolute) {
            val rootPath = projectRoot?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Relative file path needs an active project root; nothing was read or written. " +
                "Ask the user which folder to use.")
            val root = File(rootPath)
            val hostRoot = if (root.exists()) root else PathDialects.guestToHost(rootPath, rootfsPath, hostFilesDir)
            return CanonicalPaths.canonical(File(hostRoot, path))
        }
        if (file.exists()) return CanonicalPaths.canonical(file)
        // Existing and new Android paths must not be prefixed with the guest rootfs.
        if (path == "/storage" || path.startsWith("/storage/") ||
            path == hostFilesDir || path.startsWith("$hostFilesDir/") ||
            path.startsWith("/data/user/0/$packageName/") ||
            path.startsWith("/data/data/$packageName/")
        ) return CanonicalPaths.canonical(file)
        // Includes NEW guest files/nested directories. Never rely on target.exists().
        return CanonicalPaths.canonical(PathDialects.guestToHost(path, rootfsPath, hostFilesDir))
    }
}
