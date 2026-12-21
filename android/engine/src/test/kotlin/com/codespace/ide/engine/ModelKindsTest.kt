package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-21 (owner): "be able to accept picture generation and audio models". The rule that names
 * a model's kind is shared by the picker and the picture tool, so it is pinned here.
 */
class ModelKindsTest {

    @Test
    fun pictureIdsAreRecognised() {
        assertEquals(ModelKind.IMAGE, ModelKinds.kindOf("dall-e-3"))
        assertEquals(ModelKind.IMAGE, ModelKinds.kindOf("gpt-image-1"))
        assertEquals(ModelKind.IMAGE, ModelKinds.kindOf("black-forest-labs/flux-1-schnell"))
        assertEquals(ModelKind.IMAGE, ModelKinds.kindOf("imagen-3.0-generate-002"))
    }

    @Test
    fun audioIdsAreRecognised() {
        assertEquals(ModelKind.AUDIO, ModelKinds.kindOf("whisper-1"))
        assertEquals(ModelKind.AUDIO, ModelKinds.kindOf("gpt-4o-mini-tts"))
        assertEquals(ModelKind.AUDIO, ModelKinds.kindOf("playai-tts"))
    }

    @Test
    fun anUnknownIdIsAChatModelRatherThanHidden() {
        assertEquals(ModelKind.CHAT, ModelKinds.kindOf("some-gateway-model-v2"))
        assertEquals(ModelKind.CHAT, ModelKinds.kindOf(""))
        assertEquals(ModelKind.CHAT, ModelKinds.kindOf("llama-3.3-70b"))
    }

    @Test
    fun theListsSeparateCleanlyAndDropBlanks() {
        val ids = listOf("gpt-5.1", "dall-e-3", " ", "whisper-1", "gpt-5.1")
        assertEquals(listOf("gpt-5.1"), ModelKinds.modelsOfKind(ids, ModelKind.CHAT))
        assertEquals(listOf("dall-e-3"), ModelKinds.modelsOfKind(ids, ModelKind.IMAGE))
        assertEquals(listOf("whisper-1"), ModelKinds.modelsOfKind(ids, ModelKind.AUDIO))
        val all = ModelKinds.forPicker(ids)
        assertEquals(3, all.size)
    }
}
