package com.codespace.ide.chat.panel

/**
 * OWNER INSTRUCTION (2026-11-29): a model must be able to reach for a tool it needs, and must look
 * at what it already has before searching for more.
 *
 * The offer is deliberately lean: Ask advertises 10 of 58 exposed tools, Edit 16 of 92, Agent 25 of
 * 122 (ToolMeta.target). Everything else is reachable only through `tool_search`, so a model that
 * never thinks to search cannot use it at all and the request reads as "it did not even try".
 *
 * This rule is the missing instruction, not a new mechanism: `tool_search` is already core in every
 * mode and `ToolLoadout` already caps a task at MAX_EXTRA = 12 loaded tools. It only tells the model
 * the order to work in - use what you have, then search by capability, then use what you loaded -
 * and forbids the one answer that hides a real failure: claiming a tool does not exist.
 */
internal object ToolDiscovery {

    /** The protocol, stated once per turn. Only sent when tools are actually advertised. */
    const val RULE: String =
        "TOOL DISCOVERY\n" +
            "1. Use the tools you already have. The list above is what you can call right now, and it\n" +
            "   already includes anything you loaded earlier in this task.\n" +
            "2. If no tool you have can do what the request needs, call tool_search with the capability\n" +
            "   you need in plain words, for example {\"query\":\"zip extract\"}. Search by what the job\n" +
            "   needs, not by a guessed tool name.\n" +
            "3. If the search returns names, load the ones you need with load:[...], then use them in\n" +
            "   this same turn. Do not stop after loading. A tool you have not loaded is not callable:\n" +
            "   calling a deferred tool before loading it fails.\n" +
            "4. Never say a capability is unavailable, or that you have no tool for it, before you have\n" +
            "   searched. If the search returns nothing, say what you searched for. Do not search again\n" +
            "   for a tool a search already returned, and do not retry the same search with different\n" +
            "   words: an empty result means the capability is not here.\n" +
            "5. If the work you are continuing is no longer visible, call recall_context before\n" +
            "   guessing or asking the user to repeat themselves. It reads the checkpoints written\n" +
            "   when earlier turns finished.\n" +
            "6. Before retrying a tool that failed or timed out, check whether it already succeeded:\n" +
            "   a write, a push or a send may have landed even though the reply was lost. Retrying a\n" +
            "   side effect that already happened is worse than reporting it as uncertain.\n" +
            "7. If the request needs no tool at all, just answer it."

    /** Empty when tools were not offered: a tool-less turn must not be told to search. */
    fun suffix(sendTools: Boolean): String = if (sendTools) "\n\n" + RULE else ""
}
