package tech.dukedigital.linewise.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.data.BackupPreview
import tech.dukedigital.linewise.data.BackupProblem
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.theme.SectionLabel
import tech.dukedigital.linewise.ui.theme.SheetTitle
import tech.dukedigital.linewise.ui.theme.sheetContentHeight

/** How a backup or restore ended, for the sheet to say. */
sealed interface BackupOutcome {
    /** Done; [count] scripts written or restored. */
    data class Done(val count: Int) : BackupOutcome
    /** The user backed out of the file dialog. */
    data object Cancelled : BackupOutcome
    data class Failed(val message: String) : BackupOutcome
}

/**
 * "Back up…": which scripts (all, to start with), whether their PDFs and cover pictures go
 * too, and the app's settings; then the system's save dialog. One script ticked makes a backup of that script.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSheet(
    entries: List<LibraryEntry>,
    onSave: suspend (scripts: List<ScriptId>, withFiles: Boolean, withSettings: Boolean) -> BackupOutcome,
    onDismiss: () -> Unit,
) {
    var chosen by remember { mutableStateOf(entries.map { it.script.id }.toSet()) }
    var withFiles by remember { mutableStateOf(true) }
    var withSettings by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<BackupOutcome?>(null) }
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetTitle(stringResource(Res.string.backup_title))
            when (val o = outcome) {
                is BackupOutcome.Done -> {
                    Text(pluralStringResource(Res.plurals.backup_done, o.count, o.count), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(Res.string.backup_done_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = onDismiss) { Text(stringResource(Res.string.action_ok)) }
                    }
                    return@Column
                }
                else -> Unit
            }
            Text(stringResource(Res.string.backup_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SectionLabel(stringResource(Res.string.backup_scripts))
            if (entries.size > 1) TickRow(
                stringResource(Res.string.backup_all_scripts), null, chosen.size == entries.size, enabled = !busy,
            ) { all -> chosen = if (all) entries.map { it.script.id }.toSet() else emptySet() }
            entries.forEach { e ->
                val id = e.script.id
                TickRow(
                    e.script.title,
                    stringResource(Res.string.backup_archived).takeIf { e.script.archived },
                    id in chosen, enabled = !busy,
                ) { on -> chosen = if (on) chosen + id else chosen - id }
            }
            SectionLabel(stringResource(Res.string.backup_also))
            SwitchRow(stringResource(Res.string.backup_files), stringResource(Res.string.backup_files_detail), withFiles, !busy) { withFiles = it }
            SwitchRow(stringResource(Res.string.backup_settings), stringResource(Res.string.backup_settings_detail), withSettings, !busy) { withSettings = it }
            (outcome as? BackupOutcome.Failed)?.let {
                Text(stringResource(Res.string.backup_failed, it.message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text(stringResource(Res.string.backup_working), style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(Res.string.action_cancel)) }
                Button(
                    onClick = {
                        busy = true; outcome = null
                        scope.launch {
                            // In library order, as the restore sheet will list them.
                            val o = onSave(entries.map { it.script.id }.filter { it in chosen }, withFiles, withSettings)
                            busy = false
                            outcome = o.takeIf { it !is BackupOutcome.Cancelled }
                        }
                    },
                    enabled = !busy && chosen.isNotEmpty(),
                ) { Text(stringResource(Res.string.backup_save)) }
            }
        }
    }
}

/**
 * "Restore…": the scripts in a backup, ticked unless this phone already has them (restoring
 * one of those replaces the phone's copy, so the user says so), and its settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreSheet(
    /** Null while the file is being read. */
    preview: BackupPreview?,
    onRestore: suspend (chosen: Set<String>, withSettings: Boolean) -> BackupOutcome,
    onDismiss: () -> Unit,
) {
    val ok = preview as? BackupPreview.Ok
    var chosen by remember(ok) { mutableStateOf(ok?.manifest?.scripts?.map { it.id }?.filter { it !in ok.onPhone }?.toSet().orEmpty()) }
    var withSettings by remember(ok) { mutableStateOf(ok?.manifest?.settings == true) }
    var busy by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<BackupOutcome?>(null) }
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetTitle(stringResource(Res.string.restore_title))
            val done = outcome as? BackupOutcome.Done
            when {
                preview == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text(stringResource(Res.string.restore_reading), style = MaterialTheme.typography.bodyLarge)
                }
                preview is BackupPreview.Failed || done != null -> {
                    Text(
                        if (done != null && done.count == 0) stringResource(Res.string.restore_settings_done)
                        else if (done != null) pluralStringResource(Res.plurals.restore_done, done.count, done.count)
                        else stringResource(when ((preview as BackupPreview.Failed).problem) {
                            BackupProblem.NOT_A_BACKUP -> Res.string.restore_not_a_backup
                            BackupProblem.TOO_NEW -> Res.string.restore_too_new
                            BackupProblem.DAMAGED -> Res.string.restore_damaged
                        }),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = onDismiss) { Text(stringResource(Res.string.action_ok)) }
                    }
                }
                ok != null -> {
                    val m = ok.manifest
                    Text(stringResource(Res.string.restore_made, tech.dukedigital.linewise.ui.formatDateTime(m.madeAt)),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SectionLabel(stringResource(Res.string.backup_scripts))
                    m.scripts.forEach { s ->
                        val here = ok.onPhone[s.id]
                        TickRow(
                            s.title,
                            here?.let { stringResource(Res.string.restore_replaces, it.title) },
                            s.id in chosen, enabled = !busy, warn = here != null && s.id in chosen,
                        ) { on -> chosen = if (on) chosen + s.id else chosen - s.id }
                    }
                    if (m.settings) {
                        SectionLabel(stringResource(Res.string.backup_also))
                        SwitchRow(stringResource(Res.string.backup_settings), stringResource(Res.string.restore_settings_detail), withSettings, !busy) { withSettings = it }
                    }
                    (outcome as? BackupOutcome.Failed)?.let {
                        Text(stringResource(Res.string.restore_failed, it.message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                            Text(stringResource(Res.string.restore_working), style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(Res.string.action_cancel)) }
                        Button(
                            onClick = {
                                busy = true; outcome = null
                                scope.launch { outcome = onRestore(chosen, withSettings); busy = false }
                            },
                            enabled = !busy && (chosen.isNotEmpty() || withSettings),
                        ) { Text(stringResource(Res.string.restore_action)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TickRow(title: String, detail: String?, checked: Boolean, enabled: Boolean, warn: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(end = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium,
                    color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

/** The day [epochDay] (days since 1970-01-01) as yyyy-mm-dd, for a backup's file name. */
fun isoDay(epochDay: Long): String {
    // Howard Hinnant's civil-from-days.
    val z = epochDay + 719468
    val era = (if (z >= 0) z else z - 146096) / 146097
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = if (mp < 10) mp + 3 else mp - 9
    val y = yoe + era * 400 + (if (m <= 2) 1 else 0)
    return "$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
}
