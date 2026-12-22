package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.data.SkillStore
import java.io.File

/**
 * 2026-12-23 (owner): "rea's skills install the way theirs do instead of me inventing a path."
 *
 * Codex's mechanism, read in its source and matched here step for step:
 *   - a skill is a DIRECTORY containing `SKILL.md`; the tree is walked, hidden directories pruned,
 *     with a depth limit and an entry ceiling (ext/skills/src/loader/discovery.rs:46, max_depth from
 *     MAX_SCAN_DEPTH, MAX_SKILLS_ENTRIES_PER_ROOT = 20_000);
 *   - metadata is YAML frontmatter between `---` lines (skills/src/parser.rs:200 extract_frontmatter:
 *     the first line must be exactly `---`, the block must be non-empty and closed);
 *   - `name` is optional and falls back to the directory name, is flattened to one line and capped at
 *     64 characters (MAX_NAME_LEN), and `description` is REQUIRED - a skill without one is an error,
 *     not a skill with a blank description (parser.rs:82-85);
 *   - `metadata.short-description` is optional (parser.rs:75-80);
 *   - third-party skills write prose like `description: Build for AWS: ECS`, which breaks a strict
 *     YAML parser, so Codex retries with a line-oriented repair (parser.rs:52-59). This parser reads
 *     key/value lines and splits on the FIRST colon, which is that repair by construction.
 *
 * Deliberate divergence, stated: Codex walks through an environment-access abstraction so it can
 * scan a sandbox as well as the host. Ours walks a plain File tree, and a path the app cannot read
 * (inside the proot guest) is scanned by the caller through the shell instead.
 */
internal object SkillDiscovery {

    const val SKILL_FILE = "SKILL.md"
    const val MAX_NAME_LEN = 64
    const val MAX_SCAN_DEPTH = 5
    const val MAX_ENTRIES = 20_000

    /** The roots Codex-compatible skills are found in, in the order they are tried. */
    fun roots(context: Context, projectRoot: String?): List<File> {
        val out = ArrayList<File>()
        val project = projectRoot?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (project != null) {
            // Ours first, then the two layouts other tools ship so a downloaded skill folder works
            // without being moved.
            out.add(File(project, ".vncode/skills"))
            out.add(File(project, ".codex/skills"))
            out.add(File(project, ".claude/skills"))
        }
        out.add(File(context.filesDir, "skills"))
        return out
    }

    data class Parsed(
        val name: String,
        val description: String,
        val shortDescription: String?,
        val body: String,
    )

    sealed interface Result {
        data class Ok(val parsed: Parsed) : Result
        data class Bad(val reason: String) : Result
    }

    /**
     * The frontmatter block, exactly as Codex extracts it: the first line must be `---`, the block
     * must have at least one line, and it must be closed by another `---`.
     */
    internal fun frontmatter(contents: String): String? {
        val lines = contents.lines()
        if (lines.isEmpty() || lines[0].trim() != "---") return null
        val block = ArrayList<String>()
        var closed = false
        for (i in 1 until lines.size) {
            if (lines[i].trim() == "---") { closed = true; break }
            block.add(lines[i])
        }
        if (block.isEmpty() || !closed) return null
        return block.joinToString("\n")
    }

    /** The markdown after the frontmatter, which is what the model reads as the instructions. */
    internal fun body(contents: String): String {
        val lines = contents.lines()
        if (lines.isEmpty() || lines[0].trim() != "---") return contents.trim()
        var end = -1
        for (i in 1 until lines.size) if (lines[i].trim() == "---") { end = i; break }
        if (end < 0) return contents.trim()
        return lines.drop(end + 1).joinToString("\n").trim()
    }

    private fun oneLine(value: String): String =
        value.trim().removeSurrounding("\"").removeSurrounding("'")
            .replace(Regex("\\s+"), " ").trim()

    fun parse(contents: String, defaultName: String): Result {
        val block = frontmatter(contents)
            ?: return Result.Bad("missing YAML frontmatter delimited by ---")
        var name: String? = null
        var description: String? = null
        var short: String? = null
        var inMetadata = false
        for (raw in block.lines()) {
            if (raw.isBlank()) continue
            val indent = raw.takeWhile { it == ' ' || it == '\t' }.length
            val line = raw.trim()
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            // A nested block starts when the key has no value and its children are indented.
            if (indent > 0 || inMetadata) {
                if (key == "short-description" || key == "short_description") {
                    short = oneLine(value).ifBlank { null }
                }
                continue
            }
            when (key) {
                "name" -> name = oneLine(value)
                "description" -> description = oneLine(value)
                "metadata" -> inMetadata = true
            }
        }
        val resolvedName = name?.takeIf { it.isNotBlank() } ?: oneLine(defaultName)
        if (resolvedName.length > MAX_NAME_LEN) {
            return Result.Bad("invalid name: longer than $MAX_NAME_LEN characters")
        }
        val resolvedDescription = description?.takeIf { it.isNotBlank() }
            ?: return Result.Bad("missing field `description`")
        return Result.Ok(Parsed(resolvedName, resolvedDescription, short, body(contents)))
    }

    /** Every `SKILL.md` under [root], hidden directories pruned, depth and entries capped. */
    fun find(root: File): List<File> {
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<File>()
        var seen = 0
        fun walk(dir: File, depth: Int) {
            if (depth > MAX_SCAN_DEPTH || seen >= MAX_ENTRIES) return
            val children = dir.listFiles() ?: return
            for (f in children.sortedBy { it.name }) {
                if (seen++ >= MAX_ENTRIES) return
                if (f.isDirectory) {
                    if (f.name.startsWith(".")) continue
                    walk(f, depth + 1)
                } else if (f.name.equals(SKILL_FILE, ignoreCase = true)) {
                    out.add(f)
                }
            }
        }
        walk(root, 0)
        return out
    }

    data class Report(
        val installed: List<String> = emptyList(),
        val refused: List<Pair<String, String>> = emptyList(),
        val scanned: Int = 0,
    ) {
        fun render(): String {
            if (scanned == 0) return "No SKILL.md was found there."
            val sb = StringBuilder()
            sb.append("Found ").append(scanned).append(" SKILL.md file")
            if (scanned != 1) sb.append('s')
            sb.append(".\n")
            if (installed.isNotEmpty()) {
                sb.append("Installed ").append(installed.size).append(": ")
                sb.append(installed.joinToString(", ")).append(".\n")
            }
            for ((path, why) in refused) {
                sb.append("Refused ").append(path).append(": ").append(why).append(".\n")
            }
            return sb.toString().trim()
        }
    }

    /**
     * Install every skill under [root]. The directory name is the fallback name, exactly as Codex
     * uses it, and a file that fails the rules is reported with its reason instead of being skipped
     * silently.
     */
    fun install(
        context: Context,
        projectRoot: String?,
        root: File,
        existing: Set<String> = emptySet(),
    ): Report {
        val files = find(root)
        if (files.isEmpty()) return Report()
        val installed = ArrayList<String>()
        val refused = ArrayList<Pair<String, String>>()
        for (file in files) {
            val dirName = file.parentFile?.name ?: file.nameWithoutExtension
            val read = runCatching { file.readText() }
            val text = read.getOrNull()
            if (text == null) {
                refused.add(
                    file.absolutePath to
                        ("could not be read: " + (read.exceptionOrNull()?.message ?: "unknown error")),
                )
                continue
            }
            when (val parsed = parse(text, dirName)) {
                is Result.Bad -> refused.add(file.absolutePath to parsed.reason)
                is Result.Ok -> {
                    val slug = parsed.parsed.name.lowercase()
                        .replace(Regex("[^a-z0-9]+"), "-").trim('-')
                    if (slug in existing) {
                        refused.add(file.absolutePath to "already installed as $slug")
                        continue
                    }
                    runCatching {
                        SkillStore.save(
                            context, projectRoot,
                            parsed.parsed.name, parsed.parsed.description, parsed.parsed.body,
                        )
                    }.onSuccess { installed.add(parsed.parsed.name) }
                        .onFailure { refused.add(file.absolutePath to ("could not be saved: " + (it.message ?: "unknown error"))) }
                }
            }
        }
        return Report(installed, refused, files.size)
    }

    /**
     * Install one skill whose text came back from somewhere the app cannot open as a file (a path
     * inside the guest, read through the shell). Returns the installed name, or the refusal reason.
     */
    fun installText(
        context: Context,
        projectRoot: String?,
        displayPath: String,
        text: String,
        defaultName: String,
        existing: Set<String>,
    ): Pair<String?, String?> {
        return when (val parsed = parse(text, defaultName)) {
            is Result.Bad -> null to parsed.reason
            is Result.Ok -> {
                val slug = parsed.parsed.name.lowercase()
                    .replace(Regex("[^a-z0-9]+"), "-").trim('-')
                if (slug in existing) null to "already installed as $slug"
                else runCatching {
                    SkillStore.save(context, projectRoot, parsed.parsed.name, parsed.parsed.description, parsed.parsed.body)
                }.fold(
                    onSuccess = { parsed.parsed.name to null },
                    onFailure = { null to ("could not be saved: " + (it.message ?: "unknown error") + " (" + displayPath + ")") },
                )
            }
        }
    }
}
