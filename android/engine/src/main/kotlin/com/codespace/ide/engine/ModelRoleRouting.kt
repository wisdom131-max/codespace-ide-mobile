package com.codespace.ide.engine

/**
 * 2026-12-22 (owner): "I need to know how the copilot knows to switch to the image model when and
 * still chat normally and also the audio too like how can they all work together".
 *
 * THE ANSWER, as one rule. A model is chosen per CAPABILITY, not by changing the chat model:
 *   1. EXPLICIT  - the tool call named a model (Antigravity's generateImage carries ModelName per
 *                  call, so the planner can pick one without touching the conversation).
 *   2. ROLE      - the model the owner pinned for that capability in the picker (the picture or
 *                  audio slot). This is the one that "sticks" across sessions.
 *   3. CHAT_MODEL - only when the chat model itself is that kind (Codex's imagegen falls in here
 *                  when the account's model can draw), so one model can serve both jobs.
 *   4. NONE      - nothing usable: the caller refuses and says which slot to set. Never guesses an
 *                  id that would 404.
 *
 * The chat model is NEVER replaced by this: a picture request is a separate call to a separate
 * endpoint, so the conversation keeps answering on its own model while pictures go to the other.
 */
object ModelRoleRouting {

    enum class Source { EXPLICIT, ROLE, CHAT_MODEL, NONE }

    data class Choice(val model: String, val source: Source, val reason: String)

    fun resolve(kind: ModelKind, explicit: String?, roleModel: String?, chatModel: String?): Choice {
        val named = explicit?.trim().orEmpty()
        if (named.isNotEmpty()) {
            return Choice(named, Source.EXPLICIT, "used the model the call named")
        }
        val role = roleModel?.trim().orEmpty()
        if (role.isNotEmpty()) {
            return Choice(role, Source.ROLE, "used the " + kind.label + " model you set")
        }
        val chat = chatModel?.trim().orEmpty()
        if (chat.isNotEmpty() && ModelKinds.kindOf(chat) == kind) {
            return Choice(chat, Source.CHAT_MODEL, "the current model does this kind of work itself")
        }
        return Choice(
            "",
            Source.NONE,
            "no " + kind.label + " model is set for this provider, and the current chat model (" +
                (if (chat.isEmpty()) "none" else chat) + ") does not do " + kind.label +
                ". Set one in the picker: the \"" + kind.label + "\" field.",
        )
    }
}
