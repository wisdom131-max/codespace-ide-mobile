package com.codespace.ide.agent.facts

import java.io.File

/**
 * 2026-12-15 (owner): "the ability to write down or save its own experience". A task that hits a
 * snag and then succeeds a different way is the most expensive knowledge the copilot produces, and
 * it used to die with the session. A lesson records four facts: what was being done, which tool was
 * used, what went wrong, and the route that actually worked (plus a faster route when one is known).
 *
 * Deliberately separate from [FactsStore]: facts are what the user stated, lessons are what the
 * copilot learned by doing. Same disk, different file, so a lesson can never be mistaken for a
 * statement of the user's and vice versa.
 */
internal object ExperienceStore {

    data class Lesson(
        val key: String,
        val atMs: Long,
        val task: String,
        val tool: String,
        val problem: String,
        val route: String,
        val faster: String,
        val uses: Int,
    )

    /** Old lessons fall off the end rather than growing without bound. */
    const val MAX_LESSONS = 200
    const val MAX_FIELD = 240
    private const val SEP = "\u001f"

    fun file(dir: File): File = File(dir, "experience.jsonl")

    /** Same tool plus the same problem is the same lesson, so it gains a use instead of a twin. */
    fun keyOf(tool: String, problem: String): String =
        (clean(tool).lowercase() + "|" + clean(problem).lowercase()).take(160)

    /**
     * Saves one lesson. Returns null on success, or the sentence to show when it refused, so the
     * caller never has to invent a success it cannot see.
     */
    fun add(
        dir: File,
        task: String,
        tool: String,
        problem: String,
        route: String,
        faster: String,
        nowMs: Long,
    ): String? {
        val p = clean(problem)
        val r = clean(route)
        if (p.isEmpty() || r.isEmpty()) {
            return "save_experience needs both the problem and the route that worked. Nothing was saved."
        }
        val joined = listOf(task, tool, p, r, faster).joinToString(" ")
        if (SecretScan.spans(joined).isNotEmpty()) {
            return "save_experience refused: the lesson looks like it contains a secret. " +
                "Record the shape of the problem, not the value. Nothing was saved."
        }
        val lesson = Lesson(
            key = keyOf(tool, p),
            atMs = nowMs,
            task = clean(task),
            tool = clean(tool),
            problem = p,
            route = r,
            faster = clean(faster),
            uses = 1,
        )
        val all = load(dir).toMutableList()
        val at = all.indexOfFirst { it.key == lesson.key }
        if (at >= 0) all[at] = lesson.copy(uses = all[at].uses + 1) else all.add(lesson)
        val kept = all.sortedByDescending { it.atMs }.take(MAX_LESSONS)
        return if (write(dir, kept)) null else "save_experience could not write to disk. Nothing was saved."
    }

    /**
     * 2026-12-17 (owner): "the copilot should be able to decide when to use this new feature because
     * simple tasks can get the work done but complex ones... it could save tokens by burning a
     * little".
     *
     * The tools and the store were both built, and the prompt already names them, but nothing ever
     * told the model that lessons EXISTED. So the choice was not a choice: it could not decide to
     * recall something it did not know was there, and in a later session it fell into the same snag.
     *
     * This is the whole of that "little": one line, about twenty-two tokens, present only when there
     * is at least one lesson. Zero lessons means zero bytes, so a fresh install is byte-identical to
     * before. The model keeps the decision, which is what the owner asked for - it recalls for a
     * complex task and skips a simple one.
     *
     * The count, not a timestamp, so the text only changes when a lesson is actually saved and the
     * prompt stays cacheable between saves.
     */
    fun hint(dir: File?): String {
        if (dir == null) return ""
        val n = runCatching { load(dir).size }.getOrDefault(0)
        if (n <= 0) return ""
        return "Lessons on file: " + n + ". Call recall_experience before a complex task; skip simple ones."
    }

    fun load(dir: File): List<Lesson> {
        val f = file(dir)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines().mapNotNull { decode(it) }.sortedByDescending { it.atMs }
        }.getOrDefault(emptyList())
    }

    /**
     * Recall, in two passes (V19, 2026-12-20).
     *
     * Pass 1 is the word overlap this always did: the copilot asks "gradle offline build" and the
     * lesson that mentions both wins. Pass 2 is the vector addition in [VectorRecall]: a lesson the
     * overlap missed is added only when its similarity clears [VectorRecall.SEMANTIC_FLOOR], so the
     * old rule still holds - a lesson with no signal is never returned, and recall cannot invent a
     * relevant-looking memory. Lexical hits always lead, ordered by overlap then recency; semantic
     * hits follow, ordered by similarity. Nothing is returned twice.
     *
     * Why pass 2 exists at all: word overlap cannot see "checksums mismatching archives" as the
     * same memory as "checksum mismatch on archive". Antigravity solves that with a hosted
     * embedding and a FAISS index; this does it locally with a hashed embedding and no service.
     */
    fun recall(dir: File, query: String, limit: Int = 5): List<Lesson> {
        val words = tokens(query)
        if (words.isEmpty()) return emptyList()
        val cap = limit.coerceIn(1, 20)
        val all = load(dir)
        val lexical = all
            .map { it to score(it, words) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Lesson, Int>> { it.second }.thenByDescending { it.first.atMs })
            .map { it.first }
        if (lexical.size >= cap) return lexical.take(cap)
        val already = lexical.toHashSet()
        val semantic = all
            .filter { it !in already }
            .map { it to semanticScore(it, query) }
            .filter { it.second >= VectorRecall.SEMANTIC_FLOOR }
            .sortedByDescending { it.second }
            .map { it.first }
        return (lexical + semantic).take(cap)
    }

    /** Everything a lesson says, as one text for the lexical pass. */
    private fun haystack(l: Lesson): String =
        l.task + " " + l.tool + " " + l.problem + " " + l.route + " " + l.faster

    /**
     * How close a lesson is to the query, field by field, taking the BEST field.
     *
     * Measured, not guessed: against the whole concatenated lesson a true morphological match
     * ("checksums mismatching archives" against "checksum mismatch on archive" plus its route and
     * tool) scores 0.37, because the route and the tool name are unrelated words diluting the
     * vector - and 0.60 against the problem field alone, which is the field the query is actually
     * describing. So the vector is compared per field and the strongest field wins; a lesson is not
     * penalised for having a long route.
     */
    private fun semanticScore(l: Lesson, query: String): Double {
        var best = VectorRecall.similarity(query, l.problem)
        val route = VectorRecall.similarity(query, l.route)
        if (route > best) best = route
        val what = VectorRecall.similarity(query, l.task + " " + l.tool)
        if (what > best) best = what
        if (l.faster.isNotBlank()) {
            val faster = VectorRecall.similarity(query, l.faster)
            if (faster > best) best = faster
        }
        return best
    }

    /** What the tool returns, and what the panel shows. Empty input says so instead of showing nothing. */
    fun render(lessons: List<Lesson>): String {
        if (lessons.isEmpty()) return "No lessons match that yet."
        return lessons.joinToString("\n") { l ->
            val tool = if (l.tool.isBlank()) "no tool" else l.tool
            val head = "- [" + tool + "] " + l.problem
            val body = "  route that worked: " + l.route
            if (l.faster.isBlank()) head + "\n" + body else head + "\n" + body + "\n  faster: " + l.faster
        }
    }

    private fun score(lesson: Lesson, words: Set<String>): Int {
        val hay = tokens(haystack(lesson))
        return words.count { it in hay }
    }

    private fun tokens(s: String): Set<String> =
        s.lowercase().split(Regex("[^a-z0-9_.]+")).filter { it.length > 2 }.toSet()

    private fun clean(s: String): String =
        s.replace(Regex("\\s+"), " ").replace(SEP, " ").trim().take(MAX_FIELD)

    private fun encode(l: Lesson): String = listOf(
        l.key, l.atMs.toString(), l.task, l.tool, l.problem, l.route, l.faster, l.uses.toString(),
    ).joinToString(SEP)

    private fun decode(line: String): Lesson? {
        if (line.isBlank()) return null
        val p = line.split(SEP)
        if (p.size < 8) return null
        return Lesson(
            key = p[0],
            atMs = p[1].toLongOrNull() ?: return null,
            task = p[2],
            tool = p[3],
            problem = p[4],
            route = p[5],
            faster = p[6],
            uses = p[7].toIntOrNull() ?: 1,
        )
    }

    private fun write(dir: File, lessons: List<Lesson>): Boolean = runCatching {
        dir.mkdirs()
        file(dir).writeText(lessons.joinToString("\n") { encode(it) })
        true
    }.getOrDefault(false)
}
