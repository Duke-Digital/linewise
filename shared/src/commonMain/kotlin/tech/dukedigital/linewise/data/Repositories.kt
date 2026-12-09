package tech.dukedigital.linewise.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import tech.dukedigital.linewise.knowledge.Practice
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ImportResult
import tech.dukedigital.linewise.importer.ReviewEntry
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.PackageScriptId
import tech.dukedigital.linewise.model.Script
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.settings.ThemeSettings
import kotlin.time.Clock
import tech.dukedigital.linewise.db.SelectLibrary as LibraryRow

fun createDatabase(driver: SqlDriver): LinewiseDatabase = LinewiseDatabase(driver)

/** JSON used for stored payloads. Stable: changing it needs a data migration. */
internal val StoreJson = Json { encodeDefaults = false; ignoreUnknownKeys = true; classDiscriminator = "t" }

/**
 * The private copies of scripts' original files, kept so a script can be re-imported in one tap (and, later,
 * shown beside its lines). Platform code owns the files; shared code only asks and deletes.
 */
interface SourceFiles {
    fun has(script: ScriptId): Boolean
    fun delete(script: ScriptId)
}

/**
 * Pictures the user chose for scripts' covers (asked 2026-12-02), kept on this phone and never put in a package, since
 * posters are often copyrighted. Each choice is a new file named by its stamp, so Undo after removing one just puts the
 * stamp back; files no stamp names are cleared by [prune]. Implemented by the platform; null where there is none.
 */
interface CoverPictures {
    /** Lets the user pick a picture and keeps a copy for [script]; its stamp, or null when they backed out or it could not be read. */
    suspend fun choose(script: ScriptId): Long?
    /** The picture kept under [stamp], cut to the library banner by [crop], about [widthPx] wide; null when it is gone. */
    suspend fun load(script: ScriptId, stamp: Long, crop: tech.dukedigital.linewise.model.CoverCrop, widthPx: Int): androidx.compose.ui.graphics.ImageBitmap?
    /** The whole picture kept under [stamp], at most [maxSide] on its long side, for the crop screen; null when it is gone. */
    suspend fun whole(script: ScriptId, stamp: Long, maxSide: Int): androidx.compose.ui.graphics.ImageBitmap?
    /** Deletes every picture of [script] (the script itself was deleted). */
    fun delete(script: ScriptId)
    /** Deletes the picture files [inUse] does not name. */
    fun prune(inUse: Map<ScriptId, Long>)
}

/**
 * Images of a script's original pages, drawn from its kept file, for the source view.
 * Implemented by the platform; null in the container where there is none.
 */
interface PageImages {
    /**
     * The kept file's page IDs in file order: "12", or "12L" and "12R" for a two-up spread the importer splits.
     * Null when the script has no kept file.
     */
    suspend fun pageIds(script: ScriptId): List<String>?

    /**
     * Page [page] (an ID such as "12", or "12L" for half a spread) drawn about [widthPx] wide, rotated by minus [skew] degrees so it matches
     * boxes read from the straightened page. Null when there is no kept file or no such page.
     */
    suspend fun render(script: ScriptId, page: String, widthPx: Int, skew: Float): androidx.compose.ui.graphics.ImageBitmap?
}

/** A library card: the script plus the numbers shown on it. */
data class LibraryEntry(val script: Script, val characters: Int, val lines: Int, val toReview: Int)

/** A script's cast with line counts, for the script sheet. */
data class CastEntry(val character: Character, val lines: Int)

class ScriptRepository(
    private val db: LinewiseDatabase,
    private val io: CoroutineDispatcher,
    private val ids: IdGenerator = IdGenerator.Random,
    private val clock: Clock = Clock.System,
) {
    val library: Flow<List<LibraryEntry>> =
        db.scriptContentQueries.selectLibrary().asFlow().mapToList(io).map { rows -> rows.map { it.toEntry() } }

    val archived: Flow<List<LibraryEntry>> =
        db.scriptContentQueries.selectArchivedLibrary().asFlow().mapToList(io).map { rows ->
            rows.map { r ->
                LibraryRow(
                    r.id, r.title, r.format, r.language, r.source_file_name, r.revision_number, r.package_script_id,
                    r.archived, r.created_at, r.updated_at, r.pinned, r.cover_stamp, r.opened_at, r.cover_crop, r.character_count, r.line_count, r.review_count,
                ).toEntry()
            }
        }

    /** Each script's character names, for library search. */
    val castNames: Flow<Map<ScriptId, List<String>>> =
        db.scriptContentQueries.selectCastNames().asFlow().mapToList(io).map { rows ->
            rows.groupBy({ ScriptId(it.script_id) }, { it.name })
        }

    suspend fun create(
        title: String,
        format: ScriptFormat,
        language: String,
        sourceFileName: String?,
    ): ScriptId = withContext(io) {
        val id = ScriptId(ids.next())
        val now = clock.now().toEpochMilliseconds()
        db.scriptQueries.insert(id.value, title, format.name, language, sourceFileName, 0, ids.next(), now, now)
        id
    }

    /** Stores a whole import in one transaction, so a failure never leaves half a script. */
    suspend fun saveImport(result: ImportResult, sourceFileName: String, language: String = "en-US"): ScriptId = withContext(io) {
        val id = ScriptId(ids.next())
        val now = clock.now().toEpochMilliseconds()
        db.transaction {
            db.scriptQueries.insert(id.value, result.title, result.format.name, language, sourceFileName, 0, ids.next(), now, now)
            val q = db.scriptContentQueries
            result.characters.forEachIndexed { i, c -> q.upsertCharacter(id, i.toLong(), c) }
            result.groups.forEachIndexed { i, g -> q.upsertGroup(g.id.value, id.value, i.toLong(), StoreJson.encodeToString(tech.dukedigital.linewise.model.Group.serializer(), g)) }
            result.items.forEachIndexed { i, item ->
                q.insertItem(item.id.value, id.value, i.toDouble(), item.typeName(), StoreJson.encodeToString(Item.serializer(), item))
            }
            result.infoBlocks.forEachIndexed { i, b ->
                q.insertInfoBlock(
                    id.value, i.toLong(), b.kind.name, b.title, b.text,
                    StoreJson.encodeToString(ListSerializer(Int.serializer()), b.sourcePages),
                )
            }
            result.review.forEachIndexed { i, e ->
                q.insertReviewEntry(id.value, i.toLong(), StoreJson.encodeToString(ReviewEntry.serializer(), e))
            }
            // Notes the file carried (Fountain) become the user's own notes on their lines.
            result.notes.forEach { (item, text) -> db.annotationQueries.upsertNote(id.value, item.value, text, now) }
            // Revision 0, the script as imported.
            Revisions.record(db, id, tech.dukedigital.linewise.edit.ScriptSession.readDocument(id, db), RevisionSource.IMPORT, sourceFileName, now)
        }
        id
    }

    /** The cast in table order, with how many lines each speaks (shared lines count for every member). */
    suspend fun cast(script: ScriptId): List<CastEntry> = withContext(io) {
        val items = db.scriptContentQueries.selectItems(script.value).executeAsList()
            .map { StoreJson.decodeFromString(Item.serializer(), it.payload) }
        val counts = HashMap<CharacterId, Int>()
        for (item in items) {
            val lines = when (item) {
                is Item.Line -> listOf(item)
                is Item.ParallelBlock -> item.lanes.flatMap { it.lines }
                else -> emptyList()
            }
            lines.forEach { l -> l.speaker.members.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        }
        db.scriptContentQueries.selectCharacters(script.value).executeAsList().map { r ->
            val c = r.toCharacter()
            CastEntry(c, counts[c.id] ?: 0)
        }
    }

    /** Whether the script came from a text file: its pages are drawn, never out of order. */
    suspend fun isTextScript(script: ScriptId): Boolean = withContext(io) {
        db.scriptQueries.selectById(script.value).executeAsOneOrNull()?.source_file_name
            ?.let(tech.dukedigital.linewise.importer.TextFiles::isText) ?: false
    }

    suspend fun items(script: ScriptId): List<Item> = withContext(io) {
        db.scriptContentQueries.selectItems(script.value).executeAsList()
            .map { StoreJson.decodeFromString(Item.serializer(), it.payload) }
    }

    /** The script's pronunciation list for the natural voices, alphabetical. */
    fun pronunciations(script: ScriptId): Flow<List<tech.dukedigital.linewise.voices.Pronunciation>> =
        db.pronunciationQueries.selectForScript(script.value).asFlow().mapToList(io)
            .map { rows -> rows.map { tech.dukedigital.linewise.voices.Pronunciation(it.word, it.respelling) } }

    /** Adds or changes an entry; [replacing] is the word it had before, when the word itself was edited. */
    suspend fun setPronunciation(script: ScriptId, p: tech.dukedigital.linewise.voices.Pronunciation, replacing: String? = null) = withContext(io) {
        val word = tech.dukedigital.linewise.voices.Respell.normaliseWord(p.word)
        val say = tech.dukedigital.linewise.voices.Respell.normalise(p.respelling)
        if (word.isEmpty() || say.isEmpty()) return@withContext
        db.transaction {
            if (replacing != null && !replacing.equals(word, ignoreCase = true)) db.pronunciationQueries.remove(script.value, replacing)
            // Case-blind key: "JEKYLL" replaces "Jekyll", and the latest spelling of the word is kept.
            db.pronunciationQueries.remove(script.value, word)
            db.pronunciationQueries.upsert(script.value, word, say)
        }
    }

    suspend fun removePronunciation(script: ScriptId, word: String) = withContext(io) { db.pronunciationQueries.remove(script.value, word) }

    /** Archived scripts leave the main library but keep everything. */
    suspend fun setArchived(id: ScriptId, archived: Boolean) = withContext(io) {
        db.transaction {
            db.scriptQueries.setArchived(if (archived) 1 else 0, clock.now().toEpochMilliseconds(), id.value)
            // An archived show is done with: it comes back unpinned.
            if (archived) db.scriptQueries.setPinned(0, id.value)
        }
    }

    /** Keeps a script at the top of the library, whatever was opened since (asked 2026-12-02). */
    /** The script was opened just now (the library's "Last opened" order). */
    suspend fun markOpened(id: ScriptId) = withContext(io) {
        db.scriptQueries.setOpened(clock.now().toEpochMilliseconds(), id.value)
    }

    suspend fun setPinned(id: ScriptId, pinned: Boolean) = withContext(io) {
        db.scriptQueries.setPinned(if (pinned) 1 else 0, id.value)
    }

    /** A chosen cover picture ([stamp] names its kept file), or null for the generated cover. Kept on this phone only. */
    suspend fun setCoverStamp(id: ScriptId, stamp: Long?) = withContext(io) {
        db.scriptQueries.setCoverStamp(stamp, id.value)
    }

    suspend fun coverStamp(id: ScriptId): Long? = withContext(io) {
        db.scriptQueries.selectCoverStamp(id.value).executeAsOneOrNull()?.cover_stamp
    }

    /** The chosen cover picture and which part of it shows; null for the generated cover. */
    suspend fun cover(id: ScriptId): Pair<Long, tech.dukedigital.linewise.model.CoverCrop>? = withContext(io) {
        db.scriptQueries.selectCover(id.value).executeAsOneOrNull()?.let { r ->
            r.cover_stamp?.let { it to tech.dukedigital.linewise.model.CoverCrop.decode(r.cover_crop) }
        }
    }

    /** A cover picture and its crop together, so the card never shows a new picture with the old one's crop. */
    suspend fun setCover(id: ScriptId, stamp: Long?, crop: tech.dukedigital.linewise.model.CoverCrop?) = withContext(io) {
        db.transaction {
            db.scriptQueries.setCoverStamp(stamp, id.value)
            db.scriptQueries.setCoverCrop(crop?.takeIf { stamp != null && it != tech.dukedigital.linewise.model.CoverCrop.CENTRE }?.encode(), id.value)
        }
    }

    /** Every script's chosen cover, for clearing picture files no longer in use. */
    suspend fun coverStamps(): Map<ScriptId, Long> = withContext(io) {
        db.scriptQueries.selectCoverStamps().executeAsList().mapNotNull { r -> r.cover_stamp?.let { ScriptId(r.id) to it } }.toMap()
    }

    suspend fun rename(id: ScriptId, title: String) = withContext(io) {
        db.scriptQueries.rename(title.trim(), clock.now().toEpochMilliseconds(), id.value)
    }

    /** Deletes the script and all its content. The UI offers Undo before calling this. */
    suspend fun delete(id: ScriptId) = withContext(io) {
        db.scriptQueries.deleteById(id.value)
    }
}

internal fun Item.typeName() = when (this) {
    is Item.Line -> "line"
    is Item.Direction -> "direction"
    is Item.Heading -> "heading"
    is Item.ParallelBlock -> "parallel"
    is Item.Unclassified -> "unclassified"
}

private fun LibraryRow.toEntry() = LibraryEntry(
    script = Script(
        id = ScriptId(id),
        title = title,
        format = ScriptFormat.entries.firstOrNull { it.name == format } ?: ScriptFormat.PLAY,
        language = language,
        sourceFileName = source_file_name,
        revisionNumber = revision_number.toInt(),
        packageScriptId = PackageScriptId(package_script_id),
        archived = archived != 0L,
        createdAtMillis = created_at,
        updatedAtMillis = updated_at,
        pinned = pinned != 0L,
        coverStamp = cover_stamp,
        openedAtMillis = opened_at,
        coverCrop = tech.dukedigital.linewise.model.CoverCrop.decode(cover_crop),
    ),
    characters = character_count.toInt(),
    lines = line_count.toInt(),
    toReview = review_count.toInt(),
)

class SettingsRepository(private val db: LinewiseDatabase, private val io: CoroutineDispatcher) {
    val theme: Flow<ThemeSettings> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> ThemeSettings.fromMap(rows.associate { it.key to it.value_ }) }

    val rehearsal: Flow<tech.dukedigital.linewise.rehearsal.RehearsalSettings> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows ->
            rows.firstOrNull { it.key == KEY_REHEARSAL }?.value_?.let {
                runCatching { StoreJson.decodeFromString(tech.dukedigital.linewise.rehearsal.RehearsalSettings.serializer(), it) }.getOrNull()
            } ?: tech.dukedigital.linewise.rehearsal.RehearsalSettings()
        }

    suspend fun setRehearsal(s: tech.dukedigital.linewise.rehearsal.RehearsalSettings) = withContext(io) {
        db.settingQueries.upsert(KEY_REHEARSAL, StoreJson.encodeToString(tech.dukedigital.linewise.rehearsal.RehearsalSettings.serializer(), s))
    }

    /** The microphone chosen for an audio output device, or null if never asked. */
    suspend fun micChoice(output: String): tech.dukedigital.linewise.speech.MicChoice? = withContext(io) {
        db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == "mic.$output" }?.value_
            ?.let { v -> tech.dukedigital.linewise.speech.MicChoice.entries.firstOrNull { it.name == v } }
    }

    suspend fun setMicChoice(output: String, choice: tech.dukedigital.linewise.speech.MicChoice) = withContext(io) {
        db.settingQueries.upsert("mic.$output", choice.name)
    }

    /** The last scope rehearsed for a script (remembered per script). */
    suspend fun lastScope(script: ScriptId): tech.dukedigital.linewise.rehearsal.RehearsalScope = withContext(io) {
        db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == scopeKey(script) }?.value_?.let {
            runCatching { StoreJson.decodeFromString(tech.dukedigital.linewise.rehearsal.RehearsalScope.serializer(), it) }.getOrNull()
        } ?: tech.dukedigital.linewise.rehearsal.RehearsalScope.WholeScript
    }

    suspend fun setLastScope(script: ScriptId, scope: tech.dukedigital.linewise.rehearsal.RehearsalScope) = withContext(io) {
        db.settingQueries.upsert(scopeKey(script), StoreJson.encodeToString(tech.dukedigital.linewise.rehearsal.RehearsalScope.serializer(), scope))
    }

    private fun scopeKey(script: ScriptId) = "rehearsal.scope.${script.value}"

    /** The page reading order the user accepted or arranged for a script, or null for file order. */
    suspend fun pageOrder(script: ScriptId): List<String>? = withContext(io) {
        db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == "pageorder.${script.value}" }?.value_
            ?.let { v -> runCatching { StoreJson.decodeFromString(ListSerializer(String.serializer()), v) }.getOrNull() }
    }

    suspend fun setPageOrder(script: ScriptId, order: List<String>?) = withContext(io) {
        db.settingQueries.upsert("pageorder.${script.value}", if (order == null) "null" else StoreJson.encodeToString(ListSerializer(String.serializer()), order))
    }

    /** How the reader shows the user's own lines: null in full, otherwise masked like Hidden rehearsal. */
    val readerMask: Flow<tech.dukedigital.linewise.rehearsal.MaskLevel?> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> rows.firstOrNull { it.key == KEY_READER_MASK }?.value_?.let { v -> tech.dukedigital.linewise.rehearsal.MaskLevel.entries.firstOrNull { it.name == v } } }

    suspend fun setReaderMask(mask: tech.dukedigital.linewise.rehearsal.MaskLevel?) = withContext(io) {
        db.settingQueries.upsert(KEY_READER_MASK, mask?.name ?: "SHOWN")
    }

    /** Whether the progress screen shows practice days (optional, off by default). */
    val showPracticeDays: Flow<Boolean> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> rows.firstOrNull { it.key == KEY_PRACTICE_DAYS }?.value_ == "true" }

    /** The sender's name and last choice in "Share with the cast", kept on this phone. */
    suspend fun shareFrom(): String = withContext(io) {
        db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == KEY_SHARE_FROM }?.value_.orEmpty()
    }
    suspend fun shareChoice(): String? = withContext(io) {
        db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == KEY_SHARE_CHOICE }?.value_
    }
    suspend fun setShare(from: String, choice: String) = withContext(io) {
        db.transaction {
            db.settingQueries.upsert(KEY_SHARE_FROM, from.trim())
            db.settingQueries.upsert(KEY_SHARE_CHOICE, choice)
        }
    }

    /** How the library is sorted, remembered on this phone. */
    val librarySort: Flow<tech.dukedigital.linewise.ui.library.LibrarySort> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows ->
            rows.firstOrNull { it.key == KEY_LIBRARY_SORT }?.value_
                ?.let { v -> tech.dukedigital.linewise.ui.library.LibrarySort.entries.firstOrNull { it.name == v } }
                ?: tech.dukedigital.linewise.ui.library.LibrarySort.LAST_OPENED
        }

    suspend fun setLibrarySort(sort: tech.dukedigital.linewise.ui.library.LibrarySort) = withContext(io) {
        db.settingQueries.upsert(KEY_LIBRARY_SORT, sort.name)
    }

    suspend fun setShowPracticeDays(on: Boolean) = withContext(io) { db.settingQueries.upsert(KEY_PRACTICE_DAYS, on.toString()) }

    /** Rehearsal uses the downloaded natural voices when they are installed; on unless turned off. */
    val naturalVoices: Flow<Boolean> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> rows.firstOrNull { it.key == KEY_NATURAL_VOICES }?.value_ != "false" }

    suspend fun setNaturalVoices(on: Boolean) = withContext(io) { db.settingQueries.upsert(KEY_NATURAL_VOICES, on.toString()) }

    /** The settings sheets' sections that are open (2026-12-05); every other section is folded. */
    val openSections: Flow<Set<String>> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> rows.firstOrNull { it.key == KEY_OPEN_SECTIONS }?.value_.orEmpty().split(',').filter { it.isNotBlank() }.toSet() }

    /** Whether the first-run introduction has been shown (2026-12-05). */
    suspend fun introSeen(): Boolean = withContext(io) {
        db.settingQueries.selectAll().executeAsList().any { it.key == KEY_INTRO_SEEN && it.value_ == "1" }
    }

    suspend fun setIntroSeen() = withContext(io) { db.settingQueries.upsert(KEY_INTRO_SEEN, "1") }

    suspend fun setSectionOpen(key: String, open: Boolean) = withContext(io) {
        db.transaction {
            val now = db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == KEY_OPEN_SECTIONS }?.value_.orEmpty()
                .split(',').filter { it.isNotBlank() }.toSet()
            db.settingQueries.upsert(KEY_OPEN_SECTIONS, (if (open) now + key else now - key).sorted().joinToString(","))
        }
    }

    private companion object {
        const val KEY_REHEARSAL = "rehearsal.settings"
        const val KEY_READER_MASK = "reader.myLines"
        const val KEY_PRACTICE_DAYS = "progress.practiceDays"
        const val KEY_NATURAL_VOICES = "voices.natural"
        const val KEY_SHARE_FROM = "share.from"
        const val KEY_SHARE_CHOICE = "share.choice"
        const val KEY_LIBRARY_SORT = "library.sort"
        const val KEY_OPEN_SECTIONS = "settings.openSections"
        const val KEY_INTRO_SEEN = "intro.seen"
    }

    suspend fun setTheme(theme: ThemeSettings) = withContext(io) {
        db.transaction { theme.toMap().forEach { (k, v) -> db.settingQueries.upsert(k, v) } }
    }
}

/** A script's sections, kept apart from the edit history: they never change the script. */
class SectionRepository(private val db: LinewiseDatabase, private val io: CoroutineDispatcher) {
    fun sections(script: ScriptId): Flow<List<tech.dukedigital.linewise.model.Section>> =
        db.sectionQueries.selectSections(script.value).asFlow().mapToList(io).map { rows -> rows.map { it.toSection() } }

    /** Adds a section at the end of the list, or puts back one that was deleted (same ID, same place). */
    suspend fun save(script: ScriptId, s: tech.dukedigital.linewise.model.Section, position: Long? = null) = withContext(io) {
        db.transaction {
            val pos = position ?: db.sectionQueries.nextPosition(script.value).executeAsOne().let { it ?: 0L }
            db.sectionQueries.insertSection(s.id.value, script.value, pos, s.name, s.start.value, s.end.value, s.startPosition, s.endPosition)
        }
    }

    suspend fun rename(script: ScriptId, id: tech.dukedigital.linewise.model.SectionId, name: String) = withContext(io) {
        db.sectionQueries.renameSection(name, script.value, id.value)
    }

    suspend fun setBounds(script: ScriptId, s: tech.dukedigital.linewise.model.Section) = withContext(io) {
        db.sectionQueries.setBounds(s.start.value, s.end.value, s.startPosition, s.endPosition, script.value, s.id.value)
    }

    /** Deletes a section and returns its list position, for Undo. */
    suspend fun delete(script: ScriptId, id: tech.dukedigital.linewise.model.SectionId): Long? = withContext(io) {
        db.transactionWithResult {
            val pos = db.sectionQueries.selectSections(script.value).executeAsList().firstOrNull { it.id == id.value }?.position
            db.sectionQueries.deleteSection(script.value, id.value)
            pos
        }
    }
}

/** The knowledge tracker's attempts. Kept on the device only. */
/** A library card's progress: how well the user knows the script, and the scene to practise next if any. */
data class CardProgress(val summary: tech.dukedigital.linewise.knowledge.Knowledge.Summary, val next: String?)

class KnowledgeRepository(
    private val db: LinewiseDatabase,
    private val io: CoroutineDispatcher,
    private val clock: Clock = Clock.System,
    /** The local day number (days since 1970-01-01 in the device's time zone) of a moment; UTC unless the platform says. */
    private val dayOf: (Long) -> Long = { it.floorDiv(Practice.DAY) },
) {
    /** Counts one of the user's lines run today, for practice days. */
    suspend fun addPracticeLine(script: ScriptId) = withContext(io) {
        val day = dayOf(clock.now().toEpochMilliseconds())
        db.transaction {
            db.practiceDayQueries.startDay(script.value, day)
            db.practiceDayQueries.addLine(script.value, day)
        }
    }

    /** The last week of practice days for a script, kept up to date. */
    fun practiceWeek(script: ScriptId): Flow<tech.dukedigital.linewise.knowledge.PracticeDays.Week> {
        val today = dayOf(clock.now().toEpochMilliseconds())
        return db.practiceDayQueries.selectSince(script.value, today - tech.dukedigital.linewise.knowledge.PracticeDays.WINDOW).asFlow().mapToList(io)
            .map { rows -> tech.dukedigital.linewise.knowledge.PracticeDays.week(rows.associate { it.day to it.lines }, today) }
    }

    fun attempts(script: ScriptId): Flow<List<tech.dukedigital.linewise.knowledge.Attempt>> =
        db.lineAttemptQueries.selectForScript(script.value).asFlow().mapToList(io).map { rows ->
            rows.mapNotNull { r ->
                val outcome = tech.dukedigital.linewise.knowledge.LineOutcome.entries.firstOrNull { it.name == r.outcome } ?: return@mapNotNull null
                tech.dukedigital.linewise.knowledge.Attempt(tech.dukedigital.linewise.model.ItemId(r.item_id), r.at, outcome, r.heard)
            }
        }

    /** Each tried line's score. */
    fun scores(script: ScriptId): Flow<Map<tech.dukedigital.linewise.model.ItemId, Double>> =
        attempts(script).map { tech.dukedigital.linewise.knowledge.Knowledge.scores(it) }

    suspend fun record(script: ScriptId, item: tech.dukedigital.linewise.model.ItemId, outcome: tech.dukedigital.linewise.knowledge.LineOutcome, heard: String? = null) = withContext(io) {
        db.lineAttemptQueries.insertAttempt(script.value, item.value, clock.now().toEpochMilliseconds(), outcome.name, heard)
    }

    /**
     * Progress for each script the user has practised, for the library cards ("progress and next
     * scene"). Recomputed when attempts change or [changes] emits (scripts edited, roles changed). Scripts with no
     * attempts, or where the user plays nobody, are left out.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun libraryProgress(changes: Flow<Any?>): Flow<Map<ScriptId, CardProgress>> =
        kotlinx.coroutines.flow.combine(
            db.lineAttemptQueries.selectAll().asFlow().mapToList(io),
            // Sections decide what "Next" offers, so a new or renamed one recomputes too.
            db.sectionQueries.selectAll().asFlow().mapToList(io),
            changes,
        ) { rows, _, _ -> rows }
            .mapLatest { rows ->
                withContext(io) {
                    val now = clock.now().toEpochMilliseconds()
                    rows.groupBy { it.script_id }.mapNotNull { (id, rs) ->
                        val script = ScriptId(id)
                        val attempts = rs.mapNotNull { r ->
                            val outcome = tech.dukedigital.linewise.knowledge.LineOutcome.entries.firstOrNull { it.name == r.outcome } ?: return@mapNotNull null
                            tech.dukedigital.linewise.knowledge.Attempt(tech.dukedigital.linewise.model.ItemId(r.item_id), r.at, outcome)
                        }
                        val doc = tech.dukedigital.linewise.edit.ScriptSession.readDocument(script, db)
                        val sections = db.sectionQueries.selectSections(id).executeAsList().map { it.toSection() }
                        val model = tech.dukedigital.linewise.knowledge.ProgressModel(doc, sections, "")
                        if (model.lines.isEmpty()) return@mapNotNull null
                        val summary = tech.dukedigital.linewise.knowledge.Knowledge.summary(model.whole.lines, tech.dukedigital.linewise.knowledge.Knowledge.scores(attempts))
                        val next = tech.dukedigital.linewise.knowledge.Practice.suggest(
                            model.practiceParts.map { it to it.lines }, tech.dukedigital.linewise.knowledge.Practice.states(attempts, now),
                        )
                        script to CardProgress(summary, next?.part?.label?.takeIf { it.isNotBlank() })
                    }.toMap()
                }
            }

    /** Forgets every attempt for a script, to start learning it again. */
    suspend fun reset(script: ScriptId) = withContext(io) { db.lineAttemptQueries.deleteForScript(script.value) }
}

internal fun tech.dukedigital.linewise.db.Section.toSection() = tech.dukedigital.linewise.model.Section(
    tech.dukedigital.linewise.model.SectionId(id), name,
    tech.dukedigital.linewise.model.ItemId(start_item), tech.dukedigital.linewise.model.ItemId(end_item),
    start_position, end_position,
)
