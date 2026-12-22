package com.codespace.ide.agent

/**
 * 2026-12-22 (owner): "it followed me to a new session and all I did was just send hi".
 *
 * The plan board is a FILE, and the tool that writes it (manage_todo_list) is handed a Context and
 * nothing else, so it had no way to tell one chat from another: every chat of a project shared
 * `.codespace/todos.json`. The composer chip and the plan block read the same file, so a brand new
 * chat opened showing the previous chat's plan.
 *
 * This is the one piece of turn identity the tool layer was missing. ChatSession sets it for the
 * length of a turn, and anything that needs to know WHICH chat it is acting for reads it here.
 * Blank means "no turn is running", and every reader falls back to the legacy project file rather
 * than inventing a chat.
 */
internal object AgentScope {

    @Volatile private var conversation: String = ""

    fun enter(conversationId: String) {
        conversation = conversationId
        // The goal store is global and keyed by chat; a turn re-claims its own chat so a background
        // turn in a cached chat never reads another chat's plan.
        com.codespace.ide.agent.goal.PlanState.claim(conversationId)
    }

    fun leave() {
        conversation = ""
    }

    fun conversationId(): String = conversation
}
