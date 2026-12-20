package com.codespace.ide.agent

import com.codespace.ide.agent.facts.FactGuard
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * C10 (2026-12-20, Wave 4): the project memory file, writable.
 *
 * The app has READ project instructions since AutoInstructionsProvider shipped: AGENTS.md,
 * copilot-instructions.md, .github/copilot-instructions.md and CLAUDE.md are detected, capped and
 * injected as PROJECT INSTRUCTIONS (WorkspaceContextSource:115, AgentApiServer:238). The copilot
 * could therefore be told a project rule and could never write one down, so a rule that was true on
 * Monday had to be repeated on Tuesday by the owner.
 *
 * How the competitors do it, verified in source: Codex reads AGENTS.md and writes it with
 * apply_patch like any other file (codex-rs/protocol/src/prompts/base_instructions/default.md
 * documents the AGENTS.md spec and tells the model to update it when it learns something durable);
 * Claude Code has the `#` shortcut, which appends a line to CLAUDE.md. Neither invents a new store:
 * the memory file IS a repo file the next session reads.
 *
 * Divergence, deliberate: this does not hand the model a general write tool pointed at the file and
 * hope it does not reformat the owner's writing. It appends one dated bullet under a section the
 * copilot owns, and nothing else in the file is ever rewritten. The owner's own words stay
 * byte-for-byte, which is the property that makes it safe to run unattended.
 *
 * Three refusals, each with its reason stated to the model rather than a silent failure:
 *  - a note that looks like a credential, because this file lands in a git repository;
 *  - a note long enough to make the reader truncate the file, because a note nobody can read is
 *    not memory (the cap is the reader's own: AutoInstructionsProvider.MAX_FILE_CHARS);
 *  - a file name outside the four the reader actually reads, because writing somewhere the next
 *    session never looks is worse than not writing.
 */
object ProjectMemoryFile {

    /** The cross-tool convention, and what a new project gets. */
    const val DEFAULT_FILE = "AGENTS.md"

    /** The section the copilot owns. Everything outside it is the owner's. */
    const val SECTION = "## Copilot notes"

    /** One note is one line. Longer than this is a document, and a document belongs in a file the owner writes. */
    const val MAX_NOTE_CHARS = 400

    /** The reader's cap, not ours: a longer file is read truncated, so the tail would be invisible. */
    const val MAX_FILE_CHARS = 8000

    /** Exactly the names AutoInstructionsProvider reads, in its order. */
    val KNOWN: List<String> = listOf(
        "AGENTS.md",
        "copilot-instructions.md",
        ".github/copilot-instructions.md",
        "CLAUDE.md",
    )

    data class Result(
        val path: String?,
        val added: Boolean,
        val message: String,
    )

    /** One line, whatever the model sent: a bullet cannot break the file's shape. */
    fun normalise(note: String): String = note.trim().replace(Regex("\\s+"), " ")

    fun dateOf(nowMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

    /**
     * Where a note goes: an existing instruction file if the project already has one, so the copilot
     * never splits a project's rules across two files; otherwise AGENTS.md.
     */
    fun target(root: File, requested: String? = null): File {
        val name = requested?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null && name in KNOWN) return File(root, name)
        for (candidate in KNOWN) {
            val f = File(root, candidate)
            if (f.isFile) return f
        }
        return File(root, DEFAULT_FILE)
    }

    /** True when this exact note is already in the file, compared the way it is written. */
    fun alreadyPresent(text: String, normalised: String): Boolean {
        if (normalised.isEmpty()) return true
        return text.lineSequence().any { line ->
            val body = line.trim().removePrefix("-").trim()
            // Drop the leading date so the same sentence written on a different day still matches.
            val withoutDate = body.replaceFirst(Regex("^\\d{4}-\\d{2}-\\d{2}:\\s*"), "")
            withoutDate.equals(normalised, ignoreCase = true)
        }
    }

    /**
     * Append one note. [root] is the active project root; nothing outside it is reachable, because
     * the only paths this can build are the four known names under it.
     */
    fun append(root: File, note: String, nowMs: Long = System.currentTimeMillis(), requested: String? = null): Result {
        val clean = normalise(note)
        if (clean.isEmpty()) return Result(null, false, "NOT written: the note was empty.")
        if (clean.length > MAX_NOTE_CHARS) {
            return Result(
                null, false,
                "NOT written: that is " + clean.length + " characters and the limit for one project " +
                    "note is " + MAX_NOTE_CHARS + ". Save the short version you would actually " +
                    "rely on, and put the long version in the project yourself.",
            )
        }
        FactGuard.secretReason(clean)?.let {
            return Result(
                null, false,
                "NOT written: that looks like a credential. This file is part of the project and " +
                    "can be committed, so credentials belong in the secret store, never here.",
            )
        }
        if (!root.isDirectory) {
            return Result(null, false, "NOT written: no project folder is open, so there is no project file to write.")
        }
        val requestedName = requested?.trim()?.takeIf { it.isNotEmpty() }
        if (requestedName != null && requestedName !in KNOWN) {
            return Result(
                null, false,
                "NOT written: '" + requestedName + "' is not a file the copilot reads. Use one of " +
                    KNOWN.joinToString(", ") + ".",
            )
        }
        val file = target(root, requestedName)
        val existing = try {
            if (file.isFile) file.readText() else ""
        } catch (e: Exception) {
            return Result(null, false, "NOT written: " + file.name + " could not be read (" + e.message + ").")
        }
        if (alreadyPresent(existing, clean)) {
            return Result(file.absolutePath, false, "Already recorded in " + file.name + ": " + clean)
        }
        val bullet = "- " + dateOf(nowMs) + ": " + clean
        // Inserted directly under the section heading, so the newest note is the first thing a
        // reader of that section sees. Everything outside the section is untouched.
        val updated = when {
            existing.isEmpty() -> SECTION + "\n\n" + bullet + "\n"
            existing.contains(SECTION) -> {
                val cut = existing.indexOf(SECTION) + SECTION.length
                existing.substring(0, cut) + "\n" + bullet + "\n" + existing.substring(cut)
            }
            else -> existing.trimEnd() + "\n\n" + SECTION + "\n\n" + bullet + "\n"
        }
        if (updated.length > MAX_FILE_CHARS) {
            return Result(
                null, false,
                "NOT written: " + file.name + " is already at the size the copilot reads (" +
                    MAX_FILE_CHARS + " characters), so a new note would be truncated away and " +
                    "invisible. Move older notes into another file or shorten this one first.",
            )
        }
        return try {
            file.parentFile?.mkdirs()
            file.writeText(updated)
            Result(
                file.absolutePath, true,
                "Wrote a note to " + file.name + " (it is read automatically as a project " +
                    "instruction next turn): " + clean,
            )
        } catch (e: Exception) {
            Result(null, false, "NOT written: " + file.name + " could not be written (" + e.message + ").")
        }
    }
}
