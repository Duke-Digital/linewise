package tech.dukedigital.linewise.ui.changes

import androidx.compose.foundation.selection.toggleable
import tech.dukedigital.linewise.ui.theme.SectionLabel
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.edit.ChangeKind
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ItemChange
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.edit.VersionDiff
import tech.dukedigital.linewise.edit.WordMark
import tech.dukedigital.linewise.model.Highlight
import tech.dukedigital.linewise.model.InfoBlock
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Note
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.resources.*

/**
 * A new version waiting for the user to choose its changes: from a new PDF ([reimport] and
 * [info] set) or a package update ([theirNotes] and [theirHighlights] when the sender included them).
 */
class PendingVersion(
    val script: ScriptId,
    val title: String,
    val current: ScriptDocument,
    val proposed: ScriptDocument,
    /** Where it came from, for history: a file name, or [tech.dukedigital.linewise.data.RevisionRepository.PACKAGE_DETAIL] and the sender. */
    val detail: String,
    val reimport: tech.dukedigital.linewise.importer.ReimportPlan? = null,
    val info: List<InfoBlock> = emptyList(),
    /** The sender's revision number, for a package update. */
    val revision: Int? = null,
    val theirNotes: List<Note> = emptyList(),
    val theirHighlights: List<Highlight> = emptyList(),
    /** The sender's name from the package, to mark their notes added under the user's own. */
    val from: String? = null,
    /** Show dates the sender's package sets differently from the user's. */
    val dateChanges: List<tech.dukedigital.linewise.model.ShowDates.DateChange> = emptyList(),
    /** Runs once the changes are accepted (keeping the new file as the script's source). */
    val onAccepted: () -> Unit = {},
) {
    val changes: List<ItemChange> = VersionDiff.changes(current, proposed)
    /** Renamed characters and changed groups, each ticked on its own. */
    val castChanges: List<tech.dukedigital.linewise.edit.CastChange> = VersionDiff.castChanges(current, proposed)
    /** Characters and groups the new version brings, named for information: they come with its lines. */
    val newCast: Pair<List<String>, List<String>> = VersionDiff.newCast(current, proposed)
    val isEmpty: Boolean get() = changes.isEmpty() && castChanges.isEmpty() && theirNotes.isEmpty() && theirHighlights.isEmpty() && dateChanges.isEmpty()
}

/**
 * What accepting a version did, for the message after: the revision it became, the user's notes now on cut lines, and
 * sections that lost a first or last line: fitted to the lines left ([sectionsFitted]) or with none left ([sectionsEmpty]).
 */
data class VersionResult(val revision: Int, val orphanNotes: Int, val sectionsFitted: List<String> = emptyList(), val sectionsEmpty: List<String> = emptyList())

/**
 * The changes screen: every change in the new version grouped by scene, each with a tick, the
 * words of a reworded line marked, then Accept. Nothing changes until Accept; it is one undoable edit.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangesScreen(
    pending: PendingVersion,
    onBack: () -> Unit,
    onAccept: suspend (accepted: Set<ItemId>, acceptedCast: Set<String>, addTheirNotes: Boolean) -> Unit,
    /** The user's sections, so a cut that takes a section's first or last line says so. */
    sections: List<tech.dukedigital.linewise.model.Section> = emptyList(),
    /** The show dates taken from the package, before [onAccept]. */
    onAcceptDates: suspend (Set<tech.dukedigital.linewise.model.ShowDateKind>) -> Unit = {},
) {
    var accepted by remember(pending) { mutableStateOf(pending.changes.map { it.id }.toSet()) }
    var acceptedCast by remember(pending) { mutableStateOf(pending.castChanges.map { it.key }.toSet()) }
    // A date the user has not set comes ticked; one that would replace theirs waits for them to tick it.
    var acceptedDates by remember(pending) { mutableStateOf(pending.dateChanges.filter { it.mine == null }.map { it.kind }.toSet()) }
    val total = pending.changes.size + pending.castChanges.size + pending.dateChanges.size
    val ticked = accepted.size + acceptedCast.size + acceptedDates.size
    // On whenever the sender included notes: a colleague's note should not be missed.
    var theirNotes by remember(pending) { mutableStateOf(pending.theirNotes.isNotEmpty() || pending.theirHighlights.isNotEmpty()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val hasTheirNotes = pending.theirNotes.isNotEmpty() || pending.theirHighlights.isNotEmpty()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
                        Text(stringResource(Res.string.changes_title))
                        Text(pending.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val all = ticked == total
                    TextButton(onClick = {
                        accepted = if (all) emptySet() else pending.changes.map { it.id }.toSet()
                        acceptedCast = if (all) emptySet() else pending.castChanges.map { it.key }.toSet()
                        acceptedDates = if (all) emptySet() else pending.dateChanges.map { it.kind }.toSet()
                    }) {
                        Text(stringResource(if (all) Res.string.changes_select_none else Res.string.changes_select_all))
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                        Button(
                            onClick = { busy = true; scope.launch { onAcceptDates(acceptedDates); onAccept(accepted, acceptedCast, theirNotes) } },
                            enabled = !busy && (ticked > 0 || theirNotes),
                        ) { Text(stringResource(Res.string.changes_accept, ticked)) }
                    }
                }
            }
        },
    ) { padding ->
        val side = tech.dukedigital.linewise.ui.Adaptive.margin(tech.dukedigital.linewise.ui.Adaptive.READING, min = 0.dp)
        LazyColumn(contentPadding = PaddingValues(start = side, end = side, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp)) {
            item(key = "summary") {
                Text(
                    org.jetbrains.compose.resources.pluralStringResource(Res.plurals.changes_summary, total, total),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
            if (hasTheirNotes) item(key = "their-notes") {
                Row(
                    Modifier.fillMaxWidth().toggleable(value = theirNotes, role = Role.Switch) { theirNotes = !theirNotes }.padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(Res.string.changes_their_notes), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(Res.string.changes_their_notes_detail), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = theirNotes, onCheckedChange = null)
                }
                HorizontalDivider(Modifier.padding(horizontal = 24.dp))
            }
            if (pending.dateChanges.isNotEmpty()) {
                item(key = "dates-header") {
                    SectionLabel(
                        stringResource(Res.string.changes_dates),
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
                    )
                    if (pending.dateChanges.any { it.mine != null }) Text(
                        stringResource(Res.string.changes_dates_detail), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
                pending.dateChanges.forEach { d ->
                    item(key = "date-${d.kind}") {
                        val checked = d.kind in acceptedDates
                        val label = tech.dukedigital.linewise.ui.dates.showDateLabel(d.kind)
                        val theirs = tech.dukedigital.linewise.ui.formatDay(d.theirs)
                        Row(
                            Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox) { acceptedDates = if (checked) acceptedDates - d.kind else acceptedDates + d.kind }
                                .padding(start = 12.dp, end = 24.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                            Text(
                                d.mine?.let { stringResource(Res.string.changes_date_was, label, theirs, tech.dukedigital.linewise.ui.formatDay(it)) }
                                    ?: stringResource(Res.string.changes_date_new, label, theirs),
                                style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            // The cast first: renames and group changes, then what the new version brings with its lines.
            val (newChars, newGroups) = pending.newCast
            if (pending.castChanges.isNotEmpty() || newChars.isNotEmpty() || newGroups.isNotEmpty()) item(key = "cast-header") {
                SectionLabel(
                    stringResource(Res.string.changes_cast),
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            pending.castChanges.forEach { c ->
                item(key = "cast-${c.key}") {
                    CastChangeRow(c, c.key in acceptedCast) { on -> acceptedCast = if (on) acceptedCast + c.key else acceptedCast - c.key }
                }
            }
            if (newChars.isNotEmpty() || newGroups.isNotEmpty()) item(key = "cast-new") {
                Text(
                    stringResource(Res.string.changes_new_cast, (newChars + newGroups).joinToString(", ")),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
            val starts = sections.groupBy { it.start }
            val ends = sections.groupBy { it.end }
            var lastScene: String? = "\u0000"
            pending.changes.forEach { c ->
                if (c.scene != lastScene) {
                    lastScene = c.scene
                    item(key = "scene-${c.id.value}") {
                        SectionLabel(
                            c.scene ?: stringResource(Res.string.changes_opening),
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                }
                item(key = c.id.value) {
                    val flags = if (c.kind == ChangeKind.CUT) starts[c.id].orEmpty().map { it.name to true } + ends[c.id].orEmpty().map { it.name to false } else emptyList()
                    ChangeRow(c, pending, c.id in accepted, flags) { on -> accepted = if (on) accepted + c.id else accepted - c.id }
                }
            }
        }
    }
}

@Composable
private fun CastChangeRow(c: tech.dukedigital.linewise.edit.CastChange, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox) { onChecked(!checked) }.padding(start = 12.dp, end = 24.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f).padding(top = 8.dp)) {
            Text(
                stringResource(when {
                    !c.group -> Res.string.change_renamed
                    c.renamed && !c.membersChanged && !c.scenesChanged -> Res.string.change_group_renamed
                    else -> Res.string.change_group
                }),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(if (c.renamed) "${c.nameBefore} → ${c.nameAfter}" else c.nameAfter, style = MaterialTheme.typography.bodyLarge)
            if (c.membersChanged) {
                val removed = SpanStyle(textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.error)
                val added = SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer)
                // Members kept, then those leaving struck through and those joining marked.
                val names = buildAnnotatedString {
                    val all = c.membersAfter.filter { it in c.membersBefore } + c.membersBefore.filter { it !in c.membersAfter } + c.membersAfter.filter { it !in c.membersBefore }
                    all.forEachIndexed { i, n ->
                        if (i > 0) append(", ")
                        when (n) {
                            !in c.membersAfter -> withStyle(removed) { append(n) }
                            !in c.membersBefore -> withStyle(added) { append(n) }
                            else -> append(n)
                        }
                    }
                }
                Text(buildAnnotatedString { append(stringResource(Res.string.change_group_members)); append(" "); append(names) },
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (c.scenesChanged) Text(stringResource(Res.string.change_group_scenes), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChangeRow(c: ItemChange, pending: PendingVersion, checked: Boolean, sectionFlags: List<Pair<String, Boolean>>, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox) { onChecked(!checked) }.padding(start = 12.dp, end = 24.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f).padding(top = 8.dp)) {
            val kind = stringResource(when (c.kind) {
                ChangeKind.ADDED -> Res.string.change_added
                ChangeKind.CUT -> Res.string.change_cut
                ChangeKind.REWORDED -> Res.string.change_reworded
                ChangeKind.SPEAKER -> Res.string.change_speaker
                ChangeKind.CHANGED -> Res.string.change_changed
            })
            val item = c.after ?: c.before!!
            val who = speaker(item, pending)
            Text(
                if (who.isEmpty()) kind else "$kind · $who",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (c.kind == ChangeKind.SPEAKER && c.before != null) {
                Text(stringResource(Res.string.change_speaker_was, speaker(c.before!!, pending)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(text(c), style = MaterialTheme.typography.bodyLarge)
            // A cut that takes a section's first or last line: the section is fitted to the lines left.
            sectionFlags.forEach { (name, start) ->
                Text(
                    stringResource(if (start) Res.string.change_section_start else Res.string.change_section_end, name),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun text(c: ItemChange): AnnotatedString {
    val removed = SpanStyle(textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.error)
    val added = SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer)
    return when (c.kind) {
        ChangeKind.REWORDED -> buildAnnotatedString {
            VersionDiff.words(Editor.textOf(c.before!!), Editor.textOf(c.after!!)).forEachIndexed { i, w ->
                if (i > 0) append(" ")
                when (w.op) {
                    WordMark.Op.SAME -> append(w.text)
                    WordMark.Op.REMOVED -> withStyle(removed) { append(w.text) }
                    WordMark.Op.ADDED -> withStyle(added) { append(w.text) }
                }
            }
        }
        ChangeKind.CUT -> buildAnnotatedString { withStyle(removed) { append(Editor.textOf(c.before!!)) } }
        else -> AnnotatedString(Editor.textOf(c.after ?: c.before!!))
    }
}

private fun speaker(item: Item, pending: PendingVersion): String {
    fun name(id: tech.dukedigital.linewise.model.CharacterId) =
        (pending.proposed.characters + pending.current.characters).firstOrNull { it.character.id == id }?.character?.name
    return when (item) {
        is Item.Line -> item.speaker.members.mapNotNull(::name).joinToString(", ").ifEmpty { item.speaker.printed }
        else -> ""
    }
}
