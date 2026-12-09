package tech.dukedigital.linewise.edit

import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.ImportFlag
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Span
import tech.dukedigital.linewise.model.SpeakerRef
import tech.dukedigital.linewise.model.SungState
import tech.dukedigital.linewise.model.linesInRowOrder

/**
 * The script editor's operations, as pure functions from a document to an [Edit].
 * Nothing here touches storage; the session applies and saves the edit. Each function returns null when
 * the selection does not allow the operation.
 */
class Editor(private val ids: IdGenerator = IdGenerator.Random) {

    /** Gives every selected line the same speaker. Directions in the selection are left alone. */
    fun changeSpeaker(doc: ScriptDocument, selection: Collection<ItemId>, speaker: SpeakerRef): Edit? {
        val lines = ordered(doc, selection).filter { it.item is Item.Line }
        val after = lines.map { p ->
            val l = p.item as Item.Line
            p.copy(item = l.copy(speaker = inScene(doc, p.item.id, speaker), import = l.import.resolvedByUser()))
        }
        val lanes = inLanes(doc, selection) { it.copy(speaker = inScene(doc, it.id, speaker), import = it.import.resolvedByUser()) }
        if (lines.isEmpty() && lanes == null) return null
        return Edit(EditKind.CHANGE_SPEAKER, lines + lanes.before, after + lanes.after, count = lines.size + lanes.count).takeUnless { it.isEmpty }
    }

    fun editText(doc: ScriptDocument, id: ItemId, text: String): Edit? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (doc.blockOf(id) != null) {
            val lanes = inLanes(doc, listOf(id)) { it.copy(text = t, parentheticals = spans(t), import = it.import.edited()) } ?: return null
            return Edit(EditKind.EDIT_TEXT, lanes.before, lanes.after).takeUnless { it.isEmpty }
        }
        val p = doc.placed(id) ?: return null
        val item = when (val i = p.item) {
            is Item.Line -> i.copy(text = t, parentheticals = spans(t), import = i.import.edited())
            is Item.Direction -> i.copy(text = t, import = i.import.edited())
            is Item.Heading -> i.copy(title = t, import = i.import.edited())
            is Item.Unclassified -> i.copy(text = t, import = i.import.edited())
            is Item.ParallelBlock -> return null
        }
        return Edit(EditKind.EDIT_TEXT, listOf(p), listOf(p.copy(item = item))).takeUnless { it.isEmpty }
    }

    /**
     * Splits a line at a character offset. The first half keeps the ID (so notes and highlights stay with it);
     * the second half gets a new ID and, optionally, a different speaker.
     */
    fun split(doc: ScriptDocument, id: ItemId, offset: Int, secondSpeaker: SpeakerRef? = null): Edit? {
        val i = doc.indexOf(id)
        if (i < 0) return null
        val p = doc.items[i]
        val text = when (val it = p.item) {
            is Item.Line -> it.text
            is Item.Direction -> it.text
            is Item.Unclassified -> it.text
            else -> return null
        }
        val a = text.substring(0, offset.coerceIn(0, text.length)).trim()
        val b = text.substring(offset.coerceIn(0, text.length)).trim()
        if (a.isEmpty() || b.isEmpty()) return null
        val second = ItemId(ids.next())
        val pos = doc.positionAfter(i)
        val (first, rest) = when (val it = p.item) {
            is Item.Line -> it.copy(text = a, parentheticals = spans(a), import = it.import.edited()) to
                Item.Line(second, secondSpeaker ?: it.speaker, b, it.sung, spans(b), null, it.import.edited())
            is Item.Direction -> it.copy(text = a, import = it.import.edited()) to Item.Direction(second, b, it.mentions, null, it.import.edited())
            is Item.Unclassified -> it.copy(text = a) to Item.Unclassified(second, b, it.import)
            else -> return null
        }
        return Edit(EditKind.SPLIT, listOf(p), listOf(p.copy(item = first), Placed(pos, rest)))
    }

    /**
     * Merges the selected items into the first one. The first ID survives; the text is joined in script order.
     * Lines keep the first line's speaker unless [speaker] is given.
     */
    fun merge(doc: ScriptDocument, selection: Collection<ItemId>, speaker: SpeakerRef? = null): Edit? {
        val parts = ordered(doc, selection).filter { it.item !is Item.Heading && it.item !is Item.ParallelBlock }
        if (parts.size < 2) return null
        val text = parts.joinToString(" ") { textOf(it.item) }
        val head = parts.first()
        val merged = when (val f = head.item) {
            is Item.Line -> f.copy(speaker = speaker ?: f.speaker, text = text, parentheticals = spans(text), import = f.import.edited())
            is Item.Direction -> f.copy(text = text, import = f.import.edited())
            is Item.Unclassified -> {
                val firstLine = parts.firstOrNull { it.item is Item.Line }?.item as Item.Line?
                if (firstLine != null) Item.Line(f.id, speaker ?: firstLine.speaker, text, firstLine.sung, spans(text), null, f.import.edited())
                else f.copy(text = text)
            }
            else -> return null
        }
        return Edit(EditKind.MERGE, parts, listOf(head.copy(item = merged)), count = parts.size)
    }

    /** Turns lines (or unplaced text) into directions, keeping their IDs. */
    fun toDirection(doc: ScriptDocument, selection: Collection<ItemId>): Edit? {
        val parts = ordered(doc, selection).filter { it.item is Item.Line || it.item is Item.Unclassified || it.item is Item.Heading }
        if (parts.isEmpty()) return null
        val after = parts.map { p ->
            val i = p.item
            p.copy(item = Item.Direction(i.id, textOf(i), emptySet(), (i as? Item.Line)?.original, i.import.edited()))
        }
        return Edit(EditKind.TO_DIRECTION, parts, after, count = parts.size)
    }

    /**
     * Turns lines, directions or unplaced text into act, scene or song headings, keeping their IDs; selected headings
     * change level. For a heading the import missed or misread (2026-12-02).
     */
    fun toHeading(doc: ScriptDocument, selection: Collection<ItemId>, level: tech.dukedigital.linewise.model.HeadingLevel): Edit? {
        val parts = ordered(doc, selection).filter { it.item !is Item.ParallelBlock }
            .filter { (it.item as? Item.Heading)?.level != level }
        if (parts.isEmpty()) return null
        val after = parts.map { p -> p.copy(item = Item.Heading(p.item.id, level, textOf(p.item).trim(), p.item.import.edited())) }
        return Edit(EditKind.TO_HEADING, parts, after, count = parts.size)
    }

    /** Turns directions (or unplaced text) into lines for [speaker], keeping their IDs. */
    fun toLine(doc: ScriptDocument, selection: Collection<ItemId>, speaker: SpeakerRef): Edit? {
        val parts = ordered(doc, selection).filter { it.item is Item.Direction || it.item is Item.Unclassified }
        if (parts.isEmpty()) return null
        val after = parts.map { p ->
            val t = textOf(p.item)
            p.copy(item = Item.Line(p.item.id, inScene(doc, p.item.id, speaker), t, parentheticals = spans(t), original = (p.item as? Item.Direction)?.original, import = p.item.import.resolvedByUser()))
        }
        return Edit(EditKind.TO_LINE, parts, after, count = parts.size)
    }

    fun delete(doc: ScriptDocument, selection: Collection<ItemId>): Edit? {
        val parts = ordered(doc, selection)
        // Lines inside a block the selection does not delete whole.
        val lanes = inLanes(doc, selection.filter { id -> doc.blockOf(id)?.item?.id !in selection }) { null }
        if (parts.isEmpty() && lanes == null) return null
        return Edit(EditKind.DELETE, parts + lanes.before, lanes.after, count = parts.size + lanes.count)
    }

    /** Inserts a new line (or a direction, when [speaker] is null, or a heading at [heading]) after [after], or at the start. */
    fun insert(doc: ScriptDocument, after: ItemId?, text: String, speaker: SpeakerRef?, heading: tech.dukedigital.linewise.model.HeadingLevel? = null): Edit? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val i = after?.let { doc.indexOf(it) } ?: -1
        val pos = doc.positionAfter(i)
        val id = ItemId(ids.next())
        val inserted = after?.let { doc.sceneOf(it) }
        val item = when {
            heading != null -> Item.Heading(id, heading, t)
            speaker != null -> Item.Line(id, inScene(doc, inserted, speaker), t, parentheticals = spans(t))
            else -> Item.Direction(id, t)
        }
        return Edit(EditKind.INSERT, emptyList(), listOf(Placed(pos, item)))
    }

    /** Moves the selected items one place up (-1) or down (+1), past the neighbouring item. */
    fun move(doc: ScriptDocument, selection: Collection<ItemId>, direction: Int): Edit? {
        val parts = ordered(doc, selection)
        if (parts.isEmpty()) return null
        val first = doc.indexOf(parts.first().item.id)
        val last = doc.indexOf(parts.last().item.id)
        // The block jumps over one neighbour; positions are re-spread in the gap it lands in.
        val (lo, hi) = if (direction < 0) {
            if (first == 0) return null
            val before = doc.items.getOrNull(first - 2)?.position ?: (doc.items[first - 1].position - 1.0)
            before to doc.items[first - 1].position
        } else {
            if (last == doc.items.lastIndex) return null
            val after = doc.items.getOrNull(last + 2)?.position ?: (doc.items[last + 1].position + 1.0)
            doc.items[last + 1].position to after
        }
        val step = (hi - lo) / (parts.size + 1)
        val after = parts.mapIndexed { k, p -> p.copy(position = lo + step * (k + 1)) }
        return Edit(EditKind.MOVE, parts, after, count = parts.size)
    }

    /** Marks lines as sung or spoken (sung versus spoken is stored per line). */
    fun setSung(doc: ScriptDocument, selection: Collection<ItemId>, sung: SungState): Edit? {
        val lines = ordered(doc, selection).filter { (it.item as? Item.Line)?.sung?.let { s -> s != sung } == true }
        val after = lines.map { p -> val l = p.item as Item.Line; p.copy(item = l.copy(sung = sung, import = l.import.edited())) }
        val lanes = inLanes(doc, selection) { if (it.sung == sung) it else it.copy(sung = sung, import = it.import.edited()) }
        if (lines.isEmpty() && lanes == null) return null
        return Edit(EditKind.SET_SUNG, lines + lanes.before, after + lanes.after, count = lines.size + lanes.count).takeUnless { it.isEmpty }
    }

    /** Leaves lines out of rehearsals, or brings them back. */
    fun setSkipped(doc: ScriptDocument, selection: Collection<ItemId>, skipped: Boolean): Edit? {
        val lines = ordered(doc, selection).filter { (it.item as? Item.Line)?.skipped?.let { s -> s != skipped } == true }
        val after = lines.map { p -> p.copy(item = (p.item as Item.Line).copy(skipped = skipped)) }
        val lanes = inLanes(doc, selection) { it.copy(skipped = skipped) }
        if (lines.isEmpty() && lanes == null) return null
        return Edit(EditKind.SET_SKIPPED, lines + lanes.before, after + lanes.after, count = lines.size + lanes.count).takeUnless { it.isEmpty }
    }

    /** Whether the selected shared lines are said as different sentences over each other ([Item.Line.split]). */
    fun setSplit(doc: ScriptDocument, selection: Collection<ItemId>, split: Boolean): Edit? {
        val lines = ordered(doc, selection).filter { (it.item as? Item.Line)?.split?.let { s -> s != split } == true }
        val after = lines.map { p -> p.copy(item = (p.item as Item.Line).copy(split = split)) }
        val lanes = inLanes(doc, selection) { it.copy(split = split) }
        if (lines.isEmpty() && lanes == null) return null
        return Edit(EditKind.SET_SPLIT, lines + lanes.before, after + lanes.after, count = lines.size + lanes.count).takeUnless { it.isEmpty }
    }

    // --- Characters ---

    fun createCharacter(doc: ScriptDocument, name: String): Pair<Edit, CharacterId>? {
        val n = name.trim()
        if (n.isEmpty()) return null
        val id = CharacterId(ids.next())
        val pos = (doc.characters.maxOfOrNull { it.position } ?: -1) + 1
        return Edit(EditKind.CREATE_CHARACTER, charactersAfter = listOf(PlacedCharacter(pos, Character(id, n)))) to id
    }

    /** Renames a character. The old name becomes an alias, so a re-import still recognises it. */
    fun renameCharacter(doc: ScriptDocument, id: CharacterId, name: String): Edit? {
        val p = doc.characters.firstOrNull { it.character.id == id } ?: return null
        val n = name.trim()
        if (n.isEmpty() || n == p.character.name) return null
        val c = p.character
        val renamed = c.copy(name = n, aliases = (c.aliases + c.name) - n)
        return Edit(EditKind.RENAME_CHARACTER, charactersBefore = listOf(p), charactersAfter = listOf(p.copy(character = renamed)))
    }

    /**
     * Merges [from] into [into] (for example an OCR variant into the real name): every line [from] speaks is
     * re-resolved to [into], [from]'s names become aliases, and [from] is removed.
     */
    fun mergeCharacters(doc: ScriptDocument, from: CharacterId, into: CharacterId): Edit? {
        if (from == into) return null
        val pf = doc.characters.firstOrNull { it.character.id == from } ?: return null
        val pi = doc.characters.firstOrNull { it.character.id == into } ?: return null
        val changed = doc.items.mapNotNull { p ->
            val replaced = replaceCharacter(p.item, from, into) ?: return@mapNotNull null
            p to p.copy(item = replaced)
        }
        val target = pi.character
        val merged = target.copy(
            aliases = target.aliases + pf.character.aliases + pf.character.name,
            description = target.description ?: pf.character.description,
            isMine = target.isMine || pf.character.isMine,
            highlight = target.highlight ?: pf.character.highlight,
            color = target.color ?: pf.character.color,
            voiceId = target.voiceId ?: pf.character.voiceId,
            phoneVoiceId = target.phoneVoiceId ?: pf.character.phoneVoiceId,
            gender = target.gender ?: pf.character.gender,
            status = CharacterStatus.CONFIRMED,
        )
        return Edit(
            EditKind.MERGE_CHARACTERS,
            before = changed.map { it.first }, after = changed.map { it.second },
            charactersBefore = listOf(pf, pi), charactersAfter = listOf(pi.copy(character = merged)),
            count = changed.size,
        )
    }

    /**
     * "Change to…": the character becomes a named group of [members], for a cue such as THREE
     * BIRDS that really means several characters. Every line it spoke is spoken by the members, keeping the
     * printed cue; directions that name it name the members. The group keeps the name and aliases, so a
     * re-import finds it.
     */
    fun characterToGroup(doc: ScriptDocument, from: CharacterId, members: Set<CharacterId>): Edit? {
        val pf = doc.characters.firstOrNull { it.character.id == from } ?: return null
        val set = members - from
        if (set.isEmpty() || set.any { doc.character(it) == null }) return null
        val group = tech.dukedigital.linewise.model.Group(
            tech.dukedigital.linewise.model.GroupId(ids.next()), pf.character.name, set, aliases = pf.character.aliases,
        )
        val changed = doc.items.mapNotNull { p -> toGroupItem(p.item, from, group)?.let { p to p.copy(item = it) } }
        val pos = (doc.groups.maxOfOrNull { it.position } ?: -1) + 1
        return Edit(
            EditKind.CHARACTER_TO_GROUP,
            before = changed.map { it.first }, after = changed.map { it.second },
            charactersBefore = listOf(pf), charactersAfter = emptyList(),
            count = changed.size,
            groupsAfter = listOf(tech.dukedigital.linewise.edit.PlacedGroup(pos, group)),
        )
    }

    /** Changes a group's members; every line the group speaks follows, except in scenes with members of their own. */
    fun setGroupMembers(doc: ScriptDocument, id: tech.dukedigital.linewise.model.GroupId, members: Set<CharacterId>): Edit? {
        val pg = doc.groups.firstOrNull { it.group.id == id } ?: return null
        if (members.isEmpty() || members == pg.group.members) return null
        return regroup(doc, pg, pg.group.copy(members = members))
    }

    /**
     * Who is in a group for one scene (per-scene membership): [members], or null for its usual
     * members again. The group's lines in that scene follow.
     */
    fun setSceneMembers(doc: ScriptDocument, id: tech.dukedigital.linewise.model.GroupId, scene: ItemId, members: Set<CharacterId>?): Edit? {
        val pg = doc.groups.firstOrNull { it.group.id == id } ?: return null
        val g = pg.group
        val now = if (members == null || members == g.members) g.sceneMembership - scene else g.sceneMembership + (scene to members)
        if (members != null && members.isEmpty() || now == g.sceneMembership) return null
        return regroup(doc, pg, g.copy(sceneMembership = now))
    }

    /** [pg] becomes [updated], and each of its lines takes the members for its scene. */
    private fun regroup(doc: ScriptDocument, pg: tech.dukedigital.linewise.edit.PlacedGroup, updated: tech.dukedigital.linewise.model.Group): Edit {
        val id = updated.id
        val changed = doc.items.mapNotNull { p ->
            val m = updated.membersIn(doc.sceneOf(p.item.id))
            mapSpeakers(p.item) { ref ->
                if ((ref.resolution as? SpeakerRef.Resolution.NamedGroup)?.group != id || ref.members == m) null else ref.copy(members = m)
            }?.let { p to p.copy(item = it) }
        }
        return Edit(
            EditKind.EDIT_GROUP, before = changed.map { it.first }, after = changed.map { it.second }, count = changed.size,
            groupsBefore = listOf(pg), groupsAfter = listOf(pg.copy(group = updated)),
        )
    }

    /** [speaker] for a line at [at]: a group line gets the group's members in that scene. */
    private fun inScene(doc: ScriptDocument, at: ItemId?, speaker: SpeakerRef): SpeakerRef {
        val g = (speaker.resolution as? SpeakerRef.Resolution.NamedGroup)?.let { doc.group(it.group) } ?: return speaker
        return speaker.copy(members = g.membersIn(at?.let { doc.sceneOf(it) }))
    }

    /** A new group of [members] called [name], speaking no lines yet: lines are given to it with "Change speaker". */
    fun createGroup(doc: ScriptDocument, name: String, members: Set<CharacterId>): Edit? {
        val n = name.trim().uppercase()
        if (n.isEmpty() || members.isEmpty() || members.any { doc.character(it) == null }) return null
        val group = tech.dukedigital.linewise.model.Group(tech.dukedigital.linewise.model.GroupId(ids.next()), n, members)
        val pos = (doc.groups.maxOfOrNull { it.position } ?: -1) + 1
        return Edit(EditKind.CREATE_GROUP, before = emptyList(), after = emptyList(), groupsAfter = listOf(tech.dukedigital.linewise.edit.PlacedGroup(pos, group)))
    }

    /** How a group's lines sound: its own natural voice (null: its first member's) and single voice or chorus. */
    fun setGroupVoice(doc: ScriptDocument, id: tech.dukedigital.linewise.model.GroupId, voiceId: String?, mode: tech.dukedigital.linewise.model.GroupVoiceMode): Edit? {
        val pg = doc.groups.firstOrNull { it.group.id == id } ?: return null
        if (pg.group.voiceId == voiceId && pg.group.voiceMode == mode) return null
        return Edit(EditKind.SET_GROUP_VOICE, before = emptyList(), after = emptyList(),
            groupsBefore = listOf(pg), groupsAfter = listOf(pg.copy(group = pg.group.copy(voiceId = voiceId, voiceMode = mode))))
    }

    /** Turns a group back into one character of the same name, speaking all the group's lines. */
    fun groupToCharacter(doc: ScriptDocument, id: tech.dukedigital.linewise.model.GroupId): Edit? {
        val pg = doc.groups.firstOrNull { it.group.id == id } ?: return null
        val c = Character(CharacterId(ids.next()), pg.group.name, aliases = pg.group.aliases)
        val changed = doc.items.mapNotNull { p ->
            mapSpeakers(p.item) { ref ->
                if ((ref.resolution as? SpeakerRef.Resolution.NamedGroup)?.group != id) null
                else ref.copy(resolution = SpeakerRef.Resolution.Single(c.id), members = setOf(c.id))
            }?.let { p to p.copy(item = it) }
        }
        val pos = (doc.characters.maxOfOrNull { it.position } ?: -1) + 1
        return Edit(
            EditKind.EDIT_GROUP, before = changed.map { it.first }, after = changed.map { it.second }, count = changed.size,
            charactersAfter = listOf(PlacedCharacter(pos, c)), groupsBefore = listOf(pg),
        )
    }

    /** Applies [fix] to every speaker in an item (lines, and lines in lanes); null when nothing changed. */
    private fun mapSpeakers(item: Item, fix: (SpeakerRef) -> SpeakerRef?): Item? = Companion.mapSpeakers(item, fix)



    /** Marks which characters the user plays (a user can play several). */
    fun setMine(doc: ScriptDocument, id: CharacterId, mine: Boolean): Edit? {
        val p = doc.characters.firstOrNull { it.character.id == id } ?: return null
        if (p.character.isMine == mine) return null
        return Edit(EditKind.SET_MINE, charactersBefore = listOf(p), charactersAfter = listOf(p.copy(character = p.character.copy(isMine = mine))))
    }

    /** Sets a character's colour seed (ARGB), or null to go back to the palette colour. */
    fun setColor(doc: ScriptDocument, id: CharacterId, color: Long?): Edit? =
        updateCharacter(doc, id, EditKind.SET_COLOR) { it.copy(color = color) }

    /** Turns highlighting of a character's lines on or off. The default follows "I play this character". */
    fun setHighlight(doc: ScriptDocument, id: CharacterId, on: Boolean): Edit? =
        updateCharacter(doc, id, EditKind.SET_HIGHLIGHT) { it.copy(highlight = on) }

    /** Sets a character's voice (null: automatic) and its speed and pitch offsets, each -0.5..0.5. */
    fun setVoice(doc: ScriptDocument, id: CharacterId, voiceId: String?, speedOffset: Float, pitchOffset: Float): Edit? =
        updateCharacter(doc, id, EditKind.SET_VOICE) {
            it.copy(voiceId = voiceId, speedOffset = speedOffset.coerceIn(-0.5f, 0.5f), pitchOffset = pitchOffset.coerceIn(-0.5f, 0.5f))
        }

    /** The character's phone voice (null: automatic), kept apart from their natural voice. */
    fun setPhoneVoice(doc: ScriptDocument, id: CharacterId, voiceId: String?): Edit? =
        updateCharacter(doc, id, EditKind.SET_VOICE) { it.copy(phoneVoiceId = voiceId) }

    /** The gender automatic natural voices go by (null: as the script states). */
    fun setGender(doc: ScriptDocument, id: CharacterId, gender: tech.dukedigital.linewise.voices.Gender?): Edit? =
        updateCharacter(doc, id, EditKind.SET_VOICE) { it.copy(gender = gender) }

    private fun updateCharacter(doc: ScriptDocument, id: CharacterId, kind: EditKind, change: (Character) -> Character): Edit? {
        val p = doc.characters.firstOrNull { it.character.id == id } ?: return null
        val changed = change(p.character)
        if (changed == p.character) return null
        return Edit(kind, charactersBefore = listOf(p), charactersAfter = listOf(p.copy(character = changed)))
    }

    /** Accepts a provisional character as real. */
    fun confirmCharacter(doc: ScriptDocument, id: CharacterId): Edit? {
        val p = doc.characters.firstOrNull { it.character.id == id } ?: return null
        if (p.character.status == CharacterStatus.CONFIRMED) return null
        return Edit(EditKind.RESOLVE_REVIEW, charactersBefore = listOf(p), charactersAfter = listOf(p.copy(character = p.character.copy(status = CharacterStatus.CONFIRMED))))
    }

    /**
     * Accepts the importer's guesses as they are (accepting the defaults is one tap):
     * the given lines lose their doubt flags and the given characters become confirmed.
     */
    fun acceptAsIs(doc: ScriptDocument, items: Collection<ItemId>, characters: Collection<CharacterId>): Edit? {
        val lines = ordered(doc, items).filter { it.item is Item.Line }
        val before = lines
        val after = lines.map { p -> val l = p.item as Item.Line; p.copy(item = l.copy(import = l.import.resolvedByUser())) }
        val lanes = inLanes(doc, items) { it.copy(import = it.import.resolvedByUser()) }
        val cb = doc.characters.filter { it.character.id in characters && it.character.status != CharacterStatus.CONFIRMED }
        val ca = cb.map { it.copy(character = it.character.copy(status = CharacterStatus.CONFIRMED)) }
        return Edit(EditKind.RESOLVE_REVIEW, before + lanes.before, after + lanes.after, cb, ca, count = lines.size + lanes.count + cb.size).takeUnless { it.isEmpty }
    }

    // --- Helpers ---

    // --- Side-by-side lanes (convert a selection into lanes, add or remove a lane, move lines) ---

    /**
     * Puts the selected lines side by side: one lane per speaker, in the order they first speak, each lane headed
     * by its first printed cue. Rows keep the lines' order, so row-by-row rehearsal plays them as before. To add or
     * remove a lane or move lines between lanes, separate a block, change the lines, and put them side by side again.
     */
    fun toLanes(doc: ScriptDocument, selection: Collection<ItemId>): Edit? {
        val parts = ordered(doc, selection)
        if (parts.isEmpty() || parts.any { it.item !is Item.Line }) return null
        val lines = parts.map { it.item as Item.Line }
        val bySpeaker = lines.groupBy { it.speaker.members.ifEmpty { setOf(tech.dukedigital.linewise.model.CharacterId(it.speaker.printed)) } }
        if (bySpeaker.size !in 2..Item.ParallelBlock.MAX_LANES) return null
        val row = lines.withIndex().associate { (i, l) -> l.id to i }
        val lanes = bySpeaker.values.map { ls -> tech.dukedigital.linewise.model.Lane(ls.first().speaker.printed, ls, ls.associate { it.id to row.getValue(it.id) }) }
        val block = Item.ParallelBlock(ItemId(ids.next()), lanes)
        return Edit(EditKind.TO_LANES, parts, listOf(Placed(parts.first().position, block)), count = lines.size)
    }

    /** Takes a block apart into ordinary lines, in printed-row order, where the block was. */
    fun separateLanes(doc: ScriptDocument, id: ItemId): Edit? {
        val p = doc.placed(id) ?: return null
        val block = p.item as? Item.ParallelBlock ?: return null
        val lines = block.linesInRowOrder()
        return Edit(EditKind.SEPARATE_LANES, listOf(p), spread(doc, p, lines), count = lines.size)
    }

    /** Before and after of the blocks an edit to lane lines rewrites, and how many lines it touched. */
    private class LaneChange(val before: List<Placed>, val after: List<Placed>, val count: Int)

    private val LaneChange?.before get() = this?.before.orEmpty()
    private val LaneChange?.after get() = this?.after.orEmpty()
    private val LaneChange?.count get() = this?.count ?: 0

    /**
     * Applies [fix] to the selected lines inside parallel blocks (null removes the line), rewriting each block.
     * An emptied lane goes; a block left with one lane becomes ordinary lines. Null when no lane line is selected.
     */
    private fun inLanes(doc: ScriptDocument, selection: Collection<ItemId>, fix: (Item.Line) -> Item.Line?): LaneChange? {
        val byBlock = selection.mapNotNull { id -> doc.blockOf(id)?.let { it to id } }.groupBy({ it.first.item.id }, { it.second })
        if (byBlock.isEmpty()) return null
        val before = mutableListOf<Placed>(); val after = mutableListOf<Placed>()
        var count = 0
        for ((blockId, ids) in byBlock) {
            val p = doc.placed(blockId)!!
            val block = p.item as Item.ParallelBlock
            val chosen = ids.toSet()
            var changed = false
            val lanes = block.lanes.map { lane ->
                lane.copy(lines = lane.lines.mapNotNull { l ->
                    if (l.id !in chosen) l else {
                        count++
                        fix(l).also { n -> if (n == null || (ImportFlag.EDITED in n.import.flags && ImportFlag.EDITED !in l.import.flags)) changed = true }
                    }
                })
            }.filter { it.lines.isNotEmpty() }
            before += p
            after += when {
                // An edited or deleted line makes the block the user's: a re-import keeps it rather than replacing it
                // with the fresh parse. Skipping a line is a choice that re-import carries over anyway.
                lanes.size >= 2 -> listOf(p.copy(item = block.copy(lanes = lanes, import = if (changed) block.import.edited() else block.import)))
                else -> spread(doc, p, block.copy(lanes = block.lanes).linesInRowOrder(lanes))
            }
        }
        return LaneChange(before, after, count)
    }

    /** [lines] placed where the item [at] was, between it and the next item. */
    private fun spread(doc: ScriptDocument, at: Placed, lines: List<Item.Line>): List<Placed> {
        val i = doc.indexOf(at.item.id)
        val next = doc.items.getOrNull(i + 1)?.position ?: (at.position + 1.0)
        val step = (next - at.position) / (lines.size + 1)
        return lines.mapIndexed { k, l -> Placed(if (k == 0) at.position else at.position + step * k, l) }
    }

    private fun ordered(doc: ScriptDocument, selection: Collection<ItemId>): List<Placed> =
        selection.mapNotNull { doc.placed(it) }.distinctBy { it.item.id }.sortedBy { it.position }

    private fun replaceCharacter(item: Item, from: CharacterId, into: CharacterId): Item? {
        fun fix(ref: SpeakerRef): SpeakerRef? {
            if (from !in ref.members) return null
            val members = (ref.members - from) + into
            val resolution = when (val r = ref.resolution) {
                is SpeakerRef.Resolution.Single -> SpeakerRef.Resolution.Single(into)
                is SpeakerRef.Resolution.ListOf -> SpeakerRef.Resolution.ListOf(r.characters.map { if (it == from) into else it }.distinct())
                else -> r
            }
            return ref.copy(resolution = resolution, members = members)
        }
        return when (item) {
            is Item.Line -> fix(item.speaker)?.let { item.copy(speaker = it) }
            is Item.Direction -> if (from in item.mentions) item.copy(mentions = (item.mentions - from) + into) else null
            is Item.ParallelBlock -> {
                var any = false
                val lanes = item.lanes.map { lane ->
                    lane.copy(lines = lane.lines.map { l -> fix(l.speaker)?.let { any = true; l.copy(speaker = it) } ?: l })
                }
                if (any) item.copy(lanes = lanes) else null
            }
            else -> null
        }
    }

    companion object {
        /**
         * An item with character [from] replaced by group [g]'s members: lines it speaks keep their cue but are
         * spoken by the members (a line it spoke alone resolves to the group), and directions naming it name them.
         * Null when the item does not involve [from]. Shared by "Change to…" and re-import.
         */
        fun toGroupItem(item: Item, from: CharacterId, g: tech.dukedigital.linewise.model.Group): Item? {
            if (item is Item.Direction) return if (from in item.mentions) item.copy(mentions = (item.mentions - from) + g.members) else null
            return mapSpeakers(item) { ref ->
                if (from !in ref.members) null else {
                    val resolution = when (val r = ref.resolution) {
                        is SpeakerRef.Resolution.Single -> SpeakerRef.Resolution.NamedGroup(g.id)
                        is SpeakerRef.Resolution.ListOf -> SpeakerRef.Resolution.ListOf(r.characters.flatMap { if (it == from) g.members.toList() else listOf(it) }.distinct())
                        else -> r
                    }
                    ref.copy(resolution = resolution, members = (ref.members - from) + g.members)
                }
            }
        }

        /** Applies [fix] to every speaker in an item (lines, and lines in lanes); null when nothing changed. */
        internal fun mapSpeakers(item: Item, fix: (SpeakerRef) -> SpeakerRef?): Item? = when (item) {
            is Item.Line -> fix(item.speaker)?.let { item.copy(speaker = it) }
            is Item.ParallelBlock -> {
                var any = false
                val lanes = item.lanes.map { lane -> lane.copy(lines = lane.lines.map { l -> fix(l.speaker)?.let { any = true; l.copy(speaker = it) } ?: l }) }
                if (any) item.copy(lanes = lanes) else null
            }
            else -> null
        }

        fun textOf(item: Item): String = when (item) {
            is Item.Line -> item.text
            is Item.Direction -> item.text
            is Item.Heading -> item.title
            is Item.Unclassified -> item.text
            is Item.ParallelBlock -> item.lanes.flatMap { it.lines }.joinToString(" ") { it.text }
        }

        fun spans(text: String): List<Span> =
            Regex("""\([^()]*\)""").findAll(text).map { Span(it.range.first, it.range.last + 1) }.toList()

        /** A speaker reference chosen by the user: certain, and printed as the character's name. */
        fun userSpeaker(c: Character) = SpeakerRef(c.name, SpeakerRef.Resolution.Single(c.id), setOf(c.id), 1f)

        /** A line said by group [g]: its cue is the group's name. */
        fun groupSpeaker(g: tech.dukedigital.linewise.model.Group) = SpeakerRef(g.name, SpeakerRef.Resolution.NamedGroup(g.id), g.members, 1f)

        fun userSpeakers(cs: List<Character>): SpeakerRef? = when {
            cs.isEmpty() -> null
            cs.size == 1 -> userSpeaker(cs.single())
            else -> SpeakerRef(cs.joinToString(", ") { it.name }, SpeakerRef.Resolution.ListOf(cs.map { it.id }), cs.map { it.id }.toSet(), 1f)
        }
    }
}

/** The user decided: the import's doubts no longer apply. */
private fun tech.dukedigital.linewise.model.ImportInfo.resolvedByUser() = copy(
    confidence = 1f,
    flags = flags - setOf(ImportFlag.LOW_CONFIDENCE_CUE, ImportFlag.PROVISIONAL_SPEAKER, ImportFlag.UNSURE_ON_STAGE, ImportFlag.COUNT_MISMATCH) + ImportFlag.EDITED,
)

private fun tech.dukedigital.linewise.model.ImportInfo.edited() = copy(flags = flags + ImportFlag.EDITED)
