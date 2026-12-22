package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-22 (owner): the rule that decides which model does a picture or audio job, kept pure so
 * the picker, the tool and the refusal text cannot disagree.
 */
class ModelRoleRoutingTest {

    private fun resolve(kind: ModelKind, explicit: String?, role: String?, chat: String?) =
        ModelRoleRouting.resolve(kind, explicit, role, chat)

    @Test
    fun aNamedModelWinsOverEverything() {
        val c = resolve(ModelKind.IMAGE, "dall-e-3", "gpt-image-1", "gpt-5")
        assertEquals("dall-e-3", c.model)
        assertEquals(ModelRoleRouting.Source.EXPLICIT, c.source)
    }

    @Test
    fun theOwnersPictureSlotIsUsedWhenTheCallNamesNothing() {
        val c = resolve(ModelKind.IMAGE, "", "gpt-image-1", "gpt-5")
        assertEquals("gpt-image-1", c.model)
        assertEquals(ModelRoleRouting.Source.ROLE, c.source)
    }

    @Test
    fun aChatModelThatCanDrawServesBothJobs() {
        val c = resolve(ModelKind.IMAGE, null, null, "gpt-4o-image")
        assertEquals("gpt-4o-image", c.model)
        assertEquals(ModelRoleRouting.Source.CHAT_MODEL, c.source)
    }

    @Test
    fun aChatOnlyModelIsNeverUsedForPictures() {
        val c = resolve(ModelKind.IMAGE, null, "   ", "gpt-5")
        assertEquals("", c.model)
        assertEquals(ModelRoleRouting.Source.NONE, c.source)
    }

    @Test
    fun nothingSetNamesTheSlotToSetRatherThanGuessingAnId() {
        val c = resolve(ModelKind.IMAGE, null, null, "gpt-5")
        assertEquals(ModelRoleRouting.Source.NONE, c.source)
        assert(c.reason.contains("pictures"))
        assert(c.reason.contains("picker"))
    }

    @Test
    fun audioIsRoutedTheSameWay() {
        val c = resolve(ModelKind.AUDIO, null, "whisper-1", "gpt-5")
        assertEquals("whisper-1", c.model)
        assertEquals(ModelRoleRouting.Source.ROLE, c.source)
        val chat = resolve(ModelKind.AUDIO, null, null, "gpt-4o-mini-tts")
        assertEquals(ModelRoleRouting.Source.CHAT_MODEL, chat.source)
    }
}
