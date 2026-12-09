package tech.dukedigital.linewise.ui.share

import tech.dukedigital.linewise.ui.theme.SheetTitle
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.data.PackageMatch
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.share.PackagePart
import tech.dukedigital.linewise.share.PackageProblem
import tech.dukedigital.linewise.share.PackageRead
import tech.dukedigital.linewise.share.ReceivedPackage
import tech.dukedigital.linewise.ui.theme.CoverTile

/**
 * A package that arrived: what it is, who sent it and what it carries, the
 * parts the receiver plays, then Add. [matches] are copies already in the library; updating one arrives with the
 * revision compare, so for now a second copy is added beside it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReceiveSheet(
    received: ReceivedPackage,
    matches: List<PackageMatch>,
    onAdd: suspend (mine: Set<CharacterId>) -> Unit,
    onDismiss: () -> Unit,
    /** "Update my copy": compare with [PackageMatch] and choose the changes; null hides it. */
    onUpdate: (suspend (PackageMatch) -> Unit)? = null,
) {
    var busy by remember { mutableStateOf(false) }
    var mine by remember { mutableStateOf(emptySet<CharacterId>()) }
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val r = received.read) {
                is PackageRead.Failed -> {
                    SheetTitle(stringResource(Res.string.receive_failed_title))
                    Text(
                        stringResource(when (r.problem) {
                            PackageProblem.NOT_A_PACKAGE -> Res.string.receive_not_a_package
                            PackageProblem.TOO_NEW -> Res.string.receive_too_new
                            PackageProblem.DAMAGED -> Res.string.receive_damaged
                        }),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = onDismiss) { Text(stringResource(Res.string.action_ok)) }
                    }
                }
                is PackageRead.Ok -> {
                    val m = r.manifest
                    SheetTitle(stringResource(Res.string.receive_title))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        CoverTile(m.title)
                        Column {
                            Text(m.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                tech.dukedigital.linewise.ui.library.scriptStats(m.cast.size, m.lines) + " · " + sizeText(received.sizeBytes),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            m.from?.let { Text(stringResource(Res.string.receive_from, it), style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                    Text(
                        stringResource(when {
                            PackagePart.NOTES in m.includes -> Res.string.receive_has_notes
                            PackagePart.VOICES in m.includes -> Res.string.receive_has_voices
                            else -> Res.string.receive_script_only
                        }),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (matches.isNotEmpty()) Text(
                        stringResource(if (onUpdate != null) Res.string.receive_have_copy_update else Res.string.receive_have_copy, matches.first().title),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary,
                    )
                    val updating = matches.isNotEmpty() && onUpdate != null
                    // Ask which part is theirs. Optional, and changeable later on the cast screen.
                    // Not when updating: the user's copy already says who they play.
                    if (!updating) Text(stringResource(Res.string.receive_parts), style = MaterialTheme.typography.titleSmall)
                    if (!updating) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        r.content.characters.sortedBy { it.position }.forEach { pc ->
                            val id = pc.character.id
                            FilterChip(
                                selected = id in mine,
                                onClick = { mine = if (id in mine) mine - id else mine + id },
                                label = { Text(pc.character.name) },
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                        TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(Res.string.action_cancel)) }
                        if (updating) {
                            androidx.compose.material3.OutlinedButton(onClick = { busy = true; scope.launch { onAdd(mine) } }, enabled = !busy) {
                                Text(stringResource(Res.string.receive_add_beside))
                            }
                            Button(onClick = { busy = true; scope.launch { onUpdate!!(matches.first()) } }, enabled = !busy) {
                                Text(stringResource(Res.string.receive_update))
                            }
                        } else Button(onClick = { busy = true; scope.launch { onAdd(mine) } }, enabled = !busy) {
                            Text(stringResource(Res.string.receive_add))
                        }
                    }
                }
            }
        }
    }
}

private fun sizeText(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "${(bytes * 10 / (1024 * 1024)) / 10.0} MB"
    else -> "${(bytes + 1023) / 1024} KB"
}
