package com.codespace.ide.chat.panel

/**
 * 2026-12-24 (owner: "Implement all", older gap: "no slash-command door for capabilities the app
 * already owns").
 *
 * The composer could complete four commands (/clear, /attach, /tools, /revert) while the copilot
 * owned a great deal more that had no door at all: forking a chat, replaying a message, the goal,
 * the follow-up, the instruments, the worktrees, compaction. Codex exposes its own surface as
 * commands for the same reason: typing one is faster than describing the action in prose and
 * hoping the model picks the right tool.
 *
 * The rule that keeps it honest is the one the composer menu already states: an entry exists only
 * if the app can carry it out. So this is a PARSER plus a table of what is real, and every branch
 * that runs does so through machinery that already exists.
 */
internal object SlashCommands {

    internal data class Parsed(val id: String, val argument: String, val raw: String)

    /**
     * The commands the panel can actually run. `takesArgument` is what the help text uses to say
     * whether a word after the command means anything.
     */
    internal data class Command(
        val id: String,
        val hint: String,
        val takesArgument: Boolean = false,
    )

    internal val all = listOf(
        Command("help", "List these commands"),
        Command("clear", "Clear this conversation"),
        Command("tools", "List the tools this chat can call"),
        Command("revert", "Undo the last turn (plan first, then /revert go)"),
        Command("fork", "Branch this chat into a new conversation", takesArgument = true),
        Command("replay", "Re-run your last message and drop what came after it", takesArgument = true),
        Command("goal", "Show or set the goal for this chat", takesArgument = true),
        Command("followup", "Show or clear the follow-up this chat is tracking", takesArgument = true),
        Command("instruments", "Show the turn counters and timings"),
        Command("memory", "Show what memory rides this turn"),
        Command("compact", "Compact the conversation now"),
        Command("worktree", "List the worktrees cut for this project"),
    )

    private val byId = all.associateBy { it.id }

    /**
     * A leading `/word`, or null when the text is not a command. A slash INSIDE prose ("and/or")
     * is not a command, and a command must be the first thing in the message: that is the same
     * rule the completion menu uses, so what the menu offers and what actually runs cannot drift.
     */
    fun parse(text: String): Parsed? {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("/")) return null
        val body = trimmed.drop(1)
        if (body.isEmpty()) return null
        val word = body.takeWhile { !it.isWhitespace() }.lowercase()
        if (word.isEmpty()) return null
        val rest = body.drop(word.length).trim()
        // An unknown command is NOT a message to the model: it would silently become prose and the
        // owner would think the command ran.
        if (!byId.containsKey(word)) return null
        return Parsed(word, rest, trimmed)
    }

    /** True when the text looks like a command but names one that does not exist. */
    fun unknown(text: String): String? {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("/")) return null
        val word = trimmed.drop(1).takeWhile { !it.isWhitespace() }.lowercase()
        if (word.isEmpty() || byId.containsKey(word)) return null
        return word
    }

    fun help(): String = buildString {
        append("Commands:\n")
        for (c in all) {
            append("  /").append(c.id)
            if (c.takesArgument) append(" [optional]")
            append(" - ").append(c.hint).append('\n')
        }
        append("A slash inside a sentence is prose, not a command.")
    }

    fun isKnown(id: String): Boolean = byId.containsKey(id.lowercase())
}
