package com.codespace.ide.agent.guards

/**
 * 2026-12-06 - files a model must never be allowed to write, whatever the approval level says.
 *
 * Source: Harness' gate() carries a protected-path list for exactly this reason, and VN Code had
 * the rule in one place only (BackupManager refuses to overwrite its own state) with nothing at the
 * write gate. An approval card cannot be the guard here: the model asks, the user taps allow, and a
 * credential is gone. So this refuses BEFORE the card is shown and names the rule, which is the
 * difference between "the user said yes" and "the app would not ask".
 *
 * Scope is deliberately narrow. It is a denylist of files whose CONTENT is a secret or whose
 * modification breaks the repository, not a general sandbox: .versionhistory, build outputs and
 * normal sources stay writable, because refusing those would make the editor useless.
 */
internal object ProtectedPaths {

    /** Rule id plus the human reason, so a refusal can name what stopped it. */
    internal data class Rule(val id: String, val reason: String, val matches: (String) -> Boolean)

    private fun name(path: String): String =
        path.substringAfterLast('/').substringAfterLast('\\')

    private fun lower(path: String): String = path.replace('\\', '/').lowercase()

    internal val rules: List<Rule> = listOf(
        Rule("env", "environment files hold credentials") { p ->
            val n = name(p).lowercase()
            // Templates hold no secrets and a model legitimately edits them, so the suffix decides.
            val template = n.endsWith(".example") || n.endsWith(".sample") || n.endsWith(".template")
            !template && (n == ".env" || n.startsWith(".env.") || n.endsWith(".env"))
        },
        Rule("key-material", "private keys and keystores are not edited by a model") { p ->
            val n = name(p).lowercase()
            n.endsWith(".keystore") || n.endsWith(".jks") || n.endsWith(".p12") ||
                n.endsWith(".pem") || n.endsWith(".key") ||
                n == "id_rsa" || n == "id_ed25519" ||
                n.startsWith("id_rsa.") || n.startsWith("id_ed25519.")
        },
        Rule("git-internals", "git's own metadata is not a source file") { p ->
            val l = lower(p)
            // Both shapes occur: an absolute path names "/.git/config", a project-relative one
            // starts with it, so the leading slash cannot be assumed.
            l.contains("/.git/config") || l.endsWith("/.git/config") || l.startsWith(".git/config") ||
                l.contains("/.git/hooks") || l.startsWith(".git/hooks")
        },
        Rule("local-sdk", "local SDK pointers are machine-specific") { p ->
            name(p).lowercase() == "local.properties"
        },
        Rule("app-secrets", "an app's secret store is not edited by a model") { p ->
            val n = name(p).lowercase()
            n == "secrets.properties" || n == "keystore.properties" || n == "signing.properties"
        },
    )

    /** The rule that forbids writing this path, or null when the path is allowed. */
    internal fun ruleFor(path: String): Rule? {
        val clean = path.trim()
        if (clean.isEmpty()) return null
        return rules.firstOrNull { runCatching { it.matches(clean) }.getOrDefault(false) }
    }

    /**
     * A refusal sentence, or null when the write may proceed. Names the file and the rule so the
     * model can choose another route instead of retrying the same write.
     */
    internal fun refusal(path: String): String? {
        val rule = ruleFor(path) ?: return null
        return "Refused: " + path + " is protected (" + rule.reason + ", rule " + rule.id +
            "). This is a hard rule and no approval overrides it. Change a normal source file " +
            "instead, or ask the user to edit it themselves."
    }
}
