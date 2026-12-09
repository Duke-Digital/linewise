package tech.dukedigital.linewise

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.BackupFiles
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.voices.ClipStore
import java.io.File

/**
 * The files around a backup: scratch databases in the cache, and the kept PDFs and cover
 * pictures a backup carries.
 */
class AndroidBackupFiles(
    private val context: Context,
    private val sources: AndroidSources,
    private val covers: AndroidCovers,
    private val clips: ClipStore,
) : BackupFiles {
    private val dir get() = File(context.cacheDir, "backup").apply { mkdirs() }

    override fun scratch(name: String): String = File(dir, name).also { delete(it.path) }.path

    override fun delete(path: String) { SQLiteDatabase.deleteDatabase(File(path)) }

    // An absolute name opens that file; the open helper creates it, or migrates an older backup's schema.
    override fun open(path: String): SqlDriver = AndroidSqliteDriver(LinewiseDatabase.Schema, context, path)

    override fun source(script: ScriptId): String? = sources.file(script).takeIf { it.isFile }?.path

    override fun sourceTarget(script: ScriptId): String = sources.file(script).path

    override fun textOriginal(script: ScriptId): Pair<String, String>? = sources.textOriginal(script)?.let { it.extension.lowercase() to it.path }

    override fun textOriginalTarget(script: ScriptId, extension: String): String = sources.textTarget(script, extension).path

    override fun cover(script: ScriptId, stamp: Long): String? = covers.file(script, stamp).takeIf { it.isFile }?.path

    override fun coverTarget(script: ScriptId, stamp: Long): String = covers.file(script, stamp).path

    override fun forget(script: ScriptId, keepSourceFor: ScriptId?) {
        covers.delete(script)
        runBlocking { runCatching { clips.clear(script) } }
        val pdf = sources.file(script)
        val text = sources.textOriginal(script)
        when {
            keepSourceFor == null -> { pdf.delete(); text?.delete() }
            keepSourceFor != script -> {
                if (pdf.isFile) moveTo(pdf, sources.file(keepSourceFor))
                text?.let { moveTo(it, sources.textTarget(keepSourceFor, it.extension.lowercase())) }
            }
        }
    }

    private fun moveTo(from: File, to: File) {
        if (!from.renameTo(to)) { from.copyTo(to, overwrite = true); from.delete() }
    }
}
