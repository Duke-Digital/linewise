package tech.dukedigital.linewise.ui.library

import tech.dukedigital.linewise.ui.theme.SheetTitle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.Res
import tech.dukedigital.linewise.resources.rename_label
import tech.dukedigital.linewise.resources.rename_title

/**
 * Renames a script. No Save button: the new title is kept when the keyboard's Done is
 * pressed or the sheet is closed, and the caller offers Undo. [onDone] gets null when nothing changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RenameSheet(
    current: String,
    onDone: (String?) -> Unit,
    title: org.jetbrains.compose.resources.StringResource = Res.string.rename_title,
    label: org.jetbrains.compose.resources.StringResource = Res.string.rename_label,
    /** When set, dismissing the sheet cancels instead of saving (for something not yet made, such as a new section). */
    onCancel: (() -> Unit)? = null,
) {
    var value by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { if (onCancel != null) onCancel() else onDone(value.text) }, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            SheetTitle(stringResource(title))
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(stringResource(label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone(value.text) }),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).focusRequester(focus),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
