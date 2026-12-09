package tech.dukedigital.linewise

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.share.PackageProblem
import tech.dukedigital.linewise.share.ScriptPackage
import tech.dukedigital.linewise.ui.LinewiseApp
import tech.dukedigital.linewise.ui.ReimportMerge
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as LinewiseApplication
    private val container get() = app.container
    private val sources get() = app.sources

    /** A re-import waiting for the user to pick the script's file (scripts imported before files were kept). */
    private var pendingReimport: PendingReimport? = null

    private class PendingReimport(val script: ScriptId, val title: String, val order: List<String>?, val merge: ReimportMerge)

    /** "Import a new version…" waiting for the user to pick the new file. */
    private var pendingNewVersion: Triple<ScriptId, String, suspend (tech.dukedigital.linewise.importer.ImportResult, String, () -> Unit) -> Unit>? = null

    /** A source view waiting for the user to pick the script's file, to keep it. */
    private var pendingFind: Pair<ScriptId, () -> Unit>? = null

    // The system file picker: no storage permission needed (security and privacy).
    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val reimport = pendingReimport
        val find = pendingFind
        val newVersion = pendingNewVersion
        pendingReimport = null
        pendingFind = null
        pendingNewVersion = null
        if (uri == null) return@registerForActivityResult
        if (newVersion != null) {
            val (script, title, onParsed) = newVersion
            val name = displayName(uri) ?: "script.pdf"
            askNotificationsOnce()
            val ctx = applicationContext
            var incoming: File? = null
            container.imports.newVersion(title, extract = { onPage ->
                val f = sources.copyIncoming(uri, name).also { incoming = it }
                AndroidSourceWords.extract(ctx, f, name, app.ocrCache, onPage)
            }) { result ->
                // The new file becomes the script's source only once its changes are accepted.
                onParsed(result, name) { incoming?.let { f -> runCatching { sources.keep(f, script) } } }
            }
        } else if (find != null) {
            val (script, onKept) = find
            container.appScope.launch(Dispatchers.IO) {
                runCatching {
                    sources.keep(sources.copyIncoming(uri, displayName(uri)), script)
                    sources.drawIfText(script)
                }
                withContext(Dispatchers.Main) { onKept() }
            }
        } else if (reimport != null) {
            val script = reimport.script
            reimport(script, reimport.title, reimport.order, reimport.merge) {
                sources.keep(sources.copyIncoming(uri, displayName(uri)), script)
                sources.original(script)
            }
        } else importPicked(uri)
    }

    /** The import button takes PDFs and share packages; the file's first bytes say which it is. */
    private fun importPicked(uri: Uri) {
        container.appScope.launch(Dispatchers.IO) {
            // Not InputStream.readNBytes: that needs Android 13, and on older phones every package was read as a PDF.
            val head = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    val buf = ByteArray(4)
                    var n = 0
                    while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                    buf.copyOf(n)
                }
            }.getOrNull() ?: ByteArray(0)
            if (ScriptPackage.looksLikePackage(head)) receivePackage(uri)
            else withContext(Dispatchers.Main) { startImport(uri) }
        }
    }

    /** A package opened from another app (Files, Drive, a chat app) or shared to Linewise. */
    private fun handleIncoming(incoming: android.content.Intent?) {
        val intent = incoming ?: return
        if (intent.action == ReminderReceiver.ACTION_OPEN) {
            // A reminder's notification: open a rehearsal of its part. Handled once.
            val script = intent.getStringExtra(ReminderReceiver.EXTRA_SCRIPT) ?: return
            val scope = tech.dukedigital.linewise.model.ScopeText.decode(intent.getStringExtra(ReminderReceiver.EXTRA_SCOPE))
            intent.action = null
            container.reminderLaunch.value = tech.dukedigital.linewise.model.ReminderLaunch(ScriptId(script), scope)
            return
        }
        if (intent.action == android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            // Plays in the background service, as from the car; the app opens on its library.
            val query = intent.getStringExtra(android.app.SearchManager.QUERY).orEmpty()
            val c = container
            lifecycleScope.launch {
                tech.dukedigital.linewise.rehearsal.CarLibrary(c.db, c.io, c.scripts, c.settings, c.rehearsal, c.knowledge).playSearch(query)
            }
            return
        }
        val uri = when (intent.action) {
            android.content.Intent.ACTION_VIEW -> intent.data
            android.content.Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        // Handled once: a configuration change or returning to the app must not show it again.
        intent.action = null
        // A Fountain or text script opened from Files imports; anything else is a package or a backup.
        if (displayName(uri)?.let(tech.dukedigital.linewise.importer.TextFiles::isText) == true) { startImport(uri); return }
        container.appScope.launch(Dispatchers.IO) { receivePackage(uri) }
    }

    private fun receivePackage(uri: Uri) {
        // A backup is read in a stream, never whole: with its PDFs it can be large.
        val first = runCatching { contentResolver.openInputStream(uri)?.use { tech.dukedigital.linewise.share.ZipArchiveReader.firstEntryName(it) } }.getOrNull()
        if (tech.dukedigital.linewise.data.Backup.isBackup(first)) { receiveBackup(uri); return }
        val bytes = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > ScriptPackage.MAX_FILE_BYTES) return@use null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull()
        if (bytes == null) app.inbox.refuse(PackageProblem.NOT_A_PACKAGE) else app.inbox.receive(bytes)
    }

    // Android 13+: the import progress notification needs permission. Imports run either way; only the notification is hidden.
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Asked once, the first time an import starts, when the reason is plain to see. */
    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("prompts", MODE_PRIVATE)
        if (prefs.getBoolean("notifications_asked", false)) return
        prefs.edit().putBoolean("notifications_asked", true).apply()
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // Practice reminders: asked when the user saves one, the moment the reason is plain.
    private var notifyAnswer: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private val askReminderNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifyAnswer?.complete(granted)
        notifyAnswer = null
    }

    private suspend fun requestNotifications(): Boolean = withContext(Dispatchers.Main) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@withContext false
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return@withContext true
        val answer = notifyAnswer ?: kotlinx.coroutines.CompletableDeferred<Boolean>().also {
            notifyAnswer = it
            askReminderNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        answer.await()
    }

    override fun onResume() {
        super.onResume()
        // Back from the phone's settings, perhaps with notifications turned on.
        app.reminderNotifications.refresh()
    }

    // Voice detection: asked when the user first needs it, never at start-up.
    private var micAnswer: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private val askMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAnswer?.complete(granted)
        micAnswer = null
    }

    private suspend fun requestMicrophone(): Boolean = withContext(Dispatchers.Main) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return@withContext true
        val answer = micAnswer ?: kotlinx.coroutines.CompletableDeferred<Boolean>().also {
            micAnswer = it
            askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
        answer.await()
    }

    // Side-loading the voice model: the user picks a zip of its files.
    private var zipAnswer: kotlinx.coroutines.CompletableDeferred<Uri?>? = null
    private val pickZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        zipAnswer?.complete(uri)
        zipAnswer = null
    }

    private suspend fun pickModelZip(): Uri? = withContext(Dispatchers.Main) {
        val answer = zipAnswer ?: kotlinx.coroutines.CompletableDeferred<Uri?>().also {
            zipAnswer = it
            pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        answer.await()
    }

    // Cover pictures (asked 2026-12-02): the system photo picker, which needs no permission.
    private var photoAnswer: kotlinx.coroutines.CompletableDeferred<Uri?>? = null
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        photoAnswer?.complete(uri)
        photoAnswer = null
    }

    private suspend fun pickCoverPhoto(): Uri? = withContext(Dispatchers.Main) {
        val answer = photoAnswer ?: kotlinx.coroutines.CompletableDeferred<Uri?>().also {
            photoAnswer = it
            pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        answer.await()
    }

    // Share packages: the share sheet, or a file the user places with the system's save dialog.
    private suspend fun sharePackage(pkg: tech.dukedigital.linewise.data.ExportedPackage) {
        val file = withContext(Dispatchers.IO) {
            val dir = File(cacheDir, "packages").apply { mkdirs() }
            // Only the latest package stays: older ones were already handed over.
            dir.listFiles()?.forEach { it.delete() }
            File(dir, pkg.fileName).apply { writeBytes(pkg.bytes) }
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.packages", file)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = tech.dukedigital.linewise.share.ScriptPackage.MIME_TYPE
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, pkg.manifest.title)
            clipData = android.content.ClipData.newRawUri(pkg.fileName, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(send, pkg.manifest.title))
    }

    private var saveAnswer: kotlinx.coroutines.CompletableDeferred<Uri?>? = null
    private val createFile = registerForActivityResult(ActivityResultContracts.CreateDocument(tech.dukedigital.linewise.share.ScriptPackage.MIME_TYPE)) { uri ->
        saveAnswer?.complete(uri)
        saveAnswer = null
    }

    private suspend fun savePackage(pkg: tech.dukedigital.linewise.data.ExportedPackage): Boolean {
        val uri = withContext(Dispatchers.Main) {
            val answer = kotlinx.coroutines.CompletableDeferred<Uri?>().also { saveAnswer = it }
            createFile.launch(pkg.fileName)
            answer.await()
        } ?: return false
        withContext(Dispatchers.IO) { contentResolver.openOutputStream(uri, "wt")?.use { it.write(pkg.bytes) } ?: error("could not write the file") }
        return true
    }

    // Backups: written straight into the file the user places, so a large one never sits in memory.
    private suspend fun saveBackup(fileName: String, write: suspend (tech.dukedigital.linewise.share.ArchiveWriter) -> Unit): Boolean {
        val uri = withContext(Dispatchers.Main) {
            val answer = kotlinx.coroutines.CompletableDeferred<Uri?>().also { saveAnswer = it }
            createFile.launch(fileName)
            answer.await()
        } ?: return false
        withContext(Dispatchers.IO) {
            val out = contentResolver.openOutputStream(uri, "wt") ?: error("could not write the file")
            try {
                write(tech.dukedigital.linewise.share.ZipArchiveWriter(out))
            } catch (e: Throwable) {
                // Half a backup is worse than none: it would look like one.
                runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
                throw e
            }
        }
        return true
    }

    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) receiveBackup(uri)
    }

    private fun receiveBackup(uri: Uri) {
        app.inbox.receiveBackup(tech.dukedigital.linewise.share.IncomingBackup {
            tech.dukedigital.linewise.share.ZipArchiveReader(contentResolver.openInputStream(uri) ?: error("could not read the file"))
        })
    }

    override fun onStart() {
        super.onStart()
        app.microphoneRequester = ::requestMicrophone
        app.reminderNotifications.requester = ::requestNotifications
        app.modelZipPicker = ::pickModelZip
        app.covers.picker = ::pickCoverPhoto
    }

    override fun onStop() {
        if (app.microphoneRequester == ::requestMicrophone) app.microphoneRequester = null
        if (app.reminderNotifications.requester == ::requestNotifications) app.reminderNotifications.requester = null
        if (app.modelZipPicker == ::pickModelZip) app.modelZipPicker = null
        if (app.covers.picker == ::pickCoverPhoto) app.covers.picker = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LinewiseApp(
                container,
                onImportRequest = { pickPdf.launch(arrayOf("application/pdf", "text/*", ScriptPackage.MIME_TYPE, "application/zip", "application/octet-stream")) },
                onReimportRequest = ::requestReimport,
                onFindSourceRequest = { script, onKept ->
                    pendingFind = script to onKept
                    pickPdf.launch(SOURCE_TYPES)
                },
                onSharePackage = ::sharePackage,
                onSavePackage = ::savePackage,
                inbox = app.inbox,
                onNewVersionRequest = { script, title, onParsed ->
                    pendingNewVersion = Triple(script, title, onParsed)
                    pickPdf.launch(SOURCE_TYPES)
                },
                onSaveBackup = ::saveBackup,
                onPickBackup = { pickBackup.launch(arrayOf(ScriptPackage.MIME_TYPE, "application/zip", "application/octet-stream")) },
            )
        }
        if (savedInstanceState == null) handleIncoming(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    private fun startImport(uri: Uri) {
        val name = displayName(uri) ?: "script.pdf"
        askNotificationsOnce()
        val ctx = applicationContext
        var incoming: File? = null
        container.imports.start(
            name,
            extract = { onPage ->
                // Read from the kept copy, so the file is copied once and read once.
                val f = sources.copyIncoming(uri, name).also { incoming = it }
                AndroidSourceWords.extract(ctx, f, name, app.ocrCache, onPage)
            },
            onSaved = { id -> incoming?.let { sources.keep(it, id) } },
        )
    }

    /** One tap when the file was kept; otherwise the user picks it once and it is kept from then on. */
    private fun requestReimport(script: ScriptId, title: String, order: List<String>?, merge: ReimportMerge) {
        if (sources.has(script)) {
            reimport(script, title, order, merge) { sources.original(script) }
        } else {
            // The library has already told the user why the picker is opening.
            pendingReimport = PendingReimport(script, title, order, merge)
            pickPdf.launch(SOURCE_TYPES)
        }
    }

    private fun reimport(script: ScriptId, title: String, order: List<String>?, merge: ReimportMerge, file: () -> File) {
        askNotificationsOnce()
        val ctx = applicationContext
        container.imports.reimport(script, title, extract = { onPage ->
            val f = file()
            AndroidSourceWords.extract(ctx, f, title, app.ocrCache, onPage)
        }, merge = merge, pageOrder = order)
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private companion object {
        /** A script's own file, for re-import, finding a lost file and a new version: a PDF or a text script. */
        val SOURCE_TYPES = arrayOf("application/pdf", "text/*", "application/octet-stream")
    }
}
