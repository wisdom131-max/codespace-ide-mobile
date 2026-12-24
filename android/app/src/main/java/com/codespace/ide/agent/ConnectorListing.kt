package com.codespace.ide.agent

/**
 * 2026-12-24 (owner: "Complete the remaining 8"). Codex's connector store carries a listing per
 * connector: who develops it, where its site is, where its privacy policy is, and screenshots. Ours
 * carried a category and a description and nothing else, which PluginBundle's own comment named as
 * the gap ("that block is not carried, because there is no store to render it").
 *
 * Only what is actually known is recorded. A service with no entry says "not recorded" rather than
 * being filled with a guessed developer or URL: a wrong privacy link in a permissions screen is
 * worse than an empty one.
 */
object ConnectorListing {

    data class Listing(
        val service: String,
        val developer: String,
        val website: String,
        val privacy: String,
        val category: String,
        val note: String = "",
    )

    private val KNOWN: Map<String, Listing> = listOf(
        Listing("gmail", "Google", "https://mail.google.com", "https://policies.google.com/privacy", "mail"),
        Listing("gcalendar", "Google", "https://calendar.google.com", "https://policies.google.com/privacy", "calendar"),
        Listing("gdrive", "Google", "https://drive.google.com", "https://policies.google.com/privacy", "files"),
        Listing("slack", "Slack Technologies", "https://slack.com", "https://slack.com/trust/privacy/privacy-policy", "chat"),
        Listing("github", "GitHub", "https://github.com", "https://docs.github.com/site-policy/privacy-policies/github-privacy-statement", "code"),
        Listing("gitlab", "GitLab", "https://gitlab.com", "https://about.gitlab.com/privacy/", "code"),
        Listing("notion", "Notion Labs", "https://notion.so", "https://www.notion.so/notion/Privacy-Policy", "docs"),
        Listing("linear", "Linear", "https://linear.app", "https://linear.app/privacy", "issues"),
        Listing("jira", "Atlassian", "https://www.atlassian.com/software/jira", "https://www.atlassian.com/legal/privacy-policy", "issues"),
        Listing("figma", "Figma", "https://www.figma.com", "https://www.figma.com/legal/privacy/", "design"),
        Listing("discord", "Discord", "https://discord.com", "https://discord.com/privacy", "chat"),
        Listing("stripe", "Stripe", "https://stripe.com", "https://stripe.com/privacy", "payments"),
        Listing("sentry", "Sentry", "https://sentry.io", "https://sentry.io/privacy/", "monitoring"),
        Listing("vercel", "Vercel", "https://vercel.com", "https://vercel.com/legal/privacy-policy", "hosting"),
        Listing("cloudflare", "Cloudflare", "https://www.cloudflare.com", "https://www.cloudflare.com/privacypolicy/", "network"),
        Listing("supabase", "Supabase", "https://supabase.com", "https://supabase.com/privacy", "database"),
        Listing("firebase", "Google", "https://firebase.google.com", "https://policies.google.com/privacy", "database"),
        Listing("huggingface", "Hugging Face", "https://huggingface.co", "https://huggingface.co/privacy", "models"),
    ).associateBy { it.service }

    /** The listing for one service, with "not recorded" where nothing is known. */
    fun of(service: String): Listing {
        val key = service.trim().lowercase()
        return KNOWN[key] ?: Listing(
            service = key,
            developer = "not recorded",
            website = "not recorded",
            privacy = "not recorded",
            category = "not recorded",
            note = "This service has no listing yet; its permissions screen says only what the " +
                "connector itself reports.",
        )
    }

    fun isKnown(service: String): Boolean = KNOWN.containsKey(service.trim().lowercase())

    /** Rendered for the copilot: one block per field, empty lines dropped. */
    fun render(service: String): String {
        val l = of(service)
        return buildString {
            append("Connector: ").append(l.service).append('\n')
            append("  developer: ").append(l.developer).append('\n')
            append("  website: ").append(l.website).append('\n')
            append("  privacy: ").append(l.privacy).append('\n')
            append("  category: ").append(l.category)
            if (l.note.isNotBlank()) append('\n').append("  ").append(l.note)
        }
    }

    /** Every listing, for the hub's "what am I giving access to" block. */
    fun renderAll(): String =
        "Listings recorded for " + KNOWN.size + " connector(s):\n" +
            KNOWN.keys.sorted().joinToString("\n") { "  " + it + " - " + KNOWN[it]!!.developer }
}
