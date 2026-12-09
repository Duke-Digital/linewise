package tech.dukedigital.linewise.ui.library

import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.data.CastEntry
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.importer.ImportState
import tech.dukedigital.linewise.model.ScriptId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.collectAsState
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.theme.AppearanceSheet

/** What the library can ask the app to do with a script. */
interface LibraryActions {
    fun rename(id: ScriptId, title: String)
    fun setArchived(id: ScriptId, archived: Boolean)
    /** Hides the script; it is removed for real by [commitDelete] unless [undoDelete] comes first. */
    fun delete(id: ScriptId)
    /** False if the delete has already gone through (the app left the screen meanwhile). */
    fun undoDelete(id: ScriptId): Boolean = false
    fun commitDelete(id: ScriptId) {}
    fun open(entry: LibraryEntry)
    fun openReview(entry: LibraryEntry)
    fun openCast(entry: LibraryEntry)
    fun openProgress(entry: LibraryEntry) {}
    /** "Share with the cast". */
    fun share(entry: LibraryEntry) {}
    fun setPinned(entry: LibraryEntry, pinned: Boolean) {}
    /** Sets or, with a null day, clears one of the script's show dates. */
    fun setShowDate(entry: LibraryEntry, kind: tech.dukedigital.linewise.model.ShowDateKind, day: Long?) {}
    /** "Choose a picture…" for the script's cover, kept on this phone; null hides it where pictures cannot be picked. */
    val chooseCover: ((LibraryEntry) -> Unit)? get() = null
    /** Opens the crop screen for the script's cover picture. */
    fun adjustCover(entry: LibraryEntry) {}
    /** Puts back a cover picture ([stamp]) or, with null, returns to the generated cover. */
    fun setCover(entry: LibraryEntry, stamp: Long?) {}
    /** The chosen cover picture [stamp], cut to the card's banner about [widthPx] wide; null when it is gone. */
    suspend fun coverPicture(entry: LibraryEntry, stamp: Long, widthPx: Int): androidx.compose.ui.graphics.ImageBitmap? = null
    fun reimport(entry: LibraryEntry)
    /** "Import a new version…": pick a new file and choose its changes; null hides it. */
    val newVersion: ((LibraryEntry) -> Unit)? get() = null
    /** Whether the app kept the script's file, so re-import needs no picking. */
    fun hasKeptFile(entry: LibraryEntry): Boolean = true
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    entries: List<LibraryEntry>,
    archived: List<LibraryEntry>,
    importState: ImportState?,
    theme: ThemeSettings,
    dynamicColorAvailable: Boolean,
    onThemeChange: (ThemeSettings) -> Unit,
    onImport: () -> Unit,
    onCancelImport: () -> Unit,
    onDismissImport: () -> Unit,
    actions: LibraryActions,
    /** How well the user knows each practised script, for its card. */
    progress: Map<ScriptId, tech.dukedigital.linewise.data.CardProgress> = emptyMap(),
    /** Scripts deleted but still undoable: hidden here. */
    pendingDeletes: StateFlow<Set<ScriptId>> = MutableStateFlow(emptySet()),
    /** Opens the Voices screen (from the settings sheet); null where there are no downloadable voices. */
    onOpenVoices: (() -> Unit)? = null,
    onOpenAbout: (() -> Unit)? = null,
    /** Opens Help from the settings sheet (2026-12-05). */
    onOpenHelp: (() -> Unit)? = null,
    /** "Back up…" and "Restore…" in the settings sheet; null hides them. */
    onBackUp: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    /** How the library is sorted, remembered by the app. */
    sort: LibrarySort = LibrarySort.LAST_OPENED,
    onSortChange: (LibrarySort) -> Unit = {},
    /** Each script's character names, so search finds a show by its cast. */
    castNames: Map<ScriptId, List<String>> = emptyMap(),
    /** Opens with search showing this query (screenshot tests). */
    initialQuery: String? = null,
    /** Each script's show dates, for the countdown on its card. */
    showDates: Map<ScriptId, List<tech.dukedigital.linewise.model.ShowDate>> = emptyMap(),
    /** Today, in days since 1970-01-01. */
    today: Long = remember { tech.dukedigital.linewise.ui.today() },
) {
    var showAppearance by remember { mutableStateOf(false) }
    // Search: finds active and archived scripts by title or cast.
    var searching by remember { mutableStateOf(initialQuery != null) }
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var sortMenu by remember { mutableStateOf(false) }
    fun closeSearch() { searching = false; query = "" }
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    androidx.compose.ui.backhandler.BackHandler(enabled = searching) { closeSearch() }
    var showArchived by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<LibraryEntry?>(null) }
    var datesFor by remember { mutableStateOf<LibraryEntry?>(null) }
    var pickForReimport by remember { mutableStateOf<LibraryEntry?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    fun withUndo(message: String, onUndo: () -> Unit, onTimeout: () -> Unit = {}) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(message, actionLabel = getString(Res.string.action_undo), duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) onUndo() else onTimeout()
        }
    }
    val menu = CardMenu(
        onCast = actions::openCast,
        onProgress = actions::openProgress,
        onShare = actions::share,
        onPin = { e -> actions.setPinned(e, !e.script.pinned) },
        onChooseCover = actions.chooseCover,
        onAdjustCover = actions::adjustCover,
        onRemoveCover = { e ->
            val stamp = e.script.coverStamp ?: return@CardMenu
            actions.setCover(e, null)
            scope.launch {
                withUndo(getString(Res.string.snack_cover_removed, e.script.title), onUndo = { actions.setCover(e, stamp) })
            }
        },
        coverPicture = actions::coverPicture,
        onReimport = { e -> if (actions.hasKeptFile(e)) actions.reimport(e) else pickForReimport = e },
        onNewVersion = actions.newVersion,
        onRename = { e -> renaming = e },
        onShowDates = { e -> datesFor = e },
        showDates = showDates,
        today = today,
        onArchive = { e ->
            val archive = !e.script.archived
            actions.setArchived(e.script.id, archive)
            scope.launch {
                val msg = getString(if (archive) Res.string.snack_archived else Res.string.snack_unarchived, e.script.title)
                withUndo(msg, onUndo = { actions.setArchived(e.script.id, !archive) })
            }
        },
        onDelete = { e ->
            val id = e.script.id
            actions.delete(id)
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                // The app commits pending deletes when it leaves the screen; then take down the Undo, which can no longer work.
                val gone = launch { pendingDeletes.first { id !in it }; snackbar.currentSnackbarData?.dismiss() }
                try {
                    val r = snackbar.showSnackbar(
                        getString(Res.string.snack_deleted, e.script.title),
                        actionLabel = getString(Res.string.action_undo), duration = SnackbarDuration.Long,
                    )
                    if (r == SnackbarResult.ActionPerformed) actions.undoDelete(id)
                } finally {
                    gone.cancel()
                    // However the snackbar ends (timed out, replaced, or the screen went away), the delete goes through
                    // unless undone. If the app left the screen first it already has, and Undo is no longer offered.
                    actions.commitDelete(id)
                }
            }
        },
    )
    val pending by pendingDeletes.collectAsState()
    // A new order starts at the top. Without this the list keeps its first visible card in view wherever it moves, so a
    // long library looked unchanged after sorting (2026-12-03).
    val listState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var shownSort by remember { mutableStateOf(sort) }
    if (sort != shownSort) {
        shownSort = sort
        listState.requestScrollToItem(0)
    }
    val visible = LibraryOrder.sorted(entries.filter { it.script.id !in pending }, sort)
    val visibleArchived = LibraryOrder.sorted(archived.filter { it.script.id !in pending }, sort)
    val results = if (searching && query.isNotBlank()) LibraryOrder.search(visible + visibleArchived, query, castNames, sort) else null

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            if (searching) androidx.compose.material3.TopAppBar(
                navigationIcon = {
                    IconButton(onClick = ::closeSearch) {
                        Icon(painterResource(Res.drawable.ic_arrow_back), contentDescription = stringResource(Res.string.library_search_close))
                    }
                },
                title = {
                    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
                    androidx.compose.material3.TextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text(stringResource(Res.string.library_search_hint)) },
                        colors = androidx.compose.material3.TextFieldDefaults.colors(
                            focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        ),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                actions = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                        Icon(painterResource(Res.drawable.ic_close), contentDescription = stringResource(Res.string.library_search_clear))
                    }
                },
            ) else LargeTopAppBar(
                title = { Text(stringResource(Res.string.library_title), Modifier.semantics { heading() }) },
                // The app's mark and name, themed like Android's themed icons. The name fades as the bar collapses,
                // where "Your scripts" moves up beside the mark.
                navigationIcon = {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        tech.dukedigital.linewise.ui.theme.AppLogo(32.dp)
                        // Recomposes only when the name comes or goes; the fade itself is read while drawing.
                        val present by remember { androidx.compose.runtime.derivedStateOf { scrollBehavior.state.collapsedFraction < 0.5f } }
                        if (present) Text(
                            stringResource(Res.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 12.dp).graphicsLayer {
                                alpha = 1f - (scrollBehavior.state.collapsedFraction * 2f).coerceIn(0f, 1f)
                            },
                        )
                    }
                },
                actions = {
                    if (entries.size + archived.size > 1) {
                        IconButton(onClick = { searching = true }) {
                            Icon(painterResource(Res.drawable.ic_search), contentDescription = stringResource(Res.string.library_search))
                        }
                        Box {
                            IconButton(onClick = { sortMenu = true }) {
                                Icon(painterResource(Res.drawable.ic_sort), contentDescription = stringResource(Res.string.library_sort))
                            }
                            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                LibrarySort.entries.forEach { s ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(when (s) {
                                            LibrarySort.LAST_OPENED -> Res.string.library_sort_opened
                                            LibrarySort.TITLE -> Res.string.library_sort_title
                                            LibrarySort.DATE_ADDED -> Res.string.library_sort_added
                                        })) },
                                        leadingIcon = {
                                            if (s == sort) Icon(painterResource(Res.drawable.ic_check), contentDescription = null)
                                            else Spacer(Modifier.size(24.dp))
                                        },
                                        modifier = Modifier.semantics { selected = s == sort },
                                        onClick = { sortMenu = false; onSortChange(s) },
                                    )
                                }
                            }
                        }
                    }
                    IconButton(onClick = { showAppearance = true }) {
                        Icon(painterResource(Res.drawable.ic_settings), contentDescription = stringResource(Res.string.action_appearance))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        // The one obvious action, at thumb reach.
        floatingActionButton = {
            if (importState !is ImportState.Running) {
                // Named on the button itself: Material hides the extended button's label from screen readers.
                val importLabel = stringResource(Res.string.action_import)
                ExtendedFloatingActionButton(
                    onClick = onImport,
                    modifier = Modifier.semantics { contentDescription = importLabel },
                    icon = { Icon(painterResource(Res.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(Res.string.action_import)) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (results != null) {
            SearchResults(results, query, progress, menu, padding, actions)
        } else if (visible.isEmpty() && visibleArchived.isEmpty() && importState == null) {
            EmptyLibrary(Modifier.padding(padding))
        } else {
            // Cards in as many columns as fit at least Adaptive.CARD wide: one on a phone, two or three on a tablet.
            LazyVerticalGrid(
                columns = GridCells.Adaptive(tech.dukedigital.linewise.ui.Adaptive.CARD),
                state = listState,
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (importState != null) {
                    item(key = "import", span = { GridItemSpan(maxLineSpan) }) { ImportCard(importState, onCancelImport, onDismissImport) }
                }
                items(visible, key = { it.script.id.value }) { e ->
                    // Archiving, deleting and Undo slide cards in and out, unless motion is reduced.
                    androidx.compose.foundation.layout.Box(if (tech.dukedigital.linewise.ui.LocalReduceMotion.current) Modifier else Modifier.animateItem()) {
                        ScriptCard(e, progress[e.script.id], menu, onClick = { actions.open(e) }, onReview = { actions.openReview(e) })
                    }
                }
                if (visibleArchived.isNotEmpty()) {
                    item(key = "archived-toggle", span = { GridItemSpan(maxLineSpan) }) {
                        TextButton(onClick = { showArchived = !showArchived }) {
                            Text(
                                if (showArchived) stringResource(Res.string.archived_hide)
                                else stringResource(Res.string.archived_show, visibleArchived.size),
                            )
                        }
                    }
                    if (showArchived) {
                        items(visibleArchived, key = { "a-" + it.script.id.value }) { e ->
                            androidx.compose.foundation.layout.Box(if (tech.dukedigital.linewise.ui.LocalReduceMotion.current) Modifier else Modifier.animateItem()) {
                                ScriptCard(e, progress[e.script.id], menu, onClick = { actions.open(e) }, onReview = { actions.openReview(e) })
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAppearance) {
        AppearanceSheet(
            settings = theme,
            dynamicColorAvailable = dynamicColorAvailable,
            onChange = onThemeChange,
            onDismiss = { showAppearance = false },
            onOpenVoices = onOpenVoices,
            onOpenAbout = onOpenAbout,
            onOpenHelp = onOpenHelp,
            onBackUp = onBackUp,
            onRestore = onRestore,
        )
    }
    pickForReimport?.let { e ->
        ReimportPickSheet(e, onPick = { pickForReimport = null; actions.reimport(e) }, onDismiss = { pickForReimport = null })
    }
    datesFor?.let { e ->
        tech.dukedigital.linewise.ui.dates.ShowDatesSheet(
            e.script.title, showDates[e.script.id].orEmpty(),
            onSet = { kind, day -> actions.setShowDate(e, kind, day) }, onDismiss = { datesFor = null },
        )
    }
    renaming?.let { e ->
        RenameSheet(e.script.title, onDone = { newTitle ->
            renaming = null
            val old = e.script.title
            if (newTitle != null && newTitle.isNotBlank() && newTitle.trim() != old) {
                actions.rename(e.script.id, newTitle)
                scope.launch {
                    withUndo(getString(Res.string.snack_renamed, newTitle.trim()), onUndo = { actions.rename(e.script.id, old) })
                }
            }
        })
    }
}

/** Library search results: active scripts, then archived ones under their own heading. */
@Composable
private fun SearchResults(
    results: List<LibraryEntry>, query: String, progress: Map<ScriptId, tech.dukedigital.linewise.data.CardProgress>,
    menu: CardMenu, padding: PaddingValues, actions: LibraryActions,
) {
    val (active, old) = results.partition { !it.script.archived }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(tech.dukedigital.linewise.ui.Adaptive.CARD),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (results.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(Res.string.library_search_none, query.trim()),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        items(active, key = { "s-" + it.script.id.value }) { e ->
            ScriptCard(e, progress[e.script.id], menu, onClick = { actions.open(e) }, onReview = { actions.openReview(e) })
        }
        if (old.isNotEmpty()) item(key = "archived-heading", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(Res.string.library_archived_heading),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp, top = 8.dp).semantics { heading() },
            )
        }
        items(old, key = { "sa-" + it.script.id.value }) { e ->
            ScriptCard(e, progress[e.script.id], menu, onClick = { actions.open(e) }, onReview = { actions.openReview(e) })
        }
    }
}

/** Cast, rename, archive or unarchive, and delete, from a card's menu. */
internal class CardMenu(
    val onCast: (LibraryEntry) -> Unit,
    val onProgress: (LibraryEntry) -> Unit = {},
    val onShare: (LibraryEntry) -> Unit = {},
    val onPin: (LibraryEntry) -> Unit = {},
    val onChooseCover: ((LibraryEntry) -> Unit)? = null,
    val onRemoveCover: (LibraryEntry) -> Unit = {},
    val onAdjustCover: (LibraryEntry) -> Unit = {},
    val coverPicture: suspend (LibraryEntry, Long, Int) -> androidx.compose.ui.graphics.ImageBitmap? = { _, _, _ -> null },
    val onReimport: (LibraryEntry) -> Unit,
    val onNewVersion: ((LibraryEntry) -> Unit)? = null,
    val onRename: (LibraryEntry) -> Unit,
    val onShowDates: (LibraryEntry) -> Unit = {},
    val showDates: Map<ScriptId, List<tech.dukedigital.linewise.model.ShowDate>> = emptyMap(),
    val today: Long = 0,
    val onArchive: (LibraryEntry) -> Unit,
    val onDelete: (LibraryEntry) -> Unit,
)

@Composable
private fun EmptyLibrary(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 420.dp)) {
            Text(
                stringResource(Res.string.library_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(Res.string.library_empty_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
internal fun ImportCard(state: ImportState, onCancel: () -> Unit, onDismiss: () -> Unit) {
    val failed = state is ImportState.Failed
    Card(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        colors = if (failed) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                is ImportState.Running -> {
                    Text(stringResource(if (state.reimport) Res.string.reimport_running else Res.string.import_running, state.fileName), style = MaterialTheme.typography.titleMedium)
                    if (state.counting) {
                        LinearProgressIndicator(progress = { state.page.toFloat() / state.pages }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(Res.string.import_progress, state.page, state.pages), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(stringResource(if (state.processing) Res.string.import_processing else Res.string.import_starting), style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onCancel) { Text(stringResource(Res.string.action_cancel)) }
                    }
                }
                is ImportState.Done -> {
                    Text(stringResource(Res.string.import_done, state.fileName), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.import_done_detail, org.jetbrains.compose.resources.pluralStringResource(Res.plurals.cast_lines, state.lines, state.lines), state.toReview), style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_dismiss)) }
                    }
                }
                is ImportState.Reimported -> {
                    Text(stringResource(Res.string.reimport_done, state.fileName), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.reimport_done_detail, org.jetbrains.compose.resources.pluralStringResource(Res.plurals.cast_lines, state.lines, state.lines), state.keptEdits, state.toReview), style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_dismiss)) }
                    }
                }
                is ImportState.Failed -> {
                    Text(stringResource(Res.string.import_failed, state.fileName), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(failureText(state.reason)), style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        // The card's own text colour: the accent colour reads poorly on the error container.
                        TextButton(
                            onClick = onDismiss,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                        ) { Text(stringResource(Res.string.action_dismiss)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScriptCard(e: LibraryEntry, progress: tech.dukedigital.linewise.data.CardProgress?, menu: CardMenu, onClick: () -> Unit, onReview: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    val stamp = e.script.coverStamp
    // A chosen picture is a banner across the top of the card; if its file has gone, the
    // generated tile comes back.
    var picture by remember(e.script.id, stamp) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var pictureGone by remember(e.script.id, stamp) { mutableStateOf(false) }
    // Decoded as wide as the banner is drawn, once it has been measured.
    var bannerWidth by remember { mutableStateOf(0) }
    if (stamp != null && bannerWidth > 0) androidx.compose.runtime.LaunchedEffect(e.script.id, stamp, e.script.coverCrop, bannerWidth) {
        val loaded = menu.coverPicture(e, stamp, bannerWidth)
        picture = loaded
        pictureGone = loaded == null
    }
    val banner = stamp != null && !pictureGone
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        if (banner) {
            // The space is held while the picture loads, so the list does not jump; the picture fades in.
            Box(
                Modifier.fillMaxWidth().aspectRatio(BANNER_ASPECT).background(MaterialTheme.colorScheme.surfaceVariant)
                    .onSizeChanged { bannerWidth = it.width },
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = picture != null,
                    enter = if (tech.dukedigital.linewise.ui.LocalReduceMotion.current) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.ExitTransition.None,
                ) {
                    picture?.let {
                        androidx.compose.foundation.Image(
                            it, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 16.dp, end = 4.dp)) {
            // The script's generated cover (the rehearsal's media artwork), so a show is recognised at a glance.
            if (!banner) tech.dukedigital.linewise.ui.theme.CoverTile(e.script.title, modifier = Modifier.padding(top = 10.dp, end = 14.dp))
            Column(Modifier.weight(1f).padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (e.script.pinned) Icon(
                        painterResource(Res.drawable.ic_keep), stringResource(Res.string.library_pinned),
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 6.dp).size(20.dp),
                    )
                    Text(e.script.title, style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    scriptStats(e.characters, e.lines),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // The next show date still to come.
                tech.dukedigital.linewise.model.ShowDates.next(menu.showDates[e.script.id].orEmpty(), menu.today)?.let { d ->
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(Res.drawable.ic_event), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                        Text(
                            tech.dukedigital.linewise.ui.dates.countdownText(d, menu.today),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                // Once the user has practised it: how well they know it, and what to practise next.
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.summary.known.toFloat() },
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, end = 12.dp), drawStopIndicator = {},
                    )
                    val known = stringResource(Res.string.progress_known, "${(progress.summary.known * 100).toInt()}%")
                    Text(
                        if (progress.next != null) stringResource(Res.string.card_progress_next, known, progress.next) else known,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (e.toReview > 0) {
                    Spacer(Modifier.padding(top = 4.dp))
                    AssistChip(onClick = onReview, label = { Text(stringResource(Res.string.script_to_review, e.toReview)) })
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(Res.drawable.ic_more_vert), contentDescription = stringResource(Res.string.action_more, e.script.title))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!e.script.archived) DropdownMenuItem(
                        text = { Text(stringResource(if (e.script.pinned) Res.string.action_unpin else Res.string.action_pin)) },
                        leadingIcon = { Icon(painterResource(if (e.script.pinned) Res.drawable.ic_keep_off else Res.drawable.ic_keep), null) },
                        onClick = { menuOpen = false; menu.onPin(e) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_cast)) },
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_group), null) },
                        onClick = { menuOpen = false; menu.onCast(e) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_progress)) },
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_trending_up), null) },
                        onClick = { menuOpen = false; menu.onProgress(e) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_show_dates)) },
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_event), null) },
                        onClick = { menuOpen = false; menu.onShowDates(e) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_share)) },
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_share), null) },
                        onClick = { menuOpen = false; menu.onShare(e) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_reimport)) },
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_sync), null) },
                        onClick = { menuOpen = false; menu.onReimport(e) },
                    )
                    menu.onNewVersion?.let { onNew ->
                        if (!e.script.archived) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_new_version)) },
                            leadingIcon = { Icon(painterResource(Res.drawable.ic_upload_file), null) },
                            onClick = { menuOpen = false; onNew(e) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_rename)) },
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_edit), null) },
                        onClick = { menuOpen = false; menu.onRename(e) },
                    )
                    menu.onChooseCover?.let { choose ->
                        DropdownMenuItem(
                            text = { Text(stringResource(if (e.script.coverStamp == null) Res.string.action_choose_cover else Res.string.action_change_cover)) },
                            leadingIcon = { Icon(painterResource(Res.drawable.ic_add_photo_alternate), null) },
                            onClick = { menuOpen = false; choose(e) },
                        )
                        if (e.script.coverStamp != null) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_adjust_cover)) },
                            leadingIcon = { Icon(painterResource(Res.drawable.ic_crop), null) },
                            onClick = { menuOpen = false; menu.onAdjustCover(e) },
                        )
                        if (e.script.coverStamp != null) DropdownMenuItem(
                            text = { Text(stringResource(Res.string.action_remove_cover)) },
                            leadingIcon = { Icon(painterResource(Res.drawable.ic_hide_image), null) },
                            onClick = { menuOpen = false; menu.onRemoveCover(e) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(if (e.script.archived) Res.string.action_unarchive else Res.string.action_archive)) },
                        leadingIcon = { Icon(painterResource(if (e.script.archived) Res.drawable.ic_unarchive else Res.drawable.ic_archive), null) },
                        onClick = { menuOpen = false; menu.onArchive(e) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_delete)) },
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_delete), null) },
                        onClick = { menuOpen = false; menu.onDelete(e) },
                    )
                }
            }
        }
    }
}

/** The library card's banner for a chosen cover picture: about 3:1. */
private const val BANNER_ASPECT = 3f

/** Scripts imported before Linewise kept files: say why the file picker is about to open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReimportPickSheet(e: LibraryEntry, onPick: () -> Unit, onDismiss: () -> Unit) {
    val state = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.reimport_title, e.script.title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(Res.string.reimport_pick_hint), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.reimport_choose_file)) }
        }
    }
}
