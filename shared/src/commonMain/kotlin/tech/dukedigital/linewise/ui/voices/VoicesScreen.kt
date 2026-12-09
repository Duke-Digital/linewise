package tech.dukedigital.linewise.ui.voices

import androidx.compose.foundation.selection.toggleable
import tech.dukedigital.linewise.ui.theme.DialogTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import tech.dukedigital.linewise.ui.centredWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.voices.ModelDownloader
import tech.dukedigital.linewise.voices.ModelState
import kotlin.math.roundToLong

/** Megabytes as people read them on a download: whole numbers, 1 MB = 1,000,000 bytes. */
fun megabytes(bytes: Long): Long = (bytes / 1_000_000.0).roundToLong()

/** Small sizes too: "0.4" below 10 MB, whole numbers above. */
fun megabytesText(bytes: Long): String {
    val mb = bytes / 1_000_000.0
    return if (mb < 10) ((mb * 10).roundToLong() / 10.0).toString() else mb.roundToLong().toString()
}

/**
 * The Voices screen: download the neural voice model, watch it come in, pause, resume, cancel or
 * delete it, or load it from a file. The download itself keeps going in the background (the platform's service).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicesScreen(
    model: ModelDownloader,
    onBack: () -> Unit,
    /** True when the connection in use is metered (mobile data): ask before 145 MB. */
    onMeteredNetwork: () -> Boolean,
    /** Opens a file picker and installs the model from a zip; null where the platform cannot. */
    onLoadFromFile: (suspend () -> Unit)?,
    /** Whether rehearsal uses the natural voices once installed, and a way to change it. */
    useInRehearsal: Boolean = true,
    onUseInRehearsal: (Boolean) -> Unit = {},
    /** Generated lines kept per script, by title, and a way to clear one script's. */
    stored: List<Pair<String, Long>> = emptyList(),
    onClearStored: (Int) -> Unit = {},
) {
    val state by model.state.collectAsState()
    val scope = rememberCoroutineScope()
    var askMetered by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val total = model.spec.totalBytes
    fun start() { if (onMeteredNetwork()) askMetered = true else model.download() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.voices_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
                actions = { tech.dukedigital.linewise.ui.help.HelpButton("voices", "natural-voices") },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)
                .centredWidth(tech.dukedigital.linewise.ui.Adaptive.FORM).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(Res.string.voices_neural_heading), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(Res.string.voices_neural_about), style = MaterialTheme.typography.bodyLarge)
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (val s = state) {
                        ModelState.NotInstalled -> {
                            Text(stringResource(Res.string.voices_size, megabytes(total)), style = MaterialTheme.typography.bodyLarge)
                            Button(onClick = ::start) { Text(stringResource(Res.string.voices_download)) }
                        }
                        is ModelState.Downloading -> {
                            LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
                            Text(stringResource(Res.string.voices_progress, megabytes(s.done), megabytes(s.total)), style = MaterialTheme.typography.bodyLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = model::pause) { Text(stringResource(Res.string.voices_pause)) }
                                TextButton(onClick = model::cancel) { Text(stringResource(Res.string.action_cancel)) }
                            }
                        }
                        is ModelState.Paused -> {
                            LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
                            Text(stringResource(Res.string.voices_paused, megabytes(s.done), megabytes(s.total)), style = MaterialTheme.typography.bodyLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = ::start) { Text(stringResource(Res.string.voices_resume)) }
                                TextButton(onClick = model::cancel) { Text(stringResource(Res.string.action_cancel)) }
                            }
                        }
                        ModelState.Checking -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(Res.string.voices_checking), style = MaterialTheme.typography.bodyLarge)
                        }
                        is ModelState.Installed -> {
                            Text(stringResource(Res.string.voices_installed, megabytes(s.bytes)), style = MaterialTheme.typography.bodyLarge)
                            Row(
                                Modifier.fillMaxWidth().toggleable(value = useInRehearsal, role = androidx.compose.ui.semantics.Role.Switch) { onUseInRehearsal(!useInRehearsal) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(Res.string.voices_use), style = MaterialTheme.typography.bodyLarge)
                                    Text(stringResource(Res.string.voices_use_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                androidx.compose.material3.Switch(checked = useInRehearsal, onCheckedChange = null)
                            }
                            TextButton(onClick = { askDelete = true }) { Text(stringResource(Res.string.voices_delete)) }
                        }
                        is ModelState.Failed -> {
                            if (s.done > 0) LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
                            Text(failureText(s), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(onClick = ::start) { Text(stringResource(Res.string.voices_try_again)) }
                                if (s.done > 0) TextButton(onClick = model::cancel) { Text(stringResource(Res.string.action_cancel)) }
                            }
                        }
                    }
                }
            }
            if (onLoadFromFile != null && state !is ModelState.Installed && state !is ModelState.Downloading && state != ModelState.Checking) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(Res.string.voices_from_file_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { scope.launch { onLoadFromFile() } }) { Text(stringResource(Res.string.voices_from_file)) }
                }
            }
            if (stored.isNotEmpty()) {
                Text(stringResource(Res.string.voices_stored_heading), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(Res.string.voices_stored_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                stored.forEachIndexed { i, (title, bytes) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                            Text(stringResource(Res.string.voices_stored_size, megabytesText(bytes)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { onClearStored(i) }) { Text(stringResource(Res.string.voices_stored_clear)) }
                    }
                }
            }
            Text(stringResource(Res.string.voices_privacy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(Res.string.voices_licence), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (askMetered) AlertDialog(
        onDismissRequest = { askMetered = false },
        title = { DialogTitle(stringResource(Res.string.voices_metered_title)) },
        text = { Text(stringResource(Res.string.voices_metered_body, megabytes(total - doneOf(state)))) },
        confirmButton = { TextButton(onClick = { askMetered = false; model.download() }) { Text(stringResource(Res.string.voices_download_anyway)) } },
        dismissButton = { TextButton(onClick = { askMetered = false }) { Text(stringResource(Res.string.action_cancel)) } },
    )
    if (askDelete) AlertDialog(
        onDismissRequest = { askDelete = false },
        title = { DialogTitle(stringResource(Res.string.voices_delete_title)) },
        text = { Text(stringResource(Res.string.voices_delete_body, megabytes(total))) },
        confirmButton = { TextButton(onClick = { askDelete = false; model.delete() }) { Text(stringResource(Res.string.voices_delete)) } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

private fun doneOf(s: ModelState) = when (s) {
    is ModelState.Paused -> s.done
    is ModelState.Failed -> s.done
    is ModelState.Downloading -> s.done
    else -> 0L
}

@Composable
private fun failureText(s: ModelState.Failed): String = when (s.reason) {
    ModelState.Reason.NETWORK -> stringResource(Res.string.voices_failed_network, megabytes(s.done), megabytes(s.total))
    ModelState.Reason.CHECKSUM -> stringResource(Res.string.voices_failed_checksum)
    ModelState.Reason.STORAGE -> stringResource(Res.string.voices_failed_storage, megabytes(s.total - s.done + ModelDownloader.SPACE_MARGIN))
    ModelState.Reason.WRONG_FILE -> stringResource(Res.string.voices_failed_wrong_file)
}

/** For the platform notification: its title and detail. */
suspend fun modelNotificationText(s: ModelState): Pair<String, String> = getString(Res.string.voices_notification_title) to when (s) {
    is ModelState.Downloading -> getString(Res.string.voices_progress, megabytes(s.done), megabytes(s.total))
    ModelState.Checking -> getString(Res.string.voices_checking)
    else -> ""
}

suspend fun modelChannelName(): String = getString(Res.string.voices_channel)
suspend fun modelPauseLabel(): String = getString(Res.string.voices_pause)
