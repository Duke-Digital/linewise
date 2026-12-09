package tech.dukedigital.linewise.ui.voices

import tech.dukedigital.linewise.ui.theme.DialogTitle
import tech.dukedigital.linewise.ui.theme.SheetTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.voices.Pronunciation
import tech.dukedigital.linewise.voices.Respell

/** The word being added or changed in the dialog; [was] is the word as saved, null for a new entry. */
private data class Editing(val word: String, val respelling: String, val was: String?)

/**
 * A script's pronunciation list: words the voices should say differently, each spelled
 * the way it sounds ("Jekyll" as "Jeck-ul"), with a play button. [suggestions] are the script's names and other words
 * worth checking, to add in one tap. Changing an entry remakes only the lines that use the word.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PronunciationScreen(
    title: String,
    entries: List<Pronunciation>,
    suggestions: List<String>,
    onSave: (Pronunciation, replacing: String?) -> Unit,
    onRemove: (String) -> Unit,
    /** Says the text exactly as written: in a natural voice while they are on, else the phone's own. */
    onHear: (String) -> Unit,
    onBack: () -> Unit,
) {
    var editing by remember { mutableStateOf<Editing?>(null) }
    var guide by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
                        Text(stringResource(Res.string.pron_title))
                        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
                actions = { tech.dukedigital.linewise.ui.help.HelpButton("voices", "pronunciation") },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { editing = Editing("", "", null) }) { Text(stringResource(Res.string.pron_add)) }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 96.dp),
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            ) {
                item(key = "about") {
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(Res.string.pron_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { guide = true }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(Res.string.pron_guide_open)) }
                    }
                }
                if (entries.isEmpty()) item(key = "empty") {
                    Text(stringResource(Res.string.pron_empty), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
                }
                items(entries, key = { "e-" + it.word.lowercase() }) { e ->
                    Row(
                        Modifier.fillMaxWidth().clickable { editing = Editing(e.word, e.respelling, e.word) }.padding(start = 24.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(e.word, style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(Res.string.pron_said_as, e.respelling), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onHear(Respell.apply(e.word, listOf(e))) }) {
                            Icon(painterResource(Res.drawable.ic_play_arrow), stringResource(Res.string.pron_hear, e.word))
                        }
                    }
                }
                if (suggestions.isNotEmpty()) item(key = "suggest") {
                    Column(Modifier.padding(horizontal = 24.dp).padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(Res.string.pron_suggest_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(stringResource(Res.string.pron_suggest_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            suggestions.forEach { w -> AssistChip(onClick = { editing = Editing(w, "", null) }, label = { Text(w) }) }
                        }
                    }
                }
            }
        }
    }

    editing?.let { e ->
        PronunciationDialog(e.word, e.respelling, e.was, onHear,
            onSave = { p -> editing = null; onSave(p, e.was) },
            onRemove = { w -> editing = null; onRemove(w) },
            onDismiss = { editing = null })
    }
    if (guide) RespellGuide(onDismiss = { guide = false })
}

/**
 * Adding or changing one respelling, with the guide one tap away. [was] is the word of the entry being changed (null
 * for a new one); [onSave] gets the entry, [onRemove] the word to take off the list.
 */
@Composable
fun PronunciationDialog(
    word: String,
    respelling: String,
    was: String?,
    onHear: (String) -> Unit,
    onSave: (Pronunciation) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var w by remember(word, was) { mutableStateOf(word) }
    var say by remember(word, was) { mutableStateOf(respelling) }
    var guide by remember { mutableStateOf(false) }
    val ok = Respell.normaliseWord(w).isNotEmpty() && Respell.normalise(say).isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(stringResource(if (was == null) Res.string.pron_add_title else Res.string.pron_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(w, { w = it }, label = { Text(stringResource(Res.string.pron_word)) }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(say, { say = it }, label = { Text(stringResource(Res.string.pron_respelling)) }, singleLine = true,
                    supportingText = { Text(stringResource(Res.string.pron_respelling_hint)) }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { guide = true }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(Res.string.pron_guide_open)) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onHear(w) }, enabled = w.isNotBlank()) { Text(stringResource(Res.string.pron_hear_now)) }
                    OutlinedButton(onClick = { onHear(Respell.apply(w, listOf(Pronunciation(w, say)))) }, enabled = ok) {
                        Text(stringResource(Res.string.pron_hear_new))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(Pronunciation(w, say)) }, enabled = ok) { Text(stringResource(Res.string.section_save)) }
        },
        dismissButton = {
            Row {
                if (was != null) TextButton(onClick = { onRemove(was) }) { Text(stringResource(Res.string.pron_remove)) }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) }
            }
        },
    )
    if (guide) RespellGuide(onDismiss = { guide = false })
}

/** What the reader needs to respell a word from a line: the script's list and its actions. */
class PronunciationAccess(
    val entries: List<Pronunciation>,
    val onSave: (Pronunciation, replacing: String?) -> Unit,
    val onRemove: (String) -> Unit,
    val onHear: (String) -> Unit,
)

/**
 * The words of one line as chips, from the reader's selection ("More", "Pronunciation…"): tapping one opens the
 * respelling dialog for it. Words already on the list show their respelling.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LineWordsSheet(text: String, access: PronunciationAccess, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<Editing?>(null) }
    val words = remember(text) { Respell.wordsOf(text) }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // A long speech has many words: the sheet scrolls.
        Column(
            Modifier.sheetContentHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SheetTitle(stringResource(Res.string.pron_line_title))
            Text(stringResource(Res.string.pron_line_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                words.forEach { w ->
                    val known = access.entries.firstOrNull { Respell.normaliseWord(it.word).equals(w, ignoreCase = true) }
                    androidx.compose.material3.FilterChip(
                        selected = known != null,
                        onClick = { editing = known?.let { Editing(it.word, it.respelling, it.word) } ?: Editing(w, "", null) },
                        label = { Text(if (known != null) "$w → ${known.respelling}" else w) },
                    )
                }
            }
        }
    }
    editing?.let { e ->
        PronunciationDialog(e.word, e.respelling, e.was, access.onHear,
            onSave = { p -> editing = null; access.onSave(p, e.was) },
            onRemove = { w -> editing = null; access.onRemove(w) },
            onDismiss = { editing = null })
    }
}

/**
 * How to write a respelling that the natural voices read as meant. In the app rather than a web page: dictionary and
 * encyclopaedia keys mark stress with capitals and use symbols such as ə, which these voices misread. Every example was
 * made with Supertonic on the S24 Ultra and heard back as intended by the speech model (2026-12-02); "shawn" (heard
 * as "Chan") and "neev" (heard as "leave") were dropped.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RespellGuide(onDismiss: () -> Unit) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        RespellGuideContent()
    }
}

/** The guide's text, on its own so it can be drawn outside a sheet (screenshot tests). */
@Composable
fun RespellGuideContent() {
        Column(
            Modifier.sheetContentHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SheetTitle(stringResource(Res.string.pron_guide_title))
            Text(stringResource(Res.string.pron_guide_intro), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(Res.string.pron_guide_tips_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
            listOf(Res.string.pron_guide_tip_hyphens, Res.string.pron_guide_tip_caps, Res.string.pron_guide_tip_symbols, Res.string.pron_guide_tip_rhyme)
                .forEach { Bullet(stringResource(it)) }
            Text(stringResource(Res.string.pron_guide_sounds_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
            listOf(
                Res.string.pron_guide_sound_ee, Res.string.pron_guide_sound_ay, Res.string.pron_guide_sound_eye, Res.string.pron_guide_sound_oh,
                Res.string.pron_guide_sound_oo, Res.string.pron_guide_sound_aw, Res.string.pron_guide_sound_uh, Res.string.pron_guide_sound_ow,
                Res.string.pron_guide_sound_k, Res.string.pron_guide_sound_sh,
            ).forEach { Bullet(stringResource(it)) }
        }
}

@Composable
private fun Bullet(text: String) {
    Row {
        Text("•", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
