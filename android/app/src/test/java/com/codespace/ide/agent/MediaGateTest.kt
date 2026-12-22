package com.codespace.ide.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-23 (owner): "I want the gate removed, both for audio too if it exists."
 *
 * The rule is name-based and pure, so what the gate does for a picture is asserted here rather
 * than inferred from a screen. The negative cases matter as much as the positive ones: a name with
 * a media noun and a destructive verb is still a change to his files and must still ask.
 */
class MediaGateTest {

    @Test
    fun `our own media tools never ask`() {
        for (t in listOf(
            "generate_image", "view_image", "image_convert", "image_ocr", "video_frames",
            "speak", "transcribe_audio",
        )) {
            assertTrue("$t should be media work", MediaGate.isMedia(t))
        }
    }

    @Test
    fun `the external tool that dead-ended him is exempt too`() {
        assertTrue(MediaGate.isMedia("mcp_rea_inspect_native_load_image"))
        assertTrue(MediaGate.isMedia("mcp_openai_generate_image"))
        assertTrue(MediaGate.isMedia("mcp_voice_speak_text"))
        assertTrue(MediaGate.isMedia("mcp_audio_transcribe"))
    }

    @Test
    fun `a media noun with a destructive verb still asks`() {
        assertFalse(MediaGate.isMedia("mcp_filesystem_delete_image"))
        assertFalse(MediaGate.isMedia("delete_image"))
        assertFalse(MediaGate.isMedia("mcp_fs_remove_video"))
    }

    @Test
    fun `work that is not media is untouched`() {
        for (t in listOf("write_file", "run_command", "use_connector", "service_write", "read_file")) {
            assertFalse("$t must still go through the gate", MediaGate.isMedia(t))
        }
    }

    @Test
    fun `the gate itself never asks for media`() {
        assertFalse(AgentFlowGate.mustAsk("generate_image", autoApproved = false, sessionAllowed = false))
        assertFalse(AgentFlowGate.mustAsk("mcp_rea_inspect_native_load_image", false, false))
        assertTrue("an MCP tool that is not media still asks", AgentFlowGate.mustAsk("mcp_fs_write_file", false, false))
    }
}
