package tech.dukedigital.linewise.edit

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import tech.dukedigital.linewise.data.StoreJson
import tech.dukedigital.linewise.data.toCharacter
import tech.dukedigital.linewise.data.upsertCharacter
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ReviewEntry
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ScriptId
import kotlin.time.Clock

/** A review entry as stored: its place in the queue, and whether the user dismissed it. */
data class StoredReview(val position: Long, val entry: ReviewEntry, val dismissed: Boolean)

/** What the reader shows: the document plus what undo and redo would do. */
data class SessionState(
    val doc: ScriptDocument,
    val review: List<StoredReview>,
    val undo: EditKind?,
    val redo: EditKind?,
)

/**
 * An edit in the undo log, decoded only when it is undone or redone. A re-import's edit holds the whole script twice,
 * so decoding the full log on every open made a script with many re-imports slow to open.
 */
private class Logged(val seq: Long, private val payload: String?, decoded: Edit? = null) {
    val edit: Edit by lazy { decoded ?: StoreJson.decodeFromString(Edit.serializer(), payload!!) }
}

/**
 * One open script. Applies edits, saves them in the same transaction as the undo log, and undoes or
 * redoes them. The log survives restarts, so undo works after the app is closed.
 */
class ScriptSession private constructor(
    val script: ScriptId,
    private val db: LinewiseDatabase,
    private val io: CoroutineDispatcher,
    private val clock: Clock,
    initial: SessionState,
    private var nextSeq: Long,
) {
    /** Applied edits with their log numbers, oldest first. */
    private val done = ArrayDeque<Logged>()
    /** Undone edits, the next one to redo last. */
    private val undone = ArrayDeque<Logged>()
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<SessionState> = _state.asStateFlow()
    private val lock = Mutex()

    /** Applies and saves an edit. Empty edits are ignored. A new edit clears the redo stack. */
    suspend fun apply(edit: Edit) = lock.withLock { applyLocked(edit) {} }

    /**
     * Applies a re-import: the merged script as one undoable edit, with the new import's review entries and
     * script info replacing the old ones in the same transaction. Undo restores the script's content; the
     * review list stays the new one, and entries about items that are gone close by themselves.
     */
    suspend fun applyReimport(plan: tech.dukedigital.linewise.importer.ReimportPlan, info: List<tech.dukedigital.linewise.model.InfoBlock>) = lock.withLock {
        val q = db.scriptContentQueries
        applyLocked(plan.edit) {
            q.deleteReviewEntries(script.value)
            plan.review.forEachIndexed { i, e -> q.insertReviewEntry(script.value, i.toLong(), StoreJson.encodeToString(ReviewEntry.serializer(), e)) }
            q.deleteInfoBlocks(script.value)
            info.forEachIndexed { i, b ->
                q.insertInfoBlock(
                    script.value, i.toLong(), b.kind.name, b.title, b.text,
                    StoreJson.encodeToString(ListSerializer(Int.serializer()), b.sourcePages),
                )
            }
        }
    }

    private suspend fun applyLocked(edit: Edit, alsoInTransaction: () -> Unit) {
        if (edit.isEmpty) return
        val seq = nextSeq++
        withContext(io) {
            db.transaction {
                write(edit)
                alsoInTransaction()
                db.editLogQueries.dropRedo(script.value)
                db.editLogQueries.insertLog(script.value, seq, StoreJson.encodeToString(Edit.serializer(), edit))
                // Keep the history bounded; undo far back is rarely wanted and the log would grow forever.
                db.editLogQueries.trimOldest(script.value, seq - MAX_HISTORY + 1)
            }
        }
        undone.clear()
        done.addLast(Logged(seq, null, edit))
        while (done.size > MAX_HISTORY) done.removeFirst()
        if (edit.kind == EditKind.REIMPORT) trimReimports()
        if (edit.kind == EditKind.REIMPORT) _state.value = _state.value.copy(review = reloadReview())
        publish(_state.value.doc.apply(edit))
    }

    /**
     * Keeps undo back through the newest [KEEP_REIMPORTS] re-imports only: each holds the whole script twice, and a
     * script whose pages are rearranged often would otherwise store megabytes per change. Undo must go in order, so
     * everything older than the oldest kept re-import goes too; version history still reaches further back.
     */
    private suspend fun trimReimports() {
        val seqs = withContext(io) { db.editLogQueries.reimportSeqs(script.value).executeAsList() }
        if (seqs.size <= KEEP_REIMPORTS) return
        val cutoff = seqs[KEEP_REIMPORTS - 1]
        withContext(io) { db.editLogQueries.trimOldest(script.value, cutoff) }
        done.removeAll { it.seq < cutoff }
    }

    private suspend fun reloadReview(): List<StoredReview> = withContext(io) {
        db.scriptContentQueries.selectReviewEntries(script.value).executeAsList().map {
            StoredReview(it.position, StoreJson.decodeFromString(ReviewEntry.serializer(), it.payload), it.resolved == RESOLVED_DISMISSED)
        }
    }

    suspend fun undo(): Edit? = lock.withLock {
        val logged = done.removeLastOrNull() ?: return@withLock null
        val seq = logged.seq
        val edit = logged.edit
        withContext(io) {
            db.transaction {
                write(edit.inverse())
                db.editLogQueries.setUndone(1, script.value, seq)
            }
        }
        undone.addLast(logged)
        publish(_state.value.doc.apply(edit.inverse()))
        edit
    }

    suspend fun redo(): Edit? = lock.withLock {
        val logged = undone.removeLastOrNull() ?: return@withLock null
        val seq = logged.seq
        val edit = logged.edit
        withContext(io) {
            db.transaction {
                write(edit)
                db.editLogQueries.setUndone(0, script.value, seq)
            }
        }
        done.addLast(logged)
        publish(_state.value.doc.apply(edit))
        edit
    }

    /** Dismisses a page-level review notice for good. */
    suspend fun dismissReview(position: Long) = lock.withLock {
        withContext(io) { db.scriptContentQueries.setReviewResolved(RESOLVED_DISMISSED, script.value, position) }
        val s = _state.value
        _state.value = s.copy(review = s.review.map { if (it.position == position) it.copy(dismissed = true) else it })
    }

    private suspend fun publish(doc: ScriptDocument) {
        syncReview(doc)
        _state.value = _state.value.copy(
            doc = doc,
            // Only the newest entry on each side is decoded, for the Undo and Redo labels.
            undo = done.lastOrNull()?.edit?.kind,
            redo = undone.lastOrNull()?.edit?.kind,
        )
    }

    /** Keeps each entry's stored state in step with the document, so the library's count stays right. */
    private suspend fun syncReview(doc: ScriptDocument) {
        val entries = _state.value.review.filter { !it.dismissed }
        if (entries.isEmpty()) return
        withContext(io) {
            db.transaction {
                for (r in entries) {
                    val open = ReviewQueue.isOpen(r.entry, doc)
                    db.scriptContentQueries.setReviewResolved(if (open) 0L else RESOLVED_BY_EDIT, script.value, r.position)
                }
            }
        }
    }

    /** Writes an edit's effect: removed rows deleted, new or changed rows written. */
    private fun write(edit: Edit) {
        val q = db.scriptContentQueries
        val keptItems = edit.after.map { it.item.id }.toSet()
        edit.before.filter { it.item.id !in keptItems }.forEach { q.deleteItem(script.value, it.item.id.value) }
        edit.after.forEach { p -> q.upsertItem(p.item.id.value, script.value, p.position, typeName(p.item), StoreJson.encodeToString(Item.serializer(), p.item)) }
        val keptChars = edit.charactersAfter.map { it.character.id }.toSet()
        edit.charactersBefore.filter { it.character.id !in keptChars }.forEach { q.deleteCharacter(script.value, it.character.id.value) }
        edit.charactersAfter.forEach { p -> q.upsertCharacter(script, p.position, p.character) }
        val keptGroups = edit.groupsAfter.map { it.group.id }.toSet()
        edit.groupsBefore.filter { it.group.id !in keptGroups }.forEach { q.deleteGroup(script.value, it.group.id.value) }
        edit.groupsAfter.forEach { p -> q.upsertGroup(p.group.id.value, script.value, p.position, StoreJson.encodeToString(tech.dukedigital.linewise.model.Group.serializer(), p.group)) }
        edit.annotated?.let { item ->
            val a = db.annotationQueries
            when (edit.kind) {
                EditKind.SET_NOTE -> edit.noteAfter?.let { a.upsertNote(script.value, item.value, it.text, it.updatedMillis) }
                    ?: a.deleteNote(script.value, item.value)
                EditKind.SET_MARKS -> {
                    a.deleteHighlightsOf(script.value, item.value)
                    edit.marksAfter.orEmpty().forEach { h -> a.insertHighlight(script.value, item.value, h.start.toLong(), h.end.toLong(), h.color.name, h.quote) }
                }
                else -> {}
            }
        }
        q.touchScript(clock.now().toEpochMilliseconds(), script.value)
    }

    companion object {
        const val MAX_HISTORY = 500L
        const val KEEP_REIMPORTS = 3
        private const val RESOLVED_BY_EDIT = 1L
        private const val RESOLVED_DISMISSED = 2L

        /** Loads a script and its undo log. */
        /** The script as stored, without its edit history or review queue: for reading only. Call off the main thread. */
        fun readDocument(script: ScriptId, db: LinewiseDatabase): ScriptDocument {
            val q = db.scriptContentQueries
            val items = q.selectItems(script.value).executeAsList().map {
                Placed(it.position, StoreJson.decodeFromString(Item.serializer(), it.payload))
            }
            val chars = q.selectCharacters(script.value).executeAsList().map { r -> PlacedCharacter(r.position, r.toCharacter()) }
            val groups = q.selectGroups(script.value).executeAsList().mapNotNull { r ->
                runCatching { PlacedGroup(r.position, StoreJson.decodeFromString(tech.dukedigital.linewise.model.Group.serializer(), r.payload)) }.getOrNull()
            }
            return ScriptDocument(items, chars, groups)
        }

        suspend fun open(script: ScriptId, db: LinewiseDatabase, io: CoroutineDispatcher, clock: Clock = Clock.System): ScriptSession =
            withContext(io) {
                val q = db.scriptContentQueries
                val doc = readDocument(script, db)
                val review = q.selectReviewEntries(script.value).executeAsList().map {
                    StoredReview(it.position, StoreJson.decodeFromString(ReviewEntry.serializer(), it.payload), it.resolved == RESOLVED_DISMISSED)
                }
                val log = db.editLogQueries.selectLog(script.value).executeAsList()
                    .map { Triple(it.seq, it.undone == 1L, it.payload) }
                val nextSeq = (log.maxOfOrNull { it.first } ?: 0L) + 1
                val state = SessionState(doc, review, null, null)
                ScriptSession(script, db, io, clock, state, nextSeq).also { s ->
                    log.filter { !it.second }.forEach { s.done.addLast(Logged(it.first, it.third)) }
                    // Undone edits were undone newest first, so the oldest of them is the next to redo.
                    log.filter { it.second }.sortedByDescending { it.first }.forEach { s.undone.addLast(Logged(it.first, it.third)) }
                    s.publish(state.doc)
                }
            }

        private fun typeName(item: Item) = when (item) {
            is Item.Line -> "line"
            is Item.Direction -> "direction"
            is Item.Heading -> "heading"
            is Item.ParallelBlock -> "parallel"
            is Item.Unclassified -> "unclassified"
        }
    }
}
