package tech.dukedigital.linewise.ui.dates

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.model.CalendarEvent
import tech.dukedigital.linewise.model.DeviceCalendar
import tech.dukedigital.linewise.model.ShowDate
import tech.dukedigital.linewise.model.ShowDateKind
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.formatDay
import tech.dukedigital.linewise.ui.theme.SheetTitle
import tech.dukedigital.linewise.ui.theme.sheetContentHeight

private const val DAY_MILLIS = 86_400_000L

/** The phone's calendar for "Add to calendar"; null hides it. */
val LocalCalendar = androidx.compose.runtime.staticCompositionLocalOf<DeviceCalendar?> { null }

@Composable
private fun calendarTitle(kind: ShowDateKind?, script: String): String = stringResource(
    when (kind) {
        ShowDateKind.OFF_BOOK -> Res.string.calendar_event_off_book
        ShowDateKind.OPENING -> Res.string.calendar_event_opening
        ShowDateKind.CLOSING -> Res.string.calendar_event_closing
        null -> Res.string.calendar_event_rehearsal
    },
    script,
)

@Composable
fun showDateLabel(kind: ShowDateKind): String = stringResource(
    when (kind) {
        ShowDateKind.OFF_BOOK -> Res.string.show_date_off_book
        ShowDateKind.OPENING -> Res.string.show_date_opening
        ShowDateKind.CLOSING -> Res.string.show_date_closing
    },
)

/** "Off book in 12 days", "Opens tomorrow", "Closes today": for a date still to come. */
@Composable
fun countdownText(date: ShowDate, today: Long): String {
    val days = (date.day - today).toInt()
    return when (date.kind) {
        ShowDateKind.OFF_BOOK -> when (days) {
            0 -> stringResource(Res.string.off_book_today)
            1 -> stringResource(Res.string.off_book_tomorrow)
            else -> pluralStringResource(Res.plurals.off_book_in, days, days)
        }
        ShowDateKind.OPENING -> when (days) {
            0 -> stringResource(Res.string.opening_today)
            1 -> stringResource(Res.string.opening_tomorrow)
            else -> pluralStringResource(Res.plurals.opening_in, days, days)
        }
        ShowDateKind.CLOSING -> when (days) {
            0 -> stringResource(Res.string.closing_today)
            1 -> stringResource(Res.string.closing_tomorrow)
            else -> pluralStringResource(Res.plurals.closing_in, days, days)
        }
    }
}

/**
 * A script's show dates: off book, opening night and closing. Tapping a row picks its day on
 * the calendar; the cross beside a set date removes it. Where the phone has a calendar app, a set date can be added to
 * it, and so can a rehearsal: the calendar's own screen opens with the event filled in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowDatesSheet(
    title: String,
    dates: List<ShowDate>,
    onSet: (ShowDateKind, Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    var picking by remember { mutableStateOf<ShowDateKind?>(null) }
    val device = LocalCalendar.current
    val calendar = remember(device) { device?.takeIf { it.available() } }
    var noCalendar by remember { mutableStateOf(false) }
    val eventTitles = (ShowDateKind.entries + null).associateWith { calendarTitle(it, title) }
    fun addToCalendar(kind: ShowDateKind?, day: Long?) {
        if (calendar?.add(CalendarEvent(eventTitles.getValue(kind), day)) == false) noCalendar = true
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SheetTitle(stringResource(Res.string.show_dates_title))
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(Res.string.show_dates_explain), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp),
            )
            ShowDateKind.entries.forEach { kind ->
                val date = dates.firstOrNull { it.kind == kind }
                val label = showDateLabel(kind)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).heightIn(min = 56.dp).clickable { picking = kind }.padding(vertical = 8.dp)) {
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            date?.let { formatDay(it.day) } ?: stringResource(Res.string.show_date_not_set),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (date != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (date != null && calendar != null) IconButton(onClick = { addToCalendar(kind, date.day) }) {
                        Icon(painterResource(Res.drawable.ic_calendar_add_on), stringResource(Res.string.calendar_add_date, label))
                    }
                    if (date != null) IconButton(onClick = { onSet(kind, null) }) {
                        Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.show_date_remove, label))
                    }
                }
            }
            if (calendar != null) {
                TextButton(onClick = { addToCalendar(null, null) }, modifier = Modifier.padding(top = 8.dp)) {
                    Icon(painterResource(Res.drawable.ic_calendar_add_on), null, Modifier.padding(end = 8.dp))
                    Text(stringResource(Res.string.calendar_add_rehearsal))
                }
            }
            if (noCalendar) Text(
                stringResource(Res.string.calendar_none), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
        }
    }
    picking?.let { kind ->
        val current = dates.firstOrNull { it.kind == kind }?.day
        // The picker works in UTC midnights, which map straight onto calendar days.
        val state = rememberDatePickerState(initialSelectedDateMillis = (current ?: tech.dukedigital.linewise.ui.today()) * DAY_MILLIS)
        // Material's date picker has fixed-size day cells: its text grows only to 130% (CappedFontScale).
        tech.dukedigital.linewise.ui.theme.CappedFontScale {
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onSet(kind, it.floorDiv(DAY_MILLIS)) }
                    picking = null
                }) { Text(stringResource(Res.string.action_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(Res.string.action_cancel)) } },
        ) {
            DatePicker(state, title = {
                Text(showDateLabel(kind), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp).semantics { heading() })
            })
        }
        }
    }
}

