package tech.dukedigital.linewise.ui.cast

import androidx.compose.foundation.selection.toggleable
import tech.dukedigital.linewise.ui.theme.SectionLabel
import tech.dukedigital.linewise.ui.theme.SheetTitle
import androidx.compose.ui.semantics.heading
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.rehearsal.VoiceCatalog
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.reader.EditMessages
import tech.dukedigital.linewise.ui.reader.MergeSheet
import tech.dukedigital.linewise.ui.reader.ReaderController
import tech.dukedigital.linewise.ui.theme.CharacterColors
import tech.dukedigital.linewise.ui.theme.ColourName
import tech.dukedigital.linewise.ui.theme.LabelledSwatch
import tech.dukedigital.linewise.ui.theme.colourName
import tech.dukedigital.linewise.ui.theme.rememberLooks
import kotlin.math.roundToInt

/**
 * Cast and voices: every character with their colour, line count and highlighting, and a
 * sheet per character for name, roles, colour and voice. Every change is an undoable edit of the script.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastScreen(
    controller: ReaderController,
    title: String,
    dark: Boolean,
    voices: VoiceCatalog?,
    onBack: () -> Unit,
    onShowLines: (CharacterId) -> Unit,
    /** Opens the script's pronunciation list; null where there are no natural voices. */
    onPronunciation: (() -> Unit)? = null,
) {
    LaunchedEffect(controller) { controller.open() }
    val state by controller.state.collectAsState()
    val doc = state?.doc
    val snackbar = remember { SnackbarHostState() }
    EditMessages(controller, snackbar)
    val looks = rememberLooks(doc, dark)
    val counts = remember(doc) { doc?.let(::lineCounts).orEmpty() }
    var open by remember { mutableStateOf<CharacterId?>(null) }
    var openGroup by remember { mutableStateOf<tech.dukedigital.linewise.model.GroupId?>(null) }
    var editingGroup by remember { mutableStateOf(false) }
    var creatingGroup by remember { mutableStateOf(false) }
    var editingScene by remember { mutableStateOf<tech.dukedigital.linewise.model.ItemId?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
                        Text(stringResource(Res.string.cast_screen_title))
                        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) }
                },
                actions = {
                    tech.dukedigital.linewise.ui.help.HelpButton("editing", "characters-and-groups")
                    IconButton(onClick = controller::undo, enabled = state?.undo != null) { Icon(painterResource(Res.drawable.ic_undo), stringResource(Res.string.action_undo_edit)) }
                    IconButton(onClick = controller::redo, enabled = state?.redo != null) { Icon(painterResource(Res.drawable.ic_redo), stringResource(Res.string.action_redo_edit)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (doc == null) return@Scaffold
        // A comfortable width on tablets; phones use the full width.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            ) {
                if (onPronunciation != null) item(key = "pronunciation") {
                    // A chevron, like Voices in settings, so it reads as a way to another screen.
                    androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onPronunciation)
                            .padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(Res.string.cast_pronunciation), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(Res.string.cast_pronunciation_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(painterResource(Res.drawable.ic_chevron_right), null)
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
                }
                item(key = "hint") {
                    Text(
                        stringResource(Res.string.cast_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                    Text(
                        stringResource(Res.string.cast_highlight_column),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
                items(doc.characters.map { it.character }, key = { it.id.value }) { c ->
                    CastRow(
                        c = c,
                        color = looks[c.id]?.text ?: MaterialTheme.colorScheme.primary,
                        lines = counts[c.id] ?: 0,
                        onOpen = { open = c.id },
                        onHighlight = { controller.setHighlight(c.id, it) },
                    )
                }
                // Groups: cues such as THREE BIRDS that stand for several characters.
                if (doc.groups.isNotEmpty() || doc.characters.size >= 2) item(key = "groups-title") {
                    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.cast_groups), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f).semantics { heading() })
                        if (doc.characters.size >= 2) TextButton(onClick = { creatingGroup = true }) { Text(stringResource(Res.string.cast_group_new)) }
                    }
                }
                items(doc.groups.map { it.group }, key = { "group-" + it.id.value }) { g ->
                    val lineCount = doc.items.count { p -> ((p.item as? tech.dukedigital.linewise.model.Item.Line)?.speaker?.resolution as? tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup)?.group == g.id }
                    Column(Modifier.fillMaxWidth().clickable { openGroup = g.id }.padding(horizontal = 24.dp, vertical = 12.dp)) {
                        Text(g.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(Res.string.cast_group_summary, g.members.mapNotNull { doc.character(it)?.name }.joinToString(", "), pluralStringResource(Res.plurals.cast_lines, lineCount, lineCount)),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    val g = openGroup?.let { doc?.group(it) }
    if (doc != null && g != null) {
        val scene = editingScene
        if (editingGroup) MembersSheet(
            doc = doc, exclude = null, initial = g.members,
            title = stringResource(Res.string.cast_group_members_title, g.name), hint = null,
            confirm = stringResource(Res.string.section_save),
            onDone = { m, _ -> editingGroup = false; openGroup = null; controller.setGroupMembers(g.id, m) },
            onDismiss = { editingGroup = false },
        ) else if (scene != null) MembersSheet(
            doc = doc, exclude = null, initial = g.membersIn(scene),
            title = stringResource(Res.string.cast_group_scene_title, g.name, (doc.item(scene) as? Item.Heading)?.title.orEmpty()),
            hint = stringResource(Res.string.cast_group_scene_hint),
            confirm = stringResource(Res.string.section_save),
            onDone = { m, _ -> editingScene = null; controller.setSceneMembers(g.id, scene, m) },
            onDismiss = { editingScene = null },
            reset = if (scene in g.sceneMembership) stringResource(Res.string.cast_group_scene_reset) else null,
            onReset = { editingScene = null; controller.setSceneMembers(g.id, scene, null) },
        ) else GroupSheet(
            doc, g, voices, controller,
            onScene = { editingScene = it },
            onEdit = { editingGroup = true },
            onUngroup = { openGroup = null; controller.groupToCharacter(g.id) },
            onDismiss = { openGroup = null },
        )
    }
    if (doc != null && creatingGroup) MembersSheet(
        doc = doc, exclude = null, initial = emptySet(),
        title = stringResource(Res.string.cast_group_new_title), hint = stringResource(Res.string.cast_group_new_hint),
        confirm = stringResource(Res.string.cast_group_create),
        askName = true,
        onDone = { m, name -> creatingGroup = false; controller.createGroup(name, m) },
        onDismiss = { creatingGroup = false },
    )
    val c = open?.let { doc?.character(it) }
    if (doc != null && c != null) CharacterSheet(
        doc = doc,
        c = c,
        index = doc.characters.indexOfFirst { it.character.id == c.id },
        dark = dark,
        voices = voices,
        controller = controller,
        onShowLines = { open = null; onShowLines(c.id) },
        onDismiss = { open = null },
    )
}

@Composable
private fun CastRow(c: Character, color: Color, lines: Int, onOpen: () -> Unit, onHighlight: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).background(color, CircleShape))
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(c.name, style = MaterialTheme.typography.bodyLarge)
            val sub = listOfNotNull(
                pluralStringResource(Res.plurals.cast_lines, lines, lines),
                if (c.isMine) stringResource(Res.string.cast_you) else null,
                if (c.status == CharacterStatus.PROVISIONAL) stringResource(Res.string.cast_unsure) else null,
            ).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val label = stringResource(Res.string.cast_highlight_switch, c.name)
        Switch(checked = c.highlighted, onCheckedChange = onHighlight, modifier = Modifier.semantics { contentDescription = label })
    }
}

/** Everything about one character. Changes apply as they are made, each with Undo. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CharacterSheet(
    doc: ScriptDocument,
    c: Character,
    index: Int,
    dark: Boolean,
    voices: VoiceCatalog?,
    controller: ReaderController,
    onShowLines: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var name by remember(c.id) { mutableStateOf(c.name) }
    var merging by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    fun saveName() { if (name.isNotBlank() && name.trim() != c.name) controller.renameCharacter(c.id, name) }
    DisposableEffect(voices) { onDispose { voices?.stopSample() } }

    ModalBottomSheet(onDismissRequest = { saveName(); onDismiss() }, sheetState = state) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text(stringResource(Res.string.cast_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { saveName() }),
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(stringResource(Res.string.cast_i_play), stringResource(Res.string.cast_i_play_hint), c.isMine) { controller.setMine(c.id, it) }
            SwitchRow(stringResource(Res.string.cast_highlight), stringResource(Res.string.cast_highlight_hint), c.highlighted) { controller.setHighlight(c.id, it) }

            HorizontalDivider()
            Text(stringResource(Res.string.cast_colour), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
            ColourPicker(c, index, dark) { controller.setColor(c.id, it) }

            HorizontalDivider()
            Text(stringResource(Res.string.cast_voice), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
            fun hear(who: Character, phone: Boolean) {
                val cast = doc.characters.map { if (it.character.id == who.id) who else it.character }
                scope.launch {
                    voices?.stopSample()
                    val text = firstLine(doc, c.id) ?: getString(Res.string.cast_sample_text, c.name)
                    if (phone) voices?.samplePhone(text, who, cast, doc.items.map { it.item }) else voices?.sample(text, who, cast, doc.items.map { it.item })
                }
            }
            VoicePicker(doc, c, voices, controller, onSample = { hear(it, false) }, onSamplePhone = { hear(it, true) })

            HorizontalDivider()
            TextButton(onClick = onShowLines) { Text(stringResource(Res.string.cast_show_lines)) }
            if (doc.characters.size > 1) TextButton(onClick = { merging = true }) { Text(stringResource(Res.string.cast_merge)) }
            // A cue that means several characters (THREE BIRDS): its lines go to them, and it becomes a group.
            if (doc.characters.size > 2) TextButton(onClick = { changing = true }) { Text(stringResource(Res.string.cast_change_to)) }
        }
    }
    if (changing) MembersSheet(
        doc = doc, exclude = c.id, initial = emptySet(),
        title = stringResource(Res.string.cast_change_to_title, c.name),
        hint = stringResource(Res.string.cast_change_to_hint, c.name),
        confirm = stringResource(Res.string.cast_change_to_confirm),
        onDone = { members, _ -> changing = false; onDismiss(); controller.characterToGroup(c.id, members) },
        onDismiss = { changing = false },
    )
    if (merging) MergeSheet(
        doc, c.id,
        onPick = { into -> merging = false; onDismiss(); controller.mergeCharacters(c.id, into) },
        onDismiss = { merging = false },
    )
}

@Composable
private fun SwitchRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * The palette swatches, "Default" (the colour from the character's place in the cast) and a custom hue.
 * Whatever is picked, the lightness is set by the theme, so the colour stays readable (CharacterColors).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColourPicker(c: Character, index: Int, dark: Boolean, onPick: (Long?) -> Unit) {
    val swatches = CharacterColors.swatches
    val custom = c.color != null && c.color !in swatches
    var showCustom by remember(c.id) { mutableStateOf(custom) }
    // Without a chosen colour a character uses the swatch for their place in the cast, except the user's own
    // role, which uses the theme accent (no swatch).
    val ownDefault = c.color == null && c.isMine
    val shownSeed = c.color ?: if (ownDefault) null else swatches[index.mod(swatches.size)]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        swatches.forEachIndexed { i, seed ->
            val color = CharacterColors.text(seed, i, dark)
            // Long-press shows the name and code; screen readers say the name. Nobody has to tell colours apart by sight.
            val label = stringResource(Res.string.cast_colour_swatch, colourName(CharacterColors.nameOf(seed, i)), CharacterColors.hex(color))
            LabelledSwatch(color, selected = shownSeed == seed, label = label) { onPick(seed) }
        }
    }
    // The current colour, always written out.
    val current = if (ownDefault) MaterialTheme.colorScheme.primary else CharacterColors.text(c.color, index, dark)
    val currentName = if (ownDefault) stringResource(Res.string.cast_colour_accent) else colourName(CharacterColors.nameOf(c.color, index))
    Text(
        stringResource(Res.string.cast_colour_selected, currentName, CharacterColors.hex(current)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = c.color == null, onClick = { onPick(null) }, label = { Text(stringResource(Res.string.cast_colour_default)) })
        FilterChip(selected = custom || showCustom, onClick = { showCustom = true }, label = { Text(stringResource(Res.string.cast_colour_custom)) })
    }
    if (showCustom) {
        // Follows the character's colour, so picking a swatch moves the slider to it.
        var hue by remember(c.id, current) { mutableFloatStateOf(CharacterColors.hueOf(CharacterColors.seedOf(current))) }
        val preview = CharacterColors.text(CharacterColors.seedForHue(hue), index, dark)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).background(preview, CircleShape))
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                // The track shows every hue, so it reads as a colour slider without a separate wheel.
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp).size(height = 6.dp, width = 0.dp)
                        .background(Brush.horizontalGradient((0..12).map { CharacterColors.text(CharacterColors.seedForHue(it * 30f), 0, dark) }), CircleShape),
                )
                val value = customValue(preview)
                Slider(
                    value = hue, onValueChange = { hue = it }, valueRange = 0f..360f,
                    onValueChangeFinished = { onPick(CharacterColors.seedForHue(hue)) },
                    modifier = Modifier.semantics { contentDescription = value },
                )
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** "Teal · #00897B · RGB 0, 137, 123" for the colour as drawn in this theme. */
@Composable
private fun customValue(color: Color): String {
    val argb = CharacterColors.seedOf(color)
    return stringResource(
        Res.string.cast_colour_custom_value,
        colourName(CharacterColors.nameOfHue(argb)), CharacterColors.hex(color),
        ((argb shr 16) and 0xFF).toInt(), ((argb shr 8) and 0xFF).toInt(), (argb and 0xFF).toInt(),
    )
}

/**
 * Voice choice with a sample, and speed and pitch nudges. Sliders save when released, so one drag is one Undo. Each
 * voice in the list can be heard before choosing it; [onSample] gets the character as they would sound with it. While
 * natural voices are on, the character also has a phone voice (used when they are off, or for a line not ready in
 * time) and a gender for automatic natural voices.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun VoicePicker(doc: ScriptDocument, c: Character, voices: VoiceCatalog?, controller: ReaderController, onSample: (Character) -> Unit, onSamplePhone: (Character) -> Unit) {
    val options by produceState(emptyList(), voices) { value = voices?.voices().orEmpty() }
    if (voices == null || options.isEmpty()) {
        Text(stringResource(Res.string.cast_voice_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val natural = voices.natural
    val autoVoice = remember(doc, c, options) { voices.automatic(c, doc.characters.map { it.character }, doc.items.map { it.item }) }
    val auto = autoVoice?.let { stringResource(Res.string.cast_voice_auto_named, it.name ?: voiceLabel(it)) } ?: stringResource(Res.string.cast_voice_auto)
    if (natural) {
        VoiceDropdown(options, c.voiceId, auto,
            onPick = { id -> controller.setVoice(c.id, id, c.speedOffset, c.pitchOffset) },
            onTry = { id -> onSample(c.copy(voiceId = id)) })
        if (autoVoice != null) Text(stringResource(Res.string.cast_voice_auto_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // What automatic natural voices go by, when the script does not say.
        Text(stringResource(Res.string.cast_gender), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // What the script says, shown on "Not set", which goes by it.
            val fromScript = remember(doc, c.id) {
                tech.dukedigital.linewise.voices.VoiceCasting.genders(doc.characters.map { it.character.copy(gender = null) }, doc.items.map { it.item })[c.id]
            }
            val unset = when (fromScript) {
                tech.dukedigital.linewise.voices.Gender.FEMALE -> stringResource(Res.string.cast_gender_script, stringResource(Res.string.voice_female))
                tech.dukedigital.linewise.voices.Gender.MALE -> stringResource(Res.string.cast_gender_script, stringResource(Res.string.voice_male))
                null -> stringResource(Res.string.cast_gender_unset)
            }
            FilterChip(selected = c.gender == null, onClick = { controller.setGender(c.id, null) }, label = { Text(unset) })
            listOf(tech.dukedigital.linewise.voices.Gender.FEMALE to Res.string.cast_gender_female, tech.dukedigital.linewise.voices.Gender.MALE to Res.string.cast_gender_male)
                .forEach { (g, label) -> FilterChip(selected = c.gender == g, onClick = { controller.setGender(c.id, g) }, label = { Text(stringResource(label)) }) }
        }
        Text(stringResource(Res.string.cast_gender_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        VoiceDropdown(options, c.phoneVoiceId, stringResource(Res.string.cast_voice_auto),
            onPick = { id -> controller.setPhoneVoice(c.id, id) },
            onTry = { id -> onSample(c.copy(phoneVoiceId = id)) })
    }
    var speed by remember(c.id, c.speedOffset) { mutableFloatStateOf(c.speedOffset) }
    var pitch by remember(c.id, c.pitchOffset) { mutableFloatStateOf(c.pitchOffset) }
    Text(stringResource(Res.string.cast_speed, signedPercent(speed)), style = MaterialTheme.typography.bodyMedium)
    Slider(value = speed, onValueChange = { speed = it }, valueRange = -0.5f..0.5f, steps = 19,
        onValueChangeFinished = { controller.setVoice(c.id, c.voiceId, speed, c.pitchOffset) })
    Text(stringResource(Res.string.cast_pitch, signedPercent(pitch)), style = MaterialTheme.typography.bodyMedium)
    Slider(value = pitch, onValueChange = { pitch = it }, valueRange = -0.5f..0.5f, steps = 19,
        onValueChangeFinished = { controller.setVoice(c.id, c.voiceId, c.speedOffset, pitch) })
    OutlinedButton(onClick = { onSample(c) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.cast_sample)) }
    if (natural) {
        val phone by produceState(emptyList(), voices) { value = voices.phoneVoices() }
        if (phone.isNotEmpty()) {
            Text(stringResource(Res.string.cast_phone_voice), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            VoiceDropdown(phone, c.phoneVoiceId, stringResource(Res.string.cast_voice_auto),
                onPick = { id -> controller.setPhoneVoice(c.id, id) },
                onTry = { id -> onSamplePhone(c.copy(phoneVoiceId = id)) })
            Text(stringResource(Res.string.cast_phone_voice_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A voice list: "Automatic" ([auto]) and [options], each with a play button; [onPick] and [onTry] get null for automatic. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceDropdown(
    options: List<tech.dukedigital.linewise.rehearsal.VoiceOption>,
    currentId: String?,
    auto: String,
    onPick: (String?) -> Unit,
    onTry: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.id == currentId }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = current?.let { voiceLabel(it) } ?: auto, onValueChange = {}, readOnly = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(auto) },
                onClick = { expanded = false; onPick(null) },
                trailingIcon = { TryVoice(auto) { onTry(null) } },
            )
            options.forEach { o ->
                val label = voiceLabel(o)
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { expanded = false; onPick(o.id) },
                    trailingIcon = { TryVoice(o.name ?: label) { onTry(o.id) } },
                )
            }
        }
    }
}

/** A play button in the voice list: hear the character in that voice without choosing it. */
@Composable
private fun TryVoice(name: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(painterResource(Res.drawable.ic_play_arrow), stringResource(Res.string.cast_voice_try, name)) }
}

/** "Clara · female, middle" for a natural voice, "Voice 3 (United States)" for one of the phone's. */
@Composable
private fun voiceLabel(o: tech.dukedigital.linewise.rehearsal.VoiceOption): String {
    val name = o.name ?: return stringResource(Res.string.cast_voice_numbered, o.number, o.region)
    val gender = when (o.female) {
        true -> stringResource(Res.string.voice_female)
        false -> stringResource(Res.string.voice_male)
        null -> ""
    }
    val register = when (o.register) {
        tech.dukedigital.linewise.voices.Register.HIGH -> stringResource(Res.string.voice_register_high)
        tech.dukedigital.linewise.voices.Register.MIDDLE -> stringResource(Res.string.voice_register_middle)
        tech.dukedigital.linewise.voices.Register.LOW -> stringResource(Res.string.voice_register_low)
        tech.dukedigital.linewise.voices.Register.DEEP -> stringResource(Res.string.voice_register_deep)
        null -> ""
    }
    return stringResource(Res.string.cast_voice_natural, name, gender, register)
}

private fun signedPercent(v: Float): String {
    val p = (v * 100).roundToInt()
    return if (p > 0) "+$p%" else "$p%"
}

/** How many lines each character speaks, shared lines counting for every member. */
private fun lineCounts(doc: ScriptDocument): Map<CharacterId, Int> {
    val counts = HashMap<CharacterId, Int>()
    for (p in doc.items) {
        val lines = when (val i = p.item) {
            is Item.Line -> listOf(i)
            is Item.ParallelBlock -> i.lanes.flatMap { it.lines }
            else -> emptyList()
        }
        lines.forEach { l -> l.speaker.members.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
    }
    return counts
}

/** The character's first line, for a voice sample that sounds like rehearsal. */
private fun firstLine(doc: ScriptDocument, id: CharacterId): String? =
    doc.items.firstNotNullOfOrNull { p -> (p.item as? Item.Line)?.takeIf { id in it.speaker.members && !it.speaker.isShared }?.text }
        ?.take(200)

/** Picks a set of characters, for "Change to…" and a group's members. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MembersSheet(
    doc: ScriptDocument,
    exclude: CharacterId?,
    initial: Set<CharacterId>,
    title: String,
    hint: String?,
    confirm: String,
    /** Also asks for a name (a new group); [onDone] gets it, else an empty string. */
    askName: Boolean = false,
    onDone: (Set<CharacterId>, String) -> Unit,
    onDismiss: () -> Unit,
    /** A button that undoes a choice made here (a scene's own members), with its label; none when null. */
    reset: String? = null,
    onReset: () -> Unit = {},
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val chosen = remember { androidx.compose.runtime.mutableStateListOf<CharacterId>().apply { addAll(initial) } }
    var name by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.sheetContentHeight().padding(horizontal = 24.dp).padding(bottom = 24.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetTitle(title)
            hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (askName) OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text(stringResource(Res.string.cast_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(doc.characters.map { it.character }.filter { it.id != exclude }, key = { it.id.value }) { ch ->
                    val on = ch.id in chosen
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox) { if (on) chosen.remove(ch.id) else chosen.add(ch.id) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(checked = on, onCheckedChange = null)
                        Text(ch.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (reset != null) TextButton(onClick = onReset) { Text(reset) }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.section_cancel)) }
                androidx.compose.material3.Button(onClick = { onDone(chosen.toSet(), name.trim()) }, enabled = chosen.isNotEmpty() && (!askName || name.isNotBlank())) { Text(confirm) }
            }
        }
    }
}

/**
 * A group: who is in it, how its lines sound (one voice or a chorus, and which voice), changing its
 * members, or turning it back into one character.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupSheet(
    doc: ScriptDocument,
    g: tech.dukedigital.linewise.model.Group,
    voices: VoiceCatalog?,
    controller: ReaderController,
    onScene: (tech.dukedigital.linewise.model.ItemId) -> Unit,
    onEdit: () -> Unit,
    onUngroup: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val scenes = remember(doc, g.id) { groupScenes(doc, g.id) }
    DisposableEffect(voices) { onDispose { voices?.stopSample() } }
    val members = g.members.mapNotNull { doc.character(it) }
    val chorus = g.voiceMode == tech.dukedigital.linewise.model.GroupVoiceMode.CHORUS
    fun hear(voiceId: String?, asChorus: Boolean) {
        val cast = doc.characters.map { it.character }
        // The first member the user does not play, as in rehearsal; with several voices, the next members too.
        val others = members.filter { !it.isMine }.ifEmpty { members }
        val first = others.firstOrNull()
        val together = if (asChorus) others.drop(1).take(tech.dukedigital.linewise.rehearsal.RehearsalPlan.MAX_VOICES - 1).map { it.id } else emptyList()
        scope.launch {
            voices?.stopSample()
            val text = groupLine(doc, g.id) ?: getString(Res.string.cast_sample_text, g.name)
            voices?.sampleLine(tech.dukedigital.linewise.rehearsal.Upcoming(text, first?.id, voiceId, together), cast, doc.items.map { it.item })
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SheetTitle(g.name)
            Text(stringResource(Res.string.cast_group_spoken_by, members.joinToString(", ") { it.name }), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Text(stringResource(Res.string.cast_voice), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
            if (voices?.natural == true) {
                val options by produceState(emptyList(), voices) { value = voices.voices() }
                var expanded by remember { mutableStateOf(false) }
                val auto = stringResource(Res.string.cast_group_voice_auto)
                val current = options.firstOrNull { it.id == g.voiceId }
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = current?.let { voiceLabel(it) } ?: auto, onValueChange = {}, readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(
                            text = { Text(auto) },
                            onClick = { expanded = false; controller.setGroupVoice(g.id, null, g.voiceMode) },
                            trailingIcon = { TryVoice(auto) { hear(null, chorus) } },
                        )
                        options.forEach { o ->
                            val label = voiceLabel(o)
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { expanded = false; controller.setGroupVoice(g.id, o.id, g.voiceMode) },
                                trailingIcon = { TryVoice(o.name ?: label) { hear(o.id, chorus) } },
                            )
                        }
                    }
                }
                SwitchRow(stringResource(Res.string.cast_group_chorus), stringResource(Res.string.cast_group_chorus_hint), chorus) { on ->
                    controller.setGroupVoice(g.id, g.voiceId, if (on) tech.dukedigital.linewise.model.GroupVoiceMode.CHORUS else tech.dukedigital.linewise.model.GroupVoiceMode.SINGLE)
                }
                OutlinedButton(onClick = { hear(g.voiceId, chorus) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.cast_sample)) }
            } else {
                Text(stringResource(Res.string.cast_group_voice_system), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Who is in it can change from scene to scene; listed for the scenes it speaks in.
            if (scenes.isNotEmpty()) {
                HorizontalDivider()
                SectionLabel(stringResource(Res.string.cast_group_by_scene))
                scenes.forEach { sc ->
                    val own = sc.id in g.sceneMembership
                    val names = g.membersIn(sc.id).mapNotNull { doc.character(it)?.name }.joinToString(", ")
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onScene(sc.id) }.padding(vertical = 6.dp)) {
                        Text(sc.title, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (own) stringResource(Res.string.cast_group_scene_own, names) else names,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (own) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            HorizontalDivider()
            TextButton(onClick = onEdit) { Text(stringResource(Res.string.cast_group_edit)) }
            TextButton(onClick = onUngroup) { Text(stringResource(Res.string.cast_group_ungroup)) }
        }
    }
}

/** The scene (or act) headings the group speaks under, in script order. */
private fun groupScenes(doc: ScriptDocument, id: tech.dukedigital.linewise.model.GroupId): List<Item.Heading> {
    fun mine(l: Item.Line) = (l.speaker.resolution as? tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup)?.group == id
    return doc.items.filter { p ->
        when (val i = p.item) {
            is Item.Line -> mine(i)
            is Item.ParallelBlock -> i.lanes.any { lane -> lane.lines.any(::mine) }
            else -> false
        }
    }.mapNotNull { doc.sceneOf(it.item.id) }.distinct().mapNotNull { doc.item(it) as? Item.Heading }
}

/** The group's first line, for a sample that sounds like rehearsal. */
private fun groupLine(doc: ScriptDocument, id: tech.dukedigital.linewise.model.GroupId): String? =
    doc.items.firstNotNullOfOrNull { p ->
        (p.item as? Item.Line)?.takeIf { (it.speaker.resolution as? tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup)?.group == id }?.text
    }?.take(200)
