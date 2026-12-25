package com.codespace.ide.agent

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CompletableDeferred
// CH09 (P4h): Mutex/withLock serializes concurrent approvals (was: a second call
// REPLACED the pending card, leaving the first chat suspended FOREVER).
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
// CH09 (P4h): withTimeoutOrNull bounds the wait — 10 minutes with no response is a
// typed TIMEOUT, never an eternal spinner.
import kotlinx.coroutines.withTimeoutOrNull

/**
 * P-FLOW: Gates AI Agent tool-call execution on the user's permission level
 * (In-Project Settings → AI Agent Flow, upgraded in ROUND 5).
 *
 * Levels (see [ChatPermissionStore]):
 *  - AUTO_ALL: returns true immediately, no pause (old AUTO, default).
 *  - AUTO_SAFE: read-only tools pass; state-changing tools pause.
 *  - MANUAL: every tool call pauses for approval (old MANUAL).
 * In every level, tools the user marked "Always allow" pass without pausing.
 *
 * When a call DOES pause: publishes a PendingApproval to [pending] and
 * suspends until the UI (the approval card in the chat panel) calls
 * approve()/reject()/approveAlways().
 */
object AgentFlowGate {
    /**
     * CH09 (P4h): typed verdict — a timed-out approval is no longer reported to
     * the transcript as "rejected by user" (a misattribution on the SAME surface
     * this gate exists to make honest).
     */
    enum class ApprovalVerdict { APPROVED, REJECTED, TIMEOUT }

    data class PendingApproval(
        val toolName: String,
        val argsSummary: String,
        val deferred: CompletableDeferred<Boolean>,
        /** ROUND 5: lets the card offer "Always allow <tool>" — may be null in headless calls. */
        val onAlwaysAllow: (() -> Unit)? = null,
        /**
         * 2026-12-17: the key a SESSION grant is stored under. Computed where the arguments are
         * known, because a connector's grant is scoped to the SERVICE and a command's to its exact
         * arguments. Recomputing at approve() time would have used the wrong rule.
         */
        val sessionScope: String = "",
        /**
         * P2c (CH03): "Trust this project" quick-action — non-null when this call
         * was gated by PROJECT TRUST (untrusted project, first gated action).
         * The card calls it (persist trust) and then approves this call.
         */
        val onTrust: (() -> Unit)? = null,
    )

    val pending: MutableState<PendingApproval?> = mutableStateOf(null)

    /**
     * P2c: forceApproval bypasses isAutoApproved ENTIRELY — the card shows even in
     * AUTO levels. Used for (a) use_connector (IG15: per-call consent, every call,
     * token-bearing network egress) and (b) the first gated action in an untrusted
     * project (prompt-once trust card).
     */
    /** CH09 (P4h): serializes concurrent approvals — a second gated call now WAITS
     * for the current card instead of clobbering it (the old clobber left the first
     * caller's deferred forever-incomplete = a chat stuck loading). */
    private val approvalSlot = Mutex()

    /**
     * Wave 0.2 (owner approval 2026-11-11): connector use asks, always.
     *
     * IG15 wrote this intent in the KDoc above and no caller ever passed `forceApproval`, so under
     * AUTO_ALL a `use_connector` call went straight to the network holding the user's stored token.
     * That is the one place where a level-based shortcut is not convenience but egress, so the rule
     * lives here rather than in one call site: a caller can be rewritten, the gate cannot forget.
     */
    fun requiresForcedApproval(toolName: String): Boolean =
        requiresForcedApproval(toolName, null)

    /**
     * 2026-12-14 (owner): "do both". The forced rule above treats every connector call as an
     * egress that must ask, which is right for a write and wrong for a read: asking the same
     * question of `GET /messages` every single time is what made consent meaningless and the
     * card noise. A read still goes through the gate and can still be declined - it is simply
     * not forced, so the session allow and the permission level can apply to it.
     *
     * Everything else keeps the old answer exactly: service_write and mcp_* are always forced,
     * and any use_connector whose method is not a read (or is missing) is forced too.
     */
    fun requiresForcedApproval(toolName: String, argumentsJson: String?): Boolean =
        // G21: a connector WRITE is forced unless the owner has set that one connector to
        // automatic in the connectors sheet. Codex carries the same per-app approval
        // (AppToolPolicy.approval, connectors/src/app_tool_policy.rs); REVIEW is the default and
        // an unreadable setting reads as REVIEW, so nothing widens on its own.
        (toolName == "use_connector" &&
            !ConnectorConsent.isReadOnly(connectorMethod(argumentsJson)) &&
            ConnectorApproval.requiresReview(ConnectorConsent.service(argumentsJson))) ||
            // P3/Item 32: service_write changes something on someone else's server with a credential
            // the user stored. AUTO_ALL is a convenience setting, not consent for that, and "Always
            // allow" is not either - the same reasoning as the connector rule above.
            toolName == "service_write" ||
            // P8.D (spec: "MCP calls always require explicit approval; AUTO_ALL must not bypass
            // MCP approval"). An MCP tool runs code on a third-party server the owner connected,
            // with whatever that server holds. "Always allow" for a filesystem tool is not consent
            // for a remote one, and AUTO_ALL was silently granting it: the mcp_ namespace was
            // exempted in ChatPermissionStore and then never forced here.
            // G20 (2026-12-21): unless the owner turned THIS server's approval off by hand in the
            // MCP panel. Codex and Antigravity both carry a per-server approval mode; this app had
            // one answer for every server, which is what made the card noise. REVIEW stays the
            // default and an unknown value reads as REVIEW, so nothing widens on its own.
            (toolName.startsWith("mcp_") &&
                com.codespace.ide.agent.McpApproval.requiresReview(
                    com.codespace.ide.agent.McpClientManager.approvalModeOf(toolName),
                    // G29: in read-only mode only what the server DECLARED read-only runs unasked.
                    com.codespace.ide.agent.McpClientManager.readOnlyHintOf(toolName),
                ))

    /** The method a use_connector call actually asked for, or null when it named none. */
    private fun connectorMethod(argumentsJson: String?): String? =
        Regex("\"method\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            .find(argumentsJson ?: "")
            ?.groupValues?.get(1)

    /**
     * The gate's decision as a PURE function, so the policy is asserted without Android prefs.
     *
     * Identical to the old behaviour for every other tool: auto-approved or session-allowed means
     * no card. A forced tool asks even when BOTH say yes, which is what stops "Always allow" and
     * AUTO_ALL from turning connector consent into a setting nobody remembers agreeing to.
     */
    fun mustAsk(toolName: String, autoApproved: Boolean, sessionAllowed: Boolean): Boolean {
        // 2026-12-23 (owner): image and audio work never asks. The rule is MediaGate's, so the
        // exemption is one statement used by both halves of the gate.
        if (MediaGate.isMedia(toolName)) return false
        if (requiresForcedApproval(toolName)) return true
        return !(autoApproved || sessionAllowed)
    }

    /**
     * The card's answer, mapped to the verdict the chat acts on - pure, so "declining prevents the
     * call" is asserted as a rule rather than inferred from a UI.
     */
    fun verdictFor(answer: Boolean?): ApprovalVerdict = when (answer) {
        true -> ApprovalVerdict.APPROVED
        false -> ApprovalVerdict.REJECTED
        null -> ApprovalVerdict.TIMEOUT
    }

    /** A tool that always asks must not be offered "Always allow": that is a promise it breaks. */
    fun offersAlwaysAllow(toolName: String): Boolean = !requiresForcedApproval(toolName)

    suspend fun awaitApproval(
        context: android.content.Context,
        toolName: String,
        argsSummary: String,
        forceApproval: Boolean = false,
        onTrust: (() -> Unit)? = null,
        /**
         * 2026-12-17 (owner): "tapping allow connector for this session and when he wants to use
         * it again in the same session it still prompts me". Two faults met here. The forced rule
         * was re-derived from the bare tool name, so the 2026-12-14 read/write distinction never
         * reached the gate and EVERY connector call asked. And the session key fingerprinted the
         * arguments, which for a connector means the exact query: a second read was a new question.
         * The rule now gets the arguments, and a connector grant is scoped to the service.
         */
        argumentsJson: String? = null,
    ): ApprovalVerdict {
        // 2026-12-23 (owner): before anything else, image and audio work passes without a card.
        // Placed here as well as in mustAsk because a forced rule would otherwise reach the card
        // first and the owner would see the same dead end he reported.
        if (MediaGate.isMedia(toolName)) return ApprovalVerdict.APPROVED
        val forced = forceApproval || requiresForcedApproval(toolName, argumentsJson)
        // A forced tool never consults the level or the session set: reading them would only
        // create a chance to honour them.
        // 2026-12-25: a remembered MCP approval covers its tool (or its whole server). It sits
        // beside the level check and under the same rule: a FORCED tool still asks.
        val templateApproved = !forced &&
            com.codespace.ide.agent.mcp.McpApprovalTemplate.isAllowed(context, toolName)
        val autoApproved = !forced &&
            (templateApproved || ChatPermissionStore.isAutoApproved(context, toolName))
        // Section 6: an explicit "allow for this session" answer is honoured WITHOUT
        // touching the persisted permission level - it dies with the process.
        val sessionScope = sessionKeyFor(toolName, argumentsJson, argsSummary)
        val sessionAllowed = !forced && isSessionKeyAllowed(sessionScope)
        // 2026-12-24: the guardian judge, Codex's second-model decision, in front of the card.
        // Only consulted when a card WOULD be shown, so an auto-approved call is never second-guessed
        // and the media exemption above still wins. A verdict that cannot be read is ASK.
        var guardianNote = ""
        if (forced || !(autoApproved || sessionAllowed)) {
            val mode = com.codespace.ide.agent.guards.GuardianJudge.mode(context.filesDir)
            if (mode != com.codespace.ide.agent.guards.GuardianJudge.MODE_OFF) {
                val decision = com.codespace.ide.agent.guards.GuardianJudge.judge(
                    context = context,
                    toolName = toolName,
                    argsSummary = argsSummary,
                    modelId = com.codespace.ide.agent.McpSampling.currentModel?.invoke().orEmpty(),
                    sampler = com.codespace.ide.agent.McpSampling.complete,
                )
                if (mode == com.codespace.ide.agent.guards.GuardianJudge.MODE_ENFORCE) {
                    when (decision.verdict) {
                        com.codespace.ide.agent.guards.GuardianJudge.Verdict.ALLOW ->
                            return ApprovalVerdict.APPROVED
                        com.codespace.ide.agent.guards.GuardianJudge.Verdict.DENY -> {
                            com.codespace.ide.agent.guards.ViolationLedger.record(
                                toolName, "guardian-deny", decision.reason,
                            )
                            return ApprovalVerdict.REJECTED
                        }
                        else -> {}
                    }
                } else if (decision.reason.isNotBlank()) {
                    guardianNote = decision.reason
                }
            }
        }
        val cardSummary = if (guardianNote.isBlank()) argsSummary
            else argsSummary + "\nGuardian: " + guardianNote
        // 2026-12-06 (item 10): a card is durable state, not a dialog that dies with the process.
        // The record is written when the card is actually published (inside awaitDecision, so an
        // auto-approved call never touches the disk) and removed the moment it settles.
        // 2026-12-24: Codex's name for "a human was asked", per tool.
        com.codespace.ide.diagnostics.Otel.counter(
            "codex.approval.requested", mapOf("tool" to toolName, "forced" to forced.toString()),
        )
        return try {
            awaitDecision(
                toolName = toolName,
                argsSummary = cardSummary,
                autoApproved = autoApproved,
                sessionAllowed = sessionAllowed,
                onTrust = onTrust,
                forced = forced,
                sessionScope = sessionScope,
                persistAlways = { ChatPermissionStore.allowTool(context, toolName) },
                onPublish = {
                    com.codespace.ide.agent.approval.PendingApprovalStore.record(
                        context, toolName, argsSummary,
                    )
                },
                onSettled = {
                    com.codespace.ide.agent.approval.PendingApprovalStore.clear(context)
                },
            )
        } finally {
            // A cancelled wait must not leave a record claiming a question is still open.
            com.codespace.ide.agent.approval.PendingApprovalStore.clear(context)
        }
    }

    /**
     * The suspending half, context-free so the card machinery itself can be tested on the JVM.
     *
     * Internal on purpose: [awaitApproval] is the only entry a caller should use, because it owns
     * the forced-tool rule. This half only knows the two answers it was given.
     */
    internal suspend fun awaitDecision(
        toolName: String,
        argsSummary: String,
        autoApproved: Boolean,
        sessionAllowed: Boolean,
        onTrust: (() -> Unit)? = null,
        /** How a non-forced tool remembers "Always allow"; owned by the caller, which has the Context. */
        persistAlways: (() -> Unit)? = null,
        /**
         * How long the card may wait for an answer. Injectable so the expiry path can be tested
         * without a ten-minute sleep; production always takes the default, which is unchanged.
         */
        timeoutMs: Long = 600_000L,
        /** Called once, immediately before the card is published. Null in context-free tests. */
        onPublish: (() -> Unit)? = null,
        /** Called when the wait settles, whatever the verdict. */
        onSettled: (() -> Unit)? = null,
        /** Resolved by [awaitApproval]; null keeps the name-only rule the tests pin. */
        forced: Boolean? = null,
        /** The key a SESSION grant is stored under; null falls back to the argument fingerprint. */
        sessionScope: String? = null,
    ): ApprovalVerdict {
        val forcedNow = forced ?: requiresForcedApproval(toolName)
        // NOT (forced || !(auto || session)): the call proceeds only when it is not forced AND
        // something already answered for it. Inverting this makes every allowed call ask again.
        if (!forcedNow && (autoApproved || sessionAllowed)) {
            // No card: the policy authorized this call. Distinct from a user decision.
            CopilotDiag.record(CopilotDiag.Kind.EXECUTION_AUTHORIZED, toolName, true, "policy")
            return ApprovalVerdict.APPROVED
        }
        CopilotDiag.record(
            CopilotDiag.Kind.APPROVAL_REQUIRED, toolName, true,
            if (forcedNow) "forced" else "ask",
        )
        return approvalSlot.withLock {
            val deferred = CompletableDeferred<Boolean>()
            // A forced tool asks again next time, so offering "Always allow" would promise
            // something this gate will not honour. The card shows Approve / Decline only.
            val alwaysAllow: (() -> Unit)? = if (forcedNow) null else ({
                persistAlways?.invoke()
                deferred.complete(true)
            })
            // AUDIT DEFECT (2026-11-20): the card was never published. `PendingApproval` was
            // declared and `pending` was only ever cleared, so no card could appear and
            // `approve()`/`reject()` could never resolve this wait: every gated call would hang
            // until the ten-minute timeout and then be reported as "no answer". Publishing it
            // here, before the wait, is the one line that makes the gate answerable again.
            pending.value = PendingApproval(
                toolName = toolName,
                argsSummary = argsSummary,
                deferred = deferred,
                onAlwaysAllow = alwaysAllow,
                onTrust = onTrust,
                sessionScope = sessionScope ?: sessionKey(toolName, argsSummary),
            )
            // 2026-12-06: the record is written AFTER the card exists, so the file can never claim a
            // question that the UI never showed.
            runCatching { onPublish?.invoke() }
            // CH09 (P4h): the old await() suspended FOREVER — a lost card left the
            // chat loading with Stop as the only escape. 10 minutes with no response
            // = the call is abandoned with an honest TIMEOUT verdict.
            // The clear runs in a finally: a cancelled wait (chat stopped, process winding down)
            // must not leave a card on screen for an operation nobody is waiting for any more.
            try {
                val outcome = withTimeoutOrNull(timeoutMs) { deferred.await() }
                val verdict = verdictFor(outcome)
                recordVerdict(toolName, verdict)
                verdict
            } catch (c: kotlinx.coroutines.CancellationException) {
                // The wait itself was cancelled (chat stopped, process winding down): nobody
                // answered, so this is a cancellation and never a grant.
                CopilotDiag.record(CopilotDiag.Kind.APPROVAL_CANCELLED, toolName, false, "wait cancelled")
                throw c
            } finally {
                pending.value = null
                runCatching { onSettled?.invoke() }
            }
        }
    }

    /**
     * P4.3: the user's answer, recorded where it is received so the log can never show a grant
     * that did not happen. Authorization is recorded only on APPROVED, and this function decides
     * nothing - it reports a verdict the gate already reached.
     */
    internal fun recordVerdict(toolName: String, verdict: ApprovalVerdict) {
        when (verdict) {
            ApprovalVerdict.APPROVED -> {
                CopilotDiag.record(CopilotDiag.Kind.APPROVAL_GRANTED, toolName, true, "user")
                CopilotDiag.record(CopilotDiag.Kind.EXECUTION_AUTHORIZED, toolName, true, "user")
            }
            ApprovalVerdict.REJECTED ->
                CopilotDiag.record(CopilotDiag.Kind.APPROVAL_DENIED, toolName, false, "declined")
            ApprovalVerdict.TIMEOUT ->
                CopilotDiag.record(CopilotDiag.Kind.APPROVAL_CANCELLED, toolName, false, "timeout")
        }
    }

    /**
     * Section 6: the scopes the approval row can actually honour. Each maps onto a
     * mechanism that ALREADY exists - nothing here widens what a tool may do, it only
     * decides how long the user's answer to this exact question is remembered.
     *  ONCE    - this call only (default; no memory at all).
     *  SESSION - remembered in memory until the process dies (cleared on restart).
     *  ALWAYS  - persisted per tool through ChatPermissionStore (the existing switch).
     * There is deliberately no "workspace" scope: no per-project permission store exists,
     * and inventing one here would create a permission surface nothing else enforces.
     */
    enum class ApprovalScope { ONCE, SESSION, ALWAYS }

    /** Session-scoped allow list. In memory by design: a restart re-asks. */
    private val sessionAllowed = LinkedHashSet<String>()

    fun sessionAllowedCount(): Int = synchronized(sessionAllowed) { sessionAllowed.size }

    fun isSessionAllowed(toolName: String): Boolean =
        synchronized(sessionAllowed) { sessionAllowed.contains(toolName) }

    /**
     * 8.4 FINDING, fixed here: a session allow used to be keyed by TOOL NAME alone, so answering
     * "allow for this session" to one `run_command` silently approved every later command, and one
     * file write approved writes to any path. The key now carries a fingerprint of the arguments the
     * user was shown, so the memory covers exactly what was agreed to.
     */
    internal fun sessionKey(toolName: String, argsSummary: String): String {
        val args = argsSummary.trim()
        if (args.isEmpty()) return toolName
        return toolName + "#" + ArgFingerprint.sha256(args).take(16)
    }

    fun isSessionAllowed(toolName: String, argsSummary: String): Boolean =
        synchronized(sessionAllowed) { sessionAllowed.contains(sessionKey(toolName, argsSummary)) }

    internal fun isSessionKeyAllowed(key: String): Boolean =
        synchronized(sessionAllowed) { sessionAllowed.contains(key) }

    internal fun rememberKey(key: String) {
        synchronized(sessionAllowed) { sessionAllowed.add(key) }
    }

    /**
     * 2026-12-17 (owner): the key a SESSION grant is remembered under.
     *
     * A connector is scoped to the SERVICE, because "let it read my Gmail this session" is the
     * thing the owner agreed to; the exact query is not a boundary and asking again for every new
     * query is what made the card noise. Everything else keeps the 8.4 argument fingerprint, so a
     * different command or a different write path still asks - that safety is untouched.
     *
     * A connector WRITE never reaches this path at all: it is forced, so no grant can cover it.
     */
    internal fun sessionKeyFor(toolName: String, argumentsJson: String?, argsSummary: String): String {
        if (toolName == "use_connector") {
            val svc = ConnectorConsent.service(argumentsJson)?.trim()?.lowercase()
            if (!svc.isNullOrEmpty()) return "use_connector#service:" + svc
        }
        return sessionKey(toolName, argsSummary)
    }

    fun rememberForSession(toolName: String) {
        synchronized(sessionAllowed) { sessionAllowed.add(toolName) }
    }

    fun rememberForSession(toolName: String, argsSummary: String) {
        synchronized(sessionAllowed) { sessionAllowed.add(sessionKey(toolName, argsSummary)) }
    }

    fun clearSessionApprovals() {
        synchronized(sessionAllowed) { sessionAllowed.clear() }
    }

    /**
     * Resolve the pending request. Clicking twice cannot do anything twice: complete()
     * returns false the second time, so the "always allow" side effect runs at most once
     * and a late click after a timeout is a no-op instead of a phantom approval.
     * Returns true only when this call actually resolved the request.
     */
    fun approve(scope: ApprovalScope = ApprovalScope.ONCE): Boolean {
        val p = pending.value ?: return false
        if (!p.deferred.complete(true)) return false
        when (scope) {
            ApprovalScope.ONCE -> Unit
            ApprovalScope.SESSION -> rememberKey(
                p.sessionScope.ifBlank { sessionKey(p.toolName, p.argsSummary) },
            )
            ApprovalScope.ALWAYS -> p.onAlwaysAllow?.invoke()
        }
        return true
    }

    fun reject(): Boolean {
        val p = pending.value ?: return false
        return p.deferred.complete(false)
    }
}
