package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-21: the rules behind generate_image, pinned. The endpoint shapes come from Codex's own
 * imagegen crate (POST {base}/images/generations, response {b64_json|url}) and from this app's
 * providers, whose chat addresses are /chat/completions, a bare /v1, or Cloudflare's run path.
 */
class ImageGenerationTest {

    @Test
    fun openAiChatAddressBecomesTheImagesPath() {
        assertEquals(
            "https://api.openai.com/v1/images/generations",
            ImageGeneration.imagesUrl("https://api.openai.com/v1/chat/completions"),
        )
    }

    @Test
    fun aBareVersionedBaseOnlyGainsTheImagesSegment() {
        assertEquals(
            "https://host.example/v1/images/generations",
            ImageGeneration.imagesUrl("https://host.example/v1"),
        )
    }

    @Test
    fun anAddressAlreadyPointingAtImagesIsLeftAlone() {
        assertEquals(
            "https://host.example/v1/images/generations",
            ImageGeneration.imagesUrl("https://host.example/v1/images/generations/"),
        )
    }

    @Test
    fun cloudflareRunsTheModelPathItself() {
        val url = "https://api.cloudflare.com/client/v4/accounts/abc/ai/run/@cf/black-forest-labs/flux-1-schnell"
        assertEquals(url, ImageGeneration.imagesUrl(url))
        assertTrue(ImageGeneration.isCloudflareRun(url))
    }

    @Test
    fun anthropicAndJunkGetNoPicturePathRatherThanAGuess() {
        assertNull(ImageGeneration.imagesUrl("https://api.anthropic.com/v1/messages"))
        assertNull(ImageGeneration.imagesUrl(""))
        assertNull(ImageGeneration.imagesUrl("not a url"))
    }

    @Test
    fun theRequestBodyCarriesThePromptAndAsksForBytes() {
        val body = ImageGeneration.requestBody("a red fox", "dall-e-3", "1024x1024", 9)
        assertTrue(body.contains("\"prompt\":\"a red fox\""))
        assertTrue(body.contains("\"model\":\"dall-e-3\""))
        assertTrue(body.contains("\"b64_json\""))
        // Capped at 4: a phone cannot show more and some endpoints refuse larger values.
        assertTrue(body.contains("\"n\":4"))
    }

    @Test
    fun bothAnswerShapesAreRead() {
        val openai = """{"data":[{"b64_json":"QUJD","revised_prompt":"a red fox at dusk"}]}"""
        val one = ImageGeneration.parse(openai)
        assertEquals(1, one.size)
        assertEquals("QUJD", one[0].b64)
        assertEquals("a red fox at dusk", one[0].revisedPrompt)

        val byUrl = """{"data":[{"url":"https://cdn.example/x.png"}]}"""
        assertEquals("https://cdn.example/x.png", ImageGeneration.parse(byUrl)[0].url)

        val cloudflare = """{"result":{"image":"QUJD"},"success":true}"""
        assertEquals("QUJD", ImageGeneration.parse(cloudflare)[0].b64)

        assertEquals(0, ImageGeneration.parse("not json at all").size)
    }

    @Test
    fun fileNamesAreSafeAndReadable() {
        assertEquals("a-red-fox-in-the-snow.png", ImageGeneration.fileName("A red fox in the snow!", 0, "png"))
        assertEquals("a-red-fox-in-the-snow-2.png", ImageGeneration.fileName("A red fox in the snow!", 1, "png"))
        assertEquals("image.jpg", ImageGeneration.fileName("!!!", 0, "jpg"))
        assertTrue(ImageGeneration.fileName("x".repeat(200), 0, "png").length < 60)
    }

    @Test
    fun theExtensionFollowsTheAnswer() {
        assertEquals("jpg", ImageGeneration.extensionOf("data:image/jpeg;base64,QQ"))
        assertEquals("webp", ImageGeneration.extensionOf("https://x/y.webp"))
        assertEquals("png", ImageGeneration.extensionOf(null))
    }

    @Test
    fun aKeyRefusalSaysSoInsteadOfShowingRawJson() {
        assertTrue(ImageGeneration.failureText(401, "{\"error\":\"bad key\"}").contains("rejected the key"))
        assertTrue(ImageGeneration.failureText(404, "").contains("no picture endpoint"))
        assertTrue(ImageGeneration.failureText(500, "").contains("failed on its side"))
        // An unexpected status still shows the provider's own words, trimmed.
        assertTrue(ImageGeneration.failureText(418, "  teapot  ").contains("teapot"))
    }
}
