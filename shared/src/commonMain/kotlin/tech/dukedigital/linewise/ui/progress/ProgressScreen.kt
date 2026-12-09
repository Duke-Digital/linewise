package tech.dukedigital.linewise.ui.progress

import tech.dukedigital.linewise.ui.theme.DialogTitle
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.knowledge.Attempt
import tech.dukedigital.linewise.knowledge.Knowledge
import tech.dukedigital.linewise.knowledge.LineOutcome
import tech.dukedigital.linewise.knowledge.Practice
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.rehearsal.RehearsalScope
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.reader.ReaderController
import tech.dukedigital.linewise.knowledge.ProgressModel
import tech.dukedigital.linewise.knowledge.ProgressPart

/**
 * The progress screen: how well the user knows the script, what to practise next,
 * a bar for each part, and their weak spots. Practice streaks and reminders are not here yet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgressScreen(
    controller: ReaderController,
    title: String,
    attempts: Flow<List<Attempt>>,
    now: () -> Long,
    onBack: () -> Unit,
    /** Rehearse a part; true runs only its weak spots. */
    onRehearse: (RehearsalScope, Boolean) -> Unit,
    onShowLine: (ItemId) -> Unit,
    onReset: () -> Unit,
    /** The last week of practice days; shown only when [showPracticeDays] is on. */
    practiceWeek: Flow<tech.dukedigital.linewise.knowledge.PracticeDays.Week> = kotlinx.coroutines.flow.emptyFlow(),
    showPracticeDays: Boolean = false,
    onShowPracticeDays: (Boolean) -> Unit = {},
    /** The script's show dates: counted down here, with the pace that reaches off book. */
    showDates: List<tech.dukedigital.linewise.model.ShowDate> = emptyList(),
    /** Today, in days since 1970-01-01. */
    today: Long = 0,
    onSetShowDate: (tech.dukedigital.linewise.model.ShowDateKind, Long?) -> Unit = { _, _ -> },
    /** Practice reminders for this script; null hides them where the platform cannot remind. */
    reminders: List<tech.dukedigital.linewise.model.Reminder>? = null,
    /** Saves a reminder; a new one comes with an empty ID and script, for the app to fill in. */
    onSaveReminder: (tech.dukedigital.linewise.model.Reminder) -> Unit = {},
    onDeleteReminder: (String) -> Unit = {},
    onEnableReminder: (String, Boolean) -> Unit = { _, _ -> },
    /** True when the phone blocks Linewise's notifications, so reminders cannot show. */
    notificationsBlocked: Boolean = false,
    onOpenNotificationSettings: (() -> Unit)? = null,
) {
    var editingReminder by remember { mutableStateOf<Pair<tech.dukedigital.linewise.model.Reminder, Boolean>?>(null) }
    var editingDates by remember { mutableStateOf(false) }
    val week by practiceWeek.collectAsState(null)
    LaunchedEffect(controller) { controller.open() }
    val state by controller.state.collectAsState()
    val sections by controller.sections.collectAsState()
    val tries by attempts.collectAsState(null)
    var confirmReset by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
                        Text(stringResource(Res.string.progress_title))
                        Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
            )
        },
    ) { padding ->
        val doc = state?.doc ?: return@Scaffold
        val all = tries ?: return@Scaffold
        val wholeLabel = stringResource(Res.string.rehearsal_scope_all)
        val model = remember(doc, sections, wholeLabel) { ProgressModel(doc, sections, wholeLabel) }
        val at = remember(all) { now() }
        val scores = remember(all) { Knowledge.scores(all) }
        val states = remember(all, at) { Practice.states(all, at) }
        val side = tech.dukedigital.linewise.ui.Adaptive.margin(tech.dukedigital.linewise.ui.Adaptive.READING)
        editingReminder?.let { (r, isNew) ->
            val parts = listOf(model.whole) + model.sections + model.headingParts.filter { it.indent < 2 }
            val offBook = showDates.firstOrNull { it.kind == tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK }?.day?.takeIf { it >= today }
            tech.dukedigital.linewise.ui.reminders.ReminderSheet(r, isNew, parts, offBook,
                onSave = { editingReminder = null; onSaveReminder(it) },
                onDelete = { editingReminder = null; onDeleteReminder(r.id) },
                onDismiss = { editingReminder = null },
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = side, end = side, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (model.lines.isEmpty()) {
                item { Text(stringResource(Res.string.progress_no_lines), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 16.dp)) }
                return@LazyColumn
            }
            val summary = Knowledge.summary(model.whole.lines, scores)
            item { Overview(summary) }
            item {
                ShowDatesPart(showDates, today, tech.dukedigital.linewise.model.ShowDates.linesLeft(model.whole.lines, scores)) { editingDates = true }
            }
            if (reminders != null) item {
                val offBook = showDates.firstOrNull { it.kind == tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK }?.day?.takeIf { it >= today }
                RemindersPart(reminders, today, model.whole.label, notificationsBlocked, onOpenNotificationSettings,
                    onEdit = { r -> editingReminder = r to false },
                    onEnable = onEnableReminder,
                    onAdd = {
                        editingReminder = tech.dukedigital.linewise.model.Reminder(
                            id = "", script = tech.dukedigital.linewise.model.ScriptId(""), days = tech.dukedigital.linewise.model.Reminders.EVERY_DAY,
                            minute = tech.dukedigital.linewise.model.Reminders.DEFAULT_MINUTE, untilDay = offBook,
                        ) to true
                    },
                )
            }
            if (showPracticeDays) week?.let { w -> item { PracticeWeek(w) } }
            item {
                val suggestion = Practice.suggest(model.practiceParts.map { it to it.lines }, states)
                PractiseNext(suggestion, Practice.nextDue(all, model.whole.lines, at)?.let { ((it - at + Practice.DAY - 1) / Practice.DAY).toInt() }, onRehearse)
            }
            item { Heading(stringResource(Res.string.progress_parts)) }
            item { KnowledgeRow(model.whole.label, 0, summary) { onRehearse(model.whole.scope, false) } }
            if (model.sections.isNotEmpty()) {
                item { Heading(stringResource(Res.string.sections_title)) }
                items(model.sections, key = { it.scope.toString() }) { p ->
                    KnowledgeRow(p.label, 0, Knowledge.summary(p.lines, scores)) { onRehearse(p.scope, false) }
                }
                if (model.headingParts.isNotEmpty()) item { Heading(stringResource(Res.string.outline_title)) }
            }
            items(model.headingParts.filter { it.lines.isNotEmpty() }, key = { it.scope.toString() }) { p ->
                KnowledgeRow(p.label, p.indent, Knowledge.summary(p.lines, scores)) { onRehearse(p.scope, false) }
            }
            val weak = model.lines.filter { Knowledge.weak(scores[it.item]) }
            if (weak.isNotEmpty()) {
                // What voice detection heard on each line's latest miss, so a misheard line can be told from a forgotten one.
                val lastMiss = all.filter { it.outcome != LineOutcome.FIRST_TRY }.groupBy { it.item }.mapValues { (_, a) -> a.maxBy { it.atMillis } }
                item { Heading(pluralStringResource(Res.plurals.practise_weak, weak.size, weak.size)) }
                items(weak, key = { "w" + it.item.value }) { c ->
                    Column(Modifier.fillMaxWidth().clickable { onShowLine(c.item) }.padding(vertical = 10.dp)) {
                        Text(c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        lastMiss[c.item]?.heard?.let { heard ->
                            Text(
                                if (heard.isBlank()) stringResource(Res.string.weak_heard_nothing)
                                else stringResource(Res.string.weak_heard, heard.lowercase().replaceFirstChar { it.uppercase() }),
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                // The whole row is the switch, so a screen reader names it by its text.
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp).toggleable(
                        value = showPracticeDays, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onShowPracticeDays,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(Res.string.practice_days), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(Res.string.practice_days_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(checked = showPracticeDays, onCheckedChange = null)
                }
            }
            if (all.isNotEmpty()) item {
                TextButton(onClick = { confirmReset = true }, modifier = Modifier.padding(top = 16.dp)) { Text(stringResource(Res.string.knowledge_reset)) }
            }
        }
    }
    if (editingDates) tech.dukedigital.linewise.ui.dates.ShowDatesSheet(title, showDates, onSetShowDate, onDismiss = { editingDates = false })
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { DialogTitle(stringResource(Res.string.knowledge_reset)) },
        text = { Text(stringResource(Res.string.knowledge_reset_body)) },
        confirmButton = { TextButton(onClick = { confirmReset = false; onReset() }) { Text(stringResource(Res.string.knowledge_reset_confirm)) } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

@Composable
private fun Overview(s: Knowledge.Summary) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.progress_known, "${(s.known * 100).toInt()}%"), style = MaterialTheme.typography.headlineMedium)
        LinearProgressIndicator(progress = { s.known.toFloat() }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
        Text(stringResource(Res.string.progress_counts, s.tried, org.jetbrains.compose.resources.pluralStringResource(Res.plurals.cast_lines, s.lines, s.lines), s.weak), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.tried == 0) Text(stringResource(Res.string.progress_how), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The script's reminders, each with its switch, and the way to add one. */
@Composable
private fun RemindersPart(
    reminders: List<tech.dukedigital.linewise.model.Reminder>,
    today: Long,
    wholeLabel: String,
    notificationsBlocked: Boolean,
    onOpenNotificationSettings: (() -> Unit)?,
    onEdit: (tech.dukedigital.linewise.model.Reminder) -> Unit,
    onEnable: (String, Boolean) -> Unit,
    onAdd: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        tech.dukedigital.linewise.ui.theme.SectionLabel(stringResource(Res.string.reminders_title), Modifier.padding(top = 8.dp, bottom = 4.dp))
        reminders.forEach { r ->
            val finished = tech.dukedigital.linewise.model.Reminders.finished(r, today)
            val time = tech.dukedigital.linewise.ui.formatTime(r.minute)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { onEdit(r) }.padding(vertical = 8.dp)) {
                    Text(time, style = MaterialTheme.typography.titleMedium)
                    val until = r.untilDay?.let { stringResource(Res.string.reminder_until, tech.dukedigital.linewise.ui.formatDay(it)) }
                    Text(
                        if (finished) stringResource(Res.string.reminder_finished) + " · " + (r.label ?: wholeLabel)
                        else listOfNotNull(tech.dukedigital.linewise.ui.reminders.daysText(r.days), until).joinToString(" ") + " · " + (r.label ?: wholeLabel),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val name = stringResource(Res.string.reminder_on, time)
                androidx.compose.material3.Switch(
                    checked = r.enabled && !finished, enabled = !finished, onCheckedChange = { onEnable(r.id, it) },
                    modifier = Modifier.semantics { contentDescription = name },
                )
            }
        }
        if (notificationsBlocked && reminders.any { it.enabled }) {
            Text(stringResource(Res.string.reminder_notifications_off), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp))
            onOpenNotificationSettings?.let { open -> TextButton(onClick = open) { Text(stringResource(Res.string.reminder_open_settings)) } }
        }
        TextButton(onClick = onAdd, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp)) {
            Icon(painterResource(Res.drawable.ic_add), null, modifier = Modifier.padding(end = 8.dp))
            Text(stringResource(Res.string.reminder_add))
        }
    }
}

/** The show dates still to come, the pace that learns every line by off book, and the way to set them. */
@Composable
private fun ShowDatesPart(dates: List<tech.dukedigital.linewise.model.ShowDate>, today: Long, linesLeft: Int, onEdit: () -> Unit) {
    val coming = dates.filter { it.day >= today }.sortedBy { it.day }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        coming.forEach { d ->
            Text(
                tech.dukedigital.linewise.ui.dates.countdownText(d, today) + " · " + tech.dukedigital.linewise.ui.formatDay(d.day),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        tech.dukedigital.linewise.model.ShowDates.pace(dates, today, linesLeft)?.let { perDay ->
            val offBookToday = dates.any { it.kind == tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK && it.day == today }
            Text(
                if (offBookToday) pluralStringResource(Res.plurals.progress_pace_today, linesLeft, linesLeft)
                else pluralStringResource(Res.plurals.progress_pace, perDay, perDay),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp)) {
            Icon(painterResource(Res.drawable.ic_event), null, modifier = Modifier.padding(end = 8.dp))
            Text(stringResource(if (dates.isEmpty()) Res.string.progress_add_dates else Res.string.progress_change_dates))
        }
    }
}

/** The soft streak: seven dots, oldest first, filled where the day counted. */
@Composable
private fun PracticeWeek(w: tech.dukedigital.linewise.knowledge.PracticeDays.Week) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.practice_days_week, w.practised), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (on in w.days) androidx.compose.foundation.layout.Box(
                Modifier.size(16.dp).then(
                    if (on) Modifier.background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape)
                    else Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline, androidx.compose.foundation.shape.CircleShape)
                ),
            )
        }
        Text(
            if (w.days.last()) stringResource(Res.string.practice_days_today_done) else stringResource(Res.string.practice_days_today, w.today),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PractiseNext(s: Practice.Suggestion<ProgressPart>?, nextDueDays: Int?, onRehearse: (RehearsalScope, Boolean) -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth().padding(vertical = 8.dp), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(Res.string.practise_next), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
            if (s == null) {
                Text(
                    if (nextDueDays != null) pluralStringResource(Res.plurals.practise_next_due, nextDueDays, nextDueDays) else stringResource(Res.string.practise_caught_up),
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                return@Column
            }
            Text(s.part.label, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
            val why = when (s.reason) {
                Practice.Reason.WEAK -> Res.plurals.practise_weak
                Practice.Reason.DUE -> Res.plurals.practise_due
                Practice.Reason.NEW -> Res.plurals.practise_new
            }
            Text(pluralStringResource(why, s.count, s.count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            val weakRun = s.reason == Practice.Reason.WEAK
            Button(onClick = { onRehearse(s.part.scope, weakRun) }, modifier = Modifier.padding(top = 8.dp)) {
                Text(stringResource(if (weakRun) Res.string.practise_run_weak else Res.string.practise_rehearse))
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
)

/** A part of the script with its "how well do I know it" bar. */
@Composable
fun KnowledgeRow(text: String, indent: Int, known: Knowledge.Summary, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = (indent * 16).dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        // Only where the user has lines: the bar fills as lines are known; untried lines count as not known.
        if (known.lines > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(progress = { known.known.toFloat() }, modifier = Modifier.weight(1f), drawStopIndicator = {})
            Text(
                if (known.tried == 0) stringResource(Res.string.knowledge_untried, org.jetbrains.compose.resources.pluralStringResource(Res.plurals.cast_lines, known.lines, known.lines))
                else stringResource(Res.string.knowledge_summary, "${(known.known * 100).toInt()}%", known.weak),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
