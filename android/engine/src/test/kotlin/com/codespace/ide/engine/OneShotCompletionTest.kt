package com.codespace.ide.engine

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** G10 (2026-12-20): a stream turned into one answer, without inventing anything. */
class OneShotCompletionTest {

    @Test
    fun deltasAreJoinedInOrderAndTheFinishIsKept() = runBlocking {
        val r = OneShotCompletion.collect(flow {
            emit(EngineEvent.Delta("Hello, "))
            emit(EngineEvent.Usage(10, 5))
            emit(EngineEvent.Delta("world"))
            emit(EngineEvent.Completed(totalChars = 12, finish = FinishReason.NATURAL))
        })
        assertEquals("Hello, world", r.text)
        assertEquals(FinishReason.NATURAL, r.finish)
        assertTrue(r.ok)
    }

    @Test
    fun aProviderFailureIsReturnedNotThrown() = runBlocking {
        val r = OneShotCompletion.collect(flow {
            emit(EngineEvent.Delta("partial"))
            emit(EngineEvent.Failed(ChatError.RateLimited(30)))
        })
        assertFalse(r.ok)
        assertTrue(r.text.contains("partial"))
        assertTrue(r.failure!!.isNotBlank())
    }

    @Test
    fun aTruncatedAnswerIsAFailureSoTheCallerCanRefuseHonestly() = runBlocking {
        val r = OneShotCompletion.collect(flow {
            emit(EngineEvent.Delta("half"))
            emit(EngineEvent.Truncated("output limit", "half"))
        })
        assertFalse(r.ok)
        assertEquals(FinishReason.OUTPUT_LIMIT, r.finish)
    }

    @Test
    fun anEmptyAnswerIsNotASuccess() = runBlocking {
        val r = OneShotCompletion.collect(flow {
            emit(EngineEvent.Completed(totalChars = 0, finish = FinishReason.NATURAL))
        })
        assertFalse("a blank answer must not look like a real one", r.ok)
        assertEquals("", r.text)
    }

    @Test
    fun theSpendGuardStopsAndSaysSo() = runBlocking {
        val chunk = "x".repeat(50_000)
        val r = OneShotCompletion.collect(flow {
            repeat(6) { emit(EngineEvent.Delta(chunk)) }
            emit(EngineEvent.Completed(totalChars = 300_000, finish = FinishReason.NATURAL))
        })
        assertFalse(r.ok)
        assertTrue(r.failure!!.contains(OneShotCompletion.MAX_CHARS.toString()))
        assertTrue(r.text.length <= OneShotCompletion.MAX_CHARS + 50_000)
    }

    @Test
    fun aStreamThatThrowsIsAlsoARefusalNotACrash() = runBlocking {
        val r = OneShotCompletion.collect(flow<EngineEvent> {
            emit(EngineEvent.Delta("a"))
            throw IllegalStateException("socket closed")
        })
        assertFalse(r.ok)
        assertEquals("a", r.text)
        assertNull(r.finish)
    }
}
