package tech.dukedigital.linewise

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.content.Intent
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.rehearsal.RehearsalController
import tech.dukedigital.linewise.rehearsal.RehearsalEngine
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ImportController
import tech.dukedigital.linewise.importer.ImportState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import tech.dukedigital.linewise.ui.AppContainer

/** How long after a script opens for rehearsal its unneeded stored lines are pruned. */
private const val PRUNE_DELAY_MILLIS = 15_000L

class LinewiseApplication : Application() {
    /** Outlives screens, so an import keeps running when the user leaves the library. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Share packages arriving from other apps or the import button, until the library shows them. */
    val inbox = tech.dukedigital.linewise.share.PackageInbox()

    val sources: AndroidSources by lazy { AndroidSources(this).also { it.clearIncoming() } }

    val ocrCache: AndroidOcrCache by lazy { AndroidOcrCache(this) }

    /** Cover pictures the user chose; the activity sets its photo picker on it while on screen. */
    val covers: AndroidCovers by lazy { AndroidCovers(this) }

    /** Set by the activity on screen: asks the user for the microphone, true when it may be used. */
    @Volatile var microphoneRequester: (suspend () -> Boolean)? = null

    /** The natural voices' engine, for the debug voice check; null until the container is built. */
    var naturalEngine: NeuralEngine? = null
        private set

    /** Set by the activity on screen: lets the user pick a zip of the voice model; null when they cancel. */
    @Volatile var modelZipPicker: (suspend () -> android.net.Uri?)? = null

    /** Activities started and not yet stopped: above zero while Linewise is on screen. */
    private var started = 0
    val onScreen: Boolean get() = started > 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started++ }
            override fun onActivityStopped(activity: Activity) {
                started--
                // Off screen, Undo can't be reached and the process may be killed: finish pending deletes now.
                if (started == 0) container.pendingDeletes.commitAll()
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        // Times follow the phone's 12- or 24-hour setting, not only its language.
        tech.dukedigital.linewise.ui.systemClock24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        // Practice reminders: whenever one changes, or a script goes, the alarms follow.
        appScope.launch {
            tech.dukedigital.linewise.data.ReminderRepository(db, Dispatchers.IO).all.collect { ReminderScheduler.schedule(this@LinewiseApplication, it) }
        }
    }

    /** The database, opened on first use; reminders reach it without building the rest of the app. */
    val db: LinewiseDatabase by lazy { createDatabase(driver) }

    /** The driver under [db]; backups copy rows through it table by table. */
    private val driver: AndroidSqliteDriver by lazy {
        val schema = LinewiseDatabase.Schema
        AndroidSqliteDriver(
            schema, this, "linewise.db",
            callback = object : AndroidSqliteDriver.Callback(schema) {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    db.setForeignKeyConstraintsEnabled(true)
                }
            },
        )
    }

    /** Notifications for practice reminders; the activity on screen lets it ask for permission. */
    val reminderNotifications: AndroidReminderNotifications by lazy { AndroidReminderNotifications(this) }

    val container: AppContainer by lazy {
        val db = db
        val scripts = ScriptRepository(db, Dispatchers.IO)
        // Pictures removed or replaced last time (kept until now for Undo) are cleared.
        appScope.launch(Dispatchers.IO) { runCatching { covers.prune(scripts.coverStamps()) } }
        val settings = SettingsRepository(db, Dispatchers.IO)
        val routes = AndroidAudioRoutes(this)
        // The neural voice model: downloaded on request, kept under files/models/.
        val modelDisk = AndroidModelDisk(this, tech.dukedigital.linewise.voices.VoiceModels.SUPERTONIC)
        val voiceModel = tech.dukedigital.linewise.voices.ModelDownloader(
            tech.dukedigital.linewise.voices.VoiceModels.SUPERTONIC, AndroidModelHttp(), modelDisk, appScope,
        )
        val systemVoice = AndroidVoice(this, callRoute = { routes.headsetHeld })
        // Rehearsal speaks with the natural voices once downloaded (and not turned off), else the phone's own.
        naturalEngine = NeuralEngine(modelDisk.installedDir, appScope, getSharedPreferences("voices", MODE_PRIVATE))
        val clipStore = AndroidClipStore(this)
        // The rehearsal is made below; the voice asks it for the open script when it needs one.
        var rehearsalRef: RehearsalController? = null
        // The open script's pronunciation list, followed below once the rehearsal exists.
        val pronunciations = kotlinx.coroutines.flow.MutableStateFlow<List<tech.dukedigital.linewise.voices.Pronunciation>>(emptyList())
        systemVoice.pronunciations = { pronunciations.value }
        val voice = MixedVoice(
            systemVoice, voiceModel, naturalEngine!!,
            settings.naturalVoices.stateIn(appScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true),
            appScope, callRoute = { routes.headsetHeld },
            store = clipStore, script = { rehearsalRef?.session?.value?.script }, pronunciations = { pronunciations.value },
        )
        val speech = AndroidSpeechListener(this, routes) { output -> settings.micChoice(output) }
        // Practice days follow the phone's own calendar day, not UTC's.
        val knowledge = tech.dukedigital.linewise.data.KnowledgeRepository(db, Dispatchers.IO, dayOf = { ms ->
            java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()
        })
        // The rehearsal runs on the main thread, where everything that drives it (screens, media3's buttons from the
        // car, headset and notification, audio focus) calls in. On a pool of threads, a line being stopped could write
        // back a state from before the button press, undoing it (Again in the car, 2026-12-03). Speech recognition and
        // the voices do their heavy work on their own threads.
        val rehearsalScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val rehearsal = RehearsalController(
            rehearsalScope, RehearsalEngine(rehearsalScope, voice, speech), settings,
            knowledge = knowledge,
            // Playback starts the media session service; it keeps itself alive while playing. Started from the car or a
            // headset while the app is in the background, Android refuses the start; the service is already bound to
            // whoever pressed play then, and media3 brings it to the foreground itself.
            onActive = { playing ->
                if (playing) try { startService(Intent(this, RehearsalService::class.java)) } catch (e: IllegalStateException) {
                    android.util.Log.i("Linewise", "Service not started from the background: ${e.message}")
                }
            },
        )
        rehearsalRef = rehearsal
        // The phone's own voice speaks in the language of the script opened last (any of its screens, or the car).
        appScope.launch {
            kotlinx.coroutines.flow.combine(scripts.library, scripts.archived) { a, b -> a + b }.map { list -> list.maxByOrNull { it.script.openedAtMillis ?: Long.MIN_VALUE }?.script?.language }
                .distinctUntilChanged()
                .collect { lang -> launch(Dispatchers.Main) { systemVoice.language = lang } }
        }
        appScope.launch {
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            rehearsal.session.map { it?.script }.distinctUntilChanged()
                .flatMapLatest { id -> id?.let(scripts::pronunciations) ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
                .collect { pronunciations.value = it }
        }
        appScope.launch {
            voice.state.map { it is tech.dukedigital.linewise.voices.MakeState.Running }.distinctUntilChanged().collect { running ->
                if (running) MakeAheadService.start(this@LinewiseApplication)
            }
        }
        appScope.launch {
            var pruned: tech.dukedigital.linewise.model.ScriptId? = null
            var pruning: kotlinx.coroutines.Job? = null
            rehearsal.session.collect { s ->
                if (s == null) { pruned = null; return@collect }
                voice.assign(s.doc.characters.map { c -> c.character }, s.doc.items.map { p -> p.item })
                // Once per opening of a script: stored lines that nothing in it would say now are deleted. Held back
                // a while so it does not compete with the rehearsal screen opening and its first lines being made.
                if (pruned != s.script) {
                    pruned = s.script
                    pruning?.cancel()
                    pruning = launch {
                        kotlinx.coroutines.delay(PRUNE_DELAY_MILLIS)
                        val doc = rehearsal.session.value?.takeIf { it.script == s.script }?.doc ?: return@launch
                        val t0 = android.os.SystemClock.elapsedRealtime()
                        val list = scripts.pronunciations(s.script).first()
                        val freed = voice.prune(s.script, tech.dukedigital.linewise.rehearsal.RehearsalPlan.everySpoken(doc), list)
                        android.util.Log.i("Linewise.Clips", "Prune check took ${android.os.SystemClock.elapsedRealtime() - t0} ms, freed $freed bytes")
                    }
                }
            }
        }
        // Debug builds save each listening turn with its line (AndroidSpeechListener.currentLine).
        speech.currentLine = { rehearsal.state.value.current?.spoken(false)?.first }
        appScope.launch {
            voiceModel.state.map { it is tech.dukedigital.linewise.voices.ModelState.Downloading }.distinctUntilChanged().collect { running ->
                if (running) ModelDownloadService.start(this@LinewiseApplication)
            }
        }
        val loadModelZip: suspend () -> Unit = load@{
            val uri = modelZipPicker?.invoke() ?: return@load
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.use { input ->
                    modelDisk.stageFromZip(input, voiceModel.spec.files.map { it.path }.toSet())
                }
                voiceModel.installStaged()
            }
        }
        val imports = ImportController(appScope, scripts)
        // Each import runs under a foreground service, so it keeps going when the app is sent home.
        appScope.launch {
            imports.state.map { it is ImportState.Running }.distinctUntilChanged().collect { running ->
                if (running) ImportService.start(this@LinewiseApplication)
            }
        }
        AppContainer(
            scripts = scripts,
            settings = settings,
            imports = imports,
            appScope = appScope,
            db = db,
            io = Dispatchers.IO,
            rehearsal = rehearsal,
            voices = voice,
            sources = sources,
            covers = covers,
            pageImages = AndroidPageImages(sources),
            speech = speech,
            audioRoutes = routes,
            requestMicrophone = { microphoneRequester?.invoke() ?: false },
            knowledge = knowledge,
            voiceModel = voiceModel,
            onMeteredNetwork = { onMeteredNetwork(this) },
            loadVoiceModelFromFile = loadModelZip,
            clipStore = clipStore,
            voiceMaker = voice,
            appVersion = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty(),
            // "Remove animations" in Android's accessibility settings sets the animator scale to 0.
            reminderNotifications = reminderNotifications,
            calendar = AndroidCalendar(this),
            backup = tech.dukedigital.linewise.data.BackupRepository(
                db, driver, Dispatchers.IO, AndroidBackupFiles(this, sources, covers, clipStore),
                appVersion = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty(),
            ),
            reduceMotion = { android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f },
        )
    }
}
