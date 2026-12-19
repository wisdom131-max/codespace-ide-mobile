package com.codespace.ide.chat.panel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 2026-12-19 (owner, "fill up all the gaps"): the question an MCP server asked mid-call.
 *
 * Answering sends the text back to the server; declining sends a refusal, which is the protocol's
 * own way of saying no. Leaving it unanswered for the window also declines, so a server is never
 * left waiting on a dialog nobody saw.
 */
@Composable
internal fun McpElicitationDialog() {
    val ask = com.codespace.ide.agent.McpElicitation.pending ?: return
    var answer by remember(ask) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { com.codespace.ide.agent.McpElicitation.answer(null) },
        title = { Text("${ask.server} is asking", fontSize = 14.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ask.message.take(600), fontSize = 12.sp)
                BasicTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 12.sp),
                    cursorBrush = SolidColor(androidx.compose.ui.graphics.Color(0xFF4EC9B0)),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { com.codespace.ide.agent.McpElicitation.answer(answer) }) {
                Text("Send")
            }
        },
        dismissButton = {
            TextButton(onClick = { com.codespace.ide.agent.McpElicitation.answer(null) }) {
                Text("Decline")
            }
        },
    )
}
