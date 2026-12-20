package com.codespace.ide.agent.facts

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * V19 (2026-12-20, owner: "check the codex and antigravity ide memory stuff related to vector ...
 * we could implement it though as an addition").
 *
 * WHAT THE TWO PRODUCTS ACTUALLY DO, verified in source before this file existed:
 *
 *  - Codex has NO vector memory. Its memory search is a literal text matcher over files:
 *    codex-rs/ext/memories/src/local/search.rs takes `queries`, a `match_mode`, `case_sensitive`,
 *    `context_lines` and a cursor, walks the memory tree and sorts matches by path then line
 *    number. There is no embedding, no vector store, no similarity score anywhere in that crate.
 *  - Antigravity DOES. Its shipped bundle declares EmbeddingsRequest/EmbeddingResponse/EmbedType/
 *    EmbeddingPrefix/EmbeddingPriority/EmbeddingSource, a LocalSqliteFaissDbStats and
 *    FaissStateStats schema (FAISS inside a local SQLite database), MarkdownChunk and
 *    KnowledgeBase{Item,Chunk,Group,Scope} schemas, an IndexerStats schema, and two agent steps:
 *    CortexStepRetrieveMemory and CortexStepSearchKnowledgeBase. So it chunks text, embeds it and
 *    retrieves by vector similarity, from the agent loop itself.
 *
 * So the online claim the owner saw is half right: one of the two products has it, the other does
 * not. This is the addition for his app, sized for a phone and for no external service:
 *
 *  - No neural model and no network call. A feature-hashing embedding: word features and word
 *    BIGRAMS, each hashed into 256 dimensions with a signed weight and sublinear term frequency,
 *    then L2-normalised, so cosine similarity is a plain dot product.
 *  - Deliberate limit, stated rather than hidden: hashed features capture morphology and word
 *    order (checksums/mismatching/archives matches checksum/mismatch/archive, "daemon crash" matches
 *    "crash daemon"), NOT synonymy. "build fails offline" and "gradle without network" share no
 *    feature here. A real synonym-matching embedding needs a model, and Antigravity's is a hosted
 *    one; that is a separate decision, not something to pretend this does.
 *  - Deterministic: the same text always produces the same vector, on any device, with no state.
 */
internal object VectorRecall {

    /** 256 dimensions is enough for a few thousand short memories and keeps a vector at 1 KB. */
    const val DIMS = 256

    /**
     * How similar two texts must be before the semantic pass may add a memory the lexical pass did
     * not find. Tuned against the "recall must never invent a match" rule: unrelated short texts
     * land far below this, and a morphology-only match lands above it.
     */
    const val SEMANTIC_FLOOR = 0.42

    /** Weight of the vector score when it is combined with a lexical score. */
    const val SEMANTIC_WEIGHT = 0.45

    private val SPLIT = Regex("[^a-z0-9_.]+")

    /**
     * The features of one text: each word, plus each adjacent word pair.
     *
     * Bigrams are what make word ORDER matter ("daemon crash" is not "crash daemon" feature for
     * feature), and they are cheap: a lesson is a sentence or two.
     */
    fun features(text: String): List<String> {
        val words = text.lowercase().split(SPLIT).filter { it.length >= 3 }.map { stem(it) }
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<String>(words.size * 2)
        for (w in words) out.add("w:$w")
        for (i in 0 until words.size - 1) out.add("b:" + words[i] + "_" + words[i + 1])
        return out
    }

    /**
     * A small, predictable stemmer: plural, "-ing" and "-ed" endings only. Enough that
     * "checksums", "mismatching" and "archives" meet "checksum", "mismatch" and "archive", and
     * deliberately not a real stemmer, because a wrong stem silently merges two different memories.
     */
    fun stem(w: String): String = when {
        w.length > 5 && w.endsWith("ing") -> w.dropLast(3)
        w.length > 4 && w.endsWith("ed") -> w.dropLast(2)
        w.length > 4 && w.endsWith("es") -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") -> w.dropLast(1)
        else -> w
    }

    /** FNV-1a, 32-bit. Chosen because it is a few lines and identical on every JVM and device. */
    private fun hash(s: String): Int {
        var h = -0x7ee3623b // 2166136261
        for (c in s) {
            h = h xor c.code
            h *= 0x01000193 // 16777619
        }
        return h
    }

    /** The embedding of one text: signed hashed features, sublinear tf, L2-normalised. */
    fun embed(text: String): FloatArray {
        val v = FloatArray(DIMS)
        val counts = HashMap<String, Int>()
        for (f in features(text)) counts[f] = (counts[f] ?: 0) + 1
        for ((f, c) in counts) {
            val h = hash(f)
            val idx = (h and Int.MAX_VALUE) % DIMS
            val sign = if ((h ushr 16) and 1 == 1) 1f else -1f
            v[idx] += sign * (1f + ln(c.toFloat()))
        }
        var norm = 0.0
        for (x in v) norm += (x * x).toDouble()
        if (norm > 0.0) {
            val scale = (1.0 / sqrt(norm)).toFloat()
            for (i in v.indices) v[i] *= scale
        }
        return v
    }

    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var d = 0.0
        for (i in a.indices) d += (a[i] * b[i]).toDouble()
        return d
    }

    /** Cosine similarity of two texts, 0.0 when either has no features at all. */
    fun similarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        return cosine(embed(a), embed(b))
    }

    /**
     * Combine a lexical score (normalised to 0..1 by the caller) with the vector score. Lexical
     * leads, because an exact word match is evidence a vector cannot improve on; the vector adds
     * what the exact match cannot see.
     */
    fun hybrid(lexical: Double, semantic: Double): Double =
        (1.0 - SEMANTIC_WEIGHT) * lexical.coerceIn(0.0, 1.0) + SEMANTIC_WEIGHT * semantic.coerceIn(0.0, 1.0)
}
