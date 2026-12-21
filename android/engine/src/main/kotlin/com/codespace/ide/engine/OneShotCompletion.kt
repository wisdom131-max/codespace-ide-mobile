package com.codespace.ide.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect

/**
 * G10 (2026-12-20): one answer, collected, for a caller that is not the chat.
 *
 * MCP sampling is the case that forced this: a server asks the app to run a completion
 * (`sampling/createMessage`) and needs the TEXT back as a single value, not a stream of deltas. The
 * app had no non-streaming path at all, which is the only reason sampling was declared absent and
 * every such request was refused.
 *
 * This is deliberately the thinnest possible thing: it consumes the engine's own stream and joins
 * the deltas. It adds no prompting, no tools and no memory of its own, so a sampled answer cannot
 * differ from what the same engine would have said in a chat.
 *
 * The ceiling is a SPEND guard, not a style choice: a third-party server asking for a completion is
 * spending the owner's credits, and no server gets to do that without bound. It is stated in the
 * failure rather than silently truncating, because a sampled answer that quietly stopped mid-file is
 * worse than one that says it was too long.
 */
object OneShotCompletion {

    /** Roughly 50k tokens of reply. Generous for any real sampling request, bounded for the owner. */
    const val MAX_CHARS = 200_000

    data class Result(
        val text: String,
        val finish: FinishReason?,
        /** Non-null when nothing usable came back; the caller turns this into a refusal, never a lie. */
        val failure: String? = null,
    ) {
        val ok: Boolean get() = failure == null
    }

    /**
     * Collect [events] into one answer. Never throws for a provider failure: a failure is returned
     * as [Result.failure] so the caller can refuse the server honestly.
     */
    suspend fun collect(events: Flow<EngineEvent>): Result {
        val sb = StringBuilder()
        var finish: FinishReason? = null
        var failure: String? = null
        var over = false
        try {
            events.collect { ev ->
                when (ev) {
                    is EngineEvent.Delta -> {
                        if (!over) {
                            sb.append(ev.text)
                            if (sb.length >= MAX_CHARS) over = true
                        }
                    }
                    // G38: a one-shot completion wants the ANSWER. Reasoning is not the answer, so
                    // it is ignored here exactly as the reply builder ignores it.
                    is EngineEvent.ReasoningDelta -> Unit
                    is EngineEvent.Completed -> finish = ev.finish
                    is EngineEvent.Failed -> failure = ev.error.userVerdict
                    is EngineEvent.Truncated -> {
                        finish = FinishReason.OUTPUT_LIMIT
                        failure = ev.reason
                    }
                    is EngineEvent.Usage -> Unit
                }
            }
        } catch (t: Throwable) {
            failure = t.message ?: t.javaClass.simpleName
        }
        if (over) {
            return Result(
                text = sb.toString(),
                finish = finish,
                failure = "The answer passed " + MAX_CHARS + " characters and was stopped.",
            )
        }
        if (failure != null) return Result(sb.toString(), finish, failure)
        if (sb.isBlank()) return Result("", finish, "The model returned no text.")
        return Result(sb.toString(), finish, null)
    }
}
