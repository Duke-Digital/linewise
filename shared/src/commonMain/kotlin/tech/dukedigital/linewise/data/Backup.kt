package tech.dukedigital.linewise.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.share.ArchiveReader
import tech.dukedigital.linewise.share.ArchiveWriter
import kotlin.time.Clock

/** One script in a backup, as the restore sheet lists it before anything is read. */
@Serializable
data class BackupScript(
    val id: String,
    val packageScriptId: String,
    val title: String,
    val archived: Boolean = false,
    val updatedAt: Long = 0,
    /** The kept PDF is in the backup. */
    val source: Boolean = false,
    /** The cover picture in the backup, by its stamp. */
    val cover: Long? = null,
)

/**
 * `backup.json`, a backup's first entry: enough for the restore sheet. [format] is the backup format's major version
 * and [schema] the database version that wrote `library.db`; a reader refuses either when newer than its own.
 */
@Serializable
data class BackupManifest(
    val format: Int = Backup.FORMAT,
    val app: String = "",
    val schema: Long = 0,
    val madeAt: Long = 0,
    val scripts: List<BackupScript> = emptyList(),
    /** App-wide settings are in it. */
    val settings: Boolean = false,
)

/** Why a file could not be restored. */
enum class BackupProblem {
    /** Not a zip, or not a Linewise backup. */
    NOT_A_BACKUP,
    /** Made by a newer Linewise. */
    TOO_NEW,
    /** Readable as a backup, but its database is missing or damaged. */
    DAMAGED,
}

/** A backup's contents set against the library: which scripts are already on this phone. */
sealed interface BackupPreview {
    data class Ok(
        val manifest: BackupManifest,
        /** Backup script ID to the phone's copy of it (same script, or same package), which restoring replaces. */
        val onPhone: Map<String, PackageMatch>,
    ) : BackupPreview
    data class Failed(val problem: BackupProblem) : BackupPreview
}

/** What a restore did. */
data class RestoreResult(val restored: List<ScriptId>, val replaced: List<ScriptId>)

/**
 * Files a backup reads and writes beside the database (the platform owns them). Paths are absolute.
 */
interface BackupFiles {
    /** A scratch path in the app's cache for [name]; anything already there is removed. */
    fun scratch(name: String): String
    /** Removes a scratch database and its journal files. */
    fun delete(path: String)
    /** Opens the database at [path] with this version's schema: created when there is no file, migrated when older. */
    fun open(path: String): SqlDriver
    /** The script's kept PDF, or null. */
    fun source(script: ScriptId): String?
    /** Where a restored script's PDF goes. */
    fun sourceTarget(script: ScriptId): String
    /** A text script's original file as its extension and path, or null for a PDF script. */
    fun textOriginal(script: ScriptId): Pair<String, String>? = null
    /** Where a restored text script's original goes, or null where text scripts are not kept. */
    fun textOriginalTarget(script: ScriptId, extension: String): String? = null
    /** The cover picture kept under [stamp], or null when it is gone. */
    fun cover(script: ScriptId, stamp: Long): String?
    fun coverTarget(script: ScriptId, stamp: Long): String
    /**
     * A script the restore replaced is gone from the database: remove its pictures, generated voices and PDF, except
     * that with [keepSourceFor] the PDF becomes that script's (the backup had none of its own).
     */
    fun forget(script: ScriptId, keepSourceFor: ScriptId?)
}

/**
 * Backups: one file holding chosen scripts with everything the user made of
 * them, and optionally their PDFs, cover pictures and the app's settings, to restore on this or another phone.
 *
 * The file is a zip: `backup.json` first, then `library.db`, a database of this app's own schema holding the chosen
 * scripts' rows from every table, then `sources/<script>.pdf` and `covers/<script>-<stamp>.jpg`. Copying rows rather
 * than a model means everything a script has travels (edits and their undo log, revisions, notes, highlights,
 * sections, show dates, reminders, progress, pronunciation, review queue), tables added later included; an older
 * backup is brought up to date by the same migrations as the phone's own database.
 */
object Backup {
    /** The backup format's major version. Raise it only for a change older readers would misread. */
    const val FORMAT = 1
    const val MANIFEST = "backup.json"
    const val DATABASE = "library.db"
    /** A manifest is small; anything bigger is not one. */
    private const val MAX_MANIFEST = 4L * 1024 * 1024
    /** Far beyond any library's rows; a guard against a zip that expands without end. */
    const val MAX_DATABASE = 2L * 1024 * 1024 * 1024
    /** Larger than any script PDF or cover picture. */
    const val MAX_FILE = 1L * 1024 * 1024 * 1024

    /** Settings that describe this phone rather than the user: the microphone chosen for each Bluetooth device. */
    private val devicePrefixes = listOf("mic.")

    internal val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /** True when a zip whose first entry is [name] is a backup rather than a share package. */
    fun isBackup(firstEntry: String?): Boolean = firstEntry == MANIFEST

    /** A file name for a backup made on [day] (yyyy-mm-dd), or of one script. */
    fun fileName(day: String, onlyTitle: String?): String =
        if (onlyTitle != null) tech.dukedigital.linewise.share.ScriptPackage.fileName("$onlyTitle backup $day")
        else "Linewise backup $day.${tech.dukedigital.linewise.share.ScriptPackage.EXTENSION}"

    /** Reads `backup.json`, which must be the first entry; null with the reason when it is not a backup this app reads. */
    fun readManifest(reader: ArchiveReader): Pair<BackupManifest?, BackupProblem?> {
        if (reader.next() != MANIFEST) return null to BackupProblem.NOT_A_BACKUP
        val text = reader.read(MAX_MANIFEST)?.decodeToString() ?: return null to BackupProblem.NOT_A_BACKUP
        val format = runCatching {
            (json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)["format"]
                ?.let { (it as kotlinx.serialization.json.JsonPrimitive).content.toInt() }
        }.getOrNull() ?: return null to BackupProblem.NOT_A_BACKUP
        if (format > FORMAT) return null to BackupProblem.TOO_NEW
        val m = runCatching { json.decodeFromString(BackupManifest.serializer(), text) }.getOrNull()
            ?: return null to BackupProblem.DAMAGED
        if (m.schema > LinewiseDatabase.Schema.version) return null to BackupProblem.TOO_NEW
        return m to null
    }

    internal fun isDeviceSetting(key: String) = devicePrefixes.any { key.startsWith(it) }

    /** The script a setting belongs to ("rehearsal.scope.<id>", "pageorder.<id>"), if any of [ids]. */
    internal fun settingScript(key: String, ids: Set<String>): String? = key.substringAfterLast('.').takeIf { it in ids }
}

class BackupRepository(
    private val db: LinewiseDatabase,
    /** The driver under [db], for copying rows table by table. */
    private val driver: SqlDriver,
    private val io: CoroutineDispatcher,
    private val files: BackupFiles,
    private val clock: Clock = Clock.System,
    private val appVersion: String = "",
) {
    /**
     * Writes a backup of [scripts] to [out], with their PDFs and cover pictures when [withFiles] and the app's settings
     * when [withSettings]. Closes [out].
     */
    suspend fun write(out: ArchiveWriter, scripts: List<ScriptId>, withFiles: Boolean, withSettings: Boolean): BackupManifest = withContext(io) {
        val path = files.scratch("backup-out.db")
        try {
            val ids = scripts.map { it.value }.toSet()
            val target = files.open(path)
            val listed: List<BackupScript>
            var settings = false
            try {
                listed = scripts.mapNotNull { id ->
                    val r = db.scriptQueries.selectById(id.value).executeAsOneOrNull() ?: return@mapNotNull null
                    BackupScript(
                        r.id, r.package_script_id, r.title, r.archived != 0L, r.updated_at,
                        source = withFiles && files.source(id) != null,
                        cover = r.cover_stamp?.takeIf { s -> withFiles && files.cover(id, s) != null },
                    )
                }
                // One read of the library's tables, under one transaction so the copy is of one moment.
                db.transaction {
                    val from = Tables.list(driver)
                    val to = Tables.list(target).associateBy { it.name }
                    for (t in Tables.inOrder(from)) {
                        val dest = to[t.name] ?: continue
                        val cols = t.columns.filter { c -> dest.columns.any { it.name == c.name } }
                        when {
                            t.name == Tables.SETTING -> {
                                val all = db.scriptQueries.selectAllIds().executeAsList().toSet()
                                val rows = Tables.rows(driver, t.name, cols, null, null).filter { row ->
                                    val key = row[cols.indexOfFirst { it.name == "key" }] as String
                                    val own = Backup.settingScript(key, all)
                                    when {
                                        Backup.isDeviceSetting(key) -> false
                                        own != null -> own in ids
                                        else -> withSettings.also { if (it) settings = true }
                                    }
                                }
                                Tables.insert(target, t.name, cols, rows, replace = true)
                            }
                            t.keyColumn != null -> for (id in listed) {
                                Tables.insert(target, t.name, cols, Tables.rows(driver, t.name, cols, t.keyColumn, id.id), replace = false)
                            }
                        }
                    }
                }
            } finally {
                target.close()
            }
            val manifest = BackupManifest(
                app = appVersion, schema = LinewiseDatabase.Schema.version,
                madeAt = clock.now().toEpochMilliseconds(), scripts = listed, settings = settings,
            )
            out.put(Backup.MANIFEST, Backup.json.encodeToString(BackupManifest.serializer(), manifest).encodeToByteArray())
            check(out.putFile(Backup.DATABASE, path)) { "the backup's database was not written" }
            for (s in listed) {
                val id = ScriptId(s.id)
                if (s.source) {
                    files.source(id)?.let { out.putFile(sourceEntry(s.id), it) }
                    // A text script's original goes too, so a re-import on the other phone reads it again.
                    files.textOriginal(id)?.let { (ext, path) -> out.putFile("sources/${s.id}.$ext", path) }
                }
                s.cover?.let { stamp -> files.cover(id, stamp)?.let { out.putFile(coverEntry(s.id, stamp), it) } }
            }
            out.close()
            manifest
        } catch (e: Throwable) {
            runCatching { out.close() }
            throw e
        } finally {
            files.delete(path)
        }
    }

    /** Reads only the backup's first entry and finds which of its scripts this phone already has. Closes [reader]. */
    suspend fun preview(reader: ArchiveReader): BackupPreview = withContext(io) {
        try {
            val (m, problem) = Backup.readManifest(reader)
            if (m == null) return@withContext BackupPreview.Failed(problem ?: BackupProblem.NOT_A_BACKUP)
            BackupPreview.Ok(m, m.scripts.mapNotNull { s -> onPhone(s)?.let { s.id to it } }.toMap())
        } finally {
            runCatching { reader.close() }
        }
    }

    /** The phone's copy of [s]: the same script if it is here, otherwise one from the same package. */
    private fun onPhone(s: BackupScript): PackageMatch? {
        val same = db.scriptQueries.selectById(s.id).executeAsOneOrNull()
        val row = same ?: db.scriptQueries.selectByPackageId(s.packageScriptId).executeAsList().maxByOrNull { it.opened_at ?: it.updated_at }
        return row?.let { PackageMatch(ScriptId(it.id), it.title, it.revision_number.toInt()) }
    }

    /**
     * Restores the scripts of [chosen] (backup script IDs) from [reader], replacing the phone's copy of any it already
     * has, and the app's settings when [withSettings]. Everything in the database happens in one transaction, so a
     * damaged backup changes nothing; PDFs and pictures follow it. Closes [reader].
     */
    suspend fun restore(reader: ArchiveReader, chosen: Set<String>, withSettings: Boolean): RestoreResult = withContext(io) {
        val path = files.scratch("backup-in.db")
        try {
            val (m, problem) = Backup.readManifest(reader)
            if (m == null) throw BackupException(problem ?: BackupProblem.NOT_A_BACKUP)
            if (reader.next() != Backup.DATABASE || !reader.copyTo(path, Backup.MAX_DATABASE)) throw BackupException(BackupProblem.DAMAGED)
            val picked = m.scripts.filter { it.id in chosen }
            val replaced = mutableListOf<Pair<ScriptId, BackupScript>>()
            val source = runCatching { files.open(path) }.getOrElse { throw BackupException(BackupProblem.DAMAGED) }
            try {
                db.transaction {
                    // The phone's copies go first (their rows cascade), then the backup's rows go in with their own IDs.
                    for (s in picked) onPhone(s)?.let { match ->
                        driver.execute(null, "DELETE FROM script WHERE id = ?", 1) { bindString(0, match.script.value) }
                        replaced += match.script to s
                    }
                    val from = Tables.list(source).associateBy { it.name }
                    for (t in Tables.inOrder(Tables.list(driver))) {
                        val src = from[t.name] ?: continue
                        val cols = t.columns.filter { c -> src.columns.any { it.name == c.name } }
                        when {
                            t.name == Tables.SETTING -> {
                                val ids = m.scripts.map { it.id }.toSet()
                                val rows = Tables.rows(source, t.name, cols, null, null).filter { row ->
                                    val key = row[cols.indexOfFirst { it.name == "key" }] as String
                                    val own = Backup.settingScript(key, ids)
                                    !Backup.isDeviceSetting(key) && if (own != null) own in chosen else withSettings
                                }
                                Tables.insert(driver, t.name, cols, rows, replace = true)
                            }
                            t.keyColumn != null -> for (s in picked) {
                                Tables.insert(driver, t.name, cols, Tables.rows(source, t.name, cols, t.keyColumn, s.id), replace = false)
                            }
                        }
                    }
                    // A cover picture that is not in the backup would leave a card pointing at nothing.
                    for (s in picked) if (s.cover == null) {
                        driver.execute(null, "UPDATE script SET cover_stamp = NULL, cover_crop = NULL WHERE id = ?", 1) { bindString(0, s.id) }
                    }
                }
            } finally {
                source.close()
            }
            for ((old, s) in replaced) files.forget(old, keepSourceFor = if (s.source) null else ScriptId(s.id))
            // Then the files, as they come.
            while (true) {
                val name = reader.next() ?: break
                val (kind, rest) = name.substringBefore('/') to name.substringAfter('/')
                when (kind) {
                    "sources" -> {
                        val id = rest.substringBeforeLast('.')
                        val ext = rest.substringAfterLast('.', "").lowercase()
                        if (id in chosen) when {
                            ext == "pdf" -> reader.copyTo(files.sourceTarget(ScriptId(id)), Backup.MAX_FILE)
                            ext in tech.dukedigital.linewise.importer.TextFiles.EXTENSIONS ->
                                files.textOriginalTarget(ScriptId(id), ext)?.let { reader.copyTo(it, Backup.MAX_FILE) }
                        }
                    }
                    "covers" -> {
                        val id = rest.substringBeforeLast('-')
                        val stamp = rest.substringAfterLast('-').removeSuffix(".jpg").toLongOrNull()
                        if (id in chosen && stamp != null) reader.copyTo(files.coverTarget(ScriptId(id), stamp), Backup.MAX_FILE)
                    }
                }
            }
            // Rows written straight through the driver: tell every query of the library to read again.
            driver.notifyListeners(*Tables.list(driver).map { it.name }.toTypedArray())
            RestoreResult(picked.map { ScriptId(it.id) }, replaced.map { it.first })
        } finally {
            runCatching { reader.close() }
            files.delete(path)
        }
    }

    private fun sourceEntry(id: String) = "sources/$id.pdf"
    private fun coverEntry(id: String, stamp: Long) = "covers/$id-$stamp.jpg"
}

class BackupException(val problem: BackupProblem) : Exception(problem.name)

/**
 * Tables read from the database itself, so a backup carries every table and column there is. A script's rows are
 * those keyed by its ID: `script.id`, or `script_id` everywhere else.
 */
internal object Tables {
    const val SETTING = "setting"
    private const val SCRIPT = "script"

    enum class Kind { INTEGER, REAL, BLOB, TEXT }
    class Column(val name: String, val kind: Kind)
    class Table(val name: String, val columns: List<Column>) {
        /** The column naming the script a row belongs to; null for app-wide tables. */
        val keyColumn: String? = when {
            name == SCRIPT -> "id"
            columns.any { it.name == "script_id" } -> "script_id"
            else -> null
        }
    }

    private fun <T> query(driver: SqlDriver, sql: String, params: Int = 0, bind: (SqlPreparedStatement.() -> Unit)? = null, row: (SqlCursor) -> T): List<T> =
        driver.executeQuery(null, sql, { c ->
            val out = ArrayList<T>()
            while (c.next().value) out += row(c)
            QueryResult.Value(out)
        }, params, bind).value

    fun list(driver: SqlDriver): List<Table> =
        query(driver, "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name") { it.getString(0)!! }
            .map { name ->
                Table(name, query(driver, "PRAGMA table_info(\"$name\")") { c ->
                    val type = c.getString(2).orEmpty().uppercase()
                    Column(c.getString(1)!!, when {
                        "INT" in type -> Kind.INTEGER
                        "REAL" in type || "FLOA" in type || "DOUB" in type -> Kind.REAL
                        "BLOB" in type -> Kind.BLOB
                        else -> Kind.TEXT
                    })
                })
            }

    /** The script table first, as every other table refers to it. */
    fun inOrder(tables: List<Table>): List<Table> = tables.sortedBy { if (it.name == SCRIPT) 0 else 1 }

    fun rows(driver: SqlDriver, table: String, cols: List<Column>, key: String?, value: String?): List<Array<Any?>> {
        if (cols.isEmpty()) return emptyList()
        val sql = "SELECT ${cols.joinToString { "\"${it.name}\"" }} FROM \"$table\"" + (if (key != null) " WHERE \"$key\" = ?" else "")
        return query(driver, sql, if (key != null) 1 else 0, if (key != null) ({ bindString(0, value) }) else null) { c ->
            Array(cols.size) { i ->
                when (cols[i].kind) {
                    Kind.INTEGER -> c.getLong(i)
                    Kind.REAL -> c.getDouble(i)
                    Kind.BLOB -> c.getBytes(i)
                    Kind.TEXT -> c.getString(i)
                }
            }
        }
    }

    fun insert(driver: SqlDriver, table: String, cols: List<Column>, rows: List<Array<Any?>>, replace: Boolean) {
        if (rows.isEmpty() || cols.isEmpty()) return
        val sql = "INSERT ${if (replace) "OR REPLACE " else ""}INTO \"$table\" (${cols.joinToString { "\"${it.name}\"" }}) VALUES (${cols.joinToString { "?" }})"
        for (r in rows) driver.execute(null, sql, cols.size) {
            cols.forEachIndexed { i, c ->
                when (c.kind) {
                    Kind.INTEGER -> bindLong(i, r[i] as Long?)
                    Kind.REAL -> bindDouble(i, r[i] as Double?)
                    Kind.BLOB -> bindBytes(i, r[i] as ByteArray?)
                    Kind.TEXT -> bindString(i, r[i] as String?)
                }
            }
        }
    }
}
