package tech.dukedigital.linewise.ui.share

import tech.dukedigital.linewise.ui.theme.SheetTitle
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.share.PackagePart
import tech.dukedigital.linewise.resources.*

/** The three choices of what travels. */
enum class ShareChoice(val parts: Set<PackagePart>, val label: StringResource, val detail: StringResource) {
    SCRIPT(emptySet(), Res.string.share_script_only, Res.string.share_script_only_detail),
    VOICES(setOf(PackagePart.VOICES), Res.string.share_with_voices, Res.string.share_with_voices_detail),
    NOTES(setOf(PackagePart.VOICES, PackagePart.NOTES), Res.string.share_with_notes, Res.string.share_with_notes_detail),
}

/**
 * "Share with the cast": what travels, an optional name for the receiver to see, then the share
 * sheet or a file. [onSend] does the work and returns an error to show, or null when done.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    title: String,
    initialChoice: ShareChoice,
    initialFrom: String,
    canSave: Boolean,
    onSend: suspend (choice: ShareChoice, from: String, toFile: Boolean) -> String?,
    onDismiss: () -> Unit,
) {
    var choice by remember { mutableStateOf(initialChoice) }
    var from by remember { mutableStateOf(initialFrom) }
    LaunchedEffect(initialFrom) { if (from.isEmpty()) from = initialFrom }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun send(toFile: Boolean) {
        busy = true; error = null
        scope.launch {
            val e = onSend(choice, from, toFile)
            busy = false
            if (e == null) onDismiss() else error = e
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetTitle(stringResource(Res.string.share_title))
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            // One line on who packages are for, and that the PDF stays behind.
            Text(stringResource(Res.string.share_for_production), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.selectableGroup()) {
                ShareChoice.entries.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = choice == c, role = Role.RadioButton) { choice = c }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(selected = choice == c, onClick = null, modifier = Modifier.padding(top = 2.dp, end = 12.dp))
                        Column {
                            Text(stringResource(c.label), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(c.detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            OutlinedTextField(
                value = from, onValueChange = { from = it.take(60) },
                label = { Text(stringResource(Res.string.share_from_label)) },
                supportingText = { Text(stringResource(Res.string.share_from_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                if (canSave) OutlinedButton(onClick = { send(toFile = true) }, enabled = !busy) { Text(stringResource(Res.string.share_save_file)) }
                Button(onClick = { send(toFile = false) }, enabled = !busy) {
                    Icon(painterResource(Res.drawable.ic_share), null, modifier = Modifier.padding(end = 8.dp))
                    Text(stringResource(Res.string.share_send))
                }
            }
        }
    }
}
