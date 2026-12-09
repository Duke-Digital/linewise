package tech.dukedigital.linewise

import android.content.Context
import android.net.Uri
import tech.dukedigital.linewise.data.SourceFiles
import tech.dukedigital.linewise.importer.ImportException
import tech.dukedigital.linewise.importer.ImportFailure
import tech.dukedigital.linewise.importer.TextFiles
import tech.dukedigital.linewise.model.ScriptId
import java.io.File
import java.util.UUID

/**
 * Private copies of imported files, in the app's own storage (no permission needed, removed with the app, and
 * not readable by other apps). One PDF per script, `sources/<script id>.pdf`; a text script also keeps
 * its original, `sources/<script id>.txt` or `.fountain`, and its PDF is drawn from it. A new import is copied to an
 * "incoming" file first and given the script's name once it is saved.
 */
class AndroidSources(private val context: Context) : SourceFiles {
    private val dir = File(context.filesDir, "sources").apply { mkdirs() }
    private val resolver = context.contentResolver

    /** The script's PDF: the imported one, or for a text script the pages drawn from its text. */
    fun file(script: ScriptId) = File(dir, "${script.value}.pdf")

    /** A text script's original file (`<id>.txt`, `<id>.fountain`…), or null for a PDF script. */
    fun textOriginal(script: ScriptId): File? =
        TextFiles.EXTENSIONS.map { File(dir, "${script.value}.$it") }.firstOrNull { it.isFile }

    /** Where a restored text original goes. */
    fun textTarget(script: ScriptId, extension: String) = File(dir, "${script.value}.$extension")

    /** What re-import reads: a text script's original (laid out again), otherwise the PDF. */
    fun original(script: ScriptId): File = textOriginal(script) ?: file(script)

    override fun has(script: ScriptId) = file(script).isFile

    override fun delete(script: ScriptId) {
        file(script).delete()
        textOriginal(script)?.delete()
    }

    /**
     * Copies a picked document into a new incoming file, named for what it is: a text file by its extension, and
     * a file with no telling name that is not a PDF but reads as text, as plain text. Runs on a background thread.
     */
    fun copyIncoming(uri: Uri, name: String? = null): File {
        val ext = name?.substringAfterLast('.', "")?.lowercase()?.takeIf { name.let(TextFiles::isText) } ?: "pdf"
        val out = File(dir, "incoming-${UUID.randomUUID()}.$ext")
        val input = resolver.openInputStream(uri) ?: throw ImportException(ImportFailure.UNREADABLE)
        input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        if (ext == "pdf" && !isPdf(out) && looksLikeText(out)) {
            val text = File(dir, out.nameWithoutExtension + ".txt")
            if (out.renameTo(text)) return text
        }
        return out
    }

    private fun isPdf(f: File): Boolean = f.inputStream().use { i -> val b = ByteArray(5); i.read(b) == 5 && String(b, Charsets.ISO_8859_1) == "%PDF-" }

    /** No NUL bytes in the first few kilobytes: text, not a binary file. */
    private fun looksLikeText(f: File): Boolean = f.inputStream().use { i ->
        val b = ByteArray(4096)
        val n = i.read(b)
        n > 0 && (0 until n).none { b[it] == 0.toByte() }
    }

    /**
     * Makes an incoming file the script's kept copy, replacing any older one. A text file is kept with the PDF
     * drawn from it beside it ([AndroidTextPdf.drawnFor]).
     */
    fun keep(incoming: File, script: ScriptId) {
        TextFiles.EXTENSIONS.forEach { File(dir, "${script.value}.$it").takeIf { f -> f != incoming }?.delete() }
        if (TextFiles.isText(incoming.name)) {
            move(AndroidTextPdf.drawnFor(incoming), file(script))
            move(incoming, textTarget(script, incoming.extension.lowercase()))
        } else {
            move(incoming, file(script))
        }
    }

    /** Draws a text script's PDF from its kept original, when it has one (after the file was found again). */
    fun drawIfText(script: ScriptId) {
        val text = textOriginal(script) ?: return
        AndroidTextPdf.draw(context, tech.dukedigital.linewise.importer.TextImport.layout(text.readBytes(), text.name), file(script))
    }

    private fun move(from: File, to: File) {
        if (from == to || !from.isFile) return
        if (!from.renameTo(to)) { from.copyTo(to, overwrite = true); from.delete() }
    }

    /** Removes incoming files left behind by an import that failed or was cancelled. */
    fun clearIncoming() { dir.listFiles { f -> f.name.startsWith("incoming-") }?.forEach { it.delete() } }
}
