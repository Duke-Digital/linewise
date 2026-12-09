package tech.dukedigital.linewise.ui.reminders

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.knowledge.ProgressPart
import tech.dukedigital.linewise.model.Reminder
import tech.dukedigital.linewise.model.Reminders
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.firstDayOfWeek
import tech.dukedigital.linewise.ui.formatDay
import tech.dukedigital.linewise.ui.formatTime
import tech.dukedigital.linewise.ui.theme.CappedFontScale
import tech.dukedigital.linewise.ui.theme.DialogTitle
import tech.dukedigital.linewise.ui.theme.SectionLabel
import tech.dukedigital.linewise.ui.theme.SheetTitle
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import tech.dukedigital.linewise.ui.weekdayLong
import tech.dukedigital.linewise.ui.weekdayShort

/** The week's days in the order the user's calendar shows them, Monday being 0. */
fun weekOrder(first: Int = firstDayOfWeek()): List<Int> = (0..6).map { (first + it) % 7 }

/** "Mon, Wed, Fri" or "Every day". */
@Composable
fun daysText(days: Int): String =
    if (days and Reminders.EVERY_DAY == Reminders.EVERY_DAY) stringResource(Res.string.reminder_every_day)
    else weekOrder().filter { days and (1 shl it) != 0 }.joinToString(", ") { weekdayShort(it) }

/**
 * Making or changing a practice reminder: which days, what time, and what to rehearse. With an
 * off-book date still to come, it can instead run every day until then.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ReminderSheet(
    reminder: Reminder,
    isNew: Boolean,
    /** What can be rehearsed: the whole script first, then sections, acts and scenes. */
    parts: List<ProgressPart>,
    /** The off-book date, if one is set and still to come. */
    offBook: Long?,
    onSave: (Reminder) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var days by remember(reminder) { mutableStateOf(reminder.days) }
    var minute by remember(reminder) { mutableStateOf(reminder.minute) }
    var part by remember(reminder) { mutableStateOf(parts.firstOrNull { it.scope == reminder.scope } ?: parts.first()) }
    var untilOffBook by remember(reminder) { mutableStateOf(offBook != null && reminder.untilDay == offBook) }
    var pickingTime by remember { mutableStateOf(false) }
    val chosenDays = if (untilOffBook) Reminders.EVERY_DAY else days
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SheetTitle(stringResource(if (isNew) Res.string.reminder_new_title else Res.string.reminder_edit_title))

            SectionLabel(stringResource(Res.string.reminder_time), Modifier.padding(top = 8.dp))
            val time = formatTime(minute)
            val changeTime = stringResource(Res.string.reminder_change_time, time)
            TextButton(onClick = { pickingTime = true }, modifier = Modifier.semantics { contentDescription = changeTime }) {
                Text(time, style = MaterialTheme.typography.displaySmall, modifier = Modifier.clearAndSetSemantics {})
            }

            if (offBook != null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = untilOffBook, role = Role.Switch) { untilOffBook = !untilOffBook },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(Res.string.reminder_until_off_book), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(Res.string.reminder_until_off_book_detail, formatDay(offBook)), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = untilOffBook, onCheckedChange = null)
                }
            }

            SectionLabel(stringResource(Res.string.reminder_days), Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                weekOrder().forEach { d ->
                    val on = chosenDays and (1 shl d) != 0
                    val name = weekdayLong(d)
                    FilterChip(
                        selected = on, enabled = !untilOffBook,
                        onClick = { days = days xor (1 shl d) },
                        label = { Text(weekdayShort(d)) },
                        modifier = Modifier.semantics { contentDescription = name },
                    )
                }
            }
            if (chosenDays == 0) Text(stringResource(Res.string.reminder_no_days), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error)

            SectionLabel(stringResource(Res.string.reminder_what), Modifier.padding(top = 8.dp))
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = part.label, onValueChange = {}, readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    parts.forEach { p ->
                        DropdownMenuItem(
                            text = { Text(p.label, modifier = Modifier.padding(start = (16 * p.indent).dp)) },
                            onClick = { expanded = false; part = p },
                        )
                    }
                }
            }

            Text(stringResource(Res.string.reminder_skip_note), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            // With large text the buttons wrap onto lines of their own rather than squeezing Save.
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isNew) TextButton(onClick = onDelete) { Text(stringResource(Res.string.reminder_delete)) }
                Button(
                    enabled = chosenDays != 0,
                    onClick = {
                        onSave(reminder.copy(
                            days = chosenDays, minute = minute, scope = part.scope,
                            label = part.label.takeIf { part.scope != tech.dukedigital.linewise.rehearsal.RehearsalScope.WholeScript },
                            untilDay = if (untilOffBook) offBook else null, enabled = true,
                        ))
                    },
                ) { Text(stringResource(Res.string.reminder_save)) }
            }
        }
    }
    if (pickingTime) CappedFontScale {
        val state = rememberTimePickerState(minute / 60, minute % 60, is24Hour = tech.dukedigital.linewise.ui.is24HourClock())
        AlertDialog(
            onDismissRequest = { pickingTime = false },
            title = { DialogTitle(stringResource(Res.string.reminder_time)) },
            text = { TimePicker(state) },
            confirmButton = { TextButton(onClick = { minute = state.hour * 60 + state.minute; pickingTime = false }) { Text(stringResource(Res.string.action_ok)) } },
            dismissButton = { TextButton(onClick = { pickingTime = false }) { Text(stringResource(Res.string.action_cancel)) } },
        )
    }
}
