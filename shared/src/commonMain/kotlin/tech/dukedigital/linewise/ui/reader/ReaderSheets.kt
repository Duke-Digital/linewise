package tech.dukedigital.linewise.ui.reader

import androidx.compose.foundation.selection.toggleable
import tech.dukedigital.linewise.ui.theme.SectionLabel
import tech.dukedigital.linewise.ui.theme.SheetTitle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import tech.dukedigital.linewise.rehearsal.MaskLevel
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SpeakerRef
import tech.dukedigital.linewise.resources.*

/**
 * Choose who says the selected lines: search as you type, tick one character or several
 * for a shared line, and "Create character" is always the last option.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpeakerSheet(
    cast: List<Character>,
    current: Set<CharacterId>,
    onApply: (List<Character>) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
    /** The script's groups: one tap gives the lines to a group (its cue is the group's name). */
    groups: List<tech.dukedigital.linewise.model.Group> = emptyList(),
    onGroup: (tech.dukedigital.linewise.model.Group) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<CharacterId>().apply { addAll(current) } }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).imePadding()) {
            SheetTitle(stringResource(Res.string.speaker_title))
            Text(stringResource(Res.string.speaker_shared_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                label = { Text(stringResource(Res.string.speaker_search)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            val q = query.trim().uppercase()
            val matches = cast.filter { c -> q.isEmpty() || c.name.uppercase().contains(q) || c.aliases.any { it.uppercase().contains(q) } }
            val groupMatches = groups.filter { g -> q.isEmpty() || g.name.uppercase().contains(q) }
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (groupMatches.isNotEmpty()) item(key = "groups-title") {
                    Text(stringResource(Res.string.cast_groups), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 4.dp))
                }
                items(groupMatches, key = { "group-" + it.id.value }) { g ->
                    val names = g.members.mapNotNull { id -> cast.firstOrNull { it.id == id }?.name }.joinToString(", ")
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onGroup(g) }.padding(vertical = 8.dp)) {
                        Text(stringResource(Res.string.speaker_group, g.name), style = MaterialTheme.typography.bodyLarge)
                        Text(names, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (groupMatches.isNotEmpty()) item(key = "characters-title") {
                    Text(stringResource(Res.string.speaker_characters), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                }
                items(matches, key = { it.id.value }) { c ->
                    val on = c.id in chosen
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox) { if (on) chosen.remove(c.id) else chosen.add(c.id) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = null)
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
                val exact = cast.any { it.name.equals(q, ignoreCase = true) }
                if (q.isNotEmpty() && !exact) item(key = "create") {
                    TextButton(onClick = { onCreate(q) }) { Text(stringResource(Res.string.speaker_create, q)) }
                }
            }
            val picked = cast.filter { it.id in chosen }
            Button(
                onClick = { onApply(picked) },
                enabled = picked.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text(stringResource(Res.string.speaker_apply, picked.joinToString(", ") { it.name }.ifEmpty { "…" })) }
        }
    }
}

/**
 * Edit an item's text inline, with the imported original one tap away. The text is kept
 * when the sheet closes; "Split at cursor" splits the item where the cursor is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditTextSheet(item: Item, onDone: (String?) -> Unit, onSplit: (Int) -> Unit) {
    val original = Editor.textOf(item)
    var value by remember { mutableStateOf(TextFieldValue(original, TextRange(original.length))) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val imported = when (item) {
        is Item.Line -> item.original?.text
        is Item.Direction -> item.original?.text
        else -> null
    }
    ModalBottomSheet(onDismissRequest = { onDone(value.text.takeIf { it.trim() != original.trim() }) }, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetTitle(stringResource(Res.string.edit_title))
            OutlinedTextField(value = value, onValueChange = { value = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
            if (imported != null && imported != value.text) {
                var show by remember { mutableStateOf(false) }
                FilterChip(selected = show, onClick = { show = !show }, label = { Text(stringResource(Res.string.edit_original, if (show) "" else "…")) })
                if (show) Text(imported, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val canSplit = item !is Item.Heading && value.text == original &&
                value.selection.collapsed && value.selection.start in 1 until original.length
            OutlinedButton(onClick = { onSplit(value.selection.start) }, enabled = canSplit, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.edit_split))
            }
        }
    }
}

/** A new line (for the given speaker), a stage direction or a heading, inserted after the selection. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun InsertSheet(after: ItemId, defaultSpeaker: SpeakerRef?, onDone: (String?, SpeakerRef?, tech.dukedigital.linewise.model.HeadingLevel?) -> Unit) {
    var text by remember { mutableStateOf("") }
    // What the new item is: null for a direction, "line" for the speaker's line, or a heading level.
    var kind by remember { mutableStateOf<Any?>(if (defaultSpeaker != null) "line" else null) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun finish() = onDone(text.takeIf { it.isNotBlank() }, if (kind == "line") defaultSpeaker else null, kind as? tech.dukedigital.linewise.model.HeadingLevel)
    ModalBottomSheet(onDismissRequest = ::finish, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetTitle(stringResource(Res.string.insert_title))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (defaultSpeaker != null) FilterChip(selected = kind == "line", onClick = { kind = "line" }, label = { Text(defaultSpeaker.printed) })
                FilterChip(selected = kind == null, onClick = { kind = null }, label = { Text(stringResource(Res.string.insert_direction)) })
                tech.dukedigital.linewise.model.HeadingLevel.entries.forEach { level ->
                    FilterChip(selected = kind == level, onClick = { kind = level }, label = { Text(stringResource(headingLevelLabel(level))) })
                }
            }
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                label = { Text(stringResource(Res.string.insert_text)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

internal fun headingLevelLabel(level: tech.dukedigital.linewise.model.HeadingLevel) = when (level) {
    tech.dukedigital.linewise.model.HeadingLevel.ACT -> Res.string.heading_act
    tech.dukedigital.linewise.model.HeadingLevel.SCENE -> Res.string.heading_scene
    tech.dukedigital.linewise.model.HeadingLevel.SONG -> Res.string.heading_song
}

/** Who the user plays (a user can play several). Each tick is an undoable edit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RolesSheet(cast: List<Character>, onToggle: (CharacterId, Boolean) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            SheetTitle(stringResource(Res.string.roles_title))
            Text(stringResource(Res.string.roles_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.heightIn(max = 420.dp).padding(top = 8.dp)) {
                items(cast, key = { it.id.value }) { c ->
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = c.isMine, role = Role.Checkbox) { onToggle(c.id, !c.isMine) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = c.isMine, onCheckedChange = null)
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
}

/** Reading options (the eye in the reader's top bar): how the user's own lines show. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ViewSheet(myLines: MaskLevel?, onChange: (MaskLevel?) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) { ViewOptions(myLines, onChange) }
}

/** The contents of [ViewSheet]. */
@Composable
internal fun ViewOptions(myLines: MaskLevel?, onChange: (MaskLevel?) -> Unit) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SheetTitle(stringResource(Res.string.view_title))
            SectionLabel(stringResource(Res.string.view_my_lines))
            // A list, not a segmented row: four labels this long do not fit across a phone.
            val options = listOf(null to Res.string.view_shown, MaskLevel.FIRST_WORDS to Res.string.mask_first_words,
                MaskLevel.FIRST_LETTERS to Res.string.mask_first_letters, MaskLevel.BLANK to Res.string.mask_blank)
            val sample = stringResource(Res.string.view_sample)
            Column(Modifier.selectableGroup()) {
                for ((m, label) in options) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(selected = myLines == m, onClick = { onChange(m) }, role = Role.RadioButton),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        RadioButton(selected = myLines == m, onClick = null)
                        Column {
                            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                            // What the option does to a line, shown on a sample.
                            Text(
                                if (m == null) sample else tech.dukedigital.linewise.rehearsal.RehearsalPlan.mask(sample, m),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Text(stringResource(Res.string.view_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
