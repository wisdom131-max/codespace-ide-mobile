package com.codespace.ide.agent

/**
 * 2026-12-15 (owner): "get mails, do stuff connectors are supposed to do". `list_connectors` reported
 * two booleans per service (configured, connected) and nothing about a card that had been raised, so
 * the copilot could not tell "nobody has set this up" from "the owner is signing in right now" from
 * "the sign-in timed out", and it improvised a next step each time.
 *
 * Hermes gives every connector an explicit state with a next action (`tools/connectors/manage.py`,
 * seven states behind `manage_connections`). This is that idea reduced to the five states VN Code can
 * actually be in, derived from data it already holds rather than stored in a new table, so there is
 * one source of truth and no migration.
 */
internal object ConnectorState {

    enum class State {
        /** The backend has no client id or secret for this provider, so no owner action can help. */
        NOT_CONFIGURED,

        /** Set up and connectable, but not connected yet. */
        READY,

        /** A Connect card is raised and still inside its deadline. */
        SIGN_IN_PENDING,

        /** A Connect card was raised and the deadline passed without a sign-in. */
        SIGN_IN_EXPIRED,

        /** Connected: the calls will go out. */
        CONNECTED,
    }

    /** The state of one service. [signInStartedAt] is only set for the card's own service. */
    fun of(
        configured: Boolean,
        connected: Boolean,
        signInStartedAt: Long?,
        nowMs: Long,
    ): State = when {
        connected -> State.CONNECTED
        !configured -> State.NOT_CONFIGURED
        ConnectorSignIn.expired(signInStartedAt, nowMs) -> State.SIGN_IN_EXPIRED
        signInStartedAt != null -> State.SIGN_IN_PENDING
        else -> State.READY
    }

    /** The bracketed label the listing carries, so the model reads one vocabulary. */
    fun label(state: State): String = when (state) {
        State.CONNECTED -> "[CONNECTED]"
        State.NOT_CONFIGURED -> "[not set up by owner yet]"
        State.READY -> "[available]"
        State.SIGN_IN_PENDING -> "[sign-in card open]"
        State.SIGN_IN_EXPIRED -> "[sign-in expired]"
    }

    /**
     * The next step for a not-connected service, or null when it is connected and the route is the
     * permissions one instead. Kept next to [label] so a state can never be listed without its route.
     */
    fun next(state: State, service: String, displayName: String, minutesLeft: Int): String? =
        when (state) {
            State.CONNECTED -> null
            State.NOT_CONFIGURED ->
                " — the owner has not set up this provider yet, so no card can be raised. Say that " +
                    "plainly; do not tell the owner to connect it."
            State.READY ->
                " — call request_connector(service \"$service\") to show its setup card in the chat"
            State.SIGN_IN_PENDING ->
                " — " + ConnectorSignIn.waiting(displayName, minutesLeft)
            State.SIGN_IN_EXPIRED ->
                " — " + ConnectorSignIn.expiredNotice(displayName)
        }
}
