package tech.dukedigital.linewise.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.PlacedGroup
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.share.Zip
import kotlin.time.Clock

/** How a revision came about. */
enum class RevisionSource {
    /** The first import from a file. */
    IMPORT,
    /** Re-imported from the same or a new file. */
    REIMPORT,
    /** Added from a share package. */
    PACKAGE,
    /** A package update or new version accepted from the changes screen. */
    UPDATE,
    /** Rolled back to an earlier revision. */
    ROLLBACK,
    /** The script as it was when history began, for scripts imported before it was kept. */
    BASELINE,
}

data class RevisionEntry(
    val number: Int,
    val createdMillis: Long,
    val source: RevisionSource,
    /** The file name, the sender's name, or the revision rolled back to; may be empty. */
    val detail: String,
    val sizeBytes: Long,
)

/** The part of a script a revision keeps: items, cast and groups. */
@Serializable
private class Snapshot(val items: List<Placed>, val characters: List<PlacedCharacter>, val groups: List<PlacedGroup> = emptyList())

/** Revision history: recording snapshots and reading them back. */
class RevisionRepository(
    private val db: LinewiseDatabase,
    private val io: CoroutineDispatcher,
    private val clock: Clock = Clock.System,
) {
    fun revisions(script: ScriptId): Flow<List<RevisionEntry>> =
        db.revisionQueries.selectRevisions(script.value).asFlow().mapToList(io).map { rows ->
            rows.map { r ->
                RevisionEntry(
                    r.number.toInt(), r.created_at,
                    runCatching { RevisionSource.valueOf(r.source) }.getOrDefault(RevisionSource.REIMPORT),
                    r.detail, r.size ?: 0,
                )
            }
        }

    /** The script as it was at revision [number], or null if that snapshot is gone or unreadable. */
    suspend fun snapshot(script: ScriptId, number: Int): ScriptDocument? = withContext(io) {
        db.revisionQueries.selectSnapshot(script.value, number.toLong()).executeAsOneOrNull()?.let(::decode)
    }

    /** Records [doc] as a new revision of [script]; see [Revisions.record]. */
    suspend fun record(script: ScriptId, doc: ScriptDocument, source: RevisionSource, detail: String = "", before: ScriptDocument? = null, number: Int? = null): Int =
        withContext(io) { db.transactionWithResult { Revisions.record(db, script, doc, source, detail, clock.now().toEpochMilliseconds(), before, number) } }

    /**
     * The latest version received from the sender still in effect (a package or an accepted update), the base for
     * the next update. A rollback undoes the received versions after the one it went back to, so their changes are
     * offered again next time rather than taken as the user's own (found on the phones, 2026-12-02).
     */
    suspend fun lastReceived(script: ScriptId): ScriptDocument? = withContext(io) {
        val rows = db.revisionQueries.selectRevisions(script.value).executeAsList()
        baseNumber(rows.map { Triple(it.number.toInt(), it.source, it.detail) })
            ?.let { n -> db.revisionQueries.selectSnapshot(script.value, n.toLong()).executeAsOneOrNull()?.let(::decode) }
    }

    companion object {
        /**
         * Of [revisions] (number, source, detail; newest first), the received one still in effect: walking back,
         * a rollback skips everything after the revision it went back to.
         */
        internal fun baseNumber(revisions: List<Triple<Int, String, String>>): Int? {
            var ceiling = Int.MAX_VALUE
            for ((number, source, detail) in revisions) {
                if (number > ceiling) continue
                when {
                    source == RevisionSource.ROLLBACK.name -> detail.toIntOrNull()?.let { ceiling = minOf(ceiling, it) }
                    source == RevisionSource.PACKAGE.name -> return number
                    source == RevisionSource.UPDATE.name && detail.startsWith(PACKAGE_DETAIL) -> return number
                }
            }
            return null
        }

        internal fun decode(bytes: ByteArray): ScriptDocument? = runCatching {
            val json = Zip.read(bytes, 256L * 1024 * 1024)?.get(ENTRY) ?: return null
            val s = StoreJson.decodeFromString(Snapshot.serializer(), json.decodeToString())
            ScriptDocument(s.items, s.characters, s.groups)
        }.getOrNull()

        internal fun encode(doc: ScriptDocument): ByteArray =
            Zip.write(listOf(ENTRY to StoreJson.encodeToString(Snapshot.serializer(), Snapshot(doc.items, doc.characters, doc.groups)).encodeToByteArray()))

        private const val ENTRY = "script.json"
        /** An update's detail starts with this when it came from a package ("pkg:" and the sender's name). */
        const val PACKAGE_DETAIL = "pkg:"
    }
}

/** Recording revisions inside another transaction (import, package add, re-import). */
object Revisions {
    /**
     * Records [doc] as [script]'s next revision and makes it the script's revision number; returns that number.
     * [number] forces one (a package keeps the sender's). A script with no history yet first gets [before], when
     * known, as its baseline, so the change being recorded can be rolled back.
     */
    fun record(
        db: LinewiseDatabase, script: ScriptId, doc: ScriptDocument, source: RevisionSource, detail: String, now: Long,
        before: ScriptDocument? = null, number: Int? = null,
    ): Int {
        val q = db.revisionQueries
        var last = q.lastNumber(script.value).executeAsOne().last?.toInt()
        val current = db.scriptQueries.selectById(script.value).executeAsOne().revision_number.toInt()
        if (last == null && before != null) {
            q.insertRevision(script.value, current.toLong(), now, RevisionSource.BASELINE.name, "", RevisionRepository.encode(before))
            last = current
        }
        val next = if (last == null) current else maxOf(last, current) + 1
        // A forced number (the sender's) is used only if it is new here, so no revision is ever overwritten.
        val n = number?.takeIf { last == null || it >= next } ?: next
        q.insertRevision(script.value, n.toLong(), now, source.name, detail, RevisionRepository.encode(doc))
        db.scriptQueries.setRevisionNumber(n.toLong(), script.value)
        return n
    }
}
