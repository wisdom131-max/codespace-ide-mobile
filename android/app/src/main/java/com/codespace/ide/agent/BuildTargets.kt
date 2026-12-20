package com.codespace.ide.agent

import java.io.File

/**
 * E7 (2026-12-20): how THIS project is built and tested, detected and carried as state.
 *
 * The copilot used to guess the command: `./gradlew test` on a project whose task is `testDebugUnitTest`,
 * `npm test` where the script is `test:unit`. A wrong guess costs a whole turn and looks like a failure.
 * This reads the project once and answers with the commands the project itself declares, each with the
 * file that proves it. Nothing is invented: no evidence, no line.
 *
 * Sources, in order:
 *  - `.vscode/tasks.json`, through [ProjectTasksSpec], which already parses VS Code's format;
 *  - the project's own build files (gradlew, package.json, Cargo.toml, go.mod, pyproject/pytest).
 */
internal object BuildTargets {

    data class Target(val kind: String, val command: String, val evidence: String)

    /** Detected targets, build first then test. Empty when the project declares nothing. */
    fun detect(root: File?): List<Target> {
        if (root == null || !root.isDirectory) return emptyList()
        val out = ArrayList<Target>()

        // 1. VS Code tasks: the project's own words, if it has any.
        val tasks = runCatching { ProjectTasksSpec.parse(
            File(root, ".vscode/tasks.json").takeIf { it.isFile }?.readText() ?: "",
        ) }.getOrNull()
        if (tasks is ProjectTasksSpec.ReadOk) {
            for (t in tasks.tasks) {
                if (!ProjectTasksSpec.isSupported(t)) continue
                val kind = when (t.group) {
                    ProjectTasksSpec.Group.TEST -> "test"
                    ProjectTasksSpec.Group.BUILD -> "build"
                    ProjectTasksSpec.Group.NONE -> continue
                }
                out.add(Target(kind, ProjectTasksSpec.commandLine(t, root.absolutePath), "tasks.json: " + t.label))
            }
        }

        // 2. Well-known build files. Only when that file is actually there.
        if (File(root, "gradlew").isFile) {
            add(out, "build", "./gradlew assembleDebug", "gradlew")
            add(out, "test", "./gradlew test", "gradlew")
        }
        val pkg = File(root, "package.json")
        if (pkg.isFile) {
            val scripts = runCatching {
                org.json.JSONObject(pkg.readText()).optJSONObject("scripts")
            }.getOrNull()
            if (scripts != null) {
                for (key in listOf("build", "test", "test:unit", "test:ci")) {
                    if (scripts.has(key)) add(out, if (key.startsWith("test")) "test" else "build",
                        "npm run " + key, "package.json scripts." + key)
                }
            }
        }
        if (File(root, "Cargo.toml").isFile) {
            add(out, "build", "cargo build", "Cargo.toml")
            add(out, "test", "cargo test", "Cargo.toml")
        }
        if (File(root, "go.mod").isFile) {
            add(out, "build", "go build ./...", "go.mod")
            add(out, "test", "go test ./...", "go.mod")
        }
        if (File(root, "pytest.ini").isFile || File(root, "pyproject.toml").isFile) {
            add(out, "test", "pytest", "pyproject.toml or pytest.ini")
        }
        return out.distinctBy { it.kind + "|" + it.command }
    }

    private fun add(out: MutableList<Target>, kind: String, command: String, evidence: String) {
        if (out.none { it.command == command }) out.add(Target(kind, command, evidence))
    }

    /** The prompt block. Empty when nothing was detected, so a bare folder sends nothing new. */
    fun block(root: File?): String {
        val targets = detect(root)
        if (targets.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("HOW THIS PROJECT IS BUILT AND TESTED (detected from its own files, not guessed):\n")
        for (t in targets) sb.append("- ").append(t.kind).append(": ").append(t.command)
            .append(" (").append(t.evidence).append(")\n")
        sb.append("Use these commands as they are. If one is wrong for what you are doing, say which and why ")
        sb.append("rather than substituting a guess.")
        return sb.toString()
    }
}
