package tech.dukedigital.linewise.importer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ScriptId

/** Progress of the current import, shown on the library screen. */
sealed interface ImportState {
    val fileName: String

    /**
     * [page] of [pages] read so far ([pages] is 0 until known). [processing] once every page is read: the lines,
     * characters and groups are being worked out (and, for a re-import, merged), which has no page count.
     */
    data class Running(
        override val fileName: String, val page: Int, val pages: Int, val reimport: Boolean = false, val processing: Boolean = false,
    ) : ImportState {
        /** True while there is a page count to show; otherwise progress is shown without one. */
        val counting: Boolean get() = pages > 0 && !processing
    }
    data class Done(override val fileName: String, val script: ScriptId, val lines: Int, val toReview: Int) : ImportState
    /** A re-import merged into an existing script; [fileName] is the script's title. */
    data class Reimported(override val fileName: String, val script: ScriptId, val lines: Int, val keptEdits: Int, val toReview: Int) : ImportState
    data class Failed(override val fileName: String, val reason: ImportFailure) : ImportState
}

enum class ImportFailure { PASSWORD_PROTECTED, UNREADABLE, NO_TEXT, NO_DIALOGUE, MUSIC_ONLY }

/** Thrown by platform extractors for failures the user can understand. */
class ImportException(val reason: ImportFailure, cause: Throwable? = null) : Exception(reason.name, cause)

/**
 * Reads a PDF on the platform, then runs the shared pipeline and stores the result.
 * One import at a time; it lives in an application-wide scope so leaving the screen does not cancel it.
 */
class ImportController(
    private val scope: CoroutineScope,
    private val scripts: ScriptRepository,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    private val _state = MutableStateFlow<ImportState?>(null)
    val state: StateFlow<ImportState?> = _state.asStateFlow()
    private var job: Job? = null

    /**
     * Imports a new script.
     * @param extract reads word boxes, calling its argument after each page with (pagesDone, pageCount)
     * @param onSaved called with the new script's ID once it is stored, for example to keep the file
     */
    fun start(
        fileName: String,
        extract: suspend (onPage: (Int, Int) -> Unit) -> DocumentWords,
        onSaved: suspend (ScriptId) -> Unit = {},
    ) = run(fileName, reimport = false, extract) { result ->
        val id = scripts.saveImport(result, fileName)
        onSaved(id)
        ImportState.Done(fileName, id, result.items.count { it is Item.Line }, result.review.size)
    }

    /**
     * Imports a script's file again and merges it into the script, keeping the user's work (see [Reimport]).
     * @param title shown on the progress card
     * @param merge applies the result to the open script and says what happened
     */
    fun reimport(
        script: ScriptId,
        title: String,
        extract: suspend (onPage: (Int, Int) -> Unit) -> DocumentWords,
        merge: suspend (ImportResult) -> Pair<ReimportStats, Int>,
        /** The page reading order the user accepted or arranged; null for file order. */
        pageOrder: List<String>? = null,
    ) = run(title, reimport = true, { onPage -> extract(onPage).inOrder(pageOrder) }) { result ->
        val (stats, toReview) = merge(result)
        ImportState.Reimported(title, script, stats.lines, stats.keptEdits, toReview)
    }

    /**
     * Reads a new version of [script] from a file and hands the parse to [onParsed], which opens
     * the changes screen; nothing is stored until the user accepts there.
     */
    fun newVersion(
        title: String,
        extract: suspend (onPage: (Int, Int) -> Unit) -> DocumentWords,
        onParsed: suspend (ImportResult) -> Unit,
    ) = run(title, reimport = true, extract) { result -> onParsed(result); null }

    private fun run(
        fileName: String,
        reimport: Boolean,
        extract: suspend (onPage: (Int, Int) -> Unit) -> DocumentWords,
        finish: suspend (ImportResult) -> ImportState?,
    ) {
        if (job?.isActive == true) return
        _state.value = ImportState.Running(fileName, 0, 0, reimport)
        job = scope.launch {
            try {
                val result = withContext(work) {
                    val doc = extract { done, total ->
                        ensureActive()
                        _state.value = ImportState.Running(fileName, done, total, reimport)
                    }
                    (_state.value as? ImportState.Running)?.let { _state.value = it.copy(processing = true) }
                    // A score book: mostly sheet music and no dialogue, so nothing to rehearse.
                    val mostlyMusic = doc.pages.count { it.kind == PageKind.MUSIC } * 2 >= doc.pages.size
                    if (doc.pages.none { it.words.isNotEmpty() }) {
                        throw ImportException(if (mostlyMusic) ImportFailure.MUSIC_ONLY else ImportFailure.NO_TEXT)
                    }
                    ScriptImporter().import(doc).also {
                        if (it.items.none { item -> item is Item.Line }) {
                            throw ImportException(if (mostlyMusic) ImportFailure.MUSIC_ONLY else ImportFailure.NO_DIALOGUE)
                        }
                    }
                }
                _state.value = finish(result)
            } catch (e: CancellationException) {
                _state.value = null
                throw e
            } catch (e: ImportException) {
                // The user sees only the reason; the stack trace (logcat's System.err on Android) says what failed.
                (e.cause ?: e).printStackTrace()
                _state.value = ImportState.Failed(fileName, e.reason)
            } catch (e: Exception) {
                e.printStackTrace()
                _state.value = ImportState.Failed(fileName, ImportFailure.UNREADABLE)
            }
        }
    }

    fun cancel() { job?.cancel(); _state.value = null }

    fun dismiss() { if (job?.isActive != true) _state.value = null }
}
