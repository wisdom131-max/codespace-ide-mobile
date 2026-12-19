package com.codespace.ide.agent.facts

/**
 * FACTS (2026-11-11) — the structured memory record.
 *
 * The old store was a flat `key -> String` map in `memory.json`. It could remember, but it could
 * not answer the three questions that decide whether a memory may be trusted: WHO is it about
 * (this user, or this project?), WHY does it exist (the user said it, the model guessed it, or a
 * file proved it?), and IS IT STILL TRUE (superseded, contradicted, or never checked?).
 *
 * One fact = one durable statement, not a document. [content] is the statement itself; every other
 * field exists because some code path reads it - a field nothing reads is a field that rots.
 */
data class Fact(
    /** Stable identity. Survives edits, so a citation or a conflict link never dangles. */
    val id: String,
    val content: String,
    val scope: FactScope,
    /** Owning project for [FactScope.PROJECT]; null for user facts. Stable projectId, not a path. */
    val projectId: String? = null,
    val category: FactCategory = FactCategory.GENERAL,
    val source: FactSource = FactSource.EXPLICIT_USER,
    val confidence: FactConfidence = FactConfidence.STATED,
    val status: FactStatus = FactStatus.ACTIVE,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    /** Last time retrieval put this fact in a prompt. Recency of USE, not of writing. */
    val lastUsedAt: Long = 0L,
    /** Conversation that produced it, when one is known. Never fabricated. */
    val sourceConversationId: String? = null,
    /** File or URL the fact can be rechecked against (project facts, verified facts). */
    val citation: String? = null,
    /** The key this fact was migrated from, so `get`/`delete_memory` keep their old contract. */
    val legacyKey: String? = null,
    /** M5 session ownership: blank = visible to every session, else that session only. */
    val sessionOwner: String = "",
    /** When [status] is SUPERSEDED, the fact that replaced this one. */
    val supersededBy: String? = null,
    /**
     * STAGE 4: temporal provenance. All five are 0/null when unknown, and unknown never gets
     * back-filled from createdAt, updatedAt, "now" or a file timestamp.
     */
    val conversationStartedAt: Long = 0L,
    val sourceConversationAt: Long = 0L,
    val sourceMessageId: String? = null,
    val sourceMessageAt: Long = 0L,
    /** STAGE 5 writes this. Stage 4 only carries the field. */
    val supersededAt: Long = 0L,
    val timeSource: TimeSource = TimeSource.UNKNOWN,
    /** Facts this one visibly disagrees with, both sides recorded. */
    val conflicts: List<String> = emptyList(),
    /**
     * 2026-12-15 (owner): which KIND of memory this is. claude-mem's schema has exactly this
     * distinction (observation, summary, prompt, manual) and VN Code had only one kind, so a
     * session summary could not exist without looking like a stated fact.
     */
    val kind: FactKind = FactKind.OBSERVATION,
    /**
     * 2026-12-15 (owner): the subject this fact is about, so "my app" and "my friend's app" can be
     * kept apart inside one project. Blank means untagged, which is what every existing fact is.
     */
    val topic: String = "",
) {
    /** Project facts live in exactly one project; user facts in none. */
    fun belongsTo(projectId: String?): Boolean =
        scope == FactScope.USER || (projectId != null && this.projectId == projectId)

    fun isRetrievable(): Boolean = status != FactStatus.SUPERSEDED && content.isNotBlank()

    /** One line for a prompt: the statement, then what backs it, and WHEN. */
    fun provenanceLine(nowMs: Long = 0L): String {
        val bits = ArrayList<String>(4)
        when (source) {
            FactSource.EXPLICIT_USER -> bits.add("you said")
            FactSource.MANUAL -> bits.add("added by user")
            FactSource.INFERRED -> bits.add("inferred")
            FactSource.VERIFIED_FILE -> bits.add("checked against a file")
            FactSource.LEGACY -> bits.add("from earlier memory")
        }
        when (status) {
            FactStatus.CONFLICT -> bits.add("CONFLICTED, unresolved")
            FactStatus.SUPERSEDED -> bits.add("superseded")
            FactStatus.ACTIVE -> Unit
        }
        if (confidence == FactConfidence.INFERRED && source != FactSource.INFERRED) bits.add("unverified")
        citation?.takeIf { it.isNotBlank() }?.let { bits.add(it) }
        // C9 (2026-12-19, Wave 4): WHEN it was learned, and whether it may have expired.
        //
        // The prompt said "say so if a fact looks out of date" and then gave the model no date to
        // judge by, so a memory written in October and a memory written this morning read
        // identically. A fact now carries its own age in plain words, and one old enough to be
        // wrong says so on its own line - the model does not have to notice.
        //
        // A fact with no recorded time says nothing: unknown is not back-filled from "now", which
        // would make the oldest facts look the newest.
        ageLine(nowMs)?.let { bits.add(it) }
        return if (bits.isEmpty()) "" else bits.joinToString(", ")
    }

    /**
     * C9: "as of 16 Dec 2026 (3 days ago)", plus "may be out of date" once it is old enough that
     * acting on it without checking would be careless. Null when the fact has no time.
     */
    fun ageLine(nowMs: Long = 0L): String? {
        val then = if (updatedAt > 0L) updatedAt else createdAt
        if (then <= 0L || nowMs <= 0L) return null
        val age = nowMs - then
        if (age < 0L) return null
        val days = age / 86_400_000L
        val when0 = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US)
            .format(java.util.Date(then))
        val howOld = when {
            days < 1L -> "today"
            days == 1L -> "yesterday"
            days < 30L -> days.toString() + " days ago"
            days < 365L -> (days / 30L).toString() + " months ago"
            else -> (days / 365L).toString() + " years ago"
        }
        val base = "as of " + when0 + " (" + howOld + ")"
        return if (days >= STALE_AFTER_DAYS) base + ", may be out of date" else base
    }

    companion object {
        /**
         * C9: how old a fact must be before the prompt warns about it. Sixty days is long enough
         * that a project's layout, a plan or a version can have changed underneath it, and short
         * enough that the warning still means something when it appears.
         */
        const val STALE_AFTER_DAYS = 60L
    }
}

/** 2026-12-15: mirrors claude-mem's MemoryItemKindSchema, minus what VN Code has no use for. */
enum class FactKind(val id: String) {
    /** Something stated, observed or verified. The only kind that existed before today. */
    OBSERVATION("observation"),
    /** A summary of a stretch of work, not a statement the user made. */
    SUMMARY("summary"),
    /** A saved prompt or instruction. */
    PROMPT("prompt"),
    /** Added by hand. */
    MANUAL("manual"),
    ;

    companion object {
        /** Unknown values read as OBSERVATION, so an old or future file never loses a fact. */
        fun parse(raw: String?): FactKind =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: OBSERVATION
    }
}

enum class FactScope(val id: String, val label: String) {
    /** Follows the user into every project. */
    USER("user", "User"),
    /** Belongs to one project and must never appear in another. */
    PROJECT("project", "Project"),
    ;

    companion object {
        fun parse(raw: String?): FactScope? = entries.firstOrNull { it.id == raw?.trim()?.lowercase() }
    }
}

/**
 * Category is a coarse filter for the Facts screen and a small relevance signal - nothing more.
 * It is deliberately a closed list: free-form tags would need a tag editor to be usable.
 */
enum class FactCategory(val id: String, val label: String) {
    PREFERENCE("preference", "Preference"),
    WORKFLOW("workflow", "Workflow"),
    CONVENTION("convention", "Convention"),
    ARCHITECTURE("architecture", "Architecture"),
    BUILD("build", "Build"),
    TEST("test", "Test"),
    CONSTRAINT("constraint", "Constraint"),
    GENERAL("general", "General"),
    ;

    companion object {
        fun parse(raw: String?): FactCategory =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: GENERAL

        /**
         * Best guess from the statement itself, used only when the caller gave no category.
         *
         * STAGE 2 (2026-11-19): the order IS the classifier, so it is now ordered by how much a
         * mistake costs rather than by how it reads:
         *  - CONSTRAINT first. It was last, so "the build must not exceed 64KB" was filed as BUILD
         *    and "test must never hit the network" as TEST. A missed hard limit is the most
         *    expensive misclassification there is.
         *  - CONVENTION before TEST, so "test naming uses snake_case" is a convention, not a test.
         *  - BUILD/TEST keep their own words, so a literal command still lands where it belongs.
         * PREFERENCE stays early because "never use X" is an explicit user preference.
         */
        fun infer(content: String): FactCategory {
            val t = content.lowercase()
            fun has(vararg words: String) = words.any { t.contains(it) }
            return when {
                has("must not", "must never", "cannot", "never exceed", "at most", "no more than",
                    "limit", "constraint", "quota", "64kb", "cap") -> CONSTRAINT
                has("prefer", "always use", "never use", "i like", "style", "tone", "concise", "format") -> PREFERENCE
                has("workflow", "run ", "then ", "pipeline", "before you", "after you") -> WORKFLOW
                has("convention", "naming", "indent", "lint", "style guide", "camelcase", "snake_case") -> CONVENTION
                has("architecture", "module", "layer", "pattern", "mvvm", "repository", "package") -> ARCHITECTURE
                has("gradle", "build", "compile", "assemble", "apk", "cmake", "npm run build") -> BUILD
                has("test", "spec", "junit", "pytest", "coverage", "regression") -> TEST
                else -> GENERAL
            }
        }
    }
}

/** Why this fact exists. Provenance is a fact about the fact, so it is never inferred later. */
enum class FactSource(val id: String) {
    EXPLICIT_USER("explicit_user"),
    MANUAL("manual"),
    INFERRED("inferred"),
    VERIFIED_FILE("verified_file"),
    LEGACY("legacy"),
    ;

    companion object {
        fun parse(raw: String?): FactSource =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: EXPLICIT_USER
    }
}

enum class FactConfidence(val id: String) {
    VERIFIED("verified"),
    STATED("stated"),
    INFERRED("inferred"),
    ;

    companion object {
        fun parse(raw: String?): FactConfidence =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: STATED
    }
}

enum class FactStatus(val id: String) {
    ACTIVE("active"),
    SUPERSEDED("superseded"),
    CONFLICT("conflict"),
    ;

    companion object {
        fun parse(raw: String?): FactStatus =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: ACTIVE
    }
}
