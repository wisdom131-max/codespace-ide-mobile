package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Taxonomy contract tests: plain-word verdicts, 402/429 split, retryable flags. */
class ErrorTaxonomyTest {

    @Test fun `429 carries Retry-After seconds`() {
        val e = ErrorTaxonomy.classify(429, mapOf("retry-after" to "30"))
        assertTrue(e is ChatError.RateLimited)
        assertEquals(30, (e as ChatError.RateLimited).retryAfterSec)
        assertTrue(e.retryable)
    }

    @Test fun `402 is dedicated out-of-credits, never 429 wording`() {
        val e = ErrorTaxonomy.classify(402, body = """{"error":"insufficient credits"}""")
        assertTrue(e is ChatError.OutOfCredits)
        assertTrue(!e.userVerdict.contains("busy"))
        assertTrue(!e.retryable)
    }

    @Test fun `401 maps to auth`() {
        assertTrue(ErrorTaxonomy.classify(401) is ChatError.Auth)
    }

    @Test fun `404 maps to model-not-found with id hint`() {
        val e = ErrorTaxonomy.classify(404, body = """{"error":"model 'gemini-x' not found"}""")
        assertTrue(e is ChatError.ModelNotFound)
        assertTrue((e as ChatError.ModelNotFound).modelId.contains("gemini-x"))
    }

    @Test fun `500 maps to retryable server`() {
        val e = ErrorTaxonomy.classify(503)
        assertTrue(e is ChatError.Server && e.retryable)
    }

    /**
     * 2026-12-25 (owner: "Cover all the gaps with codex's shape fully"). The old contract cut the
     * provider's words at 120 chars from the END, which is exactly where it says what to do. Codex
     * caps at 2 KB and truncates in the MIDDLE, so both ends survive. The newline rule is unchanged.
     */
    @Test fun `brief keeps a long body readable without raw newlines`() {
        // Long enough to exceed the 2 KB cap: 120 chars was the old cut, so a body that only
        // crossed 120 would prove nothing about the new contract.
        val e = ErrorTaxonomy.network("x\ny".repeat(1_500))
        assertTrue(!e.userVerdict.contains("\n"))
        assertTrue(
            "a 2 KB middle cut, not a 120-char tail cut",
            e.userVerdict.toByteArray(Charsets.UTF_8).size <= ErrorShape.MAX_UI_BYTES + 64,
        )
        assertTrue(e.userVerdict.contains("\u2026"))
    }
}
