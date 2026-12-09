package tech.dukedigital.linewise.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.InfoBlock
import tech.dukedigital.linewise.model.InfoBlockKind
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.model.allLines
import tech.dukedigital.linewise.share.PackageContent
import tech.dukedigital.linewise.share.PackageManifest
import tech.dukedigital.linewise.share.PackagePart
import tech.dukedigital.linewise.share.ScriptPackage
import tech.dukedigital.linewise.voices.Pronunciation
import kotlin.time.Clock

/** A package ready to hand to the share sheet or save. */
class ExportedPackage(val fileName: String, val bytes: ByteArray, val manifest: PackageManifest)

/** Scripts already in the library from the same package (offer to update instead of adding). */
data class PackageMatch(val script: ScriptId, val title: String, val revision: Int)

/** Share packages to and from the library. */
class PackageRepository(
    private val db: LinewiseDatabase,
    private val io: CoroutineDispatcher,
    private val ids: IdGenerator = IdGenerator.Random,
    private val clock: Clock = Clock.System,
    private val appVersion: String = "",
) {
    /** Builds the package for [script] with the chosen [parts]; [from] is the sender's name, if given. */
    suspend fun export(script: ScriptId, parts: Set<PackagePart>, from: String?): ExportedPackage = withContext(io) {
        val row = db.scriptQueries.selectById(script.value).executeAsOne()
        val doc = ScriptSession.readDocument(script, db)
        val sections = db.sectionQueries.selectSections(script.value).executeAsList().map { it.toSection() }
        val info = db.scriptContentQueries.selectInfoBlocks(script.value).executeAsList().map { r ->
            InfoBlock(
                runCatching { InfoBlockKind.valueOf(r.kind) }.getOrDefault(InfoBlockKind.OTHER), r.title, r.body,
                runCatching { StoreJson.decodeFromString(ListSerializer(Int.serializer()), r.pages) }.getOrDefault(emptyList()),
            )
        }
        val pronunciation = db.pronunciationQueries.selectForScript(script.value).executeAsList().map { Pronunciation(it.word, it.respelling) }
        val notes = db.annotationQueries.selectNotes(script.value).executeAsList()
            .map { tech.dukedigital.linewise.model.Note(tech.dukedigital.linewise.model.ItemId(it.item_id), it.text, it.updated_at) }
        val highlights = db.annotationQueries.selectHighlights(script.value).executeAsList().map {
            tech.dukedigital.linewise.model.Highlight(tech.dukedigital.linewise.model.ItemId(it.item_id), it.start.toInt(), it.end.toInt(),
                runCatching { tech.dukedigital.linewise.model.HighlightColor.valueOf(it.color) }.getOrDefault(tech.dukedigital.linewise.model.HighlightColor.YELLOW), it.quote)
        }
        val dates = db.showDateQueries.selectForScript(script.value).executeAsList().mapNotNull { r ->
            runCatching { tech.dukedigital.linewise.model.ShowDate(tech.dukedigital.linewise.model.ShowDateKind.valueOf(r.kind), r.day) }.getOrNull()
        }.sortedBy { it.kind.ordinal }
        val content = ScriptPackage.prepare(PackageContent(doc.items, doc.characters, doc.groups, sections, info, pronunciation, notes, highlights, dates), parts)
        val manifest = PackageManifest(
            app = appVersion,
            packageScriptId = row.package_script_id,
            title = row.title,
            scriptFormat = row.format,
            language = row.language,
            revision = row.revision_number.toInt(),
            cast = doc.characters.map { it.character.name },
            lines = doc.items.map { it.item }.allLines().count(),
            includes = parts,
            from = from?.trim()?.takeIf { it.isNotEmpty() },
            madeAt = clock.now().toEpochMilliseconds(),
        )
        ExportedPackage(ScriptPackage.fileName(row.title), ScriptPackage.write(manifest, content), manifest)
    }

    /** Scripts in the library (archived too) that came from, or were shared as, the same package. */
    suspend fun matches(manifest: PackageManifest): List<PackageMatch> = withContext(io) {
        db.scriptQueries.selectByPackageId(manifest.packageScriptId).executeAsList()
            .map { PackageMatch(ScriptId(it.id), it.title, it.revision_number.toInt()) }
    }

    /**
     * Adds a received package as a new script. Items, characters, groups and sections
     * keep their IDs, so a later update of the same package matches them; nobody is marked as the user's part.
     */
    suspend fun addAsNew(
        manifest: PackageManifest,
        content: PackageContent,
        /** The parts the receiver said they play, chosen in the preview. */
        mine: Set<tech.dukedigital.linewise.model.CharacterId> = emptySet(),
    ): ScriptId = withContext(io) {
        val id = ScriptId(ids.next())
        val now = clock.now().toEpochMilliseconds()
        db.transaction {
            db.scriptQueries.insert(id.value, manifest.title, manifest.scriptFormat, manifest.language, null,
                manifest.revision.toLong(), manifest.packageScriptId, now, now)
            val q = db.scriptContentQueries
            // A natural voice this version does not know (a newer sender's) falls back to automatic.
            fun known(v: String?) = v?.takeIf { tech.dukedigital.linewise.voices.NaturalVoices.byId(it) != null }
            content.characters.forEach { pc ->
                val c = pc.character
                q.upsertCharacter(id, pc.position, c.copy(voiceId = known(c.voiceId), isMine = c.id in mine))
            }
            content.groups.forEach { pg ->
                val g = pg.group.let { g -> if (known(g.voiceId) == g.voiceId) g else g.copy(voiceId = null, voiceMode = tech.dukedigital.linewise.model.GroupVoiceMode.SINGLE) }
                q.upsertGroup(g.id.value, id.value, pg.position, StoreJson.encodeToString(tech.dukedigital.linewise.model.Group.serializer(), g))
            }
            content.items.forEach { p ->
                q.insertItem(p.item.id.value, id.value, p.position, p.item.typeName(), StoreJson.encodeToString(Item.serializer(), p.item))
            }
            content.info.forEachIndexed { i, b ->
                q.insertInfoBlock(id.value, i.toLong(), b.kind.name, b.title, b.text, StoreJson.encodeToString(ListSerializer(Int.serializer()), b.sourcePages))
            }
            content.sections.forEachIndexed { i, s ->
                db.sectionQueries.insertSection(s.id.value, id.value, i.toLong(), s.name, s.start.value, s.end.value, s.startPosition, s.endPosition)
            }
            content.pronunciation.forEach { p -> db.pronunciationQueries.upsert(id.value, p.word, p.respelling) }
            content.notes.forEach { n -> db.annotationQueries.upsertNote(id.value, n.item.value, n.text, n.updatedMillis) }
            content.highlights.forEach { h ->
                db.annotationQueries.insertHighlight(id.value, h.item.value, h.start.toLong(), h.end.toLong(), h.color.name, h.quote)
            }
            content.dates.forEach { d -> db.showDateQueries.upsert(id.value, d.kind.name, d.day) }
            // The sender's revision number, so both phones talk about the same revision.
            Revisions.record(db, id, ScriptSession.readDocument(id, db), RevisionSource.PACKAGE, manifest.from.orEmpty(), now, number = manifest.revision)
        }
        id
    }
}
