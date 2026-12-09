package tech.dukedigital.linewise.ui.library

import tech.dukedigital.linewise.ui.theme.SheetTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.data.CastEntry
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.resources.Res
import tech.dukedigital.linewise.resources.cast_lines
import tech.dukedigital.linewise.resources.count_characters
import tech.dukedigital.linewise.resources.script_stats
import tech.dukedigital.linewise.resources.cast_lines
import tech.dukedigital.linewise.resources.cast_title
import tech.dukedigital.linewise.resources.cast_unsure
import tech.dukedigital.linewise.resources.script_stats

/** What an import found: the cast and how much each one says. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScriptSheet(entry: LibraryEntry, cast: List<CastEntry>, onDismiss: () -> Unit) {
    // Opens straight to its content height: no half-open resting state to jump between.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        CastList(entry, cast)
    }
}

@Composable
internal fun CastList(entry: LibraryEntry, cast: List<CastEntry>?) {
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SheetTitle(entry.script.title)
        Text(
            scriptStats(entry.characters, entry.lines),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(Res.string.cast_title), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        )
        LazyColumn {
            items(cast.orEmpty(), key = { it.character.id.value }) { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.character.name, style = MaterialTheme.typography.bodyLarge)
                        val sub = listOfNotNull(
                            c.character.description,
                            if (c.character.status == CharacterStatus.PROVISIONAL) stringResource(Res.string.cast_unsure) else null,
                        ).joinToString(" · ")
                        if (sub.isNotEmpty()) {
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(pluralStringResource(Res.plurals.cast_lines, c.lines, c.lines), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** "12 characters · 813 lines", each count in its own plural, so a translation gets both right. */
@androidx.compose.runtime.Composable
fun scriptStats(characters: Int, lines: Int): String = stringResource(
    Res.string.script_stats,
    org.jetbrains.compose.resources.pluralStringResource(Res.plurals.count_characters, characters, characters),
    org.jetbrains.compose.resources.pluralStringResource(Res.plurals.cast_lines, lines, lines),
)
