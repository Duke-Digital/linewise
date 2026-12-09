package tech.dukedigital.linewise.ui.reader

import tech.dukedigital.linewise.model.allLines
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.Edit
import tech.dukedigital.linewise.edit.EditKind
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.edit.SessionState
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.model.SpeakerRef

/** Something the screen should tell the user, with Undo where it applies. */
sealed interface ReaderMessage {
    /** A section was deleted; Undo puts it back where it was. */
    data class SectionDeleted(val section: tech.dukedigital.linewise.model.Section, val position: Long?) : ReaderMessage
    data class SectionSaved(val name: String) : ReaderMessage
    /** A note was deleted; Undo puts it back. */
    data class NoteDeleted(val note: tech.dukedigital.linewise.model.Note) : ReaderMessage
    /** An item's highlights were changed; Undo puts back [before]. */
    data class HighlightsChanged(val item: ItemId, val before: List<tech.dukedigital.linewise.model.Highlight>, val cleared: Boolean) : ReaderMessage
    data class Applied(val edit: Edit) : ReaderMessage
    data class Undone(val edit: Edit) : ReaderMessage
    data class Redone(val edit: Edit) : ReaderMessage
}

/**
 * The reader's state and actions for one script. Edits are built by [Editor] from the current document and
 * the selection, then applied by the [ScriptSession], which saves them with their undo entries.
 */
class ReaderController(
    private val scope: CoroutineScope,
    private val db: LinewiseDatabase,
    private val io: CoroutineDispatcher,
    val script: ScriptId,
    private val editor: Editor = Editor(IdGenerator.Random),
) {
    private var session: ScriptSession? = null
    private var opening = false
    private val ready = kotlinx.coroutines.CompletableDeferred<ScriptSession>()
    private val _state = MutableStateFlow<SessionState?>(null)
    val state: StateFlow<SessionState?> = _state.asStateFlow()

    private val _selection = MutableStateFlow<List<ItemId>>(emptyList())
    /** Selected items in the order they were picked; empty when nothing is selected. */
    val selection: StateFlow<List<ItemId>> = _selection.asStateFlow()

    /** True once a long-press has started multi-select: taps then add and remove items. */
    private val _multiSelect = MutableStateFlow(false)
    val multiSelect: StateFlow<Boolean> = _multiSelect.asStateFlow()

    private val sectionStore = tech.dukedigital.linewise.data.SectionRepository(db, io)
    private val _sections = MutableStateFlow<List<tech.dukedigital.linewise.model.Section>>(emptyList())
    /** The script's sections, in the order they were made. */
    val sections: StateFlow<List<tech.dukedigital.linewise.model.Section>> = _sections.asStateFlow()

    private val annotationStore = tech.dukedigital.linewise.data.AnnotationRepository(db, io)
    private val _notes = MutableStateFlow<Map<ItemId, tech.dukedigital.linewise.model.Note>>(emptyMap())
    /** The user's notes, by item. */
    val notes: StateFlow<Map<ItemId, tech.dukedigital.linewise.model.Note>> = _notes.asStateFlow()
    private val _highlights = MutableStateFlow<Map<ItemId, List<tech.dukedigital.linewise.model.Highlight>>>(emptyMap())
    /** The user's text highlights, by item. */
    val highlights: StateFlow<Map<ItemId, List<tech.dukedigital.linewise.model.Highlight>>> = _highlights.asStateFlow()

    private val _messages = Channel<ReaderMessage>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    fun open() {
        if (opening) return
        opening = true
        scope.launch { sectionStore.sections(script).collect { _sections.value = it } }
        scope.launch { annotationStore.notes(script).collect { _notes.value = it } }
        scope.launch { annotationStore.highlights(script).collect { _highlights.value = it } }
        scope.launch {
            val s = ScriptSession.open(script, db, io)
            session = s
            ready.complete(s)
            s.state.collect { _state.value = it }
        }
    }

    /**
     * Merges a fresh import of this script's file into it, keeping the user's work, as one undoable step.
     * Returns what happened and how many review entries are open afterwards.
     */
    suspend fun reimport(result: tech.dukedigital.linewise.importer.ImportResult): Pair<tech.dukedigital.linewise.importer.ReimportStats, Int> {
        open()
        val s = ready.await()
        val before = s.state.value.doc
        val plan = tech.dukedigital.linewise.importer.Reimport.plan(before, result)
        s.applyReimport(plan, result.infoBlocks)
        if (!plan.edit.isEmpty) revisions.record(script, s.state.value.doc, tech.dukedigital.linewise.data.RevisionSource.REIMPORT, before = before)
        return plan.stats to tech.dukedigital.linewise.edit.ReviewQueue.open(s.state.value).size
    }

    // --- Revision history ---

    val revisions = tech.dukedigital.linewise.data.RevisionRepository(db, io)

    /**
     * Puts the script back as it was at revision [number]: one undoable edit over the items, cast and groups, recorded
     * as a new revision. Notes, highlights, progress and sections are keyed by ID, so they return with their lines.
     */
    fun rollback(number: Int) {
        val s = session ?: return
        val before = doc() ?: return
        scope.launch {
            val target = revisions.snapshot(script, number) ?: return@launch
            val edit = tech.dukedigital.linewise.edit.Edit(
                tech.dukedigital.linewise.edit.EditKind.ROLLBACK, before.items, target.items,
                before.characters, target.characters, count = 1, groupsBefore = before.groups, groupsAfter = target.groups,
            )
            if (edit.isEmpty) return@launch
            s.apply(edit)
            revisions.record(script, s.state.value.doc, tech.dukedigital.linewise.data.RevisionSource.ROLLBACK, number.toString(), before = before)
            clearSelection()
            _messages.send(ReaderMessage.Applied(edit))
        }
    }

    /** The script as it stands, once loaded. */
    suspend fun currentDoc(): ScriptDocument {
        open()
        return ready.await().state.value.doc
    }

    /**
     * Applies the [accepted] changes of a new version as one undoable edit and records it as a
     * revision. [acceptedCast] are the renames and group changes taken. With [addTheirNotes], the sender's notes come in:
     * on a line where the user has a note, theirs is added below it after [theirLabel] (asked 2026-12-03: a colleague's
     * note must not be lost), unless the user's already contains it; their highlights go only on lines with none. A section whose first or last line was cut is fitted to the lines
     * left of it (its ends would otherwise fall back to positions the merge renumbered).
     */
    suspend fun acceptVersion(
        v: tech.dukedigital.linewise.ui.changes.PendingVersion, accepted: Set<ItemId>, addTheirNotes: Boolean,
        acceptedCast: Set<String> = emptySet(),
        theirLabel: String = "",
    ): tech.dukedigital.linewise.ui.changes.VersionResult {
        open()
        val s = ready.await()
        val before = s.state.value.doc
        val annotations = tech.dukedigital.linewise.data.AnnotationRepository(db, io)
        fun ids(d: ScriptDocument) = d.items.flatMap { p -> listOf(p.item.id) + ((p.item as? tech.dukedigital.linewise.model.Item.ParallelBlock)?.lanes?.flatMap { l -> l.lines.map { it.id } } ?: emptyList()) }.toSet()
        val orphansBefore = annotations.load(script).notes.keys.count { it !in ids(before) }
        val edit = tech.dukedigital.linewise.edit.VersionDiff.merge(before, v.proposed, accepted, acceptedCast = acceptedCast)
        val plan = v.reimport
        if (plan != null) s.applyReimport(plan.copy(edit = edit), v.info) else s.apply(edit)
        val after = s.state.value.doc
        val number = revisions.record(script, after, tech.dukedigital.linewise.data.RevisionSource.UPDATE, v.detail, before = before, number = v.revision)
        if (addTheirNotes) {
            val mine = annotations.load(script)
            val here = ids(after)
            v.theirNotes.filter { it.item in here && it.text.isNotBlank() }.forEach { n ->
                val own = mine.notes[n.item]?.text
                when {
                    own == null -> annotations.setNote(script, n.item, n.text)
                    // Received before, or the same words: nothing to add.
                    own.contains(n.text.trim()) -> {}
                    else -> annotations.setNote(script, n.item, own.trimEnd() + "\n\n" + listOf(theirLabel, n.text.trim()).filter { it.isNotBlank() }.joinToString(" "))
                }
            }
            v.theirHighlights.groupBy { it.item }.filter { (item, _) -> item in here && mine.highlights[item].isNullOrEmpty() }
                .forEach { (item, hs) -> annotations.setHighlights(script, item, hs) }
        }
        val orphansAfter = annotations.load(script).notes.keys.count { it !in ids(after) }
        val (fitted, empty) = fitSections(before, after)
        _messages.send(ReaderMessage.Applied(edit))
        return tech.dukedigital.linewise.ui.changes.VersionResult(number, (orphansAfter - orphansBefore).coerceAtLeast(0), fitted, empty)
    }

    /**
     * Sections whose first or last item is not in [after]: moved to the first and last of their items in [before] that
     * are left. Returns the names of those fitted, and of those with nothing left (kept for the user to delete).
     */
    private suspend fun fitSections(before: ScriptDocument, after: ScriptDocument): Pair<List<String>, List<String>> {
        val repo = tech.dukedigital.linewise.data.SectionRepository(db, io)
        val left = after.items.map { it.item.id }.toSet()
        val fitted = ArrayList<String>(); val empty = ArrayList<String>()
        for (sec in repo.sections(script).first()) {
            if (sec.start in left && sec.end in left) continue
            val range = tech.dukedigital.linewise.model.Sections.range(before, sec) ?: continue
            val kept = range.map { before.items[it].item.id }.filter { it in left }
            val moved = if (kept.isEmpty()) null else tech.dukedigital.linewise.model.Sections.between(after, sec.id, sec.name, kept.first(), kept.last())
            if (moved == null) { empty += sec.name; continue }
            repo.setBounds(script, moved)
            fitted += sec.name
        }
        return fitted to empty
    }

    // --- Selection ---

    fun tap(id: ItemId) {
        val sel = _selection.value
        _selection.value = when {
            _multiSelect.value -> if (id in sel) sel - id else sel + id
            sel == listOf(id) -> emptyList()
            else -> listOf(id)
        }
        if (_selection.value.isEmpty()) _multiSelect.value = false
    }

    fun longPress(id: ItemId) {
        val sel = _selection.value
        val doc = doc()
        // With one item selected, long-pressing another selects everything between them.
        if (sel.size == 1 && id != sel[0] && doc != null) {
            val i = doc.indexOf(sel[0]); val j = doc.indexOf(id)
            if (i >= 0 && j >= 0) {
                _selection.value = (minOf(i, j)..maxOf(i, j)).map { doc.items[it].item.id }
                _multiSelect.value = true
                return
            }
        }
        _multiSelect.value = true
        if (id !in sel) _selection.value = sel + id
    }

    // --- Notes and highlights ---

    /** Saves the note on [item]; blank text deletes it. An undoable edit, like any change to the script. */
    fun setNote(item: ItemId, text: String) {
        val s = session ?: return
        val was = _notes.value[item]
        val t = text.trim()
        if (t == was?.text.orEmpty()) return
        val now = if (t.isEmpty()) null else tech.dukedigital.linewise.model.Note(item, t, kotlin.time.Clock.System.now().toEpochMilliseconds())
        scope.launch {
            s.apply(Edit(EditKind.SET_NOTE, annotated = item, noteBefore = was, noteAfter = now))
            if (now == null && was != null) _messages.send(ReaderMessage.NoteDeleted(was))
        }
    }

    /** Marks [range] of [item]'s text in [color], or clears it when [color] is null. */
    fun mark(item: ItemId, range: IntRange, color: tech.dukedigital.linewise.model.HighlightColor?) {
        val text = tech.dukedigital.linewise.model.Annotations.textOf(doc()?.item(item)) ?: return
        val before = _highlights.value[item].orEmpty()
        val after = tech.dukedigital.linewise.model.Annotations.mark(before, item, text, range, color)
        if (after == before) return
        val s = session ?: return
        _highlights.value = _highlights.value + (item to after)
        scope.launch {
            s.apply(Edit(EditKind.SET_MARKS, annotated = item, marksBefore = before, marksAfter = after))
            if (color == null) _messages.send(ReaderMessage.HighlightsChanged(item, before, cleared = true))
        }
    }

    // --- Sections ---

    /** The first and last selected items in script order, for "New section" from a selection. */
    fun selectionBounds(): Pair<ItemId, ItemId>? {
        val doc = doc() ?: return null
        val sorted = _selection.value.filter { doc.indexOf(it) >= 0 }.sortedBy { doc.indexOf(it) }
        return if (sorted.isEmpty()) null else sorted.first() to sorted.last()
    }

    /** A name to offer for a section starting at [item]. */
    fun suggestSectionName(item: ItemId): String {
        val doc = doc() ?: return ""
        val base = tech.dukedigital.linewise.model.Sections.suggestName(doc, doc.indexOf(item).coerceAtLeast(0)) ?: "Section"
        val taken = _sections.value.map { it.name }.toSet()
        return if (base !in taken) base else (2..99).map { "$base ($it)" }.first { it !in taken }
    }

    fun createSection(name: String, from: ItemId, to: ItemId) {
        val doc = doc() ?: return
        val s = tech.dukedigital.linewise.model.Sections.between(doc, tech.dukedigital.linewise.model.SectionId(IdGenerator.Random.next()), name.trim().ifEmpty { suggestSectionName(from) }, from, to) ?: return
        scope.launch {
            sectionStore.save(script, s)
            clearSelection()
            _messages.send(ReaderMessage.SectionSaved(s.name))
        }
    }

    /** The items a heading covers, for "Make a section" from an act, scene or song. */
    fun headingBounds(heading: ItemId): Pair<ItemId, ItemId>? {
        val doc = doc() ?: return null
        val r = tech.dukedigital.linewise.model.Sections.headingRange(doc, heading) ?: return null
        return doc.items[r.first].item.id to doc.items[r.last].item.id
    }

    fun renameSection(s: tech.dukedigital.linewise.model.Section, name: String) {
        if (name.isBlank() || name == s.name) return
        scope.launch { sectionStore.rename(script, s.id, name.trim()) }
    }

    /** Moves one end of a section to [item]; if it passes the other end, the two swap. */
    fun moveSectionEnd(s: tech.dukedigital.linewise.model.Section, item: ItemId, start: Boolean) {
        val doc = doc() ?: return
        val moved = tech.dukedigital.linewise.model.Sections.withEnd(doc, s, item, start) ?: return
        scope.launch { sectionStore.setBounds(script, moved) }
    }

    fun deleteSection(s: tech.dukedigital.linewise.model.Section) {
        scope.launch {
            val pos = sectionStore.delete(script, s.id)
            _messages.send(ReaderMessage.SectionDeleted(s, pos))
        }
    }

    fun restoreSection(s: tech.dukedigital.linewise.model.Section, position: Long?) {
        scope.launch { sectionStore.save(script, s, position) }
    }

    fun select(ids: List<ItemId>) {
        _selection.value = ids
        _multiSelect.value = ids.size > 1
    }

    /** "Select all lines by this speaker". */
    fun selectAllBy(speaker: CharacterId) {
        val doc = _state.value?.doc ?: return
        select(doc.items.map { it.item }.filterIsInstance<tech.dukedigital.linewise.model.Item.Line>()
            .filter { speaker in it.speaker.members }.map { it.id })
    }

    fun clearSelection() {
        _selection.value = emptyList()
        _multiSelect.value = false
    }

    // --- Edits ---

    private fun doc(): ScriptDocument? = _state.value?.doc

    /** Builds an edit from the current document and applies it. Clears the selection unless [keepSelection]. */
    fun perform(keepSelection: Boolean = false, build: Editor.(ScriptDocument) -> Edit?) {
        val s = session ?: return
        val d = doc() ?: return
        val edit = editor.build(d) ?: return
        scope.launch {
            s.apply(edit)
            if (!keepSelection) clearSelection()
            _messages.send(ReaderMessage.Applied(edit))
        }
    }

    fun changeSpeaker(speaker: SpeakerRef) = perform { changeSpeaker(it, _selection.value, speaker) }
    fun merge() = perform { merge(it, _selection.value) }
    fun toDirection() = perform { toDirection(it, _selection.value) }
    fun toLine(speaker: SpeakerRef) = perform { toLine(it, _selection.value, speaker) }
    fun delete() = perform { delete(it, _selection.value) }
    fun move(direction: Int) = perform(keepSelection = true) { move(it, _selection.value, direction) }
    fun editText(id: ItemId, text: String) = perform(keepSelection = true) { editText(it, id, text) }
    fun split(id: ItemId, offset: Int) = perform { split(it, id, offset) }
    fun insertAfter(id: ItemId?, text: String, speaker: SpeakerRef?, heading: tech.dukedigital.linewise.model.HeadingLevel? = null) =
        perform { insert(it, id, text, speaker, heading) }
    fun toHeading(level: tech.dukedigital.linewise.model.HeadingLevel) = perform(keepSelection = true) { toHeading(it, _selection.value, level) }
    fun setSkipped(skipped: Boolean) = perform(keepSelection = true) { setSkipped(it, _selection.value, skipped) }
    fun setSplit(split: Boolean) = perform(keepSelection = true) { setSplit(it, _selection.value, split) }
    /** The selected lines side by side, one column per speaker. */
    fun toLanes() = perform { toLanes(it, _selection.value) }
    /** The selected side-by-side block back to ordinary lines. */
    fun separateLanes(id: ItemId) = perform { separateLanes(it, id) }

    /** Selects every sung line, for example to skip all lyrics in one go. */
    fun selectAllSung() {
        val doc = _state.value?.doc ?: return
        // Lines inside side-by-side blocks too: they can be skipped like any other.
        select(doc.items.map { it.item }.allLines()
            .filter { it.sung == tech.dukedigital.linewise.model.SungState.SUNG }.map { it.id }.toList())
    }

    fun setSung(sung: tech.dukedigital.linewise.model.SungState) = perform(keepSelection = true) { setSung(it, _selection.value, sung) }
    fun setMine(id: CharacterId, mine: Boolean) = perform(keepSelection = true) { setMine(it, id, mine) }
    fun mergeCharacters(from: CharacterId, into: CharacterId) = perform(keepSelection = true) { mergeCharacters(it, from, into) }
    /** "Change to…": the character becomes a group of [members]. */
    fun characterToGroup(from: CharacterId, members: Set<CharacterId>) = perform(keepSelection = true) { characterToGroup(it, from, members) }
    fun setGroupMembers(id: tech.dukedigital.linewise.model.GroupId, members: Set<CharacterId>) = perform(keepSelection = true) { setGroupMembers(it, id, members) }
    fun groupToCharacter(id: tech.dukedigital.linewise.model.GroupId) = perform(keepSelection = true) { groupToCharacter(it, id) }
    fun setSceneMembers(id: tech.dukedigital.linewise.model.GroupId, scene: tech.dukedigital.linewise.model.ItemId, members: Set<CharacterId>?) =
        perform(keepSelection = true) { setSceneMembers(it, id, scene, members) }
    fun createGroup(name: String, members: Set<CharacterId>) = perform(keepSelection = true) { createGroup(it, name, members) }
    fun setGroupVoice(id: tech.dukedigital.linewise.model.GroupId, voiceId: String?, mode: tech.dukedigital.linewise.model.GroupVoiceMode) =
        perform(keepSelection = true) { setGroupVoice(it, id, voiceId, mode) }
    fun confirmCharacter(id: CharacterId) = perform(keepSelection = true) { confirmCharacter(it, id) }
    fun renameCharacter(id: CharacterId, name: String) = perform(keepSelection = true) { renameCharacter(it, id, name) }
    fun setColor(id: CharacterId, color: Long?) = perform(keepSelection = true) { setColor(it, id, color) }
    fun setHighlight(id: CharacterId, on: Boolean) = perform(keepSelection = true) { setHighlight(it, id, on) }
    fun setVoice(id: CharacterId, voiceId: String?, speedOffset: Float, pitchOffset: Float) =
        perform(keepSelection = true) { setVoice(it, id, voiceId, speedOffset, pitchOffset) }
    fun setPhoneVoice(id: CharacterId, voiceId: String?) = perform(keepSelection = true) { setPhoneVoice(it, id, voiceId) }
    fun setGender(id: CharacterId, gender: tech.dukedigital.linewise.voices.Gender?) = perform(keepSelection = true) { setGender(it, id, gender) }

    /** Creates a character, then gives the selected lines to it, as two undoable steps. */
    fun createCharacterAndAssign(name: String) {
        val s = session ?: return
        val d = doc() ?: return
        val (edit, id) = editor.createCharacter(d, name) ?: return
        scope.launch {
            s.apply(edit)
            val c = s.state.value.doc.character(id) ?: return@launch
            val assign = editor.changeSpeaker(s.state.value.doc, _selection.value, Editor.userSpeaker(c))
            if (assign != null) s.apply(assign)
            clearSelection()
            _messages.send(ReaderMessage.Applied(assign ?: edit))
        }
    }

    fun acceptAsIs(items: List<ItemId>, characters: List<CharacterId>) = perform(keepSelection = true) { acceptAsIs(it, items, characters) }

    fun dismissReview(position: Long) {
        val s = session ?: return
        scope.launch { s.dismissReview(position) }
    }

    /** Accepts every open line and character entry as it is, and dismisses the page notices. */
    fun acceptAll() {
        val st = _state.value ?: return
        val open = tech.dukedigital.linewise.edit.ReviewQueue.open(st)
        val items = open.mapNotNull { r ->
            when (val e = r.entry) {
                is tech.dukedigital.linewise.importer.ReviewEntry.LowConfidenceCue -> e.item
                is tech.dukedigital.linewise.importer.ReviewEntry.UnsureWhoSpeaks -> e.item
                else -> null
            }
        }
        val chars = open.mapNotNull { (it.entry as? tech.dukedigital.linewise.importer.ReviewEntry.ProvisionalCharacter)?.character }
        acceptAsIs(items, chars)
        // Notices, and lines kept from before a re-import: accepting them is Keep, which dismisses them.
        open.filter {
            it.entry is tech.dukedigital.linewise.importer.ReviewEntry.KeptFromBefore ||
                it.entry is tech.dukedigital.linewise.importer.ReviewEntry.PageOrderIssue ||
                it.entry is tech.dukedigital.linewise.importer.ReviewEntry.PagesWithoutText ||
                it.entry is tech.dukedigital.linewise.importer.ReviewEntry.MusicPagesSkipped
        }.forEach { dismissReview(it.position) }
    }

    fun undo() {
        val s = session ?: return
        scope.launch { s.undo()?.let { _messages.send(ReaderMessage.Undone(it)) } }
    }

    fun redo() {
        val s = session ?: return
        scope.launch { s.redo()?.let { _messages.send(ReaderMessage.Redone(it)) } }
    }

    companion object {
        fun speakerFor(chars: List<Character>) = Editor.userSpeakers(chars)
    }
}
