package tech.dukedigital.linewise.ui.a11y

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.runtime.key
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.unit.Density
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.rehearsal.RehearsalController
import tech.dukedigital.linewise.rehearsal.RehearsalEngine
import tech.dukedigital.linewise.rehearsal.Voice
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.speech.SpeechListener
import tech.dukedigital.linewise.ui.cast.CastScreen
import tech.dukedigital.linewise.ui.library.LibraryActions
import tech.dukedigital.linewise.ui.library.LibraryScreen
import tech.dukedigital.linewise.ui.reader.ReaderController
import tech.dukedigital.linewise.ui.reader.ReaderScreen
import tech.dukedigital.linewise.ui.rehearsal.RehearsalScreen
import tech.dukedigital.linewise.ui.source.PageOrderScreen
import tech.dukedigital.linewise.ui.theme.AppearanceContent
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.util.Properties
import kotlin.test.Test

/** Every control on the main screens has a name and a 48 dp touch area, at normal and doubled font size. */
@OptIn(ExperimentalTestApi::class)
class AccessibilityAuditTest {
    private object Silent : Voice {
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) = awaitCancellation()
        override fun stop() {}
    }
    private object NoMic : SpeechListener {
        override suspend fun prepare() {}
        override fun listen() = emptyFlow<tech.dukedigital.linewise.speech.Heard>()
    }
    private object NoActions : LibraryActions {
        override fun rename(id: ScriptId, title: String) {}
        override fun setArchived(id: ScriptId, archived: Boolean) {}
        override fun delete(id: ScriptId) {}
        override fun open(entry: LibraryEntry) {}
        override fun openReview(entry: LibraryEntry) {}
        override fun openCast(entry: LibraryEntry) {}
        override fun reimport(entry: LibraryEntry) {}
    }

    private object NoHttp : tech.dukedigital.linewise.voices.ModelHttp {
        override suspend fun get(url: String, from: Long, onStatus: (Int) -> Unit, onBytes: suspend (ByteArray, Int) -> Unit) = 0
    }
    private object NoDisk : tech.dukedigital.linewise.voices.ModelDisk {
        override fun stagedSize(name: String) = 0L
        override fun append(name: String, bytes: ByteArray, count: Int) {}
        override fun clearStaged(name: String) {}
        override fun stagedSha256(name: String) = ""
        override fun install() {}
        override fun installed() = false
        override fun installedBytes() = 0L
        override fun removeStaging() {}
        override fun removeInstalled() {}
        override fun freeBytes() = Long.MAX_VALUE
    }

    private class Fixture(
        val db: LinewiseDatabase, val id: ScriptId, val session: ScriptSession, val reader: ReaderController,
        val rehearsal: RehearsalController, val entries: List<LibraryEntry>, val scope: CoroutineScope,
    )

    private suspend fun fixture(): Fixture {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val io = Dispatchers.Unconfined
        val source = document(true, listOf(
            Row("ACT I", boldWords = -1), Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
            cue("NORA", "You're late."), cue("THEO", "The bus was late."),
            Row("Scene 2", x = 460f, gapBefore = 2, boldWords = -1),
            cue("NORA", "Ten minutes to places."), cue("THEO", "I know it."),
        ))
        val scripts = ScriptRepository(db, io, IdGenerator.sequential("s"))
        val id = scripts.saveImport(ScriptImporter(IdGenerator.sequential("i")).import(source), "sample.pdf")
        val session = ScriptSession.open(id, db, io)
        val nora = session.state.value.doc.characters.first { it.character.name == "NORA" }.character
        session.apply(Editor().setMine(session.state.value.doc, nora.id, true)!!)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val reader = ReaderController(scope, db, io, id).also { it.open() }
        while (reader.state.value == null) kotlinx.coroutines.delay(10)
        val rehearsal = RehearsalController(scope, RehearsalEngine(scope, Silent), SettingsRepository(db, io))
        rehearsal.open(id, "A Sample Play", session.state.value.doc)
        val entries = scripts.library.first()
        return Fixture(db, id, session, reader, rehearsal, entries, scope)
    }

    /** A screen to audit; [open] taps whatever brings up the part being checked (a sheet or dialog). */
    private class Screen(val name: String, val open: (ComposeUiTest.() -> Unit)? = null, val content: @Composable () -> Unit)

    @Test fun mainScreens() = runBlocking {
        val f = fixture()
        val reader = f.reader; val rehearsal = f.rehearsal; val entries = f.entries
        val pages = (1..6).map { "$it" }
        val helpGuide = tech.dukedigital.linewise.ui.help.loadHelpDoc("voices")!!
        val dates = listOf(
            tech.dukedigital.linewise.model.ShowDate(tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK, 20_012),
            tech.dukedigital.linewise.model.ShowDate(tech.dukedigital.linewise.model.ShowDateKind.OPENING, 20_040),
        )
        val screens = listOf<Pair<String, @Composable () -> Unit>>(
            "library" to {
                LibraryScreen(entries, emptyList(), null, ThemeSettings(), false, {}, {}, {}, {}, NoActions,
                    showDates = mapOf(entries.first().script.id to dates), today = 20_000)
            },
            "reader" to { ReaderScreen("A Sample Play", reader.state.value, emptyList(), false, false, SnackbarHostState(), reader, onBack = {}, onReview = {}) },
            "reader-selected" to {
                val line = reader.state.value!!.doc.items.map { it.item }.filterIsInstance<tech.dukedigital.linewise.model.Item.Line>().first().id
                ReaderScreen("A Sample Play", reader.state.value, listOf(line), false, false, SnackbarHostState(), reader, onBack = {}, onReview = {})
            },
            "rehearsal" to { RehearsalScreen(rehearsal, false, onBack = {}, onRoles = {}, speech = NoMic) },
            "drive" to { RehearsalScreen(rehearsal, false, onBack = {}, onRoles = {}, speech = NoMic, initialDrive = true) },
            "cast" to { CastScreen(reader, "A Sample Play", false, voices = null, onBack = {}, onShowLines = {}) },
            "page-order" to { PageOrderScreen("A Sample Play", pages, false, pages, null, thumbnail = { null }, onBack = {}, onApply = {}, page = { _, _ -> null }) },
            "appearance" to { AppearanceContent(ThemeSettings(), dynamicColorAvailable = true, onChange = {}, onOpenVoices = {}, onOpenAbout = {}) },
            "progress" to {
                tech.dukedigital.linewise.ui.progress.ProgressScreen(reader, "A Sample Play", kotlinx.coroutines.flow.flowOf(emptyList()), now = { 0L },
                    onBack = {}, onRehearse = { _, _ -> }, onShowLine = {}, onReset = {}, showDates = dates, today = 20_000,
                    reminders = listOf(
                        tech.dukedigital.linewise.model.Reminder("r1", f.id, 0b0010101, 18 * 60 + 30, label = "Scene 2"),
                        tech.dukedigital.linewise.model.Reminder("r2", f.id, tech.dukedigital.linewise.model.Reminders.EVERY_DAY, 8 * 60, untilDay = 20_012),
                    ),
                    notificationsBlocked = true, onOpenNotificationSettings = {})
            },
            "review" to { tech.dukedigital.linewise.ui.reader.ReviewScreen(reader, onBack = {}, onShow = {}) },
            "voices" to {
                val model = tech.dukedigital.linewise.voices.ModelDownloader(tech.dukedigital.linewise.voices.VoiceModels.SUPERTONIC, NoHttp, NoDisk,
                    CoroutineScope(Dispatchers.Unconfined), preview = tech.dukedigital.linewise.voices.ModelState.Installed(145_315_000))
                tech.dukedigital.linewise.ui.voices.VoicesScreen(model, onBack = {}, onMeteredNetwork = { false }, onLoadFromFile = {},
                    stored = listOf("A Sample Play" to 430_000L))
            },
            "pronunciation" to {
                tech.dukedigital.linewise.ui.voices.PronunciationScreen("A Sample Play", listOf(tech.dukedigital.linewise.voices.Pronunciation("Nora", "nor-uh")),
                    listOf("Theo"), onSave = { _, _ -> }, onRemove = {}, onHear = {}, onBack = {})
            },
            "about" to { tech.dukedigital.linewise.ui.about.AboutScreen(version = "0.8.0", onBack = {}) },
            "help" to { tech.dukedigital.linewise.ui.help.HelpScreen(null, null, onBack = {}, onOpen = { _, _ -> }, onOpenAbout = {}, onReplayIntro = {}) },
            "help-guide" to {
                tech.dukedigital.linewise.ui.help.HelpDocContent(helpGuide, null, androidx.compose.foundation.layout.PaddingValues(), follow = {})
            },
            "intro" to { tech.dukedigital.linewise.ui.help.IntroScreen(onDone = {}, onImport = {}, onGetVoices = {}) },
            "intro-last" to { tech.dukedigital.linewise.ui.help.IntroScreen(onDone = {}, onImport = {}, onGetVoices = {}, startPage = 3) },
            "cover-crop" to {
                tech.dukedigital.linewise.ui.library.CoverCropScreen("A Sample Play", androidx.compose.ui.graphics.ImageBitmap(400, 300),
                    tech.dukedigital.linewise.model.CoverCrop(0.5f, 0.5f, 2f), onDone = {}, onCancel = {})
            },
        )
        audit(screens.map { (name, content) -> Screen(name, content = content) })
        f.scope.cancel()
    }

    /** Sheets, dialogs and the screens reached from them: each checked on its own, as a screen reader meets it. */
    @Test fun sheetsAndDialogs() = runBlocking {
        val f = fixture()
        val doc = f.session.state.value.doc
        val cast = doc.characters.map { it.character }
        val nora = cast.first { it.name == "NORA" }
        val lines = doc.items.map { it.item }.filterIsInstance<tech.dukedigital.linewise.model.Item.Line>()
        val castEntries = ScriptRepository(f.db, Dispatchers.Unconfined).cast(f.id)
        val pkg = tech.dukedigital.linewise.data.PackageRepository(f.db, Dispatchers.Unconfined).export(f.id, emptySet(), from = "Jon")
        val received = tech.dukedigital.linewise.share.ReceivedPackage(tech.dukedigital.linewise.share.ScriptPackage.read(pkg.bytes), pkg.bytes.size.toLong())
        val ed = Editor(IdGenerator.sequential("e"))
        var next = doc.apply(ed.editText(doc, lines[1].id, "The train was late.")!!)
        next = next.apply(ed.delete(next, listOf(lines[2].id))!!)
        next = next.apply(ed.renameCharacter(next, nora.id, "NORAH")!!)
        val pending = tech.dukedigital.linewise.ui.changes.PendingVersion(f.id, "A Sample Play", doc, next, "new.pdf",
            theirNotes = listOf(tech.dukedigital.linewise.model.Note(lines[0].id, "Breathless.")),
            dateChanges = listOf(
                tech.dukedigital.linewise.model.ShowDates.DateChange(tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK, 20_010, 20_012),
                tech.dukedigital.linewise.model.ShowDates.DateChange(tech.dukedigital.linewise.model.ShowDateKind.OPENING, null, 20_040),
            ))
        val revisions = listOf(
            tech.dukedigital.linewise.data.RevisionEntry(2, 0, tech.dukedigital.linewise.data.RevisionSource.REIMPORT, "new.pdf", 12_000),
            tech.dukedigital.linewise.data.RevisionEntry(1, 0, tech.dukedigital.linewise.data.RevisionSource.IMPORT, "sample.pdf", 10_000),
        )
        val words = tech.dukedigital.linewise.ui.voices.PronunciationAccess(
            listOf(tech.dukedigital.linewise.voices.Pronunciation("Nora", "nor-uh")), onSave = { _, _ -> }, onRemove = {}, onHear = {})
        val showDates = listOf(tech.dukedigital.linewise.model.ShowDate(tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK, 20_012))
        val page by lazy { androidx.compose.ui.graphics.ImageBitmap(600, 800) }
        fun ComposeUiTest.tap(text: String) = onAllNodes(androidx.compose.ui.test.hasText(text).or(androidx.compose.ui.test.hasContentDescription(text)))
            .onFirst().performTouchInput { click() }

        audit(listOf(
            Screen("show-dates") {
                val calendar = object : tech.dukedigital.linewise.model.DeviceCalendar {
                    override fun available() = true
                    override fun add(event: tech.dukedigital.linewise.model.CalendarEvent) = true
                }
                androidx.compose.runtime.CompositionLocalProvider(tech.dukedigital.linewise.ui.dates.LocalCalendar provides calendar) {
                    tech.dukedigital.linewise.ui.dates.ShowDatesSheet("A Sample Play", showDates, onSet = { _, _ -> }, onDismiss = {})
                }
            },
            Screen("show-date-picker", open = { tap("Opening night") }) {
                tech.dukedigital.linewise.ui.dates.ShowDatesSheet("A Sample Play", showDates, onSet = { _, _ -> }, onDismiss = {})
            },
            Screen("reminder") { ReminderSheetSample(f, offBook = 20_012) },
            Screen("reminder-time", open = { tap("Change the time, " + tech.dukedigital.linewise.ui.formatTime(18 * 60)) }) { ReminderSheetSample(f, offBook = null) },
            Screen("rename") { tech.dukedigital.linewise.ui.library.RenameSheet("A Sample Play", onDone = {}) },
            Screen("script-sheet") { tech.dukedigital.linewise.ui.library.ScriptSheet(f.entries.first(), castEntries, onDismiss = {}) },
            Screen("note") { tech.dukedigital.linewise.ui.reader.NoteSheet(lines[0].text, null) {} },
            Screen("highlight") { tech.dukedigital.linewise.ui.reader.HighlightSheet(lines[0].text, emptyList(), { _, _ -> }, {}) },
            Screen("notes-list") {
                tech.dukedigital.linewise.ui.reader.NotesListSheet(doc, mapOf(lines[0].id to tech.dukedigital.linewise.model.Note(lines[0].id, "Breathless.")),
                    onOpen = {}, onDeleteOrphan = {}, onDismiss = {})
            },
            Screen("speaker") { tech.dukedigital.linewise.ui.reader.SpeakerSheet(cast, setOf(nora.id), onApply = {}, onCreate = {}, onDismiss = {}) },
            Screen("edit-text") { tech.dukedigital.linewise.ui.reader.EditTextSheet(lines[0], onDone = {}, onSplit = {}) },
            Screen("insert") { tech.dukedigital.linewise.ui.reader.InsertSheet(lines[0].id, null) { _, _, _ -> } },
            Screen("roles") { tech.dukedigital.linewise.ui.reader.RolesSheet(cast, onToggle = { _, _ -> }, onDismiss = {}) },
            Screen("view") { tech.dukedigital.linewise.ui.reader.ViewSheet(null, onChange = {}, onDismiss = {}) },
            Screen("history") { tech.dukedigital.linewise.ui.reader.HistorySheet(tech.dukedigital.linewise.ui.reader.HistoryAccess(revisions) {}, onDismiss = {}) },
            Screen("share") {
                tech.dukedigital.linewise.ui.share.ShareSheet("A Sample Play", tech.dukedigital.linewise.ui.share.ShareChoice.SCRIPT, "Jon", canSave = true,
                    onSend = { _, _, _ -> null }, onDismiss = {})
            },
            Screen("receive") {
                tech.dukedigital.linewise.ui.share.ReceiveSheet(received, listOf(tech.dukedigital.linewise.data.PackageMatch(f.id, "A Sample Play", 1)),
                    onAdd = {}, onDismiss = {}, onUpdate = {})
            },
            Screen("backup") {
                tech.dukedigital.linewise.ui.backup.BackupSheet(f.entries + f.entries.map { e -> e.copy(script = e.script.copy(id = ScriptId("other"), title = "Another Play", archived = true)) },
                    onSave = { _, _, _ -> tech.dukedigital.linewise.ui.backup.BackupOutcome.Cancelled }, onDismiss = {})
            },
            Screen("restore") {
                val m = tech.dukedigital.linewise.data.BackupManifest(schema = 1, madeAt = 1_765_000_000_000, settings = true, scripts = listOf(
                    tech.dukedigital.linewise.data.BackupScript(f.id.value, "p", "A Sample Play", source = true),
                    tech.dukedigital.linewise.data.BackupScript("other", "q", "Another Play"),
                ))
                tech.dukedigital.linewise.ui.backup.RestoreSheet(
                    tech.dukedigital.linewise.data.BackupPreview.Ok(m, mapOf(f.id.value to tech.dukedigital.linewise.data.PackageMatch(f.id, "A Sample Play", 1))),
                    onRestore = { _, _ -> tech.dukedigital.linewise.ui.backup.BackupOutcome.Done(1) }, onDismiss = {})
            },
            Screen("line-words") { tech.dukedigital.linewise.ui.voices.LineWordsSheet(lines[0].text, words, onDismiss = {}) },
            Screen("respell-guide") { tech.dukedigital.linewise.ui.voices.RespellGuide(onDismiss = {}) },
            Screen("pronunciation-dialog") {
                tech.dukedigital.linewise.ui.voices.PronunciationDialog("Nora", "nor-uh", "Nora", onHear = {}, onSave = {}, onRemove = {}, onDismiss = {})
            },
            Screen("changes") { tech.dukedigital.linewise.ui.changes.ChangesScreen(pending, onBack = {}, onAccept = { _, _, _ -> }) },
            Screen("source") {
                tech.dukedigital.linewise.ui.source.SourceScreen("A Sample Play", doc, tech.dukedigital.linewise.ui.source.SourceTarget("1", null),
                    pageIds = listOf("1", "2"), noFile = false, render = { _, _, _ -> page }, onTarget = {}, onBack = {}, onOpenInReader = {}, onFindFile = {})
            },
            Screen("source-nofile") {
                tech.dukedigital.linewise.ui.source.SourceScreen("A Sample Play", doc, null, pageIds = null, noFile = true, render = { _, _, _ -> null },
                    onTarget = {}, onBack = {}, onOpenInReader = {}, onFindFile = {})
            },
            Screen("rehearsal-settings", open = { tap("Rehearsal settings") }) {
                RehearsalScreen(f.rehearsal, false, onBack = {}, onRoles = {}, speech = NoMic)
            },
            Screen("rehearsal-scope", open = { tap("Whole script") }) {
                RehearsalScreen(f.rehearsal, false, onBack = {}, onRoles = {}, speech = NoMic)
            },
            Screen("cast-character", open = { tap("NORA") }) {
                CastScreen(f.reader, "A Sample Play", false, voices = null, onBack = {}, onShowLines = {})
            },
            Screen("cast-new-group", open = { tap("New group") }) {
                CastScreen(f.reader, "A Sample Play", false, voices = null, onBack = {}, onShowLines = {})
            },
        ))
        f.scope.cancel()
    }

    @Composable
    private fun ReminderSheetSample(f: Fixture, offBook: Long?) {
        val model = tech.dukedigital.linewise.knowledge.ProgressModel(f.session.state.value.doc, emptyList(), "Whole script")
        tech.dukedigital.linewise.ui.reminders.ReminderSheet(
            tech.dukedigital.linewise.model.Reminder("r", f.id, 0b0011111, 18 * 60, untilDay = offBook), isNew = false,
            parts = listOf(model.whole) + model.headingParts, offBook = offBook, onSave = {}, onDelete = {}, onDismiss = {},
        )
    }

    private fun audit(screens: List<Screen>) {
        val problems = mutableListOf<AccessibilityAudit.Problem>()
        val noHeading = mutableListOf<String>()
        // Normal, 200% font, and right to left (an RTL language's layout, with English text).
        // In batches: each test scene has a minute to finish, and a whole pass of the sheets took about that long.
        for ((fontScale, rtl) in listOf(1f to false, 2f to false, 1f to true)) for (batch in screens.indices.chunked(12)) {
            val d = 2.625f
            runDesktopComposeUiTest((412 * d).toInt(), (915 * d).toInt()) {
                var current by mutableStateOf(batch.first())
                setContent {
                    CompositionLocalProvider(
                        LocalDensity provides Density(d, fontScale),
                        androidx.compose.ui.platform.LocalLayoutDirection provides
                            if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
                    ) {
                        LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) { Surface { key(current) { screens[current].content() } } }
                    }
                }
                for (i in batch) {
                    current = i
                    waitForIdle()
                    screens[i].open?.let { it(); waitForIdle() }
                    val name = screens[i].name + (if (fontScale > 1f) " @200%" else "") + (if (rtl) " RTL" else "")
                    problems += AccessibilityAudit.check(name, this, d)
                    if (fontScale > 1f || rtl) {
                        val img = org.jetbrains.skia.Image.makeFromBitmap(onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap())
                        java.io.File("build/screenshots").apply { mkdirs() }.resolve((if (rtl) "rtl-" else "font200-") + "${screens[i].name}.png")
                            .writeBytes(img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
                    }
                    val heads = AccessibilityAudit.headings(this)
                    println("A11Y headings $name: $heads")
                    if (heads.none { it.isNotBlank() }) noHeading += name
                }
            }
        }
        problems.forEach { println("A11Y $it") }
        kotlin.test.assertTrue(problems.isEmpty(), "Accessibility problems:\n" + problems.joinToString("\n"))
        kotlin.test.assertTrue(noHeading.isEmpty(), "Screens without a heading: $noHeading")
    }
}
