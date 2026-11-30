package com.nuvio.app.features.reports

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.backup.KableKillersBackup
import kotlinx.coroutines.launch

/**
 * "Report a problem": customers send what was playing (and what went wrong) to the owner, who gets
 * it by email and on the backup's owner page. The player keeps [playerDetails] up to date.
 */
object ProblemReports {
    /** What's playing right now, written out for the report (null when nothing is). */
    var playerDetails: (() -> String)? = null

    /** A link with its query removed, so add-on tokens and passwords never leave the phone. */
    fun safeLink(url: String?): String? {
        val value = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return value.substringBefore('?').substringBefore('#').take(300)
    }

    suspend fun send(kind: String, note: String, details: String?): Result<String> {
        val text = buildString {
            if (note.isNotBlank()) append("Customer's note: ").append(note.trim()).append("\n\n")
            if (!details.isNullOrBlank()) append(details.trim())
        }.ifBlank { "No details" }
        return KableKillersBackup.sendReport(kind, text)
    }
}

/** The player toolbar's flag button and its "Report a problem" dialog. */
@Composable
fun PlayerReportButton() {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Rounded.Flag, contentDescription = "Report a problem", tint = Color.White, modifier = Modifier.size(24.dp))
    }
    if (open) ReportDialog(onClose = { open = false })
}

@Composable
private fun ReportDialog(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!sending) onClose() },
        title = { Text(if (result == null) "Report a problem" else "Report sent") },
        text = {
            Column {
                if (result != null) {
                    Text(result!!)
                } else {
                    Text("This sends what's playing (the add-on, channel or link, and any error) to Kable Killers so it can be fixed.")
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(500) },
                        label = { Text("What happened? (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                    )
                }
            }
        },
        confirmButton = {
            if (result != null) {
                TextButton(onClick = onClose) { Text("Done") }
            } else {
                TextButton(
                    enabled = !sending,
                    onClick = {
                        sending = true
                        scope.launch {
                            val details = runCatching { ProblemReports.playerDetails?.invoke() }.getOrNull()
                            result = ProblemReports.send("player", note, details).fold(
                                onSuccess = { code -> "Thanks! Kable Killers has your report. If you message about it, mention code $code." },
                                onFailure = { "Couldn't send the report: ${it.message ?: "try again in a minute"}" },
                            )
                            sending = false
                        }
                    },
                ) { Text(if (sending) "Sending…" else "Send") }
            }
        },
        dismissButton = {
            if (result == null) TextButton(enabled = !sending, onClick = onClose) { Text("Cancel") }
        },
    )
}
