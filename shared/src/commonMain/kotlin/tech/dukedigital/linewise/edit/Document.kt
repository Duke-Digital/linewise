package tech.dukedigital.linewise.edit

import kotlinx.serialization.Serializable
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId

/** An item and its place in script order. Positions are fractional, so inserting never renumbers others. */
@Serializable
data class Placed(val position: Double, val item: Item)

/** A character and its place in the cast list. */
@Serializable
data class PlacedCharacter(val position: Long, val character: Character)

/** A group and its place in the list of groups. */
@Serializable
data class PlacedGroup(val position: Long, val group: tech.dukedigital.linewise.model.Group)

/** A script's content as the editor sees it: items in order and the cast. */
data class ScriptDocument(
    val items: List<Placed>,
    val characters: List<PlacedCharacter>,
    val groups: List<PlacedGroup> = emptyList(),
) {
    private val index: Map<ItemId, Int> by lazy { items.withIndex().associate { it.value.item.id to it.index } }

    fun indexOf(id: ItemId): Int = index[id] ?: -1
    fun placed(id: ItemId): Placed? = index[id]?.let { items[it] }

    /** Lines inside parallel blocks, by ID, with the block holding each. */
    private val nested: Map<ItemId, Pair<Item.Line, Placed>> by lazy {
        buildMap { for (p in items) (p.item as? Item.ParallelBlock)?.lanes?.forEach { lane -> lane.lines.forEach { put(it.id, it to p) } } }
    }

    /** An item by ID, including a line inside a parallel block (lane lines have their own IDs). */
    fun item(id: ItemId): Item? = placed(id)?.item ?: nested[id]?.first

    /** The parallel block holding the lane line [id], or null for a top-level item. */
    fun blockOf(id: ItemId): Placed? = nested[id]?.second

    /** The top-level item [id] is, or is inside: for scrolling to it and rehearsing from it. */
    fun topLevel(id: ItemId): Placed? = placed(id) ?: blockOf(id)

    /** For each item, the nearest scene or act heading at or before it (songs do not count). */
    private val scenes: List<ItemId?> by lazy {
        var at: ItemId? = null
        items.map { p -> (p.item as? Item.Heading)?.takeIf { it.level != tech.dukedigital.linewise.model.HeadingLevel.SONG }?.let { at = it.id }; at }
    }

    /** The scene (or act, where it has no scenes) an item comes under, for a group's members in that scene. */
    fun sceneOf(id: ItemId): ItemId? = topLevel(id)?.let { scenes.getOrNull(indexOf(it.item.id)) }
    fun character(id: CharacterId): Character? = characters.firstOrNull { it.character.id == id }?.character
    fun group(id: tech.dukedigital.linewise.model.GroupId): tech.dukedigital.linewise.model.Group? = groups.firstOrNull { it.group.id == id }?.group

    /** Applies an edit. Items and characters in [Edit.before] are removed, those in [Edit.after] put in place. */
    fun apply(edit: Edit): ScriptDocument {
        val removedItems = edit.before.map { it.item.id }.toSet()
        val items = (this.items.filter { it.item.id !in removedItems } + edit.after).sortedBy { it.position }
        val removedChars = edit.charactersBefore.map { it.character.id }.toSet()
        val chars = (characters.filter { it.character.id !in removedChars } + edit.charactersAfter).sortedBy { it.position }
        val removedGroups = edit.groupsBefore.map { it.group.id }.toSet()
        val groups = (groups.filter { it.group.id !in removedGroups } + edit.groupsAfter).sortedBy { it.position }
        return ScriptDocument(items, chars, groups)
    }

    /** A position between [index] and the item after it, for inserting. */
    fun positionAfter(index: Int): Double {
        val here = items.getOrNull(index)?.position ?: (items.firstOrNull()?.position?.minus(1.0) ?: 0.0)
        val next = items.getOrNull(index + 1)?.position ?: (here + 2.0)
        return (here + next) / 2
    }
}

/** What an edit did, for the history list and the Undo snackbar. */
@Serializable
enum class EditKind {
    CHANGE_SPEAKER, EDIT_TEXT, SPLIT, MERGE, TO_DIRECTION, TO_LINE, DELETE, INSERT, MOVE,
    CREATE_CHARACTER, RENAME_CHARACTER, MERGE_CHARACTERS, SET_MINE, RESOLVE_REVIEW, SET_SUNG, SET_SKIPPED,
    SET_COLOR, SET_HIGHLIGHT, SET_VOICE, REIMPORT, CHARACTER_TO_GROUP, EDIT_GROUP, TO_LANES, SEPARATE_LANES,
    CREATE_GROUP, SET_GROUP_VOICE, SET_SPLIT, TO_HEADING, ROLLBACK, NEW_VERSION,
    /** The user's note on [Edit.annotated] (added 2026-12-03: notes and highlights are in the undo history). */
    SET_NOTE,
    /** The user's highlights on [Edit.annotated]'s words (not [SET_HIGHLIGHT], which is a character's highlighting). */
    SET_MARKS,
}

/**
 * One undoable change. It records the affected items and characters exactly as they were
 * and as they became, so undo is just the same edit reversed and can never drift from what was there.
 */
@Serializable
data class Edit(
    val kind: EditKind,
    val before: List<Placed> = emptyList(),
    val after: List<Placed> = emptyList(),
    val charactersBefore: List<PlacedCharacter> = emptyList(),
    val charactersAfter: List<PlacedCharacter> = emptyList(),
    /** How many items or characters the user acted on, for messages like "Changed speaker of 3 lines". */
    val count: Int = 1,
    val groupsBefore: List<PlacedGroup> = emptyList(),
    val groupsAfter: List<PlacedGroup> = emptyList(),
    /**
     * For [EditKind.SET_NOTE] and [EditKind.SET_MARKS]: the item whose note or highlights change. These live in their
     * own tables, keyed by item, so they outlast re-imports and rollbacks; the edit carries only what changed.
     */
    val annotated: ItemId? = null,
    val noteBefore: tech.dukedigital.linewise.model.Note? = null,
    val noteAfter: tech.dukedigital.linewise.model.Note? = null,
    val marksBefore: List<tech.dukedigital.linewise.model.Highlight>? = null,
    val marksAfter: List<tech.dukedigital.linewise.model.Highlight>? = null,
) {
    fun inverse() = Edit(
        kind, after, before, charactersAfter, charactersBefore, count, groupsAfter, groupsBefore,
        annotated = annotated, noteBefore = noteAfter, noteAfter = noteBefore, marksBefore = marksAfter, marksAfter = marksBefore,
    )

    val isEmpty: Boolean get() = before == after && charactersBefore == charactersAfter && groupsBefore == groupsAfter &&
        noteBefore?.text == noteAfter?.text && marksBefore.orEmpty() == marksAfter.orEmpty()
}
