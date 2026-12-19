package com.codespace.ide.chat.panel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 2026-12-19 (owner): "just do it the way vs code does theirs".
 *
 * VS Code asks this with four buttons and we use its exact wording and its exact meanings
 * (`mcpSamplingService.ts`, `allowButtons`): "Allow in this Session" holds until the app closes,
 * "Always" is written to the server's config, "Not Now" refuses for this session only, and
 * "Never" is written to the config. A No is as durable as a Yes, which is the point of having both
 * a session answer and a stored one.
 */
@Composable
internal fun McpSamplingDialog() {
    val ask = com.codespace.ide.agent.McpSampling.pending ?: return
    val scope = if (ask.duringChat) "during this chat" else "while no chat is running"
    AlertDialog(
        onDismissRequest = { com.codespace.ide.agent.McpSampling.answer(null) },
        title = { Text("${ask.server} wants to use your model", fontSize = 14.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "${ask.server} has asked to make a language model call $scope. It will use the " +
                        "model you have selected, and it will see the prompt and the answer.",
                    fontSize = 12.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                com.codespace.ide.agent.McpSampling.answer(
                    com.codespace.ide.agent.McpSampling.Answer.ALLOW_ALWAYS,
                )
            }) { Text("Always", fontSize = 12.sp) }
        },
        dismissButton = {
            Column {
                TextButton(onClick = {
                    com.codespace.ide.agent.McpSampling.answer(
                        com.codespace.ide.agent.McpSampling.Answer.ALLOW_SESSION,
                    )
                }) { Text("Allow in this Session", fontSize = 12.sp) }
                TextButton(onClick = {
                    com.codespace.ide.agent.McpSampling.answer(
                        com.codespace.ide.agent.McpSampling.Answer.NOT_NOW,
                    )
                }) { Text("Not Now", fontSize = 12.sp) }
                TextButton(onClick = {
                    com.codespace.ide.agent.McpSampling.answer(
                        com.codespace.ide.agent.McpSampling.Answer.NEVER,
                    )
                }) { Text("Never", fontSize = 12.sp) }
            }
        },
    )
}
