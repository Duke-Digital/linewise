package tech.dukedigital.linewise.edit

import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId

/** What happened to one item between the script now and a new version. */
enum class ChangeKind { ADDED, CUT, REWORDED, SPEAKER, CHANGED }

/**
 * One change: [before] is the item now (null when added), [after] the new version's (null when cut). [scene] is the
 * nearest act, scene or song heading before it, for grouping on the changes screen.
 */
data class ItemChange(val id: ItemId, val kind: ChangeKind, val before: Item?, val after: Item?, val scene: String?)

/**
 * A change to a character or group the user already has (the ones a new version brings are added with its lines). [key]
 * is what the changes screen ticks: "c:<id>" for a character, "g:<id>" for a group. Names are as each version has them;
 * [membersBefore] and [membersAfter] are a group's members by name, in cast order, and [scenesChanged] says its members
 * by scene differ.
 */
data class CastChange(
    val key: String,
    val group: Boolean,
    val nameBefore: String,
    val nameAfter: String,
    val membersBefore: List<String> = emptyList(),
    val membersAfter: List<String> = emptyList(),
    val scenesChanged: Boolean = false,
) {
    val renamed: Boolean get() = nameBefore != nameAfter
    val membersChanged: Boolean get() = membersBefore != membersAfter
}

/** A word of a reworded line and whether it is kept, removed or new. */
data class WordMark(val text: String, val op: Op) { enum class Op { SAME, REMOVED, ADDED } }

/**
 * Comparing a script with a new version of itself and applying the changes the user accepts.
 * Both sides share item IDs: a new PDF goes through [tech.dukedigital.linewise.importer.Reimport], which keeps the
 * IDs of lines it matches (fuzzily, for rewordings), and a package update carries the sender's IDs, which the
 * receiver's copy was made with. So every comparison here is by ID.
 */
object VersionDiff {
    /** The changes from [current] to [proposed], in the order they appear in the new version (cuts where they were). */
    fun changes(current: ScriptDocument, proposed: ScriptDocument): List<ItemChange> {
        // A group whose members changed changes the members stored on each of its lines; that is the group's change
        // (in castChanges), not one per line.
        val regrouped = regrouped(current, proposed)
        fun groupBlind(item: Item) = if (regrouped.isEmpty()) item else Editor.mapSpeakers(item) { ref ->
            if ((ref.resolution as? tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup)?.group in regrouped) ref.copy(members = emptySet()) else null
        } ?: item
        val now = current.items.associate { it.item.id to it.item }
        val next = proposed.items.associate { it.item.id to it.item }
        val out = ArrayList<ItemChange>()
        var sceneNew: String? = null
        // Cuts are listed after the item that came before them in the current script.
        val cutsAfter = HashMap<ItemId?, MutableList<Item>>()
        var prevKept: ItemId? = null
        for (p in current.items) {
            val id = p.item.id
            if (id !in next) cutsAfter.getOrPut(prevKept) { ArrayList() } += p.item else prevKept = id
        }
        var sceneOld: String? = null
        fun flushCuts(after: ItemId?) {
            cutsAfter.remove(after)?.forEach { item ->
                out += ItemChange(item.id, ChangeKind.CUT, item, null, sceneNew ?: sceneOld)
                if (item is Item.Heading) sceneOld = item.title
            }
        }
        flushCuts(null)
        for (p in proposed.items) {
            val item = p.item
            if (item is Item.Heading) sceneNew = item.title
            val old = now[item.id]
            when {
                old == null -> out += ItemChange(item.id, ChangeKind.ADDED, null, item, sceneNew)
                else -> kind(groupBlind(old), groupBlind(item))?.let { out += ItemChange(item.id, it, old, item, sceneNew) }
            }
            flushCuts(item.id)
        }
        // Cuts after items that are themselves gone (a cut run) were attached to the last kept item, so none remain.
        return out
    }

    /**
     * Characters renamed and groups whose name or members differ in [proposed]. Only what a reader
     * sees counts: colours, voices and parts are the user's own and never offered.
     */
    fun castChanges(current: ScriptDocument, proposed: ScriptDocument): List<CastChange> {
        val out = ArrayList<CastChange>()
        val next = proposed.characters.associate { it.character.id to it.character }
        for (c in current.characters.map { it.character }) {
            val n = next[c.id] ?: continue
            if (n.name != c.name) out += CastChange("c:${c.id.value}", false, c.name, n.name)
        }
        val cast = current.characters.map { it.character } + proposed.characters.map { it.character }.filter { p -> current.characters.none { it.character.id == p.id } }
        fun names(ids: Set<tech.dukedigital.linewise.model.CharacterId>) = cast.filter { it.id in ids }.map { n -> next[n.id]?.name ?: n.name }
        val groups = proposed.groups.associate { it.group.id to it.group }
        for (g in current.groups.map { it.group }) {
            val n = groups[g.id] ?: continue
            val change = CastChange(
                "g:${g.id.value}", true, g.name, n.name, names(g.members), names(n.members),
                scenesChanged = g.sceneMembership != n.sceneMembership,
            )
            if (change.renamed || change.membersChanged || change.scenesChanged) out += change
        }
        return out
    }

    /** Groups in both versions whose members differ, usually or in some scene. */
    private fun regrouped(current: ScriptDocument, proposed: ScriptDocument): Set<tech.dukedigital.linewise.model.GroupId> {
        val next = proposed.groups.associate { it.group.id to it.group }
        return current.groups.map { it.group }.filter { g ->
            val n = next[g.id]
            n != null && (n.members != g.members || n.sceneMembership != g.sceneMembership)
        }.map { it.id }.toSet()
    }

    /** Names of the characters and groups [proposed] brings that [current] lacks: they come with its lines. */
    fun newCast(current: ScriptDocument, proposed: ScriptDocument): Pair<List<String>, List<String>> {
        val chars = current.characters.map { it.character.id }.toSet()
        val groups = current.groups.map { it.group.id }.toSet()
        return proposed.characters.filter { it.character.id !in chars }.map { it.character.name } to
            proposed.groups.filter { it.group.id !in groups }.map { it.group.name }
    }

    /** How [old] became [new], or null when the user would see no difference. */
    fun kind(old: Item, new: Item): ChangeKind? {
        if (content(old) == content(new)) return null
        if (old::class != new::class) return ChangeKind.CHANGED
        if (Editor.textOf(old) != Editor.textOf(new)) return ChangeKind.REWORDED
        if (speakers(old) != speakers(new)) return ChangeKind.SPEAKER
        return ChangeKind.CHANGED
    }

    /** What a reader sees of an item: its kind, words, speakers and settings, not where it was found on the page. */
    private fun content(item: Item): Any = when (item) {
        is Item.Line -> listOf("L", item.text, item.speaker.members, item.speaker.printed, item.sung, item.skipped)
        is Item.Direction -> listOf("D", item.text)
        is Item.Heading -> listOf("H", item.title, item.level)
        is Item.Unclassified -> listOf("U", item.text)
        is Item.ParallelBlock -> listOf("P", item.lanes.map { lane -> lane.lines.map { content(it) } })
    }

    private fun speakers(item: Item): Any? = when (item) {
        is Item.Line -> item.speaker.members
        is Item.ParallelBlock -> item.lanes.map { lane -> lane.lines.map { it.speaker.members } }
        else -> null
    }

    /**
     * The script with the [accepted] changes applied and the rest as it is now, as one edit. The new version's order
     * is followed; a refused addition is left out, a refused cut stays after the item it followed, and a refused change
     * keeps the current item. Characters and groups the new version brings are added, since its lines need them.
     * Existing ones are kept as the user has them (their parts, colours and voices), taking the new name or members only
     * where [acceptedCast] (keys of [castChanges]) says; an old name becomes an alias, so a later import still finds it.
     */
    fun merge(
        current: ScriptDocument, proposed: ScriptDocument, accepted: Set<ItemId>, kind: EditKind = EditKind.NEW_VERSION,
        acceptedCast: Set<String> = emptySet(),
    ): Edit {
        val now = current.items.associate { it.item.id to it.item }
        val nextIds = proposed.items.map { it.item.id }.toSet()
        val kept = ArrayList<Item>()
        // Refused cuts, by the current item they followed.
        val stay = HashMap<ItemId?, MutableList<Item>>()
        var prev: ItemId? = null
        for (p in current.items) {
            val id = p.item.id
            if (id !in nextIds) { if (id !in accepted) stay.getOrPut(prev) { ArrayList() } += p.item } else prev = id
        }
        stay.remove(null)?.let { kept += it }
        for (p in proposed.items) {
            val id = p.item.id
            val old = now[id]
            val item = when {
                old == null -> if (id in accepted) p.item else null
                id in accepted -> p.item
                else -> old
            }
            if (item != null) kept += item
            stay.remove(id)?.let { kept += it }
        }
        stay.values.forEach { kept += it }
        var after = kept.mapIndexed { i, item -> Placed(i.toDouble(), item) }
        val haveChars = current.characters.map { it.character.id }.toSet()
        val newChars = proposed.characters.filter { it.character.id !in haveChars }
        val nextChars = proposed.characters.associate { it.character.id to it.character }
        val chars = current.characters.map { pc ->
            val c = pc.character
            val n = nextChars[c.id]
            if (n == null || "c:${c.id.value}" !in acceptedCast) pc
            else pc.copy(character = c.copy(name = n.name, aliases = (c.aliases + n.aliases + c.name) - n.name))
        }
        val nextGroups = proposed.groups.associate { it.group.id to it.group }
        val groups = current.groups.map { pg ->
            val g = pg.group
            val n = nextGroups[g.id]
            if (n == null || "g:${g.id.value}" !in acceptedCast) pg
            else pg.copy(group = g.copy(
                name = n.name, members = n.members, sceneMembership = n.sceneMembership,
                aliases = (g.aliases + n.aliases + g.name) - n.name,
            ))
        }
        val base = (current.characters.maxOfOrNull { it.position } ?: -1) + 1
        val haveGroups = current.groups.map { it.group.id }.toSet()
        val newGroups = proposed.groups.filter { it.group.id !in haveGroups }
        val gBase = (current.groups.maxOfOrNull { it.position } ?: -1) + 1
        // Lines of a group whose members differ between the versions take the members of the group as merged, in their
        // scene, whichever version each line came from.
        val regrouped = regrouped(current, proposed)
        if (regrouped.isNotEmpty()) {
            val finalGroups = groups.associate { it.group.id to it.group }
            val doc = ScriptDocument(after, chars, groups)
            after = after.map { p ->
                val fixed = Editor.mapSpeakers(p.item) { ref ->
                    val gid = (ref.resolution as? tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup)?.group
                    val g = gid?.takeIf { it in regrouped }?.let { finalGroups[it] } ?: return@mapSpeakers null
                    val m = g.membersIn(doc.sceneOf(p.item.id))
                    if (m == ref.members) null else ref.copy(members = m)
                }
                if (fixed == null) p else p.copy(item = fixed)
            }
        }
        return Edit(
            kind, current.items, after,
            current.characters, chars + newChars.mapIndexed { i, c -> c.copy(position = base + i) },
            count = accepted.size + acceptedCast.size,
            groupsBefore = current.groups, groupsAfter = groups + newGroups.mapIndexed { i, g -> g.copy(position = gBase + i) },
        )
    }

    /**
     * A package update as a proposed version of [current], judged against [base], the version last received from the
     * sender (null if unknown). Where the sender did not change an item since [base], the user's own version stands, so
     * their edits are not offered back as changes; items the user added (not in [base]) stay. Without a base, the
     * sender's version is proposed as it is.
     */
    fun fromPackage(current: ScriptDocument, base: ScriptDocument?, incoming: ScriptDocument): ScriptDocument {
        if (base == null) return incoming.copy(items = incoming.items.mapIndexed { i, p -> p.copy(position = i.toDouble()) })
        val now = current.items.associate { it.item.id to it.item }
        val was = base.items.associate { it.item.id to it.item }
        val inIds = incoming.items.map { it.item.id }.toSet()
        val out = ArrayList<Item>()
        // The user's own additions, kept after the item they follow.
        val mine = HashMap<ItemId?, MutableList<Item>>()
        var prev: ItemId? = null
        for (p in current.items) {
            val id = p.item.id
            if (id !in inIds && id !in was) mine.getOrPut(prev) { ArrayList() } += p.item
            if (id in inIds) prev = id
        }
        mine.remove(null)?.let { out += it }
        for (p in incoming.items) {
            val id = p.item.id
            val old = now[id]
            val before = was[id]
            out += if (old != null && before != null && kind(before, p.item) == null) old else p.item
            mine.remove(id)?.let { out += it }
        }
        mine.values.forEach { out += it }
        // Names and groups the sender left as they were in [base] stay as the user has them, so the user's own renames
        // are not offered back either.
        val baseChars = base.characters.associate { it.character.id to it.character }
        val nowChars = current.characters.associate { it.character.id to it.character }
        val characters = incoming.characters.map { pc ->
            val was = baseChars[pc.character.id]; val have = nowChars[pc.character.id]
            if (was != null && have != null && was.name == pc.character.name) pc.copy(character = pc.character.copy(name = have.name)) else pc
        }
        val baseGroups = base.groups.associate { it.group.id to it.group }
        val nowGroups = current.groups.associate { it.group.id to it.group }
        fun shape(g: tech.dukedigital.linewise.model.Group) = Triple(g.name, g.members, g.sceneMembership)
        val groups = incoming.groups.map { pg ->
            val was = baseGroups[pg.group.id]; val have = nowGroups[pg.group.id]
            if (was != null && have != null && shape(was) == shape(pg.group)) pg.copy(group = have) else pg
        }
        return incoming.copy(items = out.mapIndexed { i, item -> Placed(i.toDouble(), item) }, characters = characters, groups = groups)
    }

    /** Word-level marks between two versions of a line's text (a longest common subsequence of words). */
    fun words(old: String, new: String): List<WordMark> {
        val a = old.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val b = new.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (a.size * b.size > 250_000) return a.map { WordMark(it, WordMark.Op.REMOVED) } + b.map { WordMark(it, WordMark.Op.ADDED) }
        fun key(w: String) = w.lowercase().trim { !it.isLetterOrDigit() }
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (key(a[i]) == key(b[j])) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = ArrayList<WordMark>()
        var i = 0; var j = 0
        while (i < a.size && j < b.size) {
            when {
                key(a[i]) == key(b[j]) -> { out += WordMark(b[j], WordMark.Op.SAME); i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> { out += WordMark(a[i], WordMark.Op.REMOVED); i++ }
                else -> { out += WordMark(b[j], WordMark.Op.ADDED); j++ }
            }
        }
        while (i < a.size) out += WordMark(a[i++], WordMark.Op.REMOVED)
        while (j < b.size) out += WordMark(b[j++], WordMark.Op.ADDED)
        return out
    }
}
