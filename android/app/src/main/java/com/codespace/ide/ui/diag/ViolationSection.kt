package com.codespace.ide.ui.diag

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.codespace.ide.agent.guards.ViolationLedger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 2026-12-25 (older gap: "the violation file has no screen").
 *
 * Every refusal the copilot makes is written to a violation ledger: a protected path, an exec
 * policy, a guardian deny. The file existed and nothing rendered it, so the owner could not see
 * what his own copilot had tried to do and been stopped from doing.
 *
 * This reads the FILE, not the session's memory of it, so a refusal from last week is still here
 * after a restart. An empty ledger says so in plain words rather than showing an empty list that
 * looks broken.
 */
@Composable
fun ViolationSection(limit: Int = 200) {
    val context = LocalContext.current
    val entries = remember(limit) { ViolationLedger.read(context.filesDir, limit) }
    val total = remember { ViolationLedger.count(context.filesDir) }
    val stamp = remember { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()) }

    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        Text(
            if (entries.isEmpty()) "Nothing has been refused." else
                "Refusals: showing " + entries.size + " of " + total,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (entries.isEmpty()) {
            Text(
                "The copilot has not been stopped from doing anything: no protected path, no " +
                    "blocked command, no guardian deny.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
            return@Column
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            items(entries) { e ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            e.tool.ifBlank { "unknown tool" },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (e.at > 0) stamp.format(Date(e.at)) else "no time",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Text(
                        e.rule.ifBlank { "no rule named" },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (e.detail.isNotBlank()) {
                        Text(e.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
