package tech.dukedigital.linewise.ui.reader

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.mutableStateListOf
import tech.dukedigital.linewise.rehearsal.MaskLevel
import tech.dukedigital.linewise.model.Section
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import tech.dukedigital.linewise.ui.theme.CharacterLook
import tech.dukedigital.linewise.ui.theme.markNames
import tech.dukedigital.linewise.ui.theme.rememberLooks
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.edit.EditKind
import tech.dukedigital.linewise.edit.SessionState
import tech.dukedigital.linewise.edit.ReviewQueue
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.ImportFlag
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SungState
import tech.dukedigital.linewise.resources.*

/** Connects the reader to its controller: state, selection, snackbars with Undo and Redo. */
@Composable
fun ReaderRoute(
    memory: tech.dukedigital.linewise.ui.ReaderMemory = tech.dukedigital.linewise.ui.ReaderMemory(),
    controller: ReaderController, title: String, dark: Boolean, onBack: () -> Unit, onReview: () -> Unit, onRehearse: (ItemId?) -> Unit,
    onCast: () -> Unit, markDirections: Boolean = true, focus: ItemId? = null, selectLinesOf: CharacterId? = null,
    onProgress: () -> Unit = {},
    onShowSource: (ItemId) -> Unit = {},
    /** How the user's own lines show: null in full, else masked as in Hidden rehearsal. */
    myLines: MaskLevel? = null,
    onMyLines: (MaskLevel?) -> Unit = {},
    onRehearseSection: (Section) -> Unit = {},
    onPageOrder: (() -> Unit)? = {},
    onShare: () -> Unit = {},
    /** Respelling words from a line; null where there are no natural voices. */
    pronunciation: tech.dukedigital.linewise.ui.voices.PronunciationAccess? = null,
    /** "Import a new version…"; null hides it. */
    onNewVersion: (() -> Unit)? = null,
    /** This script's re-import: [ImportState.Running] while it reads the file, then [ImportState.Reimported]. */
    reimport: tech.dukedigital.linewise.importer.ImportState? = null,
    /** The reader has said the re-import is done, so the library need not show its card too. */
    onReimportSeen: () -> Unit = {},
) {
    LaunchedEffect(controller) { controller.open() }
    val revisions by remember(controller) { controller.revisions.revisions(controller.script) }.collectAsState(emptyList())
    val state by controller.state.collectAsState()
    val selection by controller.selection.collectAsState()
    val multi by controller.multiSelect.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    EditMessages(controller, snackbar)
    // Say when a re-import seen running here has finished; the text changing under the user is not enough.
    var sawReimport by remember { mutableStateOf(false) }
    val done = reimport as? tech.dukedigital.linewise.importer.ImportState.Reimported
    if (reimport is tech.dukedigital.linewise.importer.ImportState.Running) sawReimport = true
    val doneText = done?.let {
        if (it.toReview > 0) stringResource(Res.string.reader_reimported_review, it.toReview) else stringResource(Res.string.reader_reimported)
    }
    val reviewLabel = stringResource(Res.string.action_review)
    // The message runs in the screen's scope: clearing the import state below restarts this effect, which must not cancel it.
    val messageScope = rememberCoroutineScope()
    LaunchedEffect(done) {
        if (done == null || !sawReimport || doneText == null) return@LaunchedEffect
        sawReimport = false
        val review = done.toReview > 0
        messageScope.launch {
            val result = snackbar.showSnackbar(doneText, if (review) reviewLabel else null, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onReview()
        }
        onReimportSeen()
    }
    LaunchedEffect(focus, selectLinesOf, state != null) {
        if (state == null) return@LaunchedEffect
        // From the cast screen: select everything the character says, scrolled to the first of it.
        if (selectLinesOf != null) controller.selectAllBy(selectLinesOf) else if (focus != null) controller.select(listOf(focus))
    }
    ReaderScreen(
        pronunciation = pronunciation,
        title = title,
        state = state,
        selection = selection,
        multiSelect = multi,
        dark = dark,
        snackbar = snackbar,
        actions = controller,
        onBack = onBack,
        onReview = onReview,
        onRehearse = onRehearse,
        onCast = onCast,
        onProgress = onProgress,
        markDirections = markDirections,
        focus = focus,
        onShowSource = onShowSource,
        myLines = myLines,
        onMyLines = onMyLines,
        onRehearseSection = onRehearseSection,
        onPageOrder = onPageOrder,
        onShare = onShare,
        history = HistoryAccess(revisions, controller::rollback),
        onNewVersion = onNewVersion,
        reimporting = reimport as? tech.dukedigital.linewise.importer.ImportState.Running,
        listState = memory.list,
        collapsed = memory.collapsed,
    )
}

/** Picking an item to finish a section: its end for a new one, or a new start or end for an existing one. */
private sealed interface SectionPick {
    data class EndOfNew(val start: ItemId) : SectionPick
    data class Move(val section: Section, val start: Boolean) : SectionPick
}

/** Shows each applied, undone or redone edit as a snackbar with Undo or Redo (everything is undoable). */
@Composable
internal fun EditMessages(controller: ReaderController, snackbar: SnackbarHostState) {
    LaunchedEffect(controller) {
        controller.messages.collect { m ->
            snackbar.currentSnackbarData?.dismiss()
            val (text, action, onAction) = when (m) {
                is ReaderMessage.SectionSaved -> Triple(getString(Res.string.section_saved, m.name), null, {})
                is ReaderMessage.NoteDeleted -> Triple(getString(Res.string.note_deleted), getString(Res.string.action_undo), controller::undo)
                is ReaderMessage.HighlightsChanged -> Triple(getString(Res.string.highlight_cleared), getString(Res.string.action_undo), controller::undo)
                is ReaderMessage.SectionDeleted -> Triple(getString(Res.string.section_deleted, m.section.name), getString(Res.string.action_undo), { controller.restoreSection(m.section, m.position) })
                is ReaderMessage.Applied -> Triple(getString(kindLabel(m.edit.kind)), getString(Res.string.action_undo), controller::undo)
                is ReaderMessage.Undone -> Triple(getString(Res.string.undid, getString(kindLabel(m.edit.kind))), getString(Res.string.action_redo), controller::redo)
                is ReaderMessage.Redone -> Triple(getString(Res.string.redid, getString(kindLabel(m.edit.kind))), getString(Res.string.action_undo), controller::undo)
            }
            launch {
                if (snackbar.showSnackbar(text, action, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) onAction()
            }
        }
    }
}

internal fun kindLabel(k: EditKind): StringResource = when (k) {
    EditKind.CHANGE_SPEAKER -> Res.string.edit_change_speaker
    EditKind.EDIT_TEXT -> Res.string.edit_edit_text
    EditKind.SPLIT -> Res.string.edit_split_done
    EditKind.MERGE -> Res.string.edit_merge
    EditKind.TO_DIRECTION -> Res.string.edit_to_direction
    EditKind.TO_LINE -> Res.string.edit_to_line
    EditKind.DELETE -> Res.string.edit_delete
    EditKind.INSERT -> Res.string.edit_insert
    EditKind.MOVE -> Res.string.edit_move
    EditKind.CREATE_CHARACTER -> Res.string.edit_create_character
    EditKind.RENAME_CHARACTER -> Res.string.edit_rename_character
    EditKind.MERGE_CHARACTERS -> Res.string.edit_merge_characters
    EditKind.SET_MINE -> Res.string.edit_set_mine
    EditKind.RESOLVE_REVIEW -> Res.string.edit_resolve_review
    EditKind.SET_SUNG -> Res.string.edit_set_sung
    EditKind.SET_SKIPPED -> Res.string.edit_set_skipped
    EditKind.SET_COLOR -> Res.string.edit_set_color
    EditKind.SET_HIGHLIGHT -> Res.string.edit_set_highlight
    EditKind.SET_VOICE -> Res.string.edit_set_voice
    EditKind.REIMPORT -> Res.string.edit_reimport
    EditKind.ROLLBACK -> Res.string.edit_rollback
    EditKind.NEW_VERSION -> Res.string.edit_new_version
    EditKind.CHARACTER_TO_GROUP -> Res.string.edit_character_to_group
    EditKind.EDIT_GROUP -> Res.string.edit_group
    EditKind.CREATE_GROUP -> Res.string.edit_create_group
    EditKind.SET_GROUP_VOICE -> Res.string.edit_group_voice
    EditKind.SET_SPLIT -> Res.string.edit_split_voices
    EditKind.TO_HEADING -> Res.string.edit_to_heading
    EditKind.TO_LANES -> Res.string.edit_to_lanes
    EditKind.SEPARATE_LANES -> Res.string.edit_separate_lanes
    EditKind.SET_NOTE -> Res.string.edit_note
    EditKind.SET_MARKS -> Res.string.edit_marks
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ReaderScreen(
    title: String,
    state: SessionState?,
    selection: List<ItemId>,
    multiSelect: Boolean,
    dark: Boolean,
    snackbar: SnackbarHostState,
    actions: ReaderController,
    onBack: () -> Unit,
    onReview: () -> Unit,
    onRehearse: (ItemId?) -> Unit = {},
    onCast: () -> Unit = {},
    onProgress: () -> Unit = {},
    markDirections: Boolean = true,
    focus: ItemId? = null,
    listState: LazyListState = rememberLazyListState(),
    onShowSource: (ItemId) -> Unit = {},
    myLines: MaskLevel? = null,
    onMyLines: (MaskLevel?) -> Unit = {},
    onRehearseSection: (Section) -> Unit = {},
    onPageOrder: (() -> Unit)? = {},
    onShare: () -> Unit = {},
    /** Revision history; null hides it. */
    history: HistoryAccess? = null,
    onNewVersion: (() -> Unit)? = null,
    /** Closed outline groups; see ReaderMemory. */
    collapsed: MutableList<String> = remember { mutableStateListOf() },
    pronunciation: tech.dukedigital.linewise.ui.voices.PronunciationAccess? = null,
    /** A re-import of this script under way: shown as a strip with its progress under the top bar. */
    reimporting: tech.dukedigital.linewise.importer.ImportState.Running? = null,
    /** Opens with search under way for this text (screenshots). */
    initialSearch: String? = null,
) {
    val sections by actions.sections.collectAsState()
    val notes by actions.notes.collectAsState()
    val highlights by actions.highlights.collectAsState()
    var notesList by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    val reduceMotion = tech.dukedigital.linewise.ui.LocalReduceMotion.current
    // Where each section starts and ends in the list (overlapping sections stack their markers).
    val sectionMarks = remember(state?.doc, sections) { SectionMarks.of(state?.doc, sections) }
    var pick by remember { mutableStateOf<SectionPick?>(null) }
    /** A new section's ends, waiting for its name. */
    var naming by remember { mutableStateOf<Pair<ItemId, ItemId>?>(null) }
    var renaming by remember { mutableStateOf<Section?>(null) }
    BackHandler(enabled = pick != null) { pick = null }
    fun startNewSection() {
        val bounds = actions.selectionBounds() ?: return
        if (bounds.first == bounds.second) { pick = SectionPick.EndOfNew(bounds.first); actions.clearSelection() } else naming = bounds
    }
    fun picked(id: ItemId) {
        when (val p = pick) {
            is SectionPick.EndOfNew -> naming = p.start to id
            is SectionPick.Move -> actions.moveSectionEnd(p.section, id, p.start)
            null -> {}
        }
        pick = null
    }
    // Lines the user tapped to see while their lines are hidden; hiding again (or another level) covers them up.
    val revealed = remember(myLines) { mutableStateListOf<ItemId>() }
    var viewSheet by remember { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf<ReaderSheet?>(null) }
    val doc = state?.doc
    val looks = rememberLooks(doc, dark)
    val marked = remember(looks, markDirections) { if (markDirections) looks.values.filter { it.highlight != null } else emptyList() }

    BackHandler(enabled = selection.isNotEmpty()) { actions.clearSelection() }

    // Search within the script: every match highlighted, the current one stronger, and next
    // and previous scroll to each in turn.
    var searching by remember { mutableStateOf(initialSearch != null) }
    var query by remember { mutableStateOf(initialSearch ?: "") }
    var wholeWords by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val hits = remember(doc, query, wholeWords) { if (doc == null) emptyList() else ReaderSearch.find(doc, query, wholeWords) }
    var current by remember(query, wholeWords) { mutableStateOf(0) }
    if (current >= hits.size && hits.isNotEmpty()) current = hits.size - 1
    val found = remember(hits, current, searching) { if (searching) ReaderSearch.byItem(hits, current) else emptyMap() }
    val currentHit = if (searching) hits.getOrNull(current) else null
    fun closeSearch() { searching = false; query = "" }
    BackHandler(enabled = searching && selection.isEmpty()) { closeSearch() }
    val leadIn = with(androidx.compose.ui.platform.LocalDensity.current) { 96.dp.roundToPx() }
    suspend fun scrollTo(id: ItemId) {
        val i = doc?.topLevel(id)?.let { doc.indexOf(it.item.id) } ?: return
        // The line itself near the top, with a strip of what leads into it above. (Two items above, as before, could
        // put a short line below the screen when those two were long speeches.)
        // One movement: a negative offset stops that far above the line.
        if (reduceMotion) listState.scrollToItem(i, -leadIn) else listState.animateScrollToItem(i, -leadIn)
    }
    LaunchedEffect(currentHit) { currentHit?.let { scrollTo(it.item) } }

    // A multi-selection pages the same way, in script order (for example all of one character's lines).
    val selectedInOrder = remember(doc, selection) {
        if (doc == null) emptyList() else selection.sortedWith(compareBy<ItemId> { doc.indexOf(doc.topLevel(it)?.item?.id ?: it) }.thenBy { doc.indexOf(it) })
    }
    var selectionAt by remember(selection) { mutableStateOf<Int?>(null) }
    fun stepSelection(by: Int) {
        if (selectedInOrder.isEmpty()) return
        val next = ((selectionAt ?: if (by > 0) -1 else 0) + by).mod(selectedInOrder.size)
        selectionAt = next
        scope.launch { scrollTo(selectedInOrder[next]) }
    }
    LaunchedEffect(focus, doc != null) {
        // A line inside a side-by-side block scrolls to its block.
        val f = focus ?: return@LaunchedEffect
        if (doc == null) return@LaunchedEffect
        val i = doc.topLevel(f)?.let { doc.indexOf(it.item.id) } ?: return@LaunchedEffect
        // A request, applied at the next layout. scrollToItem forces a layout pass on the spot, and a scene that runs
        // effects while it measures (the desktop test scenes on CI, 2026-12-04 and -05, even after waiting a frame)
        // refuses that with "performMeasureAndLayout called during measure layout".
        listState.requestScrollToItem(i, -leadIn)
    }
    // Opened on one of the selected lines ("Show their lines", whose selection arrives after the screen opens):
    // paging starts there, and that line is marked as the current one.
    val openedOn = remember { focus }
    LaunchedEffect(selectedInOrder) {
        if (selectionAt == null && selectedInOrder.size > 1) selectedInOrder.indexOf(openedOn).takeIf { it >= 0 }?.let { selectionAt = it }
    }
    // The selected line that paging is on, marked more strongly than the rest of the selection.
    val currentLine = if (selectedInOrder.size > 1) selectionAt?.let { selectedInOrder.getOrNull(it) } else null

    val wide = tech.dukedigital.linewise.ui.Adaptive.windowWidth() >= tech.dukedigital.linewise.ui.Adaptive.EXPANDED
    var outlineShown by remember { mutableStateOf(true) }
    val outline: @Composable ColumnScope.() -> Unit = {
            run {
                Text(stringResource(Res.string.outline_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(24.dp))
                val headings = doc?.items?.withIndex()?.filter { it.value.item is Item.Heading }.orEmpty()
                if (headings.isEmpty()) Text(stringResource(Res.string.outline_empty), modifier = Modifier.padding(horizontal = 24.dp))
                // Collapsible groups: a heading with lower-level headings under it (acts over scenes, scenes over
                // songs) can be closed. Scripts without acts simply start at scenes.
                val rows = remember(headings, collapsed.toList()) { OutlineRow.visible(headings, collapsed) }
                fun toggle(key: String) { if (key in collapsed) collapsed.remove(key) else collapsed.add(key) }
                LazyColumn {
                    items(rows, key = { it.heading.id.value }) { row ->
                        val hd = row.heading
                        NavigationDrawerItem(
                            icon = {
                                if (row.hasChildren) {
                                    val open = hd.id.value !in collapsed
                                    IconButton(onClick = { toggle(hd.id.value) }, modifier = Modifier.size(48.dp)) {
                                        Icon(painterResource(if (open) Res.drawable.ic_expand_less else Res.drawable.ic_expand_more),
                                            stringResource(if (open) Res.string.outline_collapse else Res.string.outline_expand, hd.title))
                                    }
                                } else Spacer(Modifier.size(48.dp))
                            },
                            label = { Text((if (hd.level == HeadingLevel.SONG) "♪ " else "") + hd.title) },
                            selected = false,
                            onClick = { scope.launch { drawer.close(); listState.animateScrollToItem(row.index) } },
                            badge = {
                                RowMenu(hd.title, listOf(stringResource(Res.string.section_from_heading) to {
                                    actions.headingBounds(hd.id)?.let { naming = it }
                                    scope.launch { drawer.close() }
                                }))
                            },
                            modifier = Modifier.padding(start = (4 + 16 * row.depth).dp, end = 12.dp),
                        )
                    }
                    // User-defined sections (the outline lists acts, scenes, songs and Sections).
                    item(key = "sections-title") {
                        val open = tech.dukedigital.linewise.ui.ReaderMemory.SECTIONS_GROUP !in collapsed
                        val label = stringResource(Res.string.sections_title)
                        Row(
                            Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp)
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) { toggle(tech.dukedigital.linewise.ui.ReaderMemory.SECTIONS_GROUP) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                Icon(painterResource(if (open) Res.drawable.ic_expand_less else Res.drawable.ic_expand_more),
                                    stringResource(if (open) Res.string.outline_collapse else Res.string.outline_expand, label))
                            }
                            Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    val sectionsOpen = tech.dukedigital.linewise.ui.ReaderMemory.SECTIONS_GROUP !in collapsed
                    if (sectionsOpen && sections.isEmpty()) item(key = "sections-none") {
                        Text(stringResource(Res.string.section_none), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 28.dp))
                    }
                    if (sectionsOpen) items(sections, key = { "section-" + it.id.value }) { sec ->
                        val range = doc?.let { tech.dukedigital.linewise.model.Sections.range(it, sec) }
                        NavigationDrawerItem(
                            label = { Text(sec.name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                            selected = false,
                            onClick = { scope.launch { drawer.close(); range?.let { listState.animateScrollToItem(it.first) } } },
                            badge = {
                                RowMenu(sec.name, listOf(
                                    stringResource(Res.string.section_rehearse) to { scope.launch { drawer.close() }; onRehearseSection(sec) },
                                    stringResource(Res.string.section_rename) to { renaming = sec },
                                    stringResource(Res.string.section_change_start) to { scope.launch { drawer.close() }; pick = SectionPick.Move(sec, true) },
                                    stringResource(Res.string.section_change_end) to { scope.launch { drawer.close() }; pick = SectionPick.Move(sec, false) },
                                    stringResource(Res.string.section_delete) to { actions.deleteSection(sec) },
                                ))
                            },
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp),
                        )
                    }
                }
            }
    }
    val content: @Composable () -> Unit = {
        Scaffold(
            topBar = {
              Column {
                if (searching) SearchBar(
                    query = query, onQuery = { query = it },
                    wholeWords = wholeWords, onWholeWords = { wholeWords = it },
                    position = if (hits.isEmpty()) null else current + 1, total = hits.size,
                    onPrevious = { if (hits.isNotEmpty()) current = (current - 1).mod(hits.size) },
                    onNext = { if (hits.isNotEmpty()) current = (current + 1).mod(hits.size) },
                    onClose = ::closeSearch,
                    autoFocus = initialSearch == null,
                ) else TopAppBar(
                    title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) }
                    },
                    actions = {
                        IconButton(onClick = { searching = true }) { Icon(painterResource(Res.drawable.ic_search), stringResource(Res.string.reader_search)) }
                        IconButton(onClick = { if (wide) outlineShown = !outlineShown else scope.launch { drawer.open() } }) { Icon(painterResource(Res.drawable.ic_menu), stringResource(Res.string.action_outline)) }
                        // Reading options; the crossed-out eye says the user's lines are hidden.
                        IconButton(onClick = { viewSheet = true }) {
                            Icon(painterResource(if (myLines != null) Res.drawable.ic_visibility_off else Res.drawable.ic_visibility), stringResource(Res.string.action_view_options))
                        }
                        Box {
                            IconButton(onClick = { overflow = true }) { Icon(painterResource(Res.drawable.ic_more_vert), stringResource(Res.string.action_more_options)) }
                            DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                                // Each edit's snackbar offers Undo straight away; these reach older edits.
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_undo_edit)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_undo), null) },
                                    enabled = state?.undo != null,
                                    onClick = { overflow = false; actions.undo() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_redo_edit)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_redo), null) },
                                    enabled = state?.redo != null,
                                    onClick = { overflow = false; actions.redo() },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_cast)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_group), null) },
                                    onClick = { overflow = false; onCast() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_progress)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_trending_up), null) },
                                    onClick = { overflow = false; onProgress() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_notes)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_sticky_note), null) },
                                    onClick = { overflow = false; notesList = true },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_share)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_share), null) },
                                    onClick = { overflow = false; onShare() },
                                )
                                if (onNewVersion != null) DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_new_version)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_upload_file), null) },
                                    onClick = { overflow = false; onNewVersion() },
                                )
                                if (history != null) DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_history)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_history), null) },
                                    onClick = { overflow = false; historyOpen = true },
                                )
                                if (onPageOrder != null) DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.action_page_order)) },
                                    leadingIcon = { Icon(painterResource(Res.drawable.ic_reorder), null) },
                                    onClick = { overflow = false; onPageOrder() },
                                )
                            }
                        }
                    },
                )
                reimporting?.let { r ->
                    // Reading the file again takes a while; edits made meanwhile are kept by the merge.
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                        Column(Modifier.fillMaxWidth()) {
                            if (r.counting) androidx.compose.material3.LinearProgressIndicator(
                                progress = { r.page.toFloat() / r.pages }, modifier = Modifier.fillMaxWidth(),
                            ) else androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                when {
                                    r.processing -> stringResource(Res.string.import_processing)
                                    r.pages > 0 -> stringResource(Res.string.reader_reimporting_pages, r.page, r.pages)
                                    else -> stringResource(Res.string.reader_reimporting)
                                },
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
                pick?.let { p ->
                    // Picking a section end: say what a tap will do, with a way out.
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(when (p) {
                                    is SectionPick.EndOfNew -> Res.string.section_pick_end
                                    is SectionPick.Move -> if (p.start) Res.string.section_pick_new_start else Res.string.section_pick_new_end
                                }),
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                            )
                            TextButton(onClick = { pick = null }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer)) { Text(stringResource(Res.string.section_cancel)) }
                        }
                    }
                }
              }
            },
            bottomBar = {
                if (selection.isNotEmpty() && doc != null) {
                    SelectionBar(doc, selection, onAction = { sheet = it }, actions = actions, onShowSource = onShowSource, canRespell = pronunciation != null,
                        position = selectionAt?.let { it + 1 }, onStep = ::stepSelection,
                        onNewSection = ::startNewSection, onHeadingSection = { h -> actions.headingBounds(h)?.let { naming = it } })
                } else if (state != null && openReviewCount(state) > 0) {
                    ReviewBar(openReviewCount(state), onReview)
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
            // Rehearse is the screen's main action, at thumb reach. With one line selected it starts there.
            floatingActionButton = {
                // Named on the button itself: Material hides the extended button's label from screen readers.
                val rehearseLabel = stringResource(if (selection.size == 1) Res.string.rehearse_from_here else Res.string.action_rehearse)
                if (doc != null && selection.size <= 1) androidx.compose.material3.ExtendedFloatingActionButton(
                    onClick = { onRehearse(selection.singleOrNull()) },
                    icon = { Icon(painterResource(Res.drawable.ic_play_arrow), null) },
                    text = { Text(rehearseLabel) },
                    modifier = Modifier.semantics { contentDescription = rehearseLabel },
                )
            },
        ) { padding ->
            if (doc == null) return@Scaffold
            // The script at a readable measure, centred; the margins still scroll it.
            BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = tech.dukedigital.linewise.ui.Adaptive.side(maxWidth, tech.dukedigital.linewise.ui.Adaptive.READING)
            CompositionLocalProvider(LocalCurrentLine provides currentLine) {
            tech.dukedigital.linewise.ui.ScriptText {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = side, end = side, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 96.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(doc.items, key = { _, p -> p.item.id.value }) { index, p ->
                  // Edits (move, insert, delete, merge) slide lines into place, unless motion is reduced.
                  Column(if (reduceMotion) Modifier else Modifier.animateItem()) {
                    val item = p.item
                    // Section markers live inside the item's row, so list indices still match script order.
                    sectionMarks.starts[index]?.forEach { sec -> SectionStart(sec, onRehearse = { onRehearseSection(sec) }) }
                    val pickStart = (pick as? SectionPick.EndOfNew)?.start
                    val selected = item.id in selection || item.id == pickStart
                    // The user's own lines, masked as in Hidden rehearsal until tapped.
                    val masked = if (myLines != null && item is Item.Line && item.id !in revealed && item.id != currentHit?.item &&
                        item.speaker.members.any { m -> doc.character(m)?.isMine == true }
                    ) tech.dukedigital.linewise.rehearsal.RehearsalPlan.mask(item.text, myLines) else null
                    ItemRow(
                        item = item,
                        note = notes[item.id],
                        marks = if (masked != null) emptyList() else marksOf(highlights, item),
                        found = found[item.id].orEmpty(),
                        foundOf = { id -> found[id].orEmpty() },
                        onNote = { sheet = ReaderSheet.Note(item.id) },
                        noteOf = { id -> notes[id] },
                        marksOf = { line -> marksOf(highlights, line) },
                        onLaneNote = { line -> sheet = ReaderSheet.Note(line.id) },
                        selected = selected,
                        speakers = { line -> line.speaker.members.mapNotNull { m -> looks[m] } },
                        marked = marked,
                        masked = masked,
                        maskOf = { line ->
                            if (myLines != null && line.id !in revealed && line.id != currentHit?.item && line.speaker.members.any { m -> doc.character(m)?.isMine == true })
                                tech.dukedigital.linewise.rehearsal.RehearsalPlan.mask(line.text, myLines) else null
                        },
                        laneSelected = { id -> id in selection },
                        onLaneTap = { line ->
                            val hidden = myLines != null && line.id !in revealed && line.speaker.members.any { m -> doc.character(m)?.isMine == true }
                            when {
                                pick != null -> picked(item.id)
                                hidden && !multiSelect && selection.isEmpty() -> revealed += line.id
                                else -> actions.tap(line.id)
                            }
                        },
                        onLaneLongPress = { line -> actions.longPress(line.id) },
                        // A tap shows a hidden line; while selecting, taps select as usual.
                        onTap = {
                            when {
                                pick != null -> picked(item.id)
                                masked != null && !multiSelect && selection.isEmpty() -> revealed += item.id
                                else -> actions.tap(item.id)
                            }
                        },
                        onLongPress = { actions.longPress(item.id) },
                    )
                    sectionMarks.ends[index]?.forEach { sec -> SectionEnd(sec) }
                  }
                }
            }
            }
            }
            }
        }
    }
    // Wide windows: the outline stays open beside the script, and the menu button hides it.
    if (wide) Row(Modifier.fillMaxSize()) {
        if (outlineShown) {
            PermanentDrawerSheet(Modifier.width(320.dp)) { outline() }
            VerticalDivider()
        }
        Box(Modifier.weight(1f)) { content() }
    } else ModalNavigationDrawer(drawerState = drawer, drawerContent = { ModalDrawerSheet { outline() } }) { content() }

    if (notesList && doc != null) NotesListSheet(
        doc, notes,
        onOpen = { id -> notesList = false; actions.select(listOf(id)); doc.topLevel(id)?.let { p -> scope.launch { listState.animateScrollToItem((doc.indexOf(p.item.id) - 1).coerceAtLeast(0)) } } },
        onDeleteOrphan = { n -> actions.setNote(n.item, "") },
        onDismiss = { notesList = false },
    )
    if (historyOpen && history != null) HistorySheet(history, onDismiss = { historyOpen = false })
    if (viewSheet) ViewSheet(myLines, onChange = onMyLines, onDismiss = { viewSheet = false })
    naming?.let { (a, b) ->
        tech.dukedigital.linewise.ui.library.RenameSheet(
            current = actions.suggestSectionName(a),
            title = Res.string.section_name_title, label = Res.string.section_name_label,
            onDone = { name -> naming = null; actions.createSection(name ?: "", a, b) },
            onCancel = { naming = null },
        )
    }
    renaming?.let { sec ->
        tech.dukedigital.linewise.ui.library.RenameSheet(
            current = sec.name, title = Res.string.section_rename_title, label = Res.string.section_name_label,
            onDone = { name -> renaming = null; if (name != null) actions.renameSection(sec, name) },
        )
    }

    when (val s = sheet) {
        null -> {}
        is ReaderSheet.Speaker -> SpeakerSheet(
            cast = doc?.characters?.map { it.character }.orEmpty(),
            current = s.current,
            onApply = { chosen -> sheet = null; ReaderController.speakerFor(chosen)?.let { if (s.toLine) actions.toLine(it) else actions.changeSpeaker(it) } },
            onCreate = { name -> sheet = null; actions.createCharacterAndAssign(name) },
            onDismiss = { sheet = null },
            groups = doc?.groups?.map { it.group }.orEmpty(),
            onGroup = { g -> sheet = null; tech.dukedigital.linewise.edit.Editor.groupSpeaker(g).let { if (s.toLine) actions.toLine(it) else actions.changeSpeaker(it) } },
        )
        is ReaderSheet.Note -> NoteSheet(
            itemText = tech.dukedigital.linewise.model.Annotations.textOf(doc?.item(s.item)) ?: (doc?.item(s.item) as? Item.Heading)?.title,
            current = notes[s.item],
            onDone = { text -> sheet = null; if (text != null) actions.setNote(s.item, text) },
        )
        is ReaderSheet.Highlight -> tech.dukedigital.linewise.model.Annotations.textOf(doc?.item(s.item))?.let { text ->
            HighlightSheet(text, highlights[s.item].orEmpty(), onMark = { r, c -> actions.mark(s.item, r, c) }, onDismiss = { sheet = null })
        }
        is ReaderSheet.Words -> pronunciation?.let { p -> tech.dukedigital.linewise.ui.voices.LineWordsSheet(s.text, p, onDismiss = { sheet = null }) }
        is ReaderSheet.EditText -> EditTextSheet(
            item = s.item,
            onDone = { text -> sheet = null; if (text != null) actions.editText(s.item.id, text) },
            onSplit = { offset -> sheet = null; actions.split(s.item.id, offset) },
        )
        is ReaderSheet.Insert -> InsertSheet(
            after = s.after,
            defaultSpeaker = s.speaker,
            onDone = { text, speaker, heading -> sheet = null; if (text != null) actions.insertAfter(s.after, text, speaker, heading) },
        )
    }
}

/** Which bottom sheet is open. */
internal sealed interface ReaderSheet {
    data class Speaker(val current: Set<CharacterId>, val toLine: Boolean) : ReaderSheet
    data class EditText(val item: Item) : ReaderSheet
    data class Insert(val after: ItemId, val speaker: tech.dukedigital.linewise.model.SpeakerRef?) : ReaderSheet
    /** The words of one line or direction, to respell one. */
    data class Words(val text: String) : ReaderSheet
    /** The note on one item. */
    data class Note(val item: ItemId) : ReaderSheet
    /** Highlighting words of one line or direction. */
    data class Highlight(val item: ItemId) : ReaderSheet
}


private fun openReviewCount(state: SessionState): Int = ReviewQueue.open(state).size

private fun headingMenuLabel(level: HeadingLevel) = when (level) {
    HeadingLevel.ACT -> Res.string.action_to_act
    HeadingLevel.SCENE -> Res.string.action_to_scene
    HeadingLevel.SONG -> Res.string.action_to_song
}

/** An item's highlights placed in its current text. */
private fun marksOf(highlights: Map<ItemId, List<tech.dukedigital.linewise.model.Highlight>>, item: Item) =
    highlights[item.id]?.let { h -> tech.dukedigital.linewise.model.Annotations.textOf(item)?.let { tech.dukedigital.linewise.model.Annotations.placed(h, it) } }.orEmpty()

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    item: Item,
    note: tech.dukedigital.linewise.model.Note? = null,
    /** The user's highlights in this item's text. */
    marks: List<Pair<IntRange, tech.dukedigital.linewise.model.HighlightColor>> = emptyList(),
    /** Search matches in this item's text, each with whether it is the current one. */
    found: List<Pair<IntRange, Boolean>> = emptyList(),
    foundOf: (ItemId) -> List<Pair<IntRange, Boolean>> = { emptyList() },
    onNote: () -> Unit = {},
    /** For a parallel block: each lane line's note and highlights, and a tap on a lane line's note. */
    noteOf: (ItemId) -> tech.dukedigital.linewise.model.Note? = { null },
    marksOf: (Item.Line) -> List<Pair<IntRange, tech.dukedigital.linewise.model.HighlightColor>> = { emptyList() },
    onLaneNote: (Item.Line) -> Unit = {},
    selected: Boolean,
    speakers: (Item.Line) -> List<CharacterLook>,
    marked: List<CharacterLook>,
    masked: String? = null,
    /** For a parallel block: each lane line's masked text, or null when shown in full. */
    maskOf: (Item.Line) -> String? = { null },
    /** For a parallel block: whether a line inside it is selected, and taps and long presses on such a line. */
    laneSelected: (ItemId) -> Boolean = { false },
    onLaneTap: (Item.Line) -> Unit = {},
    onLaneLongPress: (Item.Line) -> Unit = {},
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val findStyle = foundStyles()
    val unsure = item.import.flags.any { it == ImportFlag.LOW_CONFIDENCE_CUE || it == ImportFlag.UNSURE_ON_STAGE || it == ImportFlag.PROVISIONAL_SPEAKER }
    val names = (item as? Item.Line)?.let(speakers).orEmpty()
    // A line is highlighted when any of its speakers is; the first highlighted speaker colours the card, and
    // each highlighted speaker gets a stripe down its edge (two roles of yours on one line: two stripes).
    val highlights = names.mapNotNull { it.highlight }
    val highlight = highlights.firstOrNull()
    val skipped = (item as? Item.Line)?.skipped == true
    val current = selected && LocalCurrentLine.current == item.id
    val currentLabel = stringResource(Res.string.reader_current_line)
    val highContrast = tech.dukedigital.linewise.ui.theme.LocalHighContrast.current
    // Spoken and sung lines are cards; highlighted characters' lines stand out (by default, the user's own, in
    // the accent colour). Directions and headings stay plain text so dialogue is easy to scan. Selection is an
    // outline, so a selected highlighted line still reads as highlighted.
    val carded = item is Item.Line || item is Item.Unclassified || item is Item.ParallelBlock
    val scheme = MaterialTheme.colorScheme
    val container = when {
        item is Item.Unclassified -> scheme.errorContainer
        highlight != null -> highlight.container
        // A plain card must be visible as a card: the outline (below) does that, at about 1.6:1 (light) and 2:1
        // (dark) against the page. The fill stays quiet so highlighted lines stand apart from plain ones.
        carded -> scheme.surfaceContainer
        selected -> scheme.secondaryContainer
        else -> Color.Transparent
    }
    val content = when {
        item is Item.Unclassified -> scheme.onErrorContainer
        highlight != null -> highlight.content
        else -> scheme.onSurface
    }
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(12.dp),
        border = when {
            // The line paging is on: a heavier outline in the colour of the current search match.
            current && carded -> androidx.compose.foundation.BorderStroke(4.dp, scheme.tertiary)
            // High contrast: selection in the text colour, heavier, so it is not taken for a highlighted line's outline.
            selected && carded && highContrast -> androidx.compose.foundation.BorderStroke(4.dp, scheme.onSurface)
            selected && carded -> androidx.compose.foundation.BorderStroke(2.dp, scheme.primary)
            // High contrast: a highlighted line keeps a plain card, outlined in the character's colour beside its stripe.
            highContrast && carded && highlight != null -> androidx.compose.foundation.BorderStroke(2.dp, highlight.bar)
            carded && highlight == null && item !is Item.Unclassified -> androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant)
            else -> null
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = if (carded) 3.dp else 1.dp)
            // Skipped lines stay readable but step back, so the rehearsed lines stand out.
            .alpha(if (skipped) 0.5f else 1f),
    ) {
    Box(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (highlights.isEmpty()) return@drawBehind
                val w = 5.dp.toPx()
                val h = size.height / highlights.size
                // At the start of the line: the right edge in a right-to-left language.
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f
                highlights.forEachIndexed { k, hl -> drawRect(hl.bar, topLeft = Offset(x, h * k), size = Size(w, h)) }
            }
            // On the tappable node, where the row's text merges: acts, scenes and songs are headings, so a screen
            // reader can move through the script by them.
            .semantics { this.selected = selected; if (current) stateDescription = currentLabel; if (item is Item.Heading) heading() }
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(horizontal = 12.dp, vertical = if (carded) 10.dp else 6.dp),
    ) {
      Column {
        when (item) {
            is Item.Heading -> Text(
                (if (item.level == HeadingLevel.SONG) "♪ " else "").let { prefix ->
                    androidx.compose.ui.text.AnnotatedString(prefix + item.title).withFound(found.map { (r, c) -> (r.first + prefix.length..r.last + prefix.length) to c }, findStyle)
                },
                style = when (item.level) {
                    HeadingLevel.ACT -> MaterialTheme.typography.headlineSmall
                    HeadingLevel.SCENE -> MaterialTheme.typography.titleLarge
                    HeadingLevel.SONG -> MaterialTheme.typography.titleMedium
                },
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = if (item.level == HeadingLevel.SONG) 4.dp else 16.dp),
            )
            is Item.Direction -> Text(
                (if (marked.isEmpty()) androidx.compose.ui.text.AnnotatedString(item.text) else markNames(item.text, item.mentions, marked)).withMarks(marks).withFound(found, findStyle),
                style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp),
            )
            is Item.Line -> Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Each name in its own colour; the name is always written, so colour is never the only signal.
                    val you = stringResource(Res.string.reader_you)
                    Text(
                        buildAnnotatedString {
                            if (names.isEmpty()) append(item.speaker.printed)
                            names.forEachIndexed { i, n ->
                                if (i > 0) append(", ")
                                // On a highlighted card the card's own text colour: other colours could clash with it.
                                withStyle(SpanStyle(color = if (highlight != null) content else n.text)) { append(n.character.name) }
                                if (n.character.isMine) append(" $you")
                            }
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (item.sung == SungState.SUNG) {
                        val sung = stringResource(Res.string.reader_sung)
                        Text("♪", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.semantics { contentDescription = sung })
                    }
                    if (skipped) Text(stringResource(Res.string.reader_skipped), style = MaterialTheme.typography.labelSmall)
                    if (unsure) {
                        val label = stringResource(Res.string.reader_unsure)
                        Badge(containerColor = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.semantics { contentDescription = label }) { Text("?") }
                    }
                }
                val muted = if (highlight != null) content.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                val hiddenLabel = stringResource(Res.string.reader_hidden_line)
                if (masked != null) Text(
                    masked, style = MaterialTheme.typography.bodyLarge, color = muted,
                    modifier = Modifier.semantics { contentDescription = hiddenLabel },
                ) else Text(
                    buildAnnotatedString {
                        var at = 0
                        for (span in item.parentheticals.sortedBy { it.start }) {
                            if (span.start < at || span.end > item.text.length) continue
                            append(item.text.substring(at, span.start))
                            withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = muted)) { append(item.text.substring(span.start, span.end)) }
                            at = span.end
                        }
                        append(item.text.substring(at))
                    }.withMarks(marks).withFound(found, findStyle),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            is Item.Unclassified -> Column {
                Text(stringResource(Res.string.reader_unplaced), style = MaterialTheme.typography.labelMedium)
                Text(androidx.compose.ui.text.AnnotatedString(item.text).withFound(found, findStyle), style = MaterialTheme.typography.bodyMedium)
            }
            is Item.ParallelBlock -> LaneBlock(item, speakers, maskOf, laneSelected, onLaneTap, onLaneLongPress, noteOf, marksOf, onLaneNote, foundOf)
        }
        if (note != null) NoteUnder(note, onNote, contentColor = if (highlight != null) content.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    }
}

/**
 * Lines printed side by side (parallel blocks): stacked under their column labels on a phone,
 * side by side from 600 dp. Each line shows its speakers in their colours, a highlighted speaker's line stands
 * out, and the user's own lines are masked like any other line of theirs.
 */
@Composable
internal fun LaneBlock(
    block: Item.ParallelBlock,
    speakers: (Item.Line) -> List<CharacterLook>,
    maskOf: (Item.Line) -> String?,
    selected: (ItemId) -> Boolean = { false },
    onTap: (Item.Line) -> Unit = {},
    onLongPress: (Item.Line) -> Unit = {},
    noteOf: (ItemId) -> tech.dukedigital.linewise.model.Note? = { null },
    marksOf: (Item.Line) -> List<Pair<IntRange, tech.dukedigital.linewise.model.HighlightColor>> = { emptyList() },
    onNote: (Item.Line) -> Unit = {},
    foundOf: (ItemId) -> List<Pair<IntRange, Boolean>> = { emptyList() },
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 600.dp
        val rule = MaterialTheme.colorScheme.outlineVariant
        val lanes: @Composable (Modifier) -> Unit = { laneModifier ->
            block.lanes.forEachIndexed { k, lane ->
                Column(
                    laneModifier
                        .padding(top = if (!wide && k > 0) 12.dp else 0.dp)
                        // Stacked, a rule down each column's edge keeps it one voice among several.
                        .then(if (wide) Modifier else Modifier.drawBehind {
                            val w = 2.dp.toPx()
                            val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f
                            drawRect(rule, topLeft = Offset(x, 0f), size = Size(w, size.height))
                        }.padding(start = 10.dp)),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // The speakers head the column, and again only where a cue inside it changes who sings.
                    lane.lines.forEachIndexed { i, line ->
                        val names = speakers(line)
                        val changed = i == 0 || line.speaker.members != lane.lines[i - 1].speaker.members
                        LaneLine(line, names, if (changed) (lane.label.takeIf { names.isEmpty() } ?: line.speaker.printed) else null,
                            maskOf(line), selected(line.id), { onTap(line) }, { onLongPress(line) },
                            noteOf(line.id), if (maskOf(line) == null) marksOf(line) else emptyList(), { onNote(line) }, foundOf(line.id))
                    }
                }
            }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { lanes(Modifier.weight(1f)) }
        else Column {
            Text(stringResource(Res.string.reader_lanes_together), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            lanes(Modifier)
        }
    }
}

/** One line in a column. [heading] is set when the line starts the column or changes speaker: then names show. */
@Composable
private fun LaneLine(
    line: Item.Line,
    names: List<CharacterLook>,
    heading: String?,
    masked: String?,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    note: tech.dukedigital.linewise.model.Note? = null,
    marks: List<Pair<IntRange, tech.dukedigital.linewise.model.HighlightColor>> = emptyList(),
    onNote: () -> Unit = {},
    found: List<Pair<IntRange, Boolean>> = emptyList(),
) {
    val highlight = names.firstNotNullOfOrNull { it.highlight }
    val scheme = MaterialTheme.colorScheme
    val you = stringResource(Res.string.reader_you)
    val hiddenLabel = stringResource(Res.string.reader_hidden_line)
    val currentLabel = stringResource(Res.string.reader_current_line)
    val current = selected && LocalCurrentLine.current == line.id
    Surface(
        color = highlight?.container ?: Color.Transparent,
        contentColor = highlight?.content ?: scheme.onSurface,
        shape = RoundedCornerShape(8.dp),
        // Selected like any line: an outline, so a highlighted line still reads as highlighted.
        border = when {
            current -> androidx.compose.foundation.BorderStroke(4.dp, scheme.tertiary)
            selected -> androidx.compose.foundation.BorderStroke(2.dp, scheme.primary)
            else -> null
        },
        modifier = Modifier.fillMaxWidth().alpha(if (line.skipped) 0.5f else 1f)
            .semantics { this.selected = selected; if (current) stateDescription = currentLabel }
            .combinedClickable(onClick = onTap, onLongClick = onLongPress),
    ) {
        val padded = highlight != null || selected
        Column(Modifier.padding(horizontal = if (padded) 8.dp else 0.dp, vertical = if (padded) 6.dp else 0.dp)) {
            if (heading != null) Text(
                buildAnnotatedString {
                    if (names.isEmpty()) append(heading)
                    names.forEachIndexed { i, n ->
                        if (i > 0) append(", ")
                        withStyle(SpanStyle(color = if (highlight != null) highlight.content else n.text)) { append(n.character.name) }
                        if (n.character.isMine) append(" $you")
                    }
                    if (line.sung == SungState.SUNG) append("  ♪")
                },
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.semantics { heading() },
            )
            if (masked != null) Text(masked, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = hiddenLabel })
            else Text(androidx.compose.ui.text.AnnotatedString(line.text).withMarks(marks).withFound(found, foundStyles()), style = MaterialTheme.typography.bodyMedium)
            if (note != null) NoteUnder(note, onNote, contentColor = highlight?.content?.copy(alpha = 0.85f) ?: scheme.onSurfaceVariant)
        }
    }
}

/** The contextual action bar at thumb reach. */
@Composable
private fun SelectionBar(
    doc: tech.dukedigital.linewise.edit.ScriptDocument,
    selection: List<ItemId>,
    onAction: (ReaderSheet) -> Unit,
    actions: ReaderController,
    onShowSource: (ItemId) -> Unit,
    onNewSection: () -> Unit,
    onHeadingSection: (ItemId) -> Unit,
    canRespell: Boolean = false,
    /** Which selected item was last paged to (1-based), and paging through them; shown from two selected. */
    position: Int? = null,
    onStep: (Int) -> Unit = {},
) {
    val items = selection.mapNotNull { doc.item(it) }
    val lines = items.filterIsInstance<Item.Line>()
    val single = items.singleOrNull()
    // Lines inside side-by-side columns take speaker, text, delete, skip and sung edits, but not merging or moving.
    val inLanes = selection.any { doc.blockOf(it) != null }
    var more by remember { mutableStateOf(false) }
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = actions::clearSelection) { Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.action_clear_selection)) }
                Text(
                    if (position != null) org.jetbrains.compose.resources.pluralStringResource(Res.plurals.selection_position, items.size, position, items.size) else org.jetbrains.compose.resources.pluralStringResource(Res.plurals.selection_count, items.size, items.size),
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                )
                if (items.size >= 2) {
                    IconButton(onClick = { onStep(-1) }) { Icon(painterResource(Res.drawable.ic_expand_less), stringResource(Res.string.selection_previous)) }
                    IconButton(onClick = { onStep(1) }) { Icon(painterResource(Res.drawable.ic_expand_more), stringResource(Res.string.selection_next)) }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
                if (lines.isNotEmpty()) TextButton(onClick = {
                    onAction(ReaderSheet.Speaker(lines.flatMap { it.speaker.members }.toSet(), toLine = false))
                }) { Text(stringResource(Res.string.action_speaker)) }
                if (single != null && single !is Item.ParallelBlock) TextButton(onClick = { onAction(ReaderSheet.EditText(single)) }) {
                    Text(stringResource(Res.string.action_edit))
                }
                // Notes and highlights: the user's own marks, not edits to the script.
                if (single != null && single !is Item.ParallelBlock) TextButton(onClick = { onAction(ReaderSheet.Note(single.id)) }) {
                    Text(stringResource(Res.string.action_note))
                }
                if (single != null && tech.dukedigital.linewise.model.Annotations.textOf(single) != null) TextButton(onClick = { onAction(ReaderSheet.Highlight(single.id)) }) {
                    Text(stringResource(Res.string.action_highlight))
                }
                if (single is Item.ParallelBlock) TextButton(onClick = { actions.separateLanes(single.id) }) {
                    Text(stringResource(Res.string.action_separate_lanes))
                }
                if (items.size >= 2 && !inLanes) TextButton(onClick = actions::merge) { Text(stringResource(Res.string.action_merge)) }
                // Two or more speakers' lines, side by side as printed.
                if (!inLanes && items.size >= 2 && items.all { it is Item.Line } && lines.map { it.speaker.members }.distinct().size in 2..Item.ParallelBlock.MAX_LANES) {
                    TextButton(onClick = actions::toLanes) { Text(stringResource(Res.string.action_to_lanes)) }
                }
                if (!inLanes && items.any { it is Item.Line || it is Item.Unclassified || it is Item.Heading }) TextButton(onClick = actions::toDirection) {
                    Text(stringResource(Res.string.action_to_direction))
                }
                if (items.any { it is Item.Direction || it is Item.Unclassified }) TextButton(onClick = {
                    onAction(ReaderSheet.Speaker(emptySet(), toLine = true))
                }) { Text(stringResource(Res.string.action_to_line)) }
                TextButton(onClick = actions::delete) { Text(stringResource(Res.string.action_delete)) }
                Box {
                    TextButton(onClick = { more = true }) { Text(stringResource(Res.string.action_more_edits)) }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        if (lines.any { !it.skipped }) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_skip_rehearsal)) },
                            onClick = { more = false; actions.setSkipped(true) },
                        )
                        if (lines.any { it.skipped }) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_include_rehearsal)) },
                            onClick = { more = false; actions.setSkipped(false) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_select_sung)) },
                            onClick = { more = false; actions.selectAllSung() },
                        )
                        if (lines.any { it.sung != SungState.SUNG }) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_mark_sung)) },
                            onClick = { more = false; actions.setSung(SungState.SUNG) },
                        )
                        if (lines.any { it.sung != SungState.SPOKEN }) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_mark_spoken)) },
                            onClick = { more = false; actions.setSung(SungState.SPOKEN) },
                        )
                        // Inside a column, order is the printed rows: separate the columns to move or insert lines.
                        if (!inLanes) DropdownMenuItem(text = { Text(stringResource(Res.string.action_move_up)) }, onClick = { more = false; actions.move(-1) })
                        if (!inLanes) DropdownMenuItem(text = { Text(stringResource(Res.string.action_move_down)) }, onClick = { more = false; actions.move(1) })
                        val last = items.maxByOrNull { doc.indexOf(it.id) }
                        if (last != null && !inLanes) DropdownMenuItem(text = { Text(stringResource(Res.string.action_insert_after)) }, onClick = {
                            more = false
                            onAction(ReaderSheet.Insert(last.id, (last as? Item.Line)?.speaker))
                        })
                        // Lines several characters say: the same words together, or different sentences over each other.
                        val shared = lines.filter { it.speaker.members.size >= 2 }
                        if (shared.any { !it.split }) DropdownMenuItem(text = { Text(stringResource(Res.string.action_split_voices)) }, onClick = {
                            more = false; actions.setSplit(true)
                        })
                        if (shared.any { it.split }) DropdownMenuItem(text = { Text(stringResource(Res.string.action_same_words)) }, onClick = {
                            more = false; actions.setSplit(false)
                        })
                        // How a word in this line is said by the natural voices: the reader's long-press selects.
                        val respellText = when (single) { is Item.Line -> single.text; is Item.Direction -> single.text; else -> null }
                        if (canRespell && respellText != null) DropdownMenuItem(text = { Text(stringResource(Res.string.action_pronunciation)) }, onClick = {
                            more = false; onAction(ReaderSheet.Words(respellText))
                        })
                        val speaker = (single as? Item.Line)?.speaker?.members?.singleOrNull()
                        if (speaker != null) DropdownMenuItem(text = { Text(stringResource(Res.string.action_select_speaker_lines)) }, onClick = {
                            more = false; actions.selectAllBy(speaker)
                        })
                        // A heading the import missed or misread: make the item one, or change a heading's level.
                        if (!inLanes && items.isNotEmpty() && items.none { it is Item.ParallelBlock }) tech.dukedigital.linewise.model.HeadingLevel.entries
                            .filter { level -> items.any { (it as? Item.Heading)?.level != level } }
                            .forEach { level ->
                                DropdownMenuItem(text = { Text(stringResource(headingMenuLabel(level))) }, onClick = { more = false; actions.toHeading(level) })
                            }
                        // Sections: from a selected range, or from one item by tapping where it ends.
                        DropdownMenuItem(text = { Text(stringResource(Res.string.section_new)) }, onClick = { more = false; onNewSection() })
                        if (single is Item.Heading) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.section_from_heading)) },
                            onClick = { more = false; onHeadingSection(single.id) },
                        )
                        // The original page, for imported items (source view).
                        if (single != null && single.import.source.isNotEmpty()) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_show_on_page)) },
                            onClick = { more = false; onShowSource(single.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewBar(count: Int, onReview: () -> Unit) {
    Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.script_to_review, count), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onTertiaryContainer)
            // The bar's own text colour: the accent colour can disappear on the tertiary container.
            TextButton(
                onClick = onReview,
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer),
            ) { Text(stringResource(Res.string.action_review)) }
        }
    }
}

/** A row's ⋮ menu in the outline drawer. */
@Composable
private fun RowMenu(name: String, entries: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        // Sized outright: in a drawer item's badge slot the usual 48 dp minimum is not applied.
        IconButton(onClick = { open = true }, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(Res.drawable.ic_more_vert), stringResource(Res.string.section_options, name))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((label, action) in entries) DropdownMenuItem(text = { Text(label) }, onClick = { open = false; action() })
        }
    }
}

/** Item indices where sections start and end, for the reader's markers. */
private class SectionMarks(val starts: Map<Int, List<Section>>, val ends: Map<Int, List<Section>>) {
    companion object {
        fun of(doc: tech.dukedigital.linewise.edit.ScriptDocument?, sections: List<Section>): SectionMarks {
            if (doc == null || sections.isEmpty()) return SectionMarks(emptyMap(), emptyMap())
            val ranged = sections.mapNotNull { s -> tech.dukedigital.linewise.model.Sections.range(doc, s)?.let { s to it } }
            return SectionMarks(
                ranged.groupBy({ it.second.first }, { it.first }),
                // Sections that end at the same item close innermost first: the one that started last.
                ranged.sortedByDescending { it.second.first }.groupBy({ it.second.last }, { it.first }),
            )
        }
    }
}

/** A section's opening marker: a rule in the tertiary colour, its name, and Rehearse to run just this section. */
@Composable
private fun SectionStart(section: Section, onRehearse: () -> Unit) {
    val color = MaterialTheme.colorScheme.tertiary
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
        HorizontalDivider(thickness = 3.dp, color = color)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                section.name, style = MaterialTheme.typography.titleSmall, color = color,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            TextButton(onClick = onRehearse, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = color)) {
                Icon(painterResource(Res.drawable.ic_play_arrow), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.section_rehearse))
            }
        }
    }
}

/** A section's closing marker: a lighter rule with "End of …". */
@Composable
private fun SectionEnd(section: Section) {
    val color = MaterialTheme.colorScheme.tertiary
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp)) {
        Text(
            stringResource(Res.string.section_marker_end, section.name), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        HorizontalDivider(thickness = 1.dp, color = color)
    }
}

/** One heading as the outline drawer shows it. */
internal class OutlineRow(val index: Int, val heading: Item.Heading, val depth: Int, val hasChildren: Boolean) {
    companion object {
        private fun rank(l: HeadingLevel) = when (l) { HeadingLevel.ACT -> 0; HeadingLevel.SCENE -> 1; HeadingLevel.SONG -> 2 }

        /** The headings to show, with depth from the shallowest level the script uses, skipping closed groups. */
        fun visible(headings: List<IndexedValue<tech.dukedigital.linewise.edit.Placed>>, collapsed: Collection<String>): List<OutlineRow> {
            val hs = headings.map { it.index to (it.value.item as Item.Heading) }
            val top = hs.minOfOrNull { rank(it.second.level) } ?: 0
            val out = mutableListOf<OutlineRow>()
            var hiddenBelow: Int? = null
            for ((k, pair) in hs.withIndex()) {
                val (index, h) = pair
                val r = rank(h.level)
                if (hiddenBelow != null && r > hiddenBelow) continue
                hiddenBelow = null
                // Children: the following headings of a lower level, up to one of this level or higher.
                val hasChildren = hs.getOrNull(k + 1)?.let { rank(it.second.level) > r } == true
                out += OutlineRow(index, h, r - top, hasChildren)
                if (hasChildren && h.id.value in collapsed) hiddenBelow = r
            }
            return out
        }
    }
}


/** How search matches are drawn: every match, and the current one stronger. */
internal data class FoundStyles(val match: SpanStyle, val current: SpanStyle)

@Composable
internal fun foundStyles(): FoundStyles {
    val scheme = MaterialTheme.colorScheme
    return FoundStyles(
        match = SpanStyle(background = scheme.tertiaryContainer, color = scheme.onTertiaryContainer),
        current = SpanStyle(background = scheme.tertiary, color = scheme.onTertiary, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
    )
}

internal fun AnnotatedString.withFound(found: List<Pair<IntRange, Boolean>>, styles: FoundStyles): AnnotatedString {
    if (found.isEmpty()) return this
    val b = AnnotatedString.Builder(this)
    for ((r, current) in found) {
        if (r.first < 0 || r.last >= length) continue
        b.addStyle(if (current) styles.current else styles.match, r.first, r.last + 1)
    }
    return b.toAnnotatedString()
}

/** The reader's top bar while searching: the field, "3 of 17", previous and next, and a way out. */
@Composable
private fun SearchBar(
    query: String,
    onQuery: (String) -> Unit,
    wholeWords: Boolean,
    onWholeWords: (Boolean) -> Unit,
    position: Int?,
    total: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    autoFocus: Boolean,
) {
  Column {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.reader_search_close)) }
        },
        title = {
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }
            val clear = Color.Transparent
            androidx.compose.material3.TextField(
                value = query, onValueChange = onQuery, singleLine = true,
                placeholder = { Text(stringResource(Res.string.reader_search_hint)) },
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = clear, unfocusedContainerColor = clear, focusedIndicatorColor = clear, unfocusedIndicatorColor = clear,
                ),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                // The keyboard's search key goes to the next match.
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onNext() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        actions = {
            if (query.isNotBlank()) {
                val label = if (position != null) stringResource(Res.string.reader_search_count, position, total) else stringResource(Res.string.reader_search_none)
                Text(
                    label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // Read out as it changes, so next and previous are heard to work.
                    modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                )
                IconButton(onClick = onPrevious, enabled = total > 0) { Icon(painterResource(Res.drawable.ic_expand_less), stringResource(Res.string.reader_search_previous)) }
                IconButton(onClick = onNext, enabled = total > 0) { Icon(painterResource(Res.drawable.ic_expand_more), stringResource(Res.string.reader_search_next)) }
            }
        },
    )
    // Search options under the field, on the bar's colour so they read as part of it (the script scrolls behind).
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
        androidx.compose.material3.FilterChip(
            selected = wholeWords, onClick = { onWholeWords(!wholeWords) },
            label = { Text(stringResource(Res.string.reader_search_whole_words)) },
            leadingIcon = if (wholeWords) { { Icon(painterResource(Res.drawable.ic_check), null, Modifier.size(18.dp)) } } else null,
        )
    }
  }
}

/** The selected line that next and previous are on (for example one of a character's lines from the cast list). */
private val LocalCurrentLine = androidx.compose.runtime.staticCompositionLocalOf<ItemId?> { null }
