package tech.dukedigital.linewise.ui.rehearsal

import tech.dukedigital.linewise.ui.theme.FoldSection
import androidx.compose.foundation.selection.toggleable
import tech.dukedigital.linewise.ui.theme.SectionLabel
import tech.dukedigital.linewise.ui.theme.DialogTitle
import tech.dukedigital.linewise.ui.theme.SheetTitle
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import tech.dukedigital.linewise.ui.centredWidth
import tech.dukedigital.linewise.ui.theme.sheetContentHeight
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.rehearsal.Cue
import tech.dukedigital.linewise.rehearsal.MaskLevel
import tech.dukedigital.linewise.rehearsal.Phase
import tech.dukedigital.linewise.rehearsal.RehearsalController
import tech.dukedigital.linewise.rehearsal.RehearsalMode
import tech.dukedigital.linewise.rehearsal.RehearsalPlan
import tech.dukedigital.linewise.rehearsal.RehearsalScope
import tech.dukedigital.linewise.rehearsal.RehearsalSettings
import tech.dukedigital.linewise.rehearsal.RehearsalState
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.ui.theme.CharacterColors

/**
 * The daily-use screen: the current line large and centred, the lines around it dimmed,
 * play and pause in the middle at thumb reach, everything else one tap away in a sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun RehearsalScreen(
    controller: RehearsalController,
    dark: Boolean,
    onBack: () -> Unit,
    onRoles: () -> Unit,
    /** The script's sections, offered as scopes. */
    sections: List<tech.dukedigital.linewise.model.Section> = emptyList(),
    speech: tech.dukedigital.linewise.speech.SpeechListener? = null,
    requestMicrophone: suspend () -> Boolean = { false },
    audioRoutes: tech.dukedigital.linewise.speech.AudioRoutes? = null,
    settingsRepo: tech.dukedigital.linewise.data.SettingsRepository? = null,
    /** Makes the run's natural voices ahead; null where there are none. */
    voiceMaker: tech.dukedigital.linewise.voices.VoiceMaker? = null,
    /** The user's notes, shown under their line and never spoken. */
    notes: Map<tech.dukedigital.linewise.model.ItemId, tech.dukedigital.linewise.model.Note> = emptyMap(),
    /** Opens in drive mode (screenshots). */
    initialDrive: Boolean = false,
) {
    val state by controller.state.collectAsState()
    /** A Bluetooth output with no microphone chosen yet, asked about before playing. */
    var askMicFor by remember { mutableStateOf<tech.dukedigital.linewise.speech.AudioOutput?>(null) }
    val session by controller.session.collectAsState()
    val scores by controller.scores.collectAsState()
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf<String?>(null) }
    val doc = session?.doc
    val noRoles = doc != null && doc.characters.none { it.character.isMine } && state.settings.mode != RehearsalMode.LISTEN
    fun toggle() {
        scope.launch {
            if (!state.playing && state.settings.voiceDetection && speech != null) {
                // With sound going to Bluetooth, ask once which microphone to use.
                val out = audioRoutes?.current()
                if (out != null && out.bluetooth && settingsRepo != null && settingsRepo.micChoice(out.id) == null) {
                    askMicFor = out
                    return@launch
                }
                // Voice detection: ask for the microphone when the user first plays, not before.
                requestMicrophone()
            }
            controller.engine.toggle()
        }
    }
    // Drive mode: the same rehearsal with only large buttons. Leaving it keeps playing.
    var drive by remember { mutableStateOf(initialDrive) }
    BackHandler(enabled = drive) { drive = false }

    if (drive) DriveMode(
        state, title = session?.title ?: "", scope = scopeLabel(session?.scope, doc),
        speaker = state.current?.let { speakerNames(it, doc, dark) }?.text,
        onToggle = ::toggle, controller = controller,
        canListen = speech != null,
        onVoiceDetection = { on ->
            scope.launch {
                if (on && !requestMicrophone()) return@launch
                controller.updateSettings { it.copy(voiceDetection = on) }
            }
        },
        onExit = { drive = false },
    ) else Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(session?.title ?: "", Modifier.semantics { heading() }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
                actions = {
                    IconButton(onClick = { drive = true }) { Icon(painterResource(Res.drawable.ic_directions_car), stringResource(Res.string.drive_mode)) }
                    IconButton(onClick = onRoles) { Icon(painterResource(Res.drawable.ic_person), stringResource(Res.string.action_roles)) }
                    IconButton(onClick = { sheet = "settings" }) { Icon(painterResource(Res.drawable.ic_tune), stringResource(Res.string.rehearsal_settings)) }
                },
            )
        },
        bottomBar = {
            Controls(state, controller, onToggle = ::toggle)
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).centredWidth(tech.dukedigital.linewise.ui.Adaptive.READING).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val weakOnly = session?.weakOnly == true
            // Weak spots in the chosen scope: the user's lines tried and not yet known.
            val weakHere = state.cues.count { it.kind == Cue.Kind.LINE && it.mine && tech.dukedigital.linewise.knowledge.Knowledge.weak(scores[it.item]) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { sheet = "scope" },
                    label = { Text(scopeLabel(session?.scope, doc)) },
                )
                FilterChip(
                    selected = weakOnly,
                    enabled = weakOnly || weakHere > 0,
                    onClick = { scope.launch { controller.engine.pause(); controller.setWeakOnly(!weakOnly) } },
                    label = { Text(stringResource(Res.string.weak_spots, weakHere)) },
                )
                // What the run will speak changes with the scope, the mode and the settings.
                if (voiceMaker != null) tech.dukedigital.linewise.ui.voices.MakeAheadChip(voiceMaker, state.cues to state.settings) { controller.engine.spokenLines() }
            }
            if (voiceMaker != null) tech.dukedigital.linewise.ui.voices.MakeAheadSlowNote(voiceMaker, state.cues to state.settings) { controller.engine.spokenLines() }
            if (weakOnly && state.only.isNullOrEmpty()) Text(
                stringResource(Res.string.weak_spots_none),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (noRoles) Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.rehearsal_pick_roles), Modifier.weight(1f), color = MaterialTheme.colorScheme.onTertiaryContainer)
                    TextButton(onClick = onRoles, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) {
                        Text(stringResource(Res.string.action_roles), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    }
                }
            }
            // A spoken "hold": listening on for "go on".
            if (state.heldByVoice) Text(
                stringResource(Res.string.rehearsal_held_by_voice),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
            state.listenProblem?.let { reason ->
                val why = when (reason) {
                    tech.dukedigital.linewise.speech.ListenFailure.Reason.NO_PERMISSION -> Res.string.mic_no_permission
                    tech.dukedigital.linewise.speech.ListenFailure.Reason.MIC_UNAVAILABLE -> Res.string.mic_unavailable
                    tech.dukedigital.linewise.speech.ListenFailure.Reason.ENGINE -> Res.string.mic_engine_failed
                    tech.dukedigital.linewise.speech.ListenFailure.Reason.TURNED_OFF -> Res.string.mic_turned_off
                }
                Text(
                    stringResource(why) + " " + stringResource(Res.string.rehearsal_timer_instead),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val cues = state.cues
            val i = state.index
            // The current line takes what space it needs and scrolls inside its card when longer than the screen.
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { tech.dukedigital.linewise.ui.ScriptText {
                neighbour(cues, i, -1, controller.engine::plays)?.let { Dimmed(it, doc, dark) }
                if (state.phase == Phase.DONE) {
                    Text(stringResource(Res.string.rehearsal_done), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                } else state.current?.let { CurrentCue(it, state, doc, dark, controller, Modifier.weight(1f, fill = false), notes[it.item]) }
                neighbour(cues, i, 1, controller.engine::plays)?.let { Dimmed(it, doc, dark) }
            } }
        }
    }

    askMicFor?.let { out ->
        MicChoiceDialog(out, headsetOk = audioRoutes?.headsetMicSupported == true, onDismiss = { askMicFor = null }) { choice ->
            askMicFor = null
            scope.launch {
                settingsRepo?.setMicChoice(out.id, choice)
                if (choice != tech.dukedigital.linewise.speech.MicChoice.NONE) requestMicrophone()
                controller.engine.play()
            }
        }
    }

    when (sheet) {
        "settings" -> SettingsSheet(state.settings, onChange = { t -> controller.updateSettings(t) }, onDismiss = { sheet = null }) {
            if (speech != null) VoiceDetectionSettings(state.settings, onChange = { t -> controller.updateSettings(t) }, speech, requestMicrophone, audioRoutes, settingsRepo)
        }
        "scope" -> ScopeSheet(
            doc, sections, scores,
            onPick = { sc -> sheet = null; scope.launch { controller.setScope(sc) } },
            onReset = { sheet = null; scope.launch { controller.resetKnowledge() } },
            onDismiss = { sheet = null },
        )
    }
}

/** The nearest line before or after the current cue that the mode plays (Cue-only passes over most lines). */
private fun neighbour(cues: List<Cue>, i: Int, dir: Int, plays: (Int) -> Boolean): Cue? {
    var j = i + dir
    while (j in cues.indices) { if (cues[j].kind == Cue.Kind.LINE && plays(j)) return cues[j]; j += dir }
    return null
}

@Composable
private fun speakerNames(cue: Cue, doc: ScriptDocument?, dark: Boolean): androidx.compose.ui.text.AnnotatedString {
    // The same colours as the reader and the cast screen.
    val looks = tech.dukedigital.linewise.ui.theme.rememberLooks(doc, dark)
    val fallback = MaterialTheme.colorScheme.primary
    return buildAnnotatedString {
        cue.speakers.forEachIndexed { k, id ->
            if (k > 0) append(", ")
            val look = looks[id]
            withStyle(SpanStyle(color = look?.text ?: fallback)) { append(look?.character?.name ?: "?") }
        }
    }
}

@Composable
private fun Dimmed(cue: Cue, doc: ScriptDocument?, dark: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Text(speakerNames(cue, doc, dark), style = MaterialTheme.typography.labelMedium)
        Text(
            if (cue.mine) RehearsalPlan.mask(cue.text, MaskLevel.FIRST_WORDS) else cue.text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CurrentCue(cue: Cue, state: RehearsalState, doc: ScriptDocument?, dark: Boolean, controller: RehearsalController, modifier: Modifier = Modifier,
                       note: tech.dukedigital.linewise.model.Note? = null) {
    val e = controller.engine
    val scheme = MaterialTheme.colorScheme
    if (cue.kind != Cue.Kind.LINE) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                cue.text,
                style = if (cue.kind == Cue.Kind.HEADING) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                color = if (cue.kind == Cue.Kind.HEADING) scheme.primary else scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (note != null) tech.dukedigital.linewise.ui.reader.NoteUnder(note, null)
        }
        return
    }
    val waiting = state.phase == Phase.WAITING
    // Cue-only is for learning the lines, so the user's line is masked there too.
    val masked = cue.mine && state.settings.mode.let { it == RehearsalMode.HIDDEN || it == RehearsalMode.CUE_ONLY } && !state.revealed
    val tapLabel = stringResource(if (masked) Res.string.rehearsal_tap_reveal else Res.string.rehearsal_tap_skip)
    Surface(
        color = if (cue.mine) scheme.primaryContainer else scheme.surfaceContainerHigh,
        contentColor = if (cue.mine) scheme.onPrimaryContainer else scheme.onSurface,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxWidth().combinedClickable(
            onClick = { if (masked) e.reveal() else if (waiting) e.skipWait() },
            onLongClick = { e.restartLine() },
        ).semantics { contentDescription = tapLabel },
    ) {
        val scroll = rememberScrollState()
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        // Keep the spoken word in view in long lines and verses.
        LaunchedEffect(state.word?.first) {
            val w = state.word ?: return@LaunchedEffect
            val l = layout ?: return@LaunchedEffect
            if (w.first < l.layoutInput.text.length) scroll.animateScrollTo((l.getLineTop(l.getLineForOffset(w.first)) - 120f).toInt().coerceAtLeast(0))
        }
        LaunchedEffect(cue.item) { scroll.scrollTo(0) }
        Column(Modifier.verticalScroll(scroll).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(speakerNames(cue, doc, dark), style = MaterialTheme.typography.titleSmall)
                if (cue.sung) Text("♪", color = scheme.tertiary)
                if (cue.mine) Text(stringResource(Res.string.rehearsal_your_turn), style = MaterialTheme.typography.labelMedium)
            }
            // Voice detection: the line fills in as it is heard; in Hidden mode the heard part is shown unmasked.
            // A hint shows the line further, even when masked.
            val said = state.said?.takeIf { it.first >= 0 && it.last < cue.text.length }
            val hinted = state.hintThrough?.takeIf { it < cue.text.length }
            val open = maxOf(said?.last ?: -1, hinted ?: -1)
            val text = when {
                !masked -> cue.text
                open >= 0 -> cue.text.substring(0, open + 1) +
                    RehearsalPlan.mask(cue.text.substring(open + 1), if (state.settings.mask == MaskLevel.FIRST_WORDS) MaskLevel.BLANK else state.settings.mask)
                else -> RehearsalPlan.mask(cue.text, state.settings.mask)
            }
            val word = state.word
            val muted = LocalContentColor.current.copy(alpha = 0.7f)
            Text(
                buildAnnotatedString {
                    append(text)
                    // Asides are not spoken: shown muted and in italics, as in the reader.
                    if (!masked) for (r in cue.asides) if (r.last < text.length) {
                        addStyle(SpanStyle(fontStyle = FontStyle.Italic, color = muted), r.first, r.last + 1)
                    }
                    if (said != null && said.last < text.length) {
                        addStyle(SpanStyle(color = scheme.primary, fontWeight = FontWeight.SemiBold), 0, said.last + 1)
                        // Words not heard on the way stay plain, so a misheard word can be seen.
                        for (r in state.missed) if (r.last < text.length) addStyle(SpanStyle(color = muted, fontWeight = FontWeight.Normal), r.first, r.last + 1)
                    }
                    if (hinted != null && hinted < text.length && hinted > (said?.last ?: -1)) {
                        addStyle(SpanStyle(color = scheme.tertiary, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), (said?.last ?: -1) + 1, hinted + 1)
                    }
                    if (word != null && !masked && word.first >= 0 && word.last < text.length) {
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = scheme.primary), word.first, word.last + 1)
                    }
                },
                style = if (text.length > 220) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                onTextLayout = { layout = it },
            )
            if (state.listening) Text(
                stringResource(Res.string.rehearsal_listening) + if (state.hint > 0) " · " + stringResource(Res.string.rehearsal_hint) else "",
                style = MaterialTheme.typography.labelMedium, color = scheme.primary,
            )
            if (note != null) tech.dukedigital.linewise.ui.reader.NoteUnder(note, null, contentColor = LocalContentColor.current.copy(alpha = 0.8f))
            if (waiting || masked) Text(tapLabel, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Controls(state: RehearsalState, controller: RehearsalController, onToggle: () -> Unit) {
    val e = controller.engine
    Surface(tonalElevation = 2.dp) { PlaybackOrder {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = e::previous) { Icon(painterResource(Res.drawable.ic_skip_previous), stringResource(Res.string.action_previous_line)) }
            IconButton(onClick = e::restartLine) { Icon(painterResource(Res.drawable.ic_replay), stringResource(Res.string.action_repeat_line)) }
            Box(contentAlignment = Alignment.Center) {
                // The countdown ring shows the time left on the user's line.
                if (state.phase == Phase.WAITING && state.waitTotalMillis > 0) {
                    CircularProgressIndicator(
                        progress = { state.waitLeftMillis.toFloat() / state.waitTotalMillis },
                        modifier = Modifier.size(84.dp), strokeWidth = 5.dp,
                    )
                }
                FilledIconButton(
                    onClick = onToggle,
                    modifier = Modifier.size(68.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(),
                ) {
                    Icon(
                        painterResource(if (state.playing) Res.drawable.ic_pause else Res.drawable.ic_play_arrow),
                        stringResource(if (state.playing) Res.string.action_pause else Res.string.action_play),
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            IconButton(onClick = e::next) { Icon(painterResource(Res.drawable.ic_skip_next), stringResource(Res.string.action_next_line)) }
        }
    } }
}

/**
 * Playback controls keep their left-to-right order in right-to-left languages, as Material advises: they follow
 * time, not reading direction (so their icons are not mirrored either). Text inside still runs its own way.
 */
@Composable
private fun PlaybackOrder(content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr, content = content,
    )

@Composable
private fun scopeLabel(scope: RehearsalScope?, doc: ScriptDocument?): String = when (scope) {
    is RehearsalScope.FromHeading -> (doc?.item(scope.heading) as? Item.Heading)?.title ?: stringResource(Res.string.rehearsal_scope_all)
    is RehearsalScope.InSection -> scope.section.name
    else -> stringResource(Res.string.rehearsal_scope_all)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScopeSheet(
    doc: ScriptDocument?,
    sections: List<tech.dukedigital.linewise.model.Section>,
    scores: Map<tech.dukedigital.linewise.model.ItemId, Double>,
    onPick: (RehearsalScope) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmReset by remember { mutableStateOf(false) }
    // The user's lines in each scope, for its "how well do I know it" bar.
    val mine = remember(doc) { doc?.characters?.filter { it.character.isMine }?.map { it.character.id }?.toSet().orEmpty() }
    val linesIn = remember(doc, mine) {
        { sc: RehearsalScope -> if (doc == null) emptyList() else RehearsalPlan.cues(doc, sc, mine).filter { it.kind == Cue.Kind.LINE && it.mine }.map { it.item } }
    }
    fun summary(sc: RehearsalScope) = tech.dukedigital.linewise.knowledge.Knowledge.summary(linesIn(sc), scores)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            SheetTitle(stringResource(Res.string.rehearsal_scope_title))
            val headings = doc?.items?.map { it.item }?.filterIsInstance<Item.Heading>().orEmpty()
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                item { tech.dukedigital.linewise.ui.progress.KnowledgeRow(stringResource(Res.string.rehearsal_scope_all), 0, summary(RehearsalScope.WholeScript)) { onPick(RehearsalScope.WholeScript) } }
                if (sections.isNotEmpty()) item {
                    Text(stringResource(Res.string.sections_title), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                }
                items(sections, key = { "section-" + it.id.value }) { sec -> tech.dukedigital.linewise.ui.progress.KnowledgeRow(sec.name, 0, summary(RehearsalScope.InSection(sec))) { onPick(RehearsalScope.InSection(sec)) } }
                if (sections.isNotEmpty() && headings.isNotEmpty()) item {
                    Text(stringResource(Res.string.outline_title), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                }
                items(headings, key = { it.id.value }) { h ->
                    val indent = when (h.level) { HeadingLevel.ACT -> 0; HeadingLevel.SCENE -> 1; HeadingLevel.SONG -> 2 }
                    tech.dukedigital.linewise.ui.progress.KnowledgeRow((if (h.level == HeadingLevel.SONG) "♪ " else "") + h.title, indent, summary(RehearsalScope.FromHeading(h.id))) { onPick(RehearsalScope.FromHeading(h.id)) }
                }
            }
            if (scores.isNotEmpty()) TextButton(onClick = { confirmReset = true }, modifier = Modifier.padding(top = 8.dp)) {
                Text(stringResource(Res.string.knowledge_reset))
            }
        }
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { DialogTitle(stringResource(Res.string.knowledge_reset)) },
        text = { Text(stringResource(Res.string.knowledge_reset_body)) },
        confirmButton = { TextButton(onClick = { confirmReset = false; onReset() }) { Text(stringResource(Res.string.knowledge_reset_confirm)) } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    s: RehearsalSettings,
    onChange: ((RehearsalSettings) -> RehearsalSettings) -> Unit,
    onDismiss: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Sliders move locally and save when let go, so dragging does not write on every frame.
    var partner by remember(s.partnerSpeed) { mutableStateOf(s.partnerSpeed) }
    var mine by remember(s.mySpeed) { mutableStateOf(s.mySpeed) }
    var wait by remember(s.waitMultiplier) { mutableStateOf(s.waitMultiplier) }
    var gap by remember(s.lineGapMillis) { mutableStateOf(s.lineGapMillis / 1000f) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(
            Modifier.sheetContentHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SheetTitle(stringResource(Res.string.rehearsal_settings), Modifier.weight(1f))
                // The sheet closes first, so Back from Help returns to the rehearsal.
                tech.dukedigital.linewise.ui.help.HelpButton("rehearsing", "rehearsal-settings", before = onDismiss)
            }
            FoldSection("rehearsal.mode", stringResource(Res.string.rehearsal_mode)) {
                val modes = listOf(RehearsalMode.LISTEN to Res.string.mode_listen, RehearsalMode.RUN_LINES to Res.string.mode_run, RehearsalMode.HIDDEN to Res.string.mode_hidden, RehearsalMode.CUE_ONLY to Res.string.mode_cue_only)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { k, (m, label) ->
                        SegmentedButton(selected = s.mode == m, onClick = { onChange { it.copy(mode = m) } }, shape = SegmentedButtonDefaults.itemShape(k, modes.size),
                            // No tick: with four modes it squeezes the chosen label; the fill already shows the choice.
                            icon = {},
                        ) {
                            Text(stringResource(label), maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (s.mode == RehearsalMode.CUE_ONLY) Text(stringResource(Res.string.mode_cue_only_about), style = MaterialTheme.typography.bodySmall)
                if (s.mode == RehearsalMode.HIDDEN || s.mode == RehearsalMode.CUE_ONLY) {
                    Label(Res.string.mask_level)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(MaskLevel.FIRST_WORDS to Res.string.mask_first_words, MaskLevel.FIRST_LETTERS to Res.string.mask_first_letters, MaskLevel.BLANK to Res.string.mask_blank)
                            .forEach { (m, label) -> FilterChip(selected = s.mask == m, onClick = { onChange { it.copy(mask = m) } }, label = { Text(stringResource(label)) }) }
                    }
                }
            }
            FoldSection("rehearsal.speed", stringResource(Res.string.rehearsal_section_speed)) {
                Text(stringResource(Res.string.speed_partners, fmt(partner)))
                Slider(partner, { partner = it }, valueRange = 0.5f..2f, steps = 29, onValueChangeFinished = { onChange { it.copy(partnerSpeed = partner) } })
                Text(stringResource(Res.string.speed_mine, fmt(mine)))
                Slider(mine, { mine = it }, valueRange = 0.5f..2f, steps = 29, onValueChangeFinished = { onChange { it.copy(mySpeed = mine) } })
                Text(stringResource(Res.string.line_gap, fmt(gap)))
                Slider(gap, { gap = it }, valueRange = 0f..2f, steps = 19, onValueChangeFinished = { onChange { it.copy(lineGapMillis = kotlin.math.round(gap * 1000).toLong()) } })
                Text(stringResource(Res.string.wait_length, fmt(wait)))
                Slider(wait, { wait = it }, valueRange = 1f..3f, steps = 19, onValueChangeFinished = { onChange { it.copy(waitMultiplier = wait) } })
            }
            FoldSection("rehearsal.readAloud", stringResource(Res.string.rehearsal_section_read_aloud)) {
                Toggle(Res.string.setting_partners_shared, s.partnersSayShared) { v -> onChange { it.copy(partnersSayShared = v) } }
                Toggle(Res.string.setting_chorus_shared, s.chorusShared) { v -> onChange { it.copy(chorusShared = v) } }
                Toggle(Res.string.setting_read_directions, s.readDirections) { v -> onChange { it.copy(readDirections = v) } }
                if (!s.readDirections) Toggle(Res.string.setting_read_my_directions, s.readMyDirections) { v -> onChange { it.copy(readMyDirections = v) } }
                Toggle(Res.string.setting_read_asides, s.readAsides) { v -> onChange { it.copy(readAsides = v) } }
                Toggle(Res.string.setting_skip_sung, s.skipSung) { v -> onChange { it.copy(skipSung = v) } }
            }
            // Side-by-side lanes: one voice at a time, so the choice is the order they come in.
            FoldSection("rehearsal.lanes", stringResource(Res.string.setting_lanes)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        tech.dukedigital.linewise.rehearsal.LaneOrder.ROWS to Res.string.lanes_rows,
                        tech.dukedigital.linewise.rehearsal.LaneOrder.LANES to Res.string.lanes_in_turn,
                        tech.dukedigital.linewise.rehearsal.LaneOrder.MY_LANE to Res.string.lanes_mine,
                    ).forEach { (o, label) -> FilterChip(selected = s.lanes == o, onClick = { onChange { it.copy(lanes = o) } }, label = { Text(stringResource(label)) }) }
                }
                Text(stringResource(Res.string.setting_lanes_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            extra()
        }
    }
}

@Composable
private fun VoiceDetectionSettings(
    s: RehearsalSettings,
    onChange: ((RehearsalSettings) -> RehearsalSettings) -> Unit,
    speech: tech.dukedigital.linewise.speech.SpeechListener,
    requestMicrophone: suspend () -> Boolean,
    audioRoutes: tech.dukedigital.linewise.speech.AudioRoutes?,
    settingsRepo: tech.dukedigital.linewise.data.SettingsRepository?,
) {
    FoldSection("rehearsal.voiceDetection", stringResource(Res.string.voice_detection)) {
        Toggle(Res.string.setting_voice_detection, s.voiceDetection) { v -> onChange { it.copy(voiceDetection = v) } }
        Text(stringResource(Res.string.setting_voice_detection_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.voiceDetection) {
            Toggle(Res.string.setting_hints, s.hints) { v -> onChange { it.copy(hints = v) } }
            Text(stringResource(Res.string.setting_hints_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.hints) Toggle(Res.string.setting_speak_hints, s.speakHints) { v -> onChange { it.copy(speakHints = v) } }
            Toggle(Res.string.setting_voice_commands, s.voiceCommands) { v -> onChange { it.copy(voiceCommands = v) } }
            Text(stringResource(Res.string.setting_voice_commands_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(Res.string.setting_strictness))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    tech.dukedigital.linewise.speech.Strictness.LOOSE to Res.string.strictness_loose,
                    tech.dukedigital.linewise.speech.Strictness.NORMAL to Res.string.strictness_normal,
                    tech.dukedigital.linewise.speech.Strictness.STRICT to Res.string.strictness_strict,
                ).forEach { (v, label) -> FilterChip(selected = s.strictness == v, onClick = { onChange { it.copy(strictness = v) } }, label = { Text(stringResource(label)) }) }
            }
        }
        // The microphone for the Bluetooth device in use, remembered per device.
        val out = remember { audioRoutes?.current()?.takeIf { it.bluetooth } }
        if (s.voiceDetection && out != null && settingsRepo != null) {
            val scope = rememberCoroutineScope()
            var choice by remember { mutableStateOf<tech.dukedigital.linewise.speech.MicChoice?>(null) }
            LaunchedEffect(out.id) { choice = settingsRepo.micChoice(out.id) ?: tech.dukedigital.linewise.speech.MicChoice.PHONE }
            Text(stringResource(Res.string.mic_choice_setting, out.name))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOfNotNull(
                    tech.dukedigital.linewise.speech.MicChoice.PHONE to Res.string.mic_choice_phone_short,
                    if (audioRoutes?.headsetMicSupported == true) tech.dukedigital.linewise.speech.MicChoice.HEADSET to Res.string.mic_choice_headset_short else null,
                    tech.dukedigital.linewise.speech.MicChoice.NONE to Res.string.mic_choice_none_short,
                ).forEach { (v, label) ->
                    FilterChip(selected = choice == v, onClick = { choice = v; scope.launch { settingsRepo.setMicChoice(out.id, v) } }, label = { Text(stringResource(label)) })
                }
            }
        }
        MicTest(speech, requestMicrophone)
    }
}

/** The one-time question for a Bluetooth device: which microphone, with the trade-off in plain words. */
@Composable
private fun MicChoiceDialog(
    out: tech.dukedigital.linewise.speech.AudioOutput,
    headsetOk: Boolean,
    onDismiss: () -> Unit,
    onPick: (tech.dukedigital.linewise.speech.MicChoice) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(stringResource(Res.string.mic_choice_title, out.name)) },
        text = { Text(stringResource(Res.string.mic_choice_body)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onPick(tech.dukedigital.linewise.speech.MicChoice.PHONE) }) { Text(stringResource(Res.string.mic_choice_phone)) }
                if (headsetOk) TextButton(onClick = { onPick(tech.dukedigital.linewise.speech.MicChoice.HEADSET) }) { Text(stringResource(Res.string.mic_choice_headset)) }
                TextButton(onClick = { onPick(tech.dukedigital.linewise.speech.MicChoice.NONE) }) { Text(stringResource(Res.string.mic_choice_none)) }
            }
        },
    )
}

/**
 * Voice detection, tried out: listens and shows the words as they are heard, until stopped or the
 * sheet closes. Lets the model's speed and accuracy be checked on a phone before rehearsals use it.
 */
@Composable
private fun MicTest(speech: tech.dukedigital.linewise.speech.SpeechListener, requestMicrophone: suspend () -> Boolean) {
    var on by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<StringResource?>(null) }
    var heard by remember { mutableStateOf("") }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        heard = ""
        if (!requestMicrophone()) { status = Res.string.mic_no_permission; on = false; return@LaunchedEffect }
        status = Res.string.mic_test_loading
        try {
            speech.prepare()
            status = Res.string.mic_test_listening
            speech.listen().collect { heard = it.text.lowercase() }
        } catch (e: tech.dukedigital.linewise.speech.ListenFailure) {
            status = when (e.reason) {
                tech.dukedigital.linewise.speech.ListenFailure.Reason.NO_PERMISSION -> Res.string.mic_no_permission
                tech.dukedigital.linewise.speech.ListenFailure.Reason.MIC_UNAVAILABLE -> Res.string.mic_unavailable
                tech.dukedigital.linewise.speech.ListenFailure.Reason.ENGINE -> Res.string.mic_engine_failed
                tech.dukedigital.linewise.speech.ListenFailure.Reason.TURNED_OFF -> Res.string.mic_turned_off
            }
            on = false
        }
    }
    Text(stringResource(Res.string.mic_test_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (on) OutlinedButton(onClick = { on = false; status = null }) { Text(stringResource(Res.string.mic_test_stop)) }
        else OutlinedButton(onClick = { status = null; on = true }) { Text(stringResource(Res.string.mic_test)) }
        status?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)) }
    }
    if (heard.isNotEmpty()) Text(heard, style = MaterialTheme.typography.bodyLarge)
}

private fun fmt(v: Float): String {
    val r = kotlin.math.round(v * 20) / 20f
    return if (r == r.toInt().toFloat()) "${r.toInt()}.0" else r.toString().take(4)
}

@Composable
private fun Label(text: StringResource) =
    SectionLabel(stringResource(text))

@Composable
private fun Toggle(label: StringResource, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch) { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Drive mode: a plain screen of large buttons for a phone in a car mount, with
 * nothing to read but what is playing and who is speaking. Play or pause, back a line, again (on your line, back to
 * its cue), next line, and voice detection on or off.
 */
@Composable
private fun DriveMode(
    state: RehearsalState,
    title: String,
    scope: String,
    speaker: String?,
    onToggle: () -> Unit,
    controller: RehearsalController,
    canListen: Boolean,
    onVoiceDetection: (Boolean) -> Unit,
    onExit: () -> Unit,
) {
    val e = controller.engine
    val scheme = MaterialTheme.colorScheme
    // Pieces, laid out in one column upright or two side by side (a phone on its side in a car mount).
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onExit, modifier = Modifier.size(56.dp)) {
                Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.drive_mode_exit), Modifier.size(32.dp))
            }
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() })
                Text(scope, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
    val who: @Composable (Modifier) -> Unit = { modifier ->
        // Who is speaking, in large type: a glance is enough.
        val cue = state.current
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                when {
                    state.heldByVoice -> stringResource(Res.string.rehearsal_held_by_voice)
                    state.phase == Phase.DONE -> stringResource(Res.string.rehearsal_done)
                    cue == null -> ""
                    cue.mine -> stringResource(Res.string.drive_your_line)
                    cue.kind == Cue.Kind.LINE -> speaker.orEmpty()
                    else -> ""
                },
                style = MaterialTheme.typography.displaySmall,
                color = if (cue?.mine == true) scheme.primary else scheme.onSurface,
                textAlign = TextAlign.Center, maxLines = 2,
                modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
        }
    }
    val play: @Composable (Modifier) -> Unit = { modifier ->
        androidx.compose.material3.Button(
            onClick = onToggle,
            modifier = modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        ) {
            Icon(painterResource(if (state.playing) Res.drawable.ic_pause else Res.drawable.ic_play_arrow), null, Modifier.size(48.dp))
            Text(
                stringResource(if (state.playing) Res.string.action_pause else Res.string.action_play),
                style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
    val buttons: @Composable (Modifier) -> Unit = { modifier ->
        PlaybackOrder {
            Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DriveButton(Res.drawable.ic_skip_previous, Res.string.drive_back, Modifier.weight(1f).fillMaxHeight(), e::previous)
                DriveButton(Res.drawable.ic_replay, Res.string.car_again, Modifier.weight(1f).fillMaxHeight(), e::again)
                DriveButton(Res.drawable.ic_skip_next, Res.string.drive_next, Modifier.weight(1f).fillMaxHeight(), e::next)
            }
        }
    }
    val listen: @Composable () -> Unit = {
        if (canListen) {
            val on = state.settings.voiceDetection
            androidx.compose.material3.FilledTonalButton(
                onClick = { onVoiceDetection(!on) },
                modifier = Modifier.fillMaxWidth().height(72.dp),
            ) {
                Icon(painterResource(if (on) Res.drawable.ic_mic else Res.drawable.ic_mic_off), null, Modifier.size(28.dp))
                Text(
                    stringResource(if (on) Res.string.drive_listening_on else Res.string.drive_listening_off),
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
    }
    Surface(Modifier.fillMaxSize(), color = scheme.surface) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
            if (maxWidth > maxHeight) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    header()
                    who(Modifier.weight(1f))
                    listen()
                }
                Column(Modifier.weight(1.2f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    play(Modifier.weight(1f))
                    buttons(Modifier.weight(1f))
                }
            } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                header()
                who(Modifier.weight(1f))
                play(Modifier.height(120.dp))
                buttons(Modifier.height(104.dp))
                listen()
            }
        }
    }
}

@Composable
private fun DriveButton(icon: org.jetbrains.compose.resources.DrawableResource, label: StringResource, modifier: Modifier, onClick: () -> Unit) {
    androidx.compose.material3.FilledTonalButton(
        onClick = onClick, modifier = modifier,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(8.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), null, Modifier.size(40.dp))
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}
