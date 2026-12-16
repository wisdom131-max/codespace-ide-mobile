// LIVE CODE — this file is the implementation behind the AI agent's 3 connector tools
// (AgentTools.kt: list_connectors / connect_service / use_connector). The earlier
// "DEAD CODE" label was misleading (2026-09-07 correction): only the OLD OOB-flow
// implementation was dead; this backend-backed rewrite is live. The UI counterpart
// is ConnectorsHubSheet.kt (Connectors Hub, in Settings + Copilot chat overflow menu);
// both share ConnectorsApiClient + the backend connectors module (backend/src/connectors).

package com.codespace.ide.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.codespace.ide.data.ConnectorsApiClient
import com.codespace.ide.data.SecureTokenStore
import org.json.JSONArray

/**
 * AgentConnectorManager — OAuth connector system for external services, used by the in-app
 * AI agent's tool-calling loop (AgentTools.kt: list_connectors / connect_service / use_connector).
 *
 * REWRITTEN 2026-07-07: the previous implementation used Google's OOB ("out-of-band") OAuth
 * flow, which Google deprecated/killed in 2022, and asked the AI to manually "exchange" a
 * pasted code for a token with no real exchange step ever implemented. It never actually
 * worked for any service. This version calls the real backend (backend/src/connectors/ (TypeScript files),
 * deployed on Render) which holds real OAuth client secrets and does a proper
 * authorization-code -> access-token exchange server-side.
 *
 * GitHub is intentionally NOT handled here — GitHub sign-in is a separate, already-working
 * system (GitHubAuth.kt's Device Flow, wired into Settings > Accounts and used for git
 * push/pull auth). Keeping two different "GitHub connector" code paths would be confusing;
 * point users there instead.
 */
object AgentConnectorManager {

    /** Services the backend actually supports (see backend/src/connectors/connector-registry.ts). */
    const val PURPOSE_CONNECT = "connect"
    const val PURPOSE_PERMISSIONS = "permissions"

    private val OAUTH_SERVICES = listOf(
        "gmail", "gcalendar", "gdrive", "slack",
        // Phase 2 (Group A) — rows appear in the Hub; usable once server env vars are set.
        "gitlab", "notion", "figma", "linear", "jira", "discord", "canva", "huggingface",
        // 2026-12-16 (owner request): GitHub is its own connector row. It used to be
        // deliberately omitted because the editor's git push/pull has its own auth, but the
        // owner wants the API connector visible so the copilot can read repos, issues and PRs
        // without being told to go to Settings.
        "github",
    )

    /** Phase 1 (Item 4): personal-API-token services — user pastes the token in the Connectors Hub. */
    /**
     * 2026-12-16: internal so [ConnectorCredential] answers from the same list instead of keeping a
     * second copy that could drift. Nothing else about it changed.
     */
    internal val PAT_SERVICES = listOf("sentry", "vercel", "cloudflare", "posthog", "stripe", "railway", "render")

    /**
     * On-device services (2026-11-01): Firebase, Supabase and n8n are connectors in the Hub now,
     * but their credentials never leave the phone and their base URL is the user's own, so the
     * backend proxy cannot hold them the way it holds the OAuth providers. They are routed here
     * instead, through LocalConnectorStore + LocalConnectorCall.
     */
    private val LOCAL_SERVICES = com.codespace.ide.data.LocalConnectorStore.SERVICES

    val SERVICES get() = OAUTH_SERVICES + PAT_SERVICES + LOCAL_SERVICES

    /**
     * 2026-12-15 (owner): "2 connect panels ... I want just 1 which is the fancy one ... it's supposed
     * to be just 1 step I tap connect on the fancy one it takes me to the signing page". A personal
     * token has no sign-in page to open, so it is the only case that still needs the inline form.
     */
    fun isPersonalTokenService(service: String): Boolean = service in PAT_SERVICES

    private val DISPLAY_NAMES = mapOf(
        "gmail" to "Gmail",
        "gcalendar" to "Google Calendar",
        "gdrive" to "Google Drive",
        "slack" to "Slack",
        "sentry" to "Sentry",
        "vercel" to "Vercel",
        "cloudflare" to "Cloudflare",
        "posthog" to "PostHog",
        "stripe" to "Stripe",
        "railway" to "Railway",
        "render" to "Render",
        "gitlab" to "GitLab",
        "notion" to "Notion",
        "figma" to "Figma",
        "linear" to "Linear",
        "jira" to "Jira",
        "discord" to "Discord",
        "canva" to "Canva",
        "huggingface" to "Hugging Face",
        "github" to "GitHub",
        "firebase" to "Firebase",
        "supabase" to "Supabase",
        "n8n" to "n8n",
    )

    /** Phase 1 C3: when request_connector runs, the chat UI shows an inline
     * "Connect <Service>" card. Side-channel consumed by CopilotChatPanelInline
     * right after the agent loop returns. */
    @Volatile private var pendingConnectCard: String? = null

    /**
     * 2026-12-15: the service whose card was raised and when. The card marker above is consumed by
     * the UI the moment it shows the card, so the deadline needs its own record that nothing else
     * clears.
     */
    @Volatile private var signInService: String? = null
    @Volatile private var signInStartedAt: Long? = null

    /**
     * OWNER REQUEST (2026-11-24): a connector that is ALREADY connected can still need its card,
     * because permissions change - read-only to full access is the case they named. The card is the
     * same one; this says which mode it opens in, so a connected service does not just say
     * "already connected" and stop.
     */
    @Volatile private var pendingConnectPurpose: String? = null

    /** The label the chat card shows. Falls back to the raw id, capitalised, never to blank. */
    /**
     * 2026-12-14 (owner): "cover all connectors comprehensively". The card reads its title from the
     * display map and silently falls back to the raw id, so a service with no entry looked fine while
     * nobody had chosen its name. This makes that explicit, and the coverage test asserts it for
     * every service in the registry.
     */
    fun hasExplicitName(service: String): Boolean = DISPLAY_NAMES.containsKey(service)

    fun displayNameFor(service: String): String =
        DISPLAY_NAMES[service] ?: service.replaceFirstChar { it.uppercase() }

    fun consumePendingConnectCard(): String? {
        val s = pendingConnectCard
        pendingConnectCard = null
        return s
    }

    /** "permissions" when the card was asked for to change access, otherwise null. */
    fun consumePendingConnectPurpose(): String? {
        val p = pendingConnectPurpose
        pendingConnectPurpose = null
        return p
    }

    private fun requireAccessToken(context: Context): String? =
        SecureTokenStore(context).lastAccessToken?.takeIf { it.isNotBlank() }

    /**
     * 2026-12-15 (owner): asked how many connectors there are, the copilot called this, the call
     * timed out, and it answered that it could not know. The registry is a compile-time constant and
     * the connection state is the only part that needs a server, so the two are answered separately:
     * the registry always comes back, and the network can only ever add to it or say it is missing.
     */
    fun listConnectors(context: Context): String {
        val registry = "Registered services (" + SERVICES.size + "): " + SERVICES.joinToString(", ") + "."
        // 2026-12-15 (owner): MCP is its own category and nothing exposed it, so the copilot could not
        // say how many servers it had. Local read only, so it answers even with no network.
        val mcp = runCatching { McpInventory.describe(context) }.getOrElse { "MCP servers: unavailable." }
        val token = requireAccessToken(context)
            ?: return registry + "\n\n" + mcp +
                "\n\nConnection state unavailable: not signed in to CodeSpace IDE. " +
                "The registry and the MCP list above are complete and do not depend on the network."

        val result = ConnectorsApiClient.fetchStatus(token, context)
        return result.fold(
            onSuccess = { statuses ->
                val formatted = formatStatuses(statuses) { service ->
                    com.codespace.ide.data.LocalConnectorStore.isConfigured(context, service)
                }
                // Kept so a later failed refresh can say what was last true instead of nothing.
                com.codespace.ide.data.ConnectorStatusTextCache.save(context, formatted)
                registry + "\n\n" + mcp + "\n\n" + formatted
            },
            onFailure = { e ->
                val cached = com.codespace.ide.data.ConnectorStatusTextCache.load(context)
                val state = if (cached != null) {
                    cached.first + "\n(" +
                        com.codespace.ide.data.ConnectorStatusTextCache.agedNote(cached.second) +
                        "; a fresh check failed: " + e.message + ")"
                } else {
                    "Connection state unavailable: " + e.message + " and nothing is cached yet."
                }
                registry + "\n\n" + mcp + "\n\n" + state +
                    "\n\nThe counts above do not depend on the backend, so they stand."
            },
        )
    }

    /**
     * The inventory the model reads, and the place its "no gitlab tools" conclusion came from.
     *
     * A CONNECTED service used to be printed as a bare "[CONNECTED] GitLab (gitlab)" line, which
     * says a credential exists and says nothing about what can be done with it - so the agent
     * searched for a gitlab-specific tool, found none (there is no such tool by design), and
     * reported that it could not create the repo. Every connected service now prints the calls it
     * answers to, with the tool name in front, and the footer spells out the rule.
     *
     * Split out of listConnectors so a unit test can pin the output without a network call.
     */
    fun formatStatuses(
        statuses: List<ConnectorsApiClient.ConnectorStatus>,
        // 2026-12-15 (owner): the listing now names an explicit state per service instead of two
        // booleans, and a raised card is one of those states. The card fields are injectable so the
        // output can be pinned by a test without waiting ten minutes. They sit BEFORE the callback
        // so the existing trailing-lambda call sites still bind to onDeviceConfigured.
        signInServiceArg: String? = signInService,
        signInStartedAtArg: Long? = signInStartedAt,
        nowMs: Long = System.currentTimeMillis(),
        onDeviceConfigured: ((String) -> Boolean)? = null,
    ): String {
        val sb = StringBuilder("Available connectors:\n")
        var connected = 0
        for (s in statuses) {
            val startedAt = if (s.id == signInServiceArg) signInStartedAtArg else null
            val state = ConnectorState.of(s.configured, s.connected, startedAt, nowMs)
            val status = ConnectorState.label(state)
            sb.append("  ").append(status).append(' ').append(s.name).append(" (").append(s.id).append(")")
            // OWNER REPORT (2026-11-24): asked for a Slack connector, the copilot answered that it
            // "wasn't set up yet" and sent them to Settings. The listing named the state and no next
            // step, so the model invented one. Every not-connected service now carries its own route.
            if (!s.connected) {
                // The route comes from the state, so an open card is never answered with a second
                // card and an expired one is answered with exactly one fresh card.
                val minutes = if (startedAt != null) ConnectorSignIn.minutesLeft(startedAt, nowMs) else 0
                sb.append(
                    ConnectorState.next(state, s.id, displayNameFor(s.id), minutes)
                        ?: " — call request_connector(service \"" + s.id + "\") to connect it",
                )
            } else {
                // OWNER REQUEST (2026-11-24): connected is not finished - permissions change. The
                // model can only know that route if the listing says it.
                sb.append(" — to change its permissions (e.g. read-only to full access) call ")
                    .append("request_connector(service \"").append(s.id)
                    .append("\", purpose \"permissions\")")
            }
            sb.append('\n')
            if (s.connected) {
                connected++
                // Only for a connected service: showing recipes for something not signed in
                // would invite a call that can only fail.
                sb.append(ConnectorRecipes.usageLines(s.id))
            }
        }
        // The three on-device services never come back from /connectors/status - they are not on
        // the backend at all - so without this they would be invisible to the agent even though
        // the Hub shows them. Printed with their configured state and, once usable, their calls.
        for (service in LOCAL_SERVICES) {
            val ready = onDeviceConfigured?.invoke(service) == true
            sb.append("  ").append(if (ready) "[CONNECTED]" else "[not configured]")
                .append(' ').append(displayNameFor(service)).append(" (").append(service)
                .append(") — on this device\n")
            if (ready) sb.append(ConnectorRecipes.usageLines(service))
        }
        // Printed ALWAYS, not only when nothing is connected: the owner hit this exact gap while
        // one connector was already connected, which is why the old conditional never fired.
        sb.append("\nA connector that is not connected is NEVER set up by sending the owner to Settings.")
        sb.append("\nrequest_connector(service) brings its setup card straight into the chat, and that")
        sb.append("\ncard is the only route for every kind: OAuth sign-in, personal API token, MCP server")
        sb.append("\nand on-device connector. If the owner names a service that is not connected, call")
        sb.append("\nrequest_connector first, then answer.")
        sb.append("\nA CONNECTED service still has a card: when the owner wants different permissions -")
        sb.append("\nread-only to full access, or more scopes - call request_connector with")
        sb.append("\npurpose \"permissions\" so the card opens ready to change them. Never tell them to")
        sb.append("\nreconnect from Settings to widen access.")
        sb.append("\nAct on a CONNECTED service with use_connector(service, method, endpoint, body).")
        sb.append("\nThe endpoint is relative to that provider's API base. There are no per-provider")
        sb.append("\ntools: creating a GitLab repository is use_connector(service \"gitlab\", method \"POST\",")
        sb.append("\nendpoint \"/projects\", body {\"name\":\"my-repo\"}), not a gitlab_* tool.")
        sb.append("\nGitHub: use Settings > Accounts > Sign in with GitHub (separate device-flow system).")
        return sb.toString().trim()
    }

    /**
     * Kicks off the real OAuth flow: fetches a provider-hosted consent URL from the backend
     * and opens it in the system browser (Google/Slack block embedded WebViews for OAuth —
     * "disallowed_useragent" — so this must be a real browser tab, not an in-app WebView).
     * The backend's /connectors/callback page confirms success; re-run list_connectors
     * afterward (or reopen the Connectors sheet) to see the updated CONNECTED status —
     * there's no separate "paste the code back" step anymore.
     */
    fun connectService(service: String, scopes: JSONArray?, context: Context): String {
        if (ConnectorCredential.kindOf(service, "") == ConnectorCredential.Kind.PERSONAL_TOKEN) {
            return "${DISPLAY_NAMES[service]} connects with a personal API token, not a sign-in page. " +
                "The user should open the Connectors Hub (chat kebab or Settings (App-wide)) and tap ${DISPLAY_NAMES[service]}. " +
                "Use the request_connector tool to show them a connect card instead."
        }
        if (service !in SERVICES) {
            return "Unknown or unsupported service: $service. Available: ${SERVICES.joinToString(", ")}. " +
                "For GitHub, use Settings > Accounts > Sign in with GitHub instead."
        }
        val token = requireAccessToken(context)
            ?: return "Not signed in to CodeSpace IDE — sign in first, then try connecting ${DISPLAY_NAMES[service]} again."

        val result = ConnectorsApiClient.fetchAuthUrl(token, service, context)
        return result.fold(
            onSuccess = { authUrl ->
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    "Opened the ${DISPLAY_NAMES[service]} sign-in page in your browser. " +
                        "Finish signing in there, then come back — it'll show as connected."
                } catch (e: Exception) {
                    "Got the sign-in link but couldn't open a browser automatically: ${e.message}\n$authUrl"
                }
            },
            onFailure = { e ->
                // 2026-12-14 (owner): a timeout must say what actually happened, and the retry that
                // already ran must be visible, so "it timed out" is not mistaken for a dead service.
                if (e is com.codespace.ide.data.ConnectorsUnreachable) {
                    "Couldn't reach the connector service for ${DISPLAY_NAMES[service]} after two " +
                        "attempts (${e.message}). This is a network or backend problem, not your " +
                        "account: check the connection and try Connect again. Nothing was connected."
                } else {
                    "Couldn't start connecting ${DISPLAY_NAMES[service]}: ${e.message}"
                }
            },
        )
    }

    /**
     * Phase 1 C3: the agent asks to surface an inline "Connect <Service>" card in
     * the chat. Generic across OAuth + PAT connector types — the card just opens
     * the Connectors Hub, where each service runs its own flow.
     */
    fun requestConnectorCard(
        service: String,
        @Suppress("UNUSED_PARAMETER") context: Context,
        purpose: String = PURPOSE_CONNECT,
    ): String {
        if (service !in SERVICES) {
            return "Unknown service: $service. Available: ${SERVICES.joinToString(", ")}."
        }
        if (service == "github") return "GitHub connects from Settings > Accounts > Sign in with GitHub."
        val changing = purpose.trim().lowercase() == PURPOSE_PERMISSIONS
        pendingConnectCard = service
        signInService = service
        signInStartedAt = System.currentTimeMillis()
        pendingConnectPurpose = if (changing) PURPOSE_PERMISSIONS else null
        return if (changing) {
            "The user is being shown the permissions card for ${DISPLAY_NAMES[service]} in the chat, " +
                "opened in change mode. Tell them to tap Change permissions and re-consent with the " +
                "access they want (for example read-only to full access). Do not call this tool again " +
                "for ${DISPLAY_NAMES[service]} in this conversation."
        } else {
            "The user is being shown a 'Connect ${DISPLAY_NAMES[service]}' card in the chat. " +
                "Tell them to tap Connect on it and finish in the Connectors Hub, then continue your answer. " +
                "Do not call this tool again for ${DISPLAY_NAMES[service]} in this conversation."
        }
    }

    fun useConnector(
        service: String,
        method: String,
        endpoint: String,
        body: String,
        context: Context
    ): String {
        if (service !in SERVICES) {
            return "Unknown or unsupported service: $service. Available: ${SERVICES.joinToString(", ")}."
        }
        // 2026-12-15 (owner): a card that was never finished must not turn into a call that cannot
        // work. Once the 10-minute deadline passes, the copilot is told it expired and given the way
        // back in, instead of calling a service that will answer 401.
        val startedAt = signInStartedAt
        if (service == signInService && ConnectorSignIn.expired(startedAt, System.currentTimeMillis())) {
            signInService = null
            signInStartedAt = null
            return ConnectorSignIn.expiredNotice(displayNameFor(service))
        }
        // On-device first: these three are addressed from credentials on the phone, so they must
        // not depend on a VN Code cloud sign-in that the backend proxy needs.
        if (service in LOCAL_SERVICES) return useLocalConnector(service, method, endpoint, body, context)
        val token = requireAccessToken(context)
            ?: return "Not signed in to CodeSpace IDE — sign in first."

        val result = ConnectorsApiClient.proxyCall(token, service, method, endpoint, body, context)
        // 2026-12-16: every call leaves a record of what was asked and whether it worked, so the
        // answer to "what did you read" survives the turn. Recording can never break the call.
        runCatching {
            ConnectorDataUse.record(
                java.io.File(context.filesDir, "connector-data-use"),
                service,
                method,
                endpoint,
                if (result.isSuccess) "ok" else "error",
                System.currentTimeMillis(),
            )
        }
        return result.fold(
            onSuccess = { it.take(6000) },
            // 2026-12-15 (owner): one opaque sentence made a cold start, an expired sign-in and a
            // rate limit indistinguishable, so the only move was to call again. The code and the
            // next step now travel with the failure.
            onFailure = { e ->
                ConnectorFailure.report(
                    displayNameFor(service), e.message, e is java.io.IOException,
                )
            },
        )
    }

    /**
     * Firebase / Supabase / n8n: credentials on the device, called directly.
     *
     * The agent gets a sentence it can act on rather than a stack trace - an unconfigured service
     * is the common case, and "open the Connectors Hub" is the fix.
     */
    private fun useLocalConnector(
        service: String,
        method: String,
        endpoint: String,
        body: String,
        context: Context
    ): String {
        val name = displayNameFor(service)
        val store = com.codespace.ide.data.LocalConnectorStore
        if (store.activeProjectId(context) == null) {
            return "$name is configured per project and no project is open. Ask the user to open a project first."
        }
        if (!store.isConfigured(context, service)) {
            return "$name is not configured on this device yet. The user configures it in the Connectors Hub " +
                "(chat kebab menu or Settings), where it appears under \"On this device\". " +
                "Use request_connector with service \"$service\" to show them the card."
        }
        val key = when (service) {
            "firebase" -> store.value(context, "firebase", "firebase_apikey")
            "supabase" -> store.value(context, "supabase", "supabase_anon_key")
            else -> store.value(context, "n8n", "n8n_apikey")
        } ?: return "$name is missing its key. Ask the user to re-enter it in the Connectors Hub."
        val base = store.baseUrl(context, service)
            ?: return "$name is missing its URL. Ask the user to re-enter it in the Connectors Hub."
        return LocalConnectorCall.execute(
            LocalConnectorCall.build(service, base, key, method, endpoint, body)
        )
    }
}
