package tech.dukedigital.linewise.ui.reader

import tech.dukedigital.linewise.ui.theme.SheetTitle
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Annotations
import tech.dukedigital.linewise.model.Highlight
import tech.dukedigital.linewise.model.HighlightColor
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Note
import tech.dukedigital.linewise.resources.*

/**
 * Highlighter colours. Pale marker tones with dark text in both themes, like a real highlighter: they must stand
 * apart from a character's highlighted card as well as from a plain one.
 */
object MarkerColors {
    val text = Color(0xFF1C1B1F)
    fun of(c: HighlightColor): Color = when (c) {
        HighlightColor.YELLOW -> Color(0xFFFFF176)
        HighlightColor.GREEN -> Color(0xFFC5E1A5)
        HighlightColor.BLUE -> Color(0xFFB3E5FC)
        HighlightColor.PINK -> Color(0xFFF8BBD0)
        HighlightColor.ORANGE -> Color(0xFFFFCC80)
    }
    fun label(c: HighlightColor): StringResource = when (c) {
        HighlightColor.YELLOW -> Res.string.marker_yellow
        HighlightColor.GREEN -> Res.string.marker_green
        HighlightColor.BLUE -> Res.string.marker_blue
        HighlightColor.PINK -> Res.string.marker_pink
        HighlightColor.ORANGE -> Res.string.marker_orange
    }
}

/** [text] with the user's highlights drawn over it as marker. */
fun AnnotatedString.withMarks(marks: List<Pair<IntRange, HighlightColor>>): AnnotatedString {
    if (marks.isEmpty()) return this
    val b = AnnotatedString.Builder(this)
    for ((r, c) in marks) {
        if (r.first < 0 || r.last >= length) continue
        b.addStyle(SpanStyle(background = MarkerColors.of(c), color = MarkerColors.text), r.first, r.last + 1)
    }
    return b.toAnnotatedString()
}

/** The note shown under an item in the reader (a tap opens it for editing) and in rehearsal (not tappable). */
@Composable
internal fun NoteUnder(note: Note, onOpen: (() -> Unit)?, contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val label = stringResource(Res.string.note_label)
    val editLabel = stringResource(Res.string.note_edit)
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp)
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = editLabel) { onOpen() } else Modifier)
            .semantics { contentDescription = "$label: ${note.text}" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(Res.drawable.ic_sticky_note), null, tint = contentColor, modifier = Modifier.size(16.dp).padding(top = 2.dp))
        Text(note.text, style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic), color = contentColor)
    }
}

/** Writing or changing the note on one item. Closing the sheet saves; clearing the text deletes the note. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteSheet(itemText: String?, current: Note?, onDone: (String?) -> Unit) {
    var text by remember { mutableStateOf(current?.text.orEmpty()) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun finish() = onDone(text.takeIf { it.trim() != current?.text.orEmpty() })
    ModalBottomSheet(onDismissRequest = ::finish, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetTitle(stringResource(if (current == null) Res.string.note_add_title else Res.string.note_edit_title))
            if (itemText != null) Text(itemText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { Text(stringResource(Res.string.note_placeholder)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (current != null) TextButton(onClick = { onDone("") }) { Text(stringResource(Res.string.note_delete)) }
                TextButton(onClick = ::finish) { Text(stringResource(Res.string.note_save)) }
            }
        }
    }
}

/**
 * Highlighting words of one line: tap a word to start, another to end (the whole line is chosen at first), then a
 * colour to mark them or Clear to unmark. The sheet stays open so the result can be seen and changed.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun HighlightSheet(
    text: String,
    highlights: List<Highlight>,
    onMark: (IntRange, HighlightColor?) -> Unit,
    onDismiss: () -> Unit,
) {
    val words = remember(text) { Annotations.words(text) }
    // Chosen words as indices into [words]: [a, b], or the whole line.
    var a by remember { mutableStateOf(0) }
    var b by remember { mutableStateOf(words.lastIndex) }
    var picking by remember { mutableStateOf(false) }
    val marks = Annotations.placed(highlights, text)
    fun colourAt(w: IntRange) = marks.firstOrNull { (r, _) -> w.first in r }?.second
    val range = if (words.isEmpty()) null else words[minOf(a, b)].first..words[maxOf(a, b)].last
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetTitle(stringResource(Res.string.highlight_title))
            Text(stringResource(Res.string.highlight_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                words.forEachIndexed { i, w ->
                    val chosen = i in minOf(a, b)..maxOf(a, b)
                    val c = colourAt(w)
                    Text(
                        text.substring(w),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (c != null) MarkerColors.text else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .then(if (chosen) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)) else Modifier)
                            .background(c?.let(MarkerColors::of) ?: Color.Transparent, RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) {
                                // First tap starts a new choice at this word; the next tap ends it there.
                                if (!picking) { a = i; b = i; picking = true } else { b = i; picking = false }
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                HighlightColor.entries.forEach { c ->
                    val label = stringResource(MarkerColors.label(c))
                    Box(
                        Modifier.size(44.dp).background(MarkerColors.of(c), CircleShape)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable(role = Role.Button) { range?.let { onMark(it, c) }; picking = false }
                            .semantics { contentDescription = label },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { range?.let { onMark(it, null) }; picking = false }, enabled = marks.isNotEmpty()) {
                    Text(stringResource(Res.string.highlight_clear))
                }
                OutlinedButton(onClick = { a = 0; b = words.lastIndex; picking = false }) { Text(stringResource(Res.string.highlight_whole_line)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.highlight_done)) }
            }
        }
    }
}

/**
 * Every note in the script, in script order, with the start of its line; a tap goes to the line. Notes whose line
 * is no longer in the script come last, so nothing written is lost without the user seeing it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotesListSheet(
    doc: ScriptDocument,
    notes: Map<ItemId, Note>,
    onOpen: (ItemId) -> Unit,
    onDeleteOrphan: (Note) -> Unit,
    onDismiss: () -> Unit,
) {
    val (placed, orphans) = remember(doc, notes) {
        val withIndex = notes.values.map { n -> n to (doc.topLevel(n.item)?.let { doc.indexOf(it.item.id) } ?: -1) }
        withIndex.filter { it.second >= 0 }.sortedBy { it.second }.map { it.first } to withIndex.filter { it.second < 0 }.map { it.first }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SheetTitle(stringResource(Res.string.notes_title), Modifier.padding(bottom = 8.dp))
            if (notes.isEmpty()) Text(stringResource(Res.string.notes_none), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            placed.forEach { n ->
                val item = doc.item(n.item)
                val who = (item as? Item.Line)?.speaker?.members?.mapNotNull { doc.character(it)?.name }?.joinToString(", ")
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(n.item) }.padding(vertical = 8.dp)) {
                    val line = Annotations.textOf(item) ?: (item as? Item.Heading)?.title.orEmpty()
                    Text(listOfNotNull(who, line).joinToString(": "), style = MaterialTheme.typography.labelLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(n.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (orphans.isNotEmpty()) {
                Text(stringResource(Res.string.notes_orphaned), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp))
                orphans.forEach { n ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(n.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onDeleteOrphan(n) }) { Text(stringResource(Res.string.note_delete)) }
                    }
                }
            }
        }
    }
}
