package tech.dukedigital.linewise.ui.voices

import tech.dukedigital.linewise.ui.theme.DialogTitle
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.rehearsal.Upcoming
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.voices.MakeEstimate
import tech.dukedigital.linewise.voices.MakeState
import tech.dukedigital.linewise.voices.VoiceMaker
import kotlin.math.roundToInt

/** "2 min", "45 s", "1 h 10 min": rounded the way people say a wait. */
fun durationText(seconds: Double): String {
    val s = seconds.roundToInt().coerceAtLeast(1)
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${(s + 30) / 60} min"
        else -> "${s / 3600} h" + ((s % 3600 + 30) / 60).let { if (it > 0) " $it min" else "" }
    }
}

/**
 * The rehearsal screen's "make voices ahead" chip: offers to make the run's natural voices before
 * it is played, shows progress while it runs, and says when they are all ready. [lines] is what the run will speak;
 * [key] changes when that does (scope, mode, settings). On a phone too slow to make lines as they play, a note says so.
 */
@Composable
fun MakeAheadChip(maker: VoiceMaker, key: Any, lines: () -> List<Upcoming>) {
    val make by maker.state.collectAsState()
    var estimate by remember { mutableStateOf<MakeEstimate?>(null) }
    var ask by remember { mutableStateOf(false) }
    var askCancel by remember { mutableStateOf(false) }
    // Keyed on the state itself, not only whether it is running: a run with nothing left to make (its lines were made
    // as the run opened) can start and finish between two frames, and the chip must still show the voices are ready.
    LaunchedEffect(key, if (make is MakeState.Running) MakeState.Running(0, 0) else make) { if (make !is MakeState.Running) estimate = maker.estimate(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { lines() }) }
    // Progress shows without an estimate: one is only made while nothing is running, so a screen opened (or recreated)
    // during a make has none until it ends, and the chip, with its way to stop, must not wait for it (2026-12-05).
    val e = estimate
    when (val m = make) {
        is MakeState.Running -> AssistChip(onClick = { askCancel = true }, label = { Text(stringResource(Res.string.make_running, m.done, m.total)) })
        else -> when {
            e == null -> {}
            e.missing > 0 -> AssistChip(onClick = { ask = true }, label = { Text(stringResource(Res.string.make_offer)) })
            e.total > 0 -> AssistChip(onClick = {}, label = { Text(stringResource(Res.string.make_ready)) })
        }
    }
    if (ask && e != null) AlertDialog(
        onDismissRequest = { ask = false },
        title = { DialogTitle(stringResource(Res.string.make_offer)) },
        text = {
            Text(stringResource(Res.string.make_body, org.jetbrains.compose.resources.pluralStringResource(Res.plurals.cast_lines, e.missing, e.missing), durationText(e.speechSeconds), megabytesText(e.bytes), durationText(e.makeSeconds)))
        },
        confirmButton = { TextButton(onClick = { ask = false; maker.start(lines()) }) { Text(stringResource(Res.string.make_confirm)) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(Res.string.action_cancel)) } },
    )
    if (askCancel) AlertDialog(
        onDismissRequest = { askCancel = false },
        title = { DialogTitle(stringResource(Res.string.make_cancel_title)) },
        text = { Text(stringResource(Res.string.make_cancel_body)) },
        confirmButton = { TextButton(onClick = { askCancel = false; maker.cancel() }) { Text(stringResource(Res.string.make_cancel_confirm)) } },
        dismissButton = { TextButton(onClick = { askCancel = false }) { Text(stringResource(Res.string.make_keep_going)) } },
    )
}

/** On a phone that makes voices slower than they play: why to make them first, with the offer. */
@Composable
fun MakeAheadSlowNote(maker: VoiceMaker, key: Any, lines: () -> List<Upcoming>) {
    val make by maker.state.collectAsState()
    var estimate by remember { mutableStateOf<MakeEstimate?>(null) }
    // Keyed on the state itself, not only whether it is running: a run with nothing left to make (its lines were made
    // as the run opened) can start and finish between two frames, and the chip must still show the voices are ready.
    LaunchedEffect(key, if (make is MakeState.Running) MakeState.Running(0, 0) else make) { if (make !is MakeState.Running) estimate = maker.estimate(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { lines() }) }
    val e = estimate ?: return
    if (!e.slow || e.missing == 0 || make is MakeState.Running) return
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.make_slow_note), Modifier.weight(1f), color = MaterialTheme.colorScheme.onTertiaryContainer)
            // The card's own text colour: the theme's primary can be nearly invisible on a tertiary container.
            TextButton(
                onClick = { maker.start(lines()) },
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer),
            ) { Text(stringResource(Res.string.make_confirm), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
        }
    }
}

/** For the platform notification. */
suspend fun makeNotificationText(s: MakeState): Pair<String, String> = when (s) {
    is MakeState.Running -> getString(Res.string.make_notification_title) to getString(Res.string.make_running, s.done, s.total)
    is MakeState.Finished -> getString(Res.string.make_done_title) to org.jetbrains.compose.resources.getPluralString(Res.plurals.make_done_body, s.made, s.made)
    MakeState.Idle -> getString(Res.string.make_notification_title) to ""
}

suspend fun makeChannelName(): String = getString(Res.string.make_channel)
suspend fun modelCancelLabel(): String = getString(Res.string.action_cancel)
