package com.codespace.ide.agent

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-15: memctrl axis one, do-not-store, as a rule and as a wired path. */
class MemoryConsentTest {

    private fun src(rel: String): String =
        File("src/main/java/com/codespace/ide/" + rel).readText()

    @Test fun aRefusalIsRecognised() {
        assertTrue(MemoryConsent.refusal(JSONObject("""{"retention":"none"}""")))
        assertTrue(MemoryConsent.refusal(JSONObject("""{"retention":"NEVER"}""")))
        assertTrue(MemoryConsent.refusal(JSONObject("""{"do_not_store":true}""")))
    }

    @Test fun anOrdinarySaveIsNotARefusal() {
        assertFalse(MemoryConsent.refusal(JSONObject("""{}""")))
        assertFalse(MemoryConsent.refusal(JSONObject("""{"retention":"permanent"}""")))
        assertFalse(MemoryConsent.refusal(JSONObject("""{"retention":""}""")))
    }

    @Test fun theReceiptNeverReadsLikeASave() {
        val r = MemoryConsent.receipt()
        assertTrue("must say nothing was stored", r.contains("Nothing was stored"))
        assertTrue("must forbid claiming a save", r.contains("Do not tell the user it was saved"))
        assertFalse("must never claim success", r.contains("Memory saved"))
    }

    @Test fun saveChecksConsentBeforeStoring() {
        val body = src("agent/MemoryTools.kt")
        val consentAt = body.indexOf("MemoryConsent.refusal(args)")
        val storeAt = body.indexOf("FactsStore.saveTo")
        assertTrue("save must ask consent", consentAt > 0)
        assertTrue("consent must come before the store", consentAt < storeAt)
    }

    @Test fun thePromptTellsTheCopilotToHonourIt() {
        assertTrue(src("chat/panel/ChatModePrompts.kt").contains("If the user says not to remember something"))
    }
}
