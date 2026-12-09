package tech.dukedigital.linewise.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.model.Highlight
import tech.dukedigital.linewise.model.HighlightColor
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Note
import tech.dukedigital.linewise.model.ScriptId
import kotlin.time.Clock

/** A script's notes and highlights, by item. */
data class ScriptAnnotations(
    val notes: Map<ItemId, Note> = emptyMap(),
    val highlights: Map<ItemId, List<Highlight>> = emptyMap(),
)

class AnnotationRepository(
    private val db: LinewiseDatabase,
    private val io: CoroutineDispatcher,
    private val clock: Clock = Clock.System,
) {
    private val q get() = db.annotationQueries

    fun notes(script: ScriptId): Flow<Map<ItemId, Note>> =
        q.selectNotes(script.value).asFlow().mapToList(io).map { rows ->
            rows.associate { ItemId(it.item_id) to Note(ItemId(it.item_id), it.text, it.updated_at) }
        }

    fun highlights(script: ScriptId): Flow<Map<ItemId, List<Highlight>>> =
        q.selectHighlights(script.value).asFlow().mapToList(io).map { rows ->
            rows.map { Highlight(ItemId(it.item_id), it.start.toInt(), it.end.toInt(), color(it.color), it.quote) }.groupBy { it.item }
        }

    suspend fun load(script: ScriptId): ScriptAnnotations = withContext(io) {
        ScriptAnnotations(
            q.selectNotes(script.value).executeAsList().associate { ItemId(it.item_id) to Note(ItemId(it.item_id), it.text, it.updated_at) },
            q.selectHighlights(script.value).executeAsList()
                .map { Highlight(ItemId(it.item_id), it.start.toInt(), it.end.toInt(), color(it.color), it.quote) }.groupBy { it.item },
        )
    }

    /** Saves a note; blank text deletes it. */
    suspend fun setNote(script: ScriptId, item: ItemId, text: String) = withContext(io) {
        val t = text.trim()
        if (t.isEmpty()) q.deleteNote(script.value, item.value)
        else q.upsertNote(script.value, item.value, t, clock.now().toEpochMilliseconds())
    }

    /** Puts back a note exactly as it was (Undo after deleting it). */
    suspend fun restoreNote(script: ScriptId, note: Note) = withContext(io) {
        q.upsertNote(script.value, note.item.value, note.text, note.updatedMillis)
    }

    /** Replaces one item's highlights. */
    suspend fun setHighlights(script: ScriptId, item: ItemId, highlights: List<Highlight>) = withContext(io) {
        db.transaction {
            q.deleteHighlightsOf(script.value, item.value)
            highlights.forEach { h -> q.insertHighlight(script.value, item.value, h.start.toLong(), h.end.toLong(), h.color.name, h.quote) }
        }
    }

    private fun color(name: String) = runCatching { HighlightColor.valueOf(name) }.getOrDefault(HighlightColor.YELLOW)
}
