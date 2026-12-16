package com.codespace.ide.agent

/**
 * 2026-12-16 (owner): "get mails, do stuff connectors are supposed to do". OpenClaw pins a
 * credential to the auth mode the provider declares, so a token is never presented where a sign-in
 * page is expected and the reverse. VN Code kept that split only as a private list, so the only
 * thing that knew a service wanted a token was the branch that happened to run.
 *
 * One place now answers what a service needs. Behaviour is unchanged for every existing service:
 * the token list is the same one the connect path already used.
 */
internal object ConnectorCredential {

    enum class Kind { OAUTH, PERSONAL_TOKEN, NONE }

    fun kindOf(service: String, authType: String): Kind = when {
        service in AgentConnectorManager.PAT_SERVICES -> Kind.PERSONAL_TOKEN
        authType.equals("oauth", ignoreCase = true) -> Kind.OAUTH
        authType.isBlank() -> Kind.NONE
        else -> Kind.OAUTH
    }

    /** A credential of the wrong kind must never stand in for the right one. */
    fun accepts(declared: Kind, presented: Kind): Boolean = declared == presented

    fun route(kind: Kind, displayName: String): String = when (kind) {
        Kind.OAUTH -> "$displayName signs in through its own page; Connect opens it."
        Kind.PERSONAL_TOKEN -> "$displayName takes a personal token, so there is no page to open."
        Kind.NONE -> "$displayName has no credential configured yet, so nothing can be connected."
    }
}
