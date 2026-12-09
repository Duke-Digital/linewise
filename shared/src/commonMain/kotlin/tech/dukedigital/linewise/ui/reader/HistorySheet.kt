package tech.dukedigital.linewise.ui.reader

import tech.dukedigital.linewise.ui.theme.DialogTitle
import tech.dukedigital.linewise.ui.theme.SheetTitle
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.data.RevisionEntry
import tech.dukedigital.linewise.data.RevisionSource
import tech.dukedigital.linewise.resources.*

/** The reader's way into revision history. */
class HistoryAccess(val entries: List<RevisionEntry>, val onRollback: (Int) -> Unit)

/** Revisions newest first, each with where it came from, and Roll back on all but the current one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistorySheet(history: HistoryAccess, onDismiss: () -> Unit) {
    var confirm by remember { mutableStateOf<RevisionEntry?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.sheetContentHeight().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetTitle(stringResource(Res.string.history_title))
            Text(stringResource(Res.string.history_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (history.entries.isEmpty()) {
                Text(stringResource(Res.string.history_empty), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 16.dp))
            } else LazyColumn(Modifier.weight(1f, fill = false)) {
                items(history.entries, key = { it.number }) { e ->
                    val current = e == history.entries.first()
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(if (current) Res.string.history_revision_current else Res.string.history_revision, e.number),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(sourceText(e) + " · " + dateText(e.createdMillis), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!current) TextButton(onClick = { confirm = e }) { Text(stringResource(Res.string.history_rollback)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    confirm?.let { e ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { DialogTitle(stringResource(Res.string.history_rollback_title, e.number)) },
            text = { Text(stringResource(Res.string.history_rollback_text)) },
            confirmButton = { TextButton(onClick = { confirm = null; history.onRollback(e.number); onDismiss() }) { Text(stringResource(Res.string.history_rollback)) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(Res.string.action_cancel)) } },
        )
    }
}

@Composable
private fun sourceText(e: RevisionEntry): String = when (e.source) {
    RevisionSource.IMPORT -> if (e.detail.isEmpty()) stringResource(Res.string.history_import) else stringResource(Res.string.history_import_from, e.detail)
    RevisionSource.REIMPORT -> stringResource(Res.string.history_reimport)
    RevisionSource.PACKAGE -> if (e.detail.isEmpty()) stringResource(Res.string.history_package) else stringResource(Res.string.history_package_from, e.detail)
    RevisionSource.UPDATE -> {
        val pkg = tech.dukedigital.linewise.data.RevisionRepository.PACKAGE_DETAIL
        when {
            e.detail == pkg -> stringResource(Res.string.history_update_shared)
            e.detail.startsWith(pkg) -> stringResource(Res.string.history_update_from, e.detail.removePrefix(pkg))
            else -> stringResource(Res.string.history_update, e.detail)
        }
    }
    RevisionSource.ROLLBACK -> stringResource(Res.string.history_rolled_back, e.detail.toIntOrNull() ?: 0)
    RevisionSource.BASELINE -> stringResource(Res.string.history_baseline)
}

private fun dateText(millis: Long): String = tech.dukedigital.linewise.ui.formatDateTime(millis)
