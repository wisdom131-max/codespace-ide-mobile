package com.codespace.ide.agent

import com.codespace.ide.agent.facts.FactsStore
import com.codespace.ide.agent.facts.MemoryExtraction
import com.codespace.ide.agent.facts.ReviewQueue
import com.codespace.ide.agent.facts.SecretScan
import com.codespace.ide.agent.persona.CopilotPersona
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 2026-12-15 (owner): secret masking, the copilot's personality, and the auto-save path. */
class MemoryPersonaAndMaskTest {

    @get:Rule val tmp = TemporaryFolder()

    private val secret = "sk-ant-api03-abcdefghijklmnopqrstuvwxyz123456"

    // ---- secret masking ----

    @Test fun onlyTheSecretIsMasked() {
        val text = "here is my key " + secret + " use it"
        val spans = SecretScan.spans(text)
        assertTrue("the secret is found", spans.isNotEmpty())
        val masked = SecretScan.mask(text, spans)
        assertNotEquals(text, masked)
        assertFalse("the secret is gone from the mask", masked.contains(secret))
        assertTrue("the words around it survive", masked.startsWith("here is my key"))
        assertTrue("and so do the words after", masked.endsWith("use it"))
        assertEquals("the shape is unchanged", text.length, masked.length)
    }

    @Test fun plainTextIsNotMaskedAtAll() {
        val text = "the build command is ./gradlew :app:assembleDevDebug"
        assertTrue(SecretScan.spans(text).isEmpty())
        assertEquals(text, SecretScan.mask(text, SecretScan.spans(text)))
    }

    @Test fun twoSecretsInOneMessageAreBothMasked() {
        val text = "a " + secret + " b ghp_" + "a".repeat(40) + " c"
        val masked = SecretScan.mask(text, SecretScan.spans(text))
        assertFalse(masked.contains(secret))
        assertFalse(masked.contains("ghp_"))
        assertTrue(masked.startsWith("a ") && masked.endsWith(" c"))
    }

    // ---- personality ----

    @Test fun theDefaultIsTheOneIWrote() {
        val p = CopilotPersona.load(tmp.newFolder("p1"))
        assertEquals(CopilotPersona.DEFAULT_TITLE, p.title)
        assertEquals(CopilotPersona.DEFAULT_TEXT, p.text)
        assertTrue(p.isDefault)
    }

    @Test fun aChangeIsStoredAndCanBeReset() {
        val dir = tmp.newFolder("p2")
        assertNull(CopilotPersona.save(dir, "Warm Mentor", "Patient, asks one question at a time."))
        val saved = CopilotPersona.load(dir)
        assertEquals("Warm Mentor", saved.title)
        assertFalse(saved.isDefault)
        assertTrue("the prompt line names the personality",
            CopilotPersona.promptLine(dir).startsWith("Personality (Warm Mentor):"))
        assertTrue(CopilotPersona.reset(dir))
        assertTrue("reset returns the default", CopilotPersona.load(dir).isDefault)
    }

    @Test fun anEmptyOrSecretPersonalityIsRefused() {
        val dir = tmp.newFolder("p3")
        assertNotNull(CopilotPersona.save(dir, "", "   "))
        assertNotNull(CopilotPersona.save(dir, "", "here is " + secret))
        assertTrue("nothing was written", CopilotPersona.load(dir).isDefault)
    }

    @Test fun aTooLongPersonalityIsRefused() {
        val dir = tmp.newFolder("p4")
        assertNotNull(CopilotPersona.save(dir, "x", "a".repeat(CopilotPersona.MAX_TEXT + 1)))
        assertTrue(CopilotPersona.load(dir).isDefault)
    }

    // ---- the auto-save path the owner reported broken ----

    @Test fun aStatedPreferenceReachesTheStoreOrTheReviewQueue() {
        val dir = tmp.newFolder("mem")
        val r = MemoryExtraction.capture(
            d = dir,
            text = "I always use the debug variant when I test on my phone.",
            provenance = com.codespace.ide.agent.facts.FactProvenance.NONE,
        )
        val facts = FactsStore.loadFrom(dir)
        val queued = ReviewQueue.pending(ReviewQueue.loadFrom(dir))
        assertTrue(
            "auto-save must either store the fact or queue it, never silently drop it",
            facts.isNotEmpty() || queued.isNotEmpty(),
        )
        assertNull("and it must not report an error", r.skippedReason)
    }

    @Test fun aStatementWithNoDurabilityIsSkipped() {
        val dir = tmp.newFolder("mem2")
        val r = MemoryExtraction.capture(
            d = dir,
            text = "ok",
            provenance = com.codespace.ide.agent.facts.FactProvenance.NONE,
        )
        assertNotNull("a bare ok is not a memory", r.skippedReason)
        assertTrue(FactsStore.loadFrom(dir).isEmpty())
    }
}
