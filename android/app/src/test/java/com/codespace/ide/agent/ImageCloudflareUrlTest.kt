package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** 2026-12-27: the picture model decides the Cloudflare run path, not the chat model's address. */
class ImageCloudflareUrlTest {

    private val base = "https://api.cloudflare.com/client/v4/accounts/abc/ai/run/@cf/openai/gpt-oss-120b"

    @Test
    fun thePickedPictureModelReplacesTheChatModelInTheRunPath() {
        assertEquals(
            "https://api.cloudflare.com/client/v4/accounts/abc/ai/run/@cf/black-forest-labs/flux-1-schnell",
            ImageGeneration.cloudflareRunUrl(base, "@cf/black-forest-labs/flux-1-schnell"),
        )
    }

    @Test
    fun theSameModelLeavesTheAddressUntouched() {
        assertEquals(base, ImageGeneration.cloudflareRunUrl(base, "@cf/openai/gpt-oss-120b"))
        assertEquals(base, ImageGeneration.cloudflareRunUrl(base, ""))
    }

    @Test
    fun aNonCloudflareAddressIsNotRewritten() {
        val openai = "https://api.openai.com/v1/chat/completions"
        assertEquals(openai, ImageGeneration.cloudflareRunUrl(openai, "@cf/x/y"))
    }
}
