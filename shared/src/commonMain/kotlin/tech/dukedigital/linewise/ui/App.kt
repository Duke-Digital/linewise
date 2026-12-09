package tech.dukedigital.linewise.ui

import androidx.compose.material3.Text
import tech.dukedigital.linewise.resources.changes_orphans
import tech.dukedigital.linewise.resources.restore_not_a_backup
import tech.dukedigital.linewise.resources.restore_too_new
import tech.dukedigital.linewise.resources.restore_damaged
import tech.dukedigital.linewise.resources.changes_done
import tech.dukedigital.linewise.resources.note_from
import tech.dukedigital.linewise.resources.note_from_update
import tech.dukedigital.linewise.resources.changes_sections_fitted
import tech.dukedigital.linewise.resources.changes_sections_empty
import tech.dukedigital.linewise.resources.changes_none
import tech.dukedigital.linewise.resources.action_ok
import androidx.compose.runtime.Composable
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import tech.dukedigital.linewise.resources.share_failed
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import tech.dukedigital.linewise.ui.reader.RolesSheet
import tech.dukedigital.linewise.ui.rehearsal.RehearsalScreen
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ImportController
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.library.LibraryActions
import tech.dukedigital.linewise.ui.library.LibraryScreen
import tech.dukedigital.linewise.ui.reader.ReaderController
import tech.dukedigital.linewise.ui.reader.ReaderRoute
import tech.dukedigital.linewise.ui.reader.ReviewScreen
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import tech.dukedigital.linewise.ui.theme.isDark
import tech.dukedigital.linewise.ui.theme.isDynamicColorSupported

/** Everything the UI needs, created once by the platform entry point. */
class AppContainer(
    val scripts: ScriptRepository,
    val settings: SettingsRepository,
    val imports: ImportController,
    /** Outlives screens: for work that must finish, such as a delete after its Undo window. */
    val appScope: CoroutineScope,
    val db: LinewiseDatabase,
    val io: CoroutineDispatcher,
    val rehearsal: tech.dukedigital.linewise.rehearsal.RehearsalController,
    /** Installed voices for the cast screen; null where the platform has none (desktop previews, tests). */
    val voices: tech.dukedigital.linewise.rehearsal.VoiceCatalog? = null,
    /** Kept copies of imported files; null where the platform keeps none. */
    val sources: tech.dukedigital.linewise.data.SourceFiles? = null,
    /** Cover pictures the user chose; null where the platform cannot pick pictures. */
    val covers: tech.dukedigital.linewise.data.CoverPictures? = null,
    /** True when the system asks for reduced motion (Android: animations removed in accessibility settings). */
    val reduceMotion: () -> Boolean = { false },
    /** Original page images for the source view; null where the platform has none. */
    val pageImages: tech.dukedigital.linewise.data.PageImages? = null,
    /** On-device speech recognition; null where the platform has none. */
    val speech: tech.dukedigital.linewise.speech.SpeechListener? = null,
    /** Where sound is going, for the Bluetooth microphone choice; null where the platform has none. */
    val audioRoutes: tech.dukedigital.linewise.speech.AudioRoutes? = null,
    /** Asks for the microphone if needed; true when it may be used. */
    val requestMicrophone: suspend () -> Boolean = { false },
    /** The knowledge tracker's store, for the progress screen; null where nothing is recorded. */
    val knowledge: tech.dukedigital.linewise.data.KnowledgeRepository? = null,
    /** The downloadable neural voice model; null where the platform cannot run it. */
    val voiceModel: tech.dukedigital.linewise.voices.ModelDownloader? = null,
    /** True when the connection in use is metered (mobile data). */
    val onMeteredNetwork: () -> Boolean = { false },
    /** Picks a zip of the voice model and installs it from there; null where the platform cannot. */
    val loadVoiceModelFromFile: (suspend () -> Unit)? = null,
    /** Generated lines kept per script; null where nothing is generated. */
    val clipStore: tech.dukedigital.linewise.voices.ClipStore? = null,
    /** Makes a run's voices ahead; null where there are no generated voices. */
    val voiceMaker: tech.dukedigital.linewise.voices.VoiceMaker? = null,
    /** The app's version as people see it, for About. */
    val appVersion: String = "",
    /** Notifications for practice reminders; null hides reminders where the platform has none. */
    val reminderNotifications: tech.dukedigital.linewise.model.ReminderNotifications? = null,
    /** The phone's calendar, for "Add to calendar"; null hides it where there is none. */
    val calendar: tech.dukedigital.linewise.model.DeviceCalendar? = null,
    /** Backups to a file and restoring them; null where the platform keeps none. */
    val backup: tech.dukedigital.linewise.data.BackupRepository? = null,
) {
    /** A tapped reminder waiting for the screens to open its rehearsal. */
    val reminderLaunch = kotlinx.coroutines.flow.MutableStateFlow<tech.dukedigital.linewise.model.ReminderLaunch?>(null)
    /** Library deletes waiting out their Undo window. */
    val pendingDeletes = tech.dukedigital.linewise.data.PendingDeletes(appScope) { id ->
        scripts.delete(id)
        sources?.delete(id)
        covers?.delete(id)
        clipStore?.clear(id)
    }
}

/** Merges a fresh import into an open script; see ReaderController.reimport. */
typealias ReimportMerge = suspend (tech.dukedigital.linewise.importer.ImportResult) -> Pair<tech.dukedigital.linewise.importer.ReimportStats, Int>

/** Where the user is. The back stack is a list of these. */
sealed interface Screen {
    data object Library : Screen
    data class Reader(
        val script: ScriptId,
        val title: String,
        val focus: ItemId? = null,
        /** Arrive with everything this character says selected (from the cast screen). */
        val selectLinesOf: tech.dukedigital.linewise.model.CharacterId? = null,
    ) : Screen
    data class Cast(val script: ScriptId, val title: String) : Screen
    /** The script's pronunciation list for the natural voices. */
    data class Pronunciation(val script: ScriptId, val title: String) : Screen
    data object Voices : Screen
    data object About : Screen
    /** Help (2026-12-05): the list of topics, or one topic ([doc]) opened at a heading ([anchor]). */
    data class Help(val doc: String? = null, val anchor: String? = null) : Screen
    /** The first-run introduction (2026-12-05), also replayed from Help. */
    data object Intro : Screen
    data class Review(val script: ScriptId, val title: String) : Screen
    /** [weakOnly]: start a weak spots run (true) or a full run (false); null keeps what the rehearsal had. */
    data class Rehearsal(val script: ScriptId, val title: String, val from: ItemId? = null, val weakOnly: Boolean? = null) : Screen
    /** How well the user knows a script and what to practise next. */
    data class Progress(val script: ScriptId, val title: String) : Screen
    /** Arranging the script's pages by hand. */
    data class PageOrder(val script: ScriptId, val title: String) : Screen
    /** The original page: at an item, or at a page. */
    data class Source(val script: ScriptId, val title: String, val item: ItemId? = null, val page: String? = null) : Screen
    /** Choosing the changes of a new version; the version itself is held by the app. */
    data class Changes(val script: ScriptId, val title: String) : Screen
    /** Which part of a cover picture shows (2026-12-05); [isNew] for a picture just picked, not yet the cover. */
    data class CoverCrop(val script: ScriptId, val title: String, val stamp: Long, val isNew: Boolean) : Screen
}

/**
 * @param onImportRequest asks the platform to let the user pick a file; the platform then calls
 *   [ImportController.start].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LinewiseApp(
    container: AppContainer,
    onImportRequest: () -> Unit,
    /** Re-import a script: from its kept file, or by asking the user to pick it. Arguments: script, title, merge. */
    /** Re-import a script, with its pages in the given reading order (null: file order). */
    onReimportRequest: (ScriptId, String, List<String>?, ReimportMerge) -> Unit = { _, _, _, _ -> },
    /** Asks the user for a script's original file and keeps it, then calls back. Null where unsupported. */
    onFindSourceRequest: ((ScriptId, () -> Unit) -> Unit)? = null,
    initialTheme: ThemeSettings = ThemeSettings(),
    /** Hands a share package to the system share sheet; null where the platform cannot. */
    onSharePackage: (suspend (tech.dukedigital.linewise.data.ExportedPackage) -> Unit)? = null,
    /** Asks where to save a package and writes it there; returns false when the user backed out. */
    onSavePackage: (suspend (tech.dukedigital.linewise.data.ExportedPackage) -> Boolean)? = null,
    /** Packages arriving from other apps or the import button; null where none arrive. */
    inbox: tech.dukedigital.linewise.share.PackageInbox? = null,
    /**
     * "Import a new version…": the platform lets the user pick a file, reads it, and calls back with the parse, the
     * file's name and a way to keep the file as the script's source once the changes are accepted. Null where unsupported.
     */
    onNewVersionRequest: ((ScriptId, String, suspend (tech.dukedigital.linewise.importer.ImportResult, String, () -> Unit) -> Unit) -> Unit)? = null,
    /**
     * Asks where to save a backup named [fileName] and writes it there with the given function, which closes the
     * writer; false when the user backed out. Null where the platform cannot.
     */
    onSaveBackup: (suspend (fileName: String, write: suspend (tech.dukedigital.linewise.share.ArchiveWriter) -> Unit) -> Boolean)? = null,
    /** Lets the user pick a backup file, which then arrives in [inbox]; null where the platform cannot. */
    onPickBackup: (() -> Unit)? = null,
) {
    val theme by container.settings.theme.collectAsState(initialTheme)
    val library by container.scripts.library.collectAsState(emptyList())
    val archived by container.scripts.archived.collectAsState(emptyList())
    val librarySort by container.settings.librarySort.collectAsState(tech.dukedigital.linewise.ui.library.LibrarySort.LAST_OPENED)
    val castNames by container.scripts.castNames.collectAsState(emptyMap())
    val showDateRepo = remember(container) { tech.dukedigital.linewise.data.ShowDateRepository(container.db, container.io) }
    val showDates by showDateRepo.all.collectAsState(emptyMap())
    val reminderRepo = remember(container) { tech.dukedigital.linewise.data.ReminderRepository(container.db, container.io) }
    val importState by container.imports.state.collectAsState()
    val readerMask by container.settings.readerMask.collectAsState(null)
    val progress by remember(container) {
        container.knowledge?.libraryProgress(container.scripts.library) ?: kotlinx.coroutines.flow.flowOf(emptyMap())
    }.collectAsState(emptyMap())
    val scope = rememberCoroutineScope()
    val stack = remember { mutableStateListOf<Screen>(Screen.Library) }
    // One controller per open script, shared by its reader and review screens.
    val controllers = remember { HashMap<ScriptId, ReaderController>() }
    fun controller(id: ScriptId) = controllers.getOrPut(id) { ReaderController(container.appScope, container.db, container.io, id) }
    // Per script, for as long as the app runs: where the reader was scrolled and which outline groups are
    // closed, so coming back from rehearsal (or anywhere) returns to the same place.
    val readerMemory = remember { HashMap<ScriptId, ReaderMemory>() }
    /** Keeps a page order for the script and re-imports in that order, keeping the user's edits. */
    fun usePageOrder(script: ScriptId, title: String, order: List<String>) {
        val c = controller(script)
        scope.launch {
            container.settings.setPageOrder(script, order)
            onReimportRequest(script, title, order) { result -> c.reimport(result) }
        }
    }
    fun push(s: Screen) {
        // A reader opened at a line (from review or the cast screen) has done that; returning must not jump again.
        val top = stack.lastOrNull()
        if (top is Screen.Reader && (top.focus != null || top.selectLinesOf != null)) {
            stack[stack.lastIndex] = top.copy(focus = null, selectLinesOf = null)
        }
        stack.add(s)
    }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    // The first-run introduction (2026-12-05): once, over an empty library. Someone updating who already has scripts
    // is not shown it; neither is a launch that opened somewhere else (a shared file, a reminder).
    LaunchedEffect(Unit) {
        if (container.settings.introSeen()) return@LaunchedEffect
        if (container.scripts.library.first().isEmpty() && stack.singleOrNull() == Screen.Library) push(Screen.Intro)
        container.settings.setIntroSeen()
    }
    /** The Back up sheet is open. */
    var backingUp by remember { mutableStateOf(false) }
    /** The script being shared with the cast, and its title. */
    var sharing by remember { mutableStateOf<Pair<ScriptId, String>?>(null) }
    val packages = remember(container) { tech.dukedigital.linewise.data.PackageRepository(container.db, container.io, appVersion = container.appVersion) }

    // A new version waiting on the changes screen, and what happened when it was accepted.
    var pendingVersion by remember { mutableStateOf<tech.dukedigital.linewise.ui.changes.PendingVersion?>(null) }
    var versionResult by remember { mutableStateOf<tech.dukedigital.linewise.ui.changes.VersionResult?>(null) }
    var noChanges by remember { mutableStateOf(false) }
    fun showVersion(v: tech.dukedigital.linewise.ui.changes.PendingVersion) {
        if (v.isEmpty) { noChanges = true; return }
        pendingVersion = v
        push(Screen.Changes(v.script, v.title))
    }
    val newVersion: ((ScriptId, String) -> Unit)? = onNewVersionRequest?.let { request ->
        { script, title ->
            request(script, title) { result, fileName, keep ->
                val c = controller(script)
                val current = c.currentDoc()
                val plan = tech.dukedigital.linewise.importer.Reimport.plan(current, result)
                showVersion(tech.dukedigital.linewise.ui.changes.PendingVersion(
                    script, title, current, current.apply(plan.edit), detail = fileName,
                    reimport = plan, info = result.infoBlocks,
                    // The new file replaces the old one, so a page order arranged for the old file no longer applies.
                    onAccepted = { keep(); container.appScope.launch { container.settings.setPageOrder(script, null) } },
                ))
            }
        }
    }

    BackHandler(enabled = stack.size > 1) { pop() }

    val reduceMotion = remember(container) { container.reduceMotion() }
    // Settings sheets' folding sections: saved, and folded until opened.
    val openSections by container.settings.openSections.collectAsState(emptySet())
    val folds = remember(openSections) {
        tech.dukedigital.linewise.ui.theme.SectionFolds(openSections) { key, open -> container.appScope.launch { container.settings.setSectionOpen(key, open) } }
    }
    LinewiseTheme(theme) {
      androidx.compose.runtime.CompositionLocalProvider(
          LocalReduceMotion provides reduceMotion, LocalReaderTextScale provides theme.readerTextScale,
          tech.dukedigital.linewise.ui.dates.LocalCalendar provides container.calendar,
          tech.dukedigital.linewise.ui.theme.LocalSectionFolds provides folds,
          tech.dukedigital.linewise.ui.help.LocalOpenHelp provides { doc, anchor -> push(Screen.Help(doc, anchor)) },
      ) {
        val dark = theme.isDark()
        // Material shared-axis motion between screens: forward slides in from the end, Back reverses it.
        // None at all when the system asks for reduced motion.
        // Any of a script's screens counts as opening it, for the library's "Last opened" order.
        val openedScript = when (val top = stack.lastOrNull()) {
            is Screen.Reader -> top.script
            is Screen.Rehearsal -> top.script
            is Screen.Review -> top.script
            is Screen.Cast -> top.script
            is Screen.Progress -> top.script
            else -> null
        }
        LaunchedEffect(openedScript) { openedScript?.let { container.scripts.markOpened(it) } }
        // A tapped reminder: its scope becomes the script's next run, and the rehearsal opens over the library.
        // Collected, not keyed on the value: clearing it must not cancel the opening half-way (the first build cleared
        // it first, which restarted the effect and left the user on the library).
        LaunchedEffect(container) {
            container.reminderLaunch.collect { l ->
                if (l == null) return@collect
                val entry = (container.scripts.library.first() + container.scripts.archived.first()).firstOrNull { it.script.id == l.script }
                if (entry != null) {
                    container.settings.setLastScope(l.script, l.scope)
                    stack.removeAll { it != Screen.Library }
                    push(Screen.Rehearsal(l.script, entry.script.title))
                }
                container.reminderLaunch.compareAndSet(l, null)
            }
        }
        androidx.compose.animation.AnimatedContent(
            targetState = stack.toList(),
            transitionSpec = {
                if (reduceMotion) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                else sharedAxisX(forward = targetState.size >= initialState.size)
            },
            contentKey = { it.last() },
            label = "screens",
        ) { shown ->
        when (val screen = shown.last()) {
            Screen.Library -> LibraryScreen(
                pendingDeletes = container.pendingDeletes.ids,
                entries = library,
                progress = progress,
                archived = archived,
                importState = importState,
                theme = theme,
                dynamicColorAvailable = isDynamicColorSupported(),
                onThemeChange = { scope.launch { container.settings.setTheme(it) } },
                onImport = onImportRequest,
                onCancelImport = container.imports::cancel,
                onDismissImport = container.imports::dismiss,
                onOpenVoices = container.voiceModel?.let { { push(Screen.Voices) } },
                onOpenAbout = { push(Screen.About) },
                onOpenHelp = { push(Screen.Help()) },
                onBackUp = if (container.backup != null && onSaveBackup != null) ({ backingUp = true }) else null,
                onRestore = if (container.backup != null) onPickBackup else null,
                sort = librarySort,
                onSortChange = { s -> scope.launch { container.settings.setLibrarySort(s) } },
                castNames = castNames,
                showDates = showDates,
                today = today(),
                actions = remember(container) {
                    object : LibraryActions {
                        override fun rename(id: ScriptId, title: String) {
                            scope.launch { container.scripts.rename(id, title) }
                        }
                        override fun setArchived(id: ScriptId, archived: Boolean) {
                            scope.launch { container.scripts.setArchived(id, archived) }
                        }
                        override fun delete(id: ScriptId) {
                            controllers.remove(id)
                            container.pendingDeletes.add(id)
                        }
                        override fun undoDelete(id: ScriptId) = container.pendingDeletes.undo(id)
                        override fun commitDelete(id: ScriptId) = container.pendingDeletes.commit(id)
                        override fun hasKeptFile(entry: LibraryEntry) = container.sources?.has(entry.script.id) ?: false
                        override fun reimport(entry: LibraryEntry) {
                            val c = controller(entry.script.id)
                            // An accepted or arranged page order sticks for later re-imports.
                            scope.launch {
                                val order = container.settings.pageOrder(entry.script.id)
                                onReimportRequest(entry.script.id, entry.script.title, order) { result -> c.reimport(result) }
                            }
                        }
                        override fun open(entry: LibraryEntry) = push(Screen.Reader(entry.script.id, entry.script.title))
                        override fun openReview(entry: LibraryEntry) = push(Screen.Review(entry.script.id, entry.script.title))
                        override fun openCast(entry: LibraryEntry) = push(Screen.Cast(entry.script.id, entry.script.title))
                        override fun openProgress(entry: LibraryEntry) = push(Screen.Progress(entry.script.id, entry.script.title))
                        override fun share(entry: LibraryEntry) { sharing = entry.script.id to entry.script.title }
                        override fun setPinned(entry: LibraryEntry, pinned: Boolean) { scope.launch { container.scripts.setPinned(entry.script.id, pinned) } }
                        override fun setShowDate(entry: LibraryEntry, kind: tech.dukedigital.linewise.model.ShowDateKind, day: Long?) {
                            scope.launch { showDateRepo.set(entry.script.id, kind, day) }
                        }
                        // A picked picture goes to the crop screen first; it becomes the cover only from there.
                        override val chooseCover: ((LibraryEntry) -> Unit)? = container.covers?.let { covers ->
                            { e -> scope.launch { covers.choose(e.script.id)?.let { push(Screen.CoverCrop(e.script.id, e.script.title, it, isNew = true)) } } }
                        }
                        override fun adjustCover(entry: LibraryEntry) {
                            entry.script.coverStamp?.let { push(Screen.CoverCrop(entry.script.id, entry.script.title, it, isNew = false)) }
                        }
                        override fun setCover(entry: LibraryEntry, stamp: Long?) { scope.launch { container.scripts.setCover(entry.script.id, stamp, entry.script.coverCrop) } }
                        override suspend fun coverPicture(entry: LibraryEntry, stamp: Long, widthPx: Int) =
                            container.covers?.load(entry.script.id, stamp, entry.script.coverCrop, widthPx)
                        override val newVersion: ((LibraryEntry) -> Unit)? = newVersion?.let { nv -> { e -> nv(e.script.id, e.script.title) } }
                    }
                },
            )
            is Screen.Reader -> ReaderRoute(
                memory = readerMemory.getOrPut(screen.script) { ReaderMemory() },
                controller = controller(screen.script),
                title = screen.title,
                dark = dark,
                onBack = ::pop,
                onReview = { push(Screen.Review(screen.script, screen.title)) },
                onRehearse = { from -> push(Screen.Rehearsal(screen.script, screen.title, from)) },
                onCast = { push(Screen.Cast(screen.script, screen.title)) },
                onProgress = { push(Screen.Progress(screen.script, screen.title)) },
                markDirections = theme.markDirections,
                focus = screen.focus,
                selectLinesOf = screen.selectLinesOf,
                onShowSource = { id -> push(Screen.Source(screen.script, screen.title, item = id)) },
                // A text script's pages are drawn from the file in order: nothing to arrange.
                onPageOrder = { push(Screen.PageOrder(screen.script, screen.title)) }.takeUnless {
                    produceState(false, screen.script) { value = container.scripts.isTextScript(screen.script) }.value
                },
                // A re-import of this script, running or just finished (after "Use this order", for example).
                reimport = importState.takeIf { s ->
                    when (s) {
                        is tech.dukedigital.linewise.importer.ImportState.Running -> s.reimport && s.fileName == screen.title
                        is tech.dukedigital.linewise.importer.ImportState.Reimported -> s.script == screen.script
                        else -> false
                    }
                },
                onReimportSeen = { container.imports.dismiss() },
                onShare = { sharing = screen.script to screen.title },
                onNewVersion = newVersion?.let { nv -> { nv(screen.script, screen.title) } },
                pronunciation = container.voiceModel?.let {
                    val entries by remember(screen.script) { container.scripts.pronunciations(screen.script) }.collectAsState(emptyList())
                    val voices = container.voices
                    tech.dukedigital.linewise.ui.voices.PronunciationAccess(
                        entries = entries,
                        onSave = { p, was -> scope.launch { container.scripts.setPronunciation(screen.script, p, was) } },
                        onRemove = { w -> scope.launch { container.scripts.removePronunciation(screen.script, w) } },
                        onHear = { text -> scope.launch { voices?.stopSample(); voices?.sayAsWritten(text) } },
                    )
                },
                myLines = readerMask,
                onMyLines = { m -> scope.launch { container.settings.setReaderMask(m) } },
                // Rehearse a section: it becomes the script's scope, then rehearsal opens on it.
                onRehearseSection = { sec ->
                    scope.launch {
                        container.settings.setLastScope(screen.script, tech.dukedigital.linewise.rehearsal.RehearsalScope.InSection(sec))
                        push(Screen.Rehearsal(screen.script, screen.title))
                    }
                },
            )
            Screen.Voices -> container.voiceModel?.let { model ->
                val natural by container.settings.naturalVoices.collectAsState(true)
                val sizes by (container.clipStore?.sizes ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap())).collectAsState()
                val stored = (library + archived).mapNotNull { e -> sizes[e.script.id]?.let { e.script.id to (e.script.title to it) } }
                tech.dukedigital.linewise.ui.voices.VoicesScreen(
                    model = model,
                    onBack = ::pop,
                    onMeteredNetwork = container.onMeteredNetwork,
                    onLoadFromFile = container.loadVoiceModelFromFile,
                    useInRehearsal = natural,
                    onUseInRehearsal = { on -> scope.launch { container.settings.setNaturalVoices(on) } },
                    stored = stored.map { it.second },
                    onClearStored = { i -> stored.getOrNull(i)?.first?.let { id -> scope.launch { container.clipStore?.clear(id) } } },
                )
            }
            is Screen.Cast -> tech.dukedigital.linewise.ui.cast.CastScreen(
                controller = controller(screen.script),
                title = screen.title,
                dark = dark,
                voices = container.voices,
                onBack = ::pop,
                onPronunciation = container.voiceModel?.let { { push(Screen.Pronunciation(screen.script, screen.title)) } },
                onShowLines = { id ->
                    val doc = controller(screen.script).state.value?.doc
                    val first = doc?.items?.firstOrNull { (it.item as? tech.dukedigital.linewise.model.Item.Line)?.speaker?.members?.contains(id) == true }?.item?.id
                    // Back from the lines returns to the cast, so drop a reader already below us.
                    stack.removeAll { it is Screen.Reader && it.script == screen.script }
                    push(Screen.Reader(screen.script, screen.title, focus = first, selectLinesOf = id))
                },
            )
            Screen.About -> tech.dukedigital.linewise.ui.about.AboutScreen(version = container.appVersion, onBack = ::pop)
            is Screen.Help -> tech.dukedigital.linewise.ui.help.HelpScreen(
                doc = screen.doc, anchor = screen.anchor, onBack = ::pop,
                onOpen = { doc, anchor -> push(Screen.Help(doc, anchor)) },
                onOpenAbout = { push(Screen.About) },
                onReplayIntro = { push(Screen.Intro) },
            )
            Screen.Intro -> tech.dukedigital.linewise.ui.help.IntroScreen(
                onDone = ::pop,
                onImport = { pop(); onImportRequest() },
                onGetVoices = container.voiceModel?.let { { pop(); push(Screen.Voices) } },
            )
            is Screen.CoverCrop -> {
                var picture by remember(screen) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
                var initial by remember(screen) { mutableStateOf<tech.dukedigital.linewise.model.CoverCrop?>(null) }
                LaunchedEffect(screen) {
                    initial = if (screen.isNew) tech.dukedigital.linewise.model.CoverCrop.CENTRE
                    else container.scripts.cover(screen.script)?.second ?: tech.dukedigital.linewise.model.CoverCrop.CENTRE
                    picture = container.covers?.whole(screen.script, screen.stamp, 2048)
                    // The file is gone (removed meanwhile): nothing to place.
                    if (picture == null) pop()
                }
                tech.dukedigital.linewise.ui.library.CoverCropScreen(
                    title = screen.title, picture = picture, initial = initial ?: tech.dukedigital.linewise.model.CoverCrop.CENTRE,
                    onDone = { crop ->
                        container.appScope.launch { container.scripts.setCover(screen.script, screen.stamp, crop) }
                        pop()
                    },
                    // A picked picture left here is never the cover; its file goes at the next start (prune).
                    onCancel = ::pop,
                )
            }
            is Screen.Pronunciation -> {
                val entries by remember(screen.script) { container.scripts.pronunciations(screen.script) }.collectAsState(emptyList())
                val doc = controller(screen.script).state.collectAsState().value?.doc
                LaunchedEffect(screen.script) { controller(screen.script).open() }
                val suggestions = remember(doc, entries) {
                    doc?.let { d -> tech.dukedigital.linewise.voices.Respell.candidates(d.characters.map { it.character.name }, d.items.map { it.item }, entries) }.orEmpty()
                }
                val voices = container.voices
                DisposableEffect(voices) { onDispose { voices?.stopSample() } }
                tech.dukedigital.linewise.ui.voices.PronunciationScreen(
                    title = screen.title,
                    entries = entries,
                    suggestions = suggestions,
                    onSave = { p, was -> scope.launch { container.scripts.setPronunciation(screen.script, p, was) } },
                    onRemove = { w -> scope.launch { container.scripts.removePronunciation(screen.script, w) } },
                    onHear = { text -> scope.launch { voices?.stopSample(); voices?.sayAsWritten(text) } },
                    onBack = ::pop,
                )
            }
            is Screen.Rehearsal -> {
                val rc = controller(screen.script)
                LaunchedEffect(rc) { rc.open() }
                val st by rc.state.collectAsState()
                val doc = st?.doc
                val loaded = doc != null
                LaunchedEffect(loaded) {
                    if (doc == null) return@LaunchedEffect
                    container.rehearsal.open(screen.script, screen.title, doc, screen.from)
                    // From the progress screen: a weak spots run, or a full one.
                    val weak = screen.weakOnly
                    if (weak != null && container.rehearsal.session.value?.weakOnly != weak) container.rehearsal.setWeakOnly(weak)
                }
                // Changing roles re-plans which lines wait for the user, keeping the current line.
                val mine = doc?.characters?.filter { it.character.isMine }?.map { it.character.id }?.toSet()
                LaunchedEffect(mine) { if (doc != null && container.rehearsal.session.value?.script == screen.script) container.rehearsal.refresh(doc) }
                var roles by remember { mutableStateOf(false) }
                // Leaving the screen pauses; turning the screen off does not.
                DisposableEffect(Unit) { onDispose { container.rehearsal.engine.pause() } }
                val sections by rc.sections.collectAsState()
                val notes by rc.notes.collectAsState()
                RehearsalScreen(container.rehearsal, dark, onBack = ::pop, onRoles = { roles = true }, sections = sections, notes = notes, speech = container.speech, requestMicrophone = container.requestMicrophone, audioRoutes = container.audioRoutes, settingsRepo = container.settings, voiceMaker = container.voiceMaker)
                if (roles) RolesSheet(
                    cast = doc?.characters?.map { it.character }.orEmpty(),
                    onToggle = { id, m -> rc.setMine(id, m) },
                    onDismiss = { roles = false },
                )
            }
            is Screen.Progress -> tech.dukedigital.linewise.ui.progress.ProgressScreen(
                controller = controller(screen.script),
                title = screen.title,
                attempts = remember(screen.script) { container.knowledge?.attempts(screen.script) ?: kotlinx.coroutines.flow.flowOf(emptyList()) },
                now = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
                onBack = ::pop,
                onRehearse = { sc, weak ->
                    scope.launch {
                        container.settings.setLastScope(screen.script, sc)
                        push(Screen.Rehearsal(screen.script, screen.title, weakOnly = weak))
                    }
                },
                onShowLine = { id ->
                    stack.removeAll { it is Screen.Reader && it.script == screen.script }
                    push(Screen.Reader(screen.script, screen.title, focus = id))
                },
                onReset = { scope.launch { container.knowledge?.reset(screen.script) } },
                practiceWeek = remember(screen.script) { container.knowledge?.practiceWeek(screen.script) ?: kotlinx.coroutines.flow.emptyFlow() },
                showPracticeDays = container.settings.showPracticeDays.collectAsState(false).value,
                onShowPracticeDays = { on -> scope.launch { container.settings.setShowPracticeDays(on) } },
                showDates = showDates[screen.script].orEmpty(),
                today = today(),
                onSetShowDate = { kind, day -> scope.launch { showDateRepo.set(screen.script, kind, day) } },
                reminders = container.reminderNotifications?.let { remember(screen.script) { reminderRepo.forScript(screen.script) }.collectAsState(emptyList()).value },
                onSaveReminder = { r ->
                    scope.launch {
                        reminderRepo.save(if (r.id.isEmpty()) r.copy(id = tech.dukedigital.linewise.model.IdGenerator.Random.next(), script = screen.script) else r)
                        container.reminderNotifications?.request()
                    }
                },
                onDeleteReminder = { id -> scope.launch { reminderRepo.delete(id) } },
                onEnableReminder = { id, on -> scope.launch { reminderRepo.setEnabled(id, on); if (on) container.reminderNotifications?.request() } },
                notificationsBlocked = container.reminderNotifications?.blocked?.collectAsState()?.value ?: false,
                onOpenNotificationSettings = container.reminderNotifications?.let { n -> n::openSettings },
            )
            is Screen.Review -> ReviewScreen(
                controller = controller(screen.script),
                onBack = ::pop,
                onShow = { id ->
                    // From review to the line: drop a reader already below us, so Back returns to review.
                    stack.removeAll { it is Screen.Reader && it.script == screen.script }
                    push(Screen.Reader(screen.script, screen.title, focus = id))
                },
                onShowSource = { id, page -> push(Screen.Source(screen.script, screen.title, id, page)) },
                onUsePageOrder = { order -> usePageOrder(screen.script, screen.title, order) },
                onArrangePages = { push(Screen.PageOrder(screen.script, screen.title)) },
                busy = (importState as? tech.dukedigital.linewise.importer.ImportState.Running)?.let { it.reimport && it.fileName == screen.title } == true,
            )
            is Screen.PageOrder -> {
                var saved by remember(screen.script) { mutableStateOf<List<String>?>(null) }
                var ready by remember(screen.script) { mutableStateOf(false) }
                LaunchedEffect(screen.script) { saved = container.settings.pageOrder(screen.script); ready = true }
                if (ready) tech.dukedigital.linewise.ui.source.PageOrderRoute(
                    controller = controller(screen.script),
                    title = screen.title,
                    pages = container.pageImages,
                    savedOrder = saved,
                    onBack = ::pop,
                    onApply = { order -> usePageOrder(screen.script, screen.title, order); pop() },
                )
            }
            is Screen.Changes -> {
                val v = pendingVersion
                if (v == null || v.script != screen.script) LaunchedEffect(Unit) { stack.remove(screen) }
                else tech.dukedigital.linewise.ui.changes.ChangesScreen(
                    pending = v,
                    sections = remember(v.script) { tech.dukedigital.linewise.data.SectionRepository(container.db, container.io).sections(v.script) }
                        .collectAsState(emptyList()).value,
                    onBack = { pendingVersion = null; pop() },
                    onAcceptDates = { kinds ->
                        v.dateChanges.filter { it.kind in kinds }.forEach { d -> showDateRepo.set(v.script, d.kind, d.theirs) }
                    },
                    onAccept = { accepted, acceptedCast, theirNotes ->
                        val label = v.from?.let { org.jetbrains.compose.resources.getString(tech.dukedigital.linewise.resources.Res.string.note_from, it) }
                            ?: org.jetbrains.compose.resources.getString(tech.dukedigital.linewise.resources.Res.string.note_from_update)
                        versionResult = controller(v.script).acceptVersion(v, accepted, theirNotes, acceptedCast, theirLabel = label)
                        v.onAccepted()
                        pendingVersion = null
                        stack.remove(screen)
                        // Land in the script, so the result and its Undo are where the user can see them.
                        if ((stack.lastOrNull() as? Screen.Reader)?.script != v.script) push(Screen.Reader(v.script, v.title))
                    },
                )
            }
            is Screen.Source -> tech.dukedigital.linewise.ui.source.SourceRoute(
                controller = controller(screen.script),
                title = screen.title,
                pages = container.pageImages,
                item = screen.item,
                page = screen.page,
                onBack = ::pop,
                onOpenInReader = { id ->
                    // Back from the reader returns here; a reader further down the stack is dropped.
                    stack.removeAll { it is Screen.Reader && it.script == screen.script }
                    push(Screen.Reader(screen.script, screen.title, focus = id))
                },
                onFindFile = onFindSourceRequest?.let { find -> { onKept -> find(screen.script, onKept) } },
            )
        }
        }
        // A package that arrived: preview, the parts the user plays, then add it and open it.
        val received = inbox?.pending?.collectAsState()?.value
        if (received != null && inbox != null) {
            val ok = received.read as? tech.dukedigital.linewise.share.PackageRead.Ok
            var matches by remember(received) { mutableStateOf(emptyList<tech.dukedigital.linewise.data.PackageMatch>()) }
            LaunchedEffect(received) { matches = ok?.let { packages.matches(it.manifest) } ?: emptyList() }
            tech.dukedigital.linewise.ui.share.ReceiveSheet(
                received = received,
                matches = matches,
                onAdd = { mine ->
                    if (ok != null) {
                        val id = packages.addAsNew(ok.manifest, ok.content, mine)
                        inbox.done()
                        push(Screen.Reader(id, ok.manifest.title))
                    }
                },
                onDismiss = { inbox.done() },
                onUpdate = ok?.let { pkg -> { match ->
                    val c = controller(match.script)
                    val current = c.currentDoc()
                    val myDates = showDateRepo.load(match.script)
                    val base = c.revisions.lastReceived(match.script)
                    val incoming = tech.dukedigital.linewise.edit.ScriptDocument(pkg.content.items, pkg.content.characters, pkg.content.groups)
                    inbox.done()
                    showVersion(tech.dukedigital.linewise.ui.changes.PendingVersion(
                        match.script, match.title, current,
                        tech.dukedigital.linewise.edit.VersionDiff.fromPackage(current, base, incoming),
                        detail = tech.dukedigital.linewise.data.RevisionRepository.PACKAGE_DETAIL + pkg.manifest.from.orEmpty(),
                        revision = pkg.manifest.revision,
                        theirNotes = pkg.content.notes, theirHighlights = pkg.content.highlights,
                        from = pkg.manifest.from?.takeIf { it.isNotBlank() },
                        dateChanges = tech.dukedigital.linewise.model.ShowDates.changes(myDates, pkg.content.dates),
                    ))
                } },
            )
        }
        versionResult?.let { r ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { versionResult = null },
                text = {
                    val res = tech.dukedigital.linewise.resources.Res.string
                    val parts = listOfNotNull(
                        if (r.orphanNotes > 0) org.jetbrains.compose.resources.pluralStringResource(tech.dukedigital.linewise.resources.Res.plurals.changes_orphans, r.orphanNotes, r.revision, r.orphanNotes)
                        else org.jetbrains.compose.resources.stringResource(res.changes_done, r.revision),
                        r.sectionsFitted.takeIf { it.isNotEmpty() }?.let { org.jetbrains.compose.resources.stringResource(res.changes_sections_fitted, it.joinToString(", ")) },
                        r.sectionsEmpty.takeIf { it.isNotEmpty() }?.let { org.jetbrains.compose.resources.stringResource(res.changes_sections_empty, it.joinToString(", ")) },
                    )
                    Text(parts.joinToString("\n\n"))
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { versionResult = null }) {
                        Text(org.jetbrains.compose.resources.stringResource(tech.dukedigital.linewise.resources.Res.string.action_ok))
                    }
                },
            )
        }
        if (noChanges) androidx.compose.material3.AlertDialog(
            onDismissRequest = { noChanges = false },
            text = { Text(org.jetbrains.compose.resources.stringResource(tech.dukedigital.linewise.resources.Res.string.changes_none)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { noChanges = false }) {
                    Text(org.jetbrains.compose.resources.stringResource(tech.dukedigital.linewise.resources.Res.string.action_ok))
                }
            },
        )
        val backups = container.backup
        if (backingUp && backups != null && onSaveBackup != null) {
            val gone = container.pendingDeletes.ids.collectAsState().value
            val all = (library + archived).filter { it.script.id !in gone }
            tech.dukedigital.linewise.ui.backup.BackupSheet(
                all,
                onSave = { ids, withFiles, withSettings ->
                    val only = ids.singleOrNull()?.let { id -> all.firstOrNull { it.script.id == id }?.script?.title }
                    val name = tech.dukedigital.linewise.data.Backup.fileName(tech.dukedigital.linewise.ui.backup.isoDay(today()), only)
                    runCatching {
                        if (onSaveBackup(name) { out -> backups.write(out, ids, withFiles, withSettings) }) tech.dukedigital.linewise.ui.backup.BackupOutcome.Done(ids.size)
                        else tech.dukedigital.linewise.ui.backup.BackupOutcome.Cancelled
                    }.getOrElse { e -> tech.dukedigital.linewise.ui.backup.BackupOutcome.Failed(e.message ?: e::class.simpleName.orEmpty()) }
                },
                onDismiss = { backingUp = false },
            )
        }
        val incomingBackup = inbox?.backup?.collectAsState()?.value
        if (incomingBackup != null && inbox != null && backups != null) {
            var preview by remember(incomingBackup) { mutableStateOf<tech.dukedigital.linewise.data.BackupPreview?>(null) }
            LaunchedEffect(incomingBackup) {
                preview = runCatching { backups.preview(incomingBackup.open()) }
                    .getOrElse { tech.dukedigital.linewise.data.BackupPreview.Failed(tech.dukedigital.linewise.data.BackupProblem.NOT_A_BACKUP) }
            }
            tech.dukedigital.linewise.ui.backup.RestoreSheet(
                preview,
                onRestore = { chosen, withSettings ->
                    runCatching {
                        val r = backups.restore(incomingBackup.open(), chosen, withSettings)
                        // A replaced script's open screens and cached state belong to the copy that is gone.
                        (r.replaced + r.restored).forEach { controllers.remove(it); readerMemory.remove(it) }
                        if (r.replaced.isNotEmpty()) stack.removeAll { it != Screen.Library }
                        tech.dukedigital.linewise.ui.backup.BackupOutcome.Done(r.restored.size)
                    }.getOrElse { e ->
                        val res = tech.dukedigital.linewise.resources.Res.string
                        tech.dukedigital.linewise.ui.backup.BackupOutcome.Failed(when ((e as? tech.dukedigital.linewise.data.BackupException)?.problem) {
                            tech.dukedigital.linewise.data.BackupProblem.NOT_A_BACKUP -> org.jetbrains.compose.resources.getString(res.restore_not_a_backup)
                            tech.dukedigital.linewise.data.BackupProblem.TOO_NEW -> org.jetbrains.compose.resources.getString(res.restore_too_new)
                            tech.dukedigital.linewise.data.BackupProblem.DAMAGED -> org.jetbrains.compose.resources.getString(res.restore_damaged)
                            null -> e.message ?: e::class.simpleName.orEmpty()
                        })
                    }
                },
                onDismiss = { inbox.backupDone() },
            )
        }
        sharing?.let { (script, title) ->
            var from by remember(script) { mutableStateOf<String?>(null) }
            var choice by remember(script) { mutableStateOf<tech.dukedigital.linewise.ui.share.ShareChoice?>(null) }
            LaunchedEffect(script) {
                choice = container.settings.shareChoice()?.let { c -> tech.dukedigital.linewise.ui.share.ShareChoice.entries.firstOrNull { it.name == c } }
                    ?: tech.dukedigital.linewise.ui.share.ShareChoice.VOICES
                from = container.settings.shareFrom()
            }
            val ready = choice
            if (ready != null && from != null && onSharePackage != null) tech.dukedigital.linewise.ui.share.ShareSheet(
                title = title,
                initialChoice = ready,
                initialFrom = from.orEmpty(),
                canSave = onSavePackage != null,
                onSend = { c, name, toFile ->
                    container.settings.setShare(name, c.name)
                    runCatching {
                        val pkg = packages.export(script, c.parts, name)
                        if (toFile) onSavePackage?.invoke(pkg) else onSharePackage(pkg)
                    }.exceptionOrNull()?.let { e -> org.jetbrains.compose.resources.getString(tech.dukedigital.linewise.resources.Res.string.share_failed, e.message ?: e::class.simpleName.orEmpty()) }
                },
                onDismiss = { sharing = null },
            )
        }
      }
    }
}

/** What the reader keeps for a script while the user is on other screens. */
class ReaderMemory {
    val list = androidx.compose.foundation.lazy.LazyListState()
    /** Outline groups the user closed: heading item IDs, or [SECTIONS_GROUP]. */
    val collapsed = mutableStateListOf<String>()

    companion object { const val SECTIONS_GROUP = "sections" }
}

/** True when the system asks for reduced motion: screen and list animations are skipped. */
val LocalReduceMotion = androidx.compose.runtime.staticCompositionLocalOf { false }

/** The script's text size, on top of the system font size ([tech.dukedigital.linewise.settings.ThemeSettings.readerTextScale]). */
val LocalReaderTextScale = androidx.compose.runtime.compositionLocalOf { 1f }

/** Script text in [content] at the reader's text size: only text grows, so spacing and touch targets stay as they are. */
@androidx.compose.runtime.Composable
fun ScriptText(content: @androidx.compose.runtime.Composable () -> Unit) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    val scale = LocalReaderTextScale.current
    if (scale == 1f) content()
    else androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, d.fontScale * scale),
    ) { content() }
}

/** Material 3 shared axis (X): a short slide with a cross-fade, 300 ms on the emphasized curve. */
private fun sharedAxisX(forward: Boolean): androidx.compose.animation.ContentTransform {
    val ease = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val slide = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(300, easing = ease)
    val enter = androidx.compose.animation.slideInHorizontally(slide) { w -> if (forward) w / 10 else -w / 10 } +
        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(210, delayMillis = 90, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
    val exit = androidx.compose.animation.slideOutHorizontally(slide) { w -> if (forward) -w / 10 else w / 10 } +
        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90, easing = androidx.compose.animation.core.FastOutLinearInEasing))
    return enter togetherWith exit
}
