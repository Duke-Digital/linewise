package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.edit.Edit
import tech.dukedigital.linewise.edit.EditKind
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.ImportFlag
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SpeakerRef

/** What a re-import did, for the message on the library card. */
data class ReimportStats(
    /** Lines whose text matched between the old script and the new import. */
    val matched: Int,
    /** Items where the user's edited version was kept over the new parse. */
    val keptEdits: Int,
    /** The user's edited or added items the new import had no place for: kept, and sent to review. */
    val keptUnmatched: Int,
    val lines: Int,
)

/** The merged script as one undoable edit, the review entries to store, and what happened. */
data class ReimportPlan(val edit: Edit, val review: List<ReviewEntry>, val stats: ReimportStats)

/**
 * Re-runs the current parser over a script's file while keeping the user's work (TODO: "re-import from the
 * same file"). The old script and the new import are lined up by the text each item had when it was
 * imported, so a line still matches after the user has edited its wording.
 *
 * - A matched item keeps its ID, so notes, highlights and progress stay attached.
 * - If the user edited it, their version is kept. Otherwise the new parse is used, and "skipped in
 *   rehearsal" carries over.
 * - Items the user added, or edited items the new import has no match for, are kept in place and listed for
 *   review. Unedited old items without a match are dropped: the new parse replaces them.
 * - Characters match by name or alias, so renames, merges, roles, colours, voices and highlighting carry over.
 */
object Reimport {
    fun plan(old: ScriptDocument, new: ImportResult): ReimportPlan {
        // A cue the user made into a group ("Change to…") stays a group: the fresh import's character of that
        // name is replaced by the group's members, as the user did by hand, and does not join the cast.
        fun names(n: String, aliases: Set<String>) = (aliases + n).map { it.trim().uppercase() }.toSet()
        val groupByName = HashMap<String, tech.dukedigital.linewise.model.Group>()
        old.groups.forEach { pg -> names(pg.group.name, pg.group.aliases).forEach { groupByName.putIfAbsent(it, pg.group) } }
        val asGroup = new.characters.mapNotNull { c -> names(c.name, c.aliases).firstNotNullOfOrNull { groupByName[it] }?.let { c.id to it } }.toMap()
        val chars = matchCharacters(old.characters.map { it.character }, new.characters.filter { it.id !in asGroup })
        val oldItems = old.items.map { it.item }
        // Groups the new import found (a cast list's "THE QUARTET:"): one the script already has by that name stays
        // as the user left it, with the lines it speaks taking its members; a new one joins the script.
        val groupIds = HashMap<tech.dukedigital.linewise.model.GroupId, tech.dukedigital.linewise.model.Group>()
        val addedGroups = mutableListOf<tech.dukedigital.linewise.model.Group>()
        for (g in new.groups) {
            val existing = names(g.name, g.aliases).firstNotNullOfOrNull { groupByName[it] }
            if (existing != null) groupIds[g.id] = existing
            else addedGroups += g.copy(members = g.members.map { chars.idMap[it] ?: it }.toSet()).also { groupIds[g.id] = it }
        }
        val newItems = new.items.map { item ->
            asGroup.entries.fold(item) { acc, (cid, g) -> tech.dukedigital.linewise.edit.Editor.toGroupItem(acc, cid, g) ?: acc }
        }.map { remap(it, chars.idMap) }.map { item ->
            tech.dukedigital.linewise.edit.Editor.mapSpeakers(item) { ref ->
                val g = (ref.resolution as? SpeakerRef.Resolution.NamedGroup)?.let { groupIds[it.group] } ?: return@mapSpeakers null
                ref.copy(resolution = SpeakerRef.Resolution.NamedGroup(g.id), members = g.members)
            } ?: item
        }
        val pairs = align(oldItems.map(::importedKey), newItems.map(::key))

        val oldFor = HashMap<Int, Int>()   // new index -> old index
        pairs.forEach { (o, n) -> oldFor[n] = o }
        val matchedOld = pairs.map { it.first }.toSet()

        var keptEdits = 0
        val merged = newItems.mapIndexed { n, item ->
            val o = oldFor[n]?.let { oldItems[it] } ?: return@mapIndexed item
            if (o.edited) { keptEdits++; o } else carryOver(o, item)
        }.toMutableList()
        val carried = merged.toList() // by new index, before the user's unmatched items are inserted

        // The user's own work with no match: keep it after the nearest matched item before it.
        val newIndexOfOld = pairs.associate { it.first to it.second }
        val inserts = mutableListOf<Pair<Int, Item>>() // (insert after this many merged items, item)
        var keptUnmatched = 0
        val review = mutableListOf<ReviewEntry>()
        for ((i, o) in oldItems.withIndex()) {
            if (i in matchedOld || !(o.edited || o.userCreated)) continue
            val anchor = (i - 1 downTo 0).firstNotNullOfOrNull { newIndexOfOld[it] }
            inserts += ((anchor ?: -1) + 1) to o
            keptUnmatched++
            review += ReviewEntry.KeptFromBefore(o.id)
        }
        // Insert from the back so earlier indexes stay valid; stable for items sharing an anchor.
        inserts.withIndex().sortedWith(compareByDescending<IndexedValue<Pair<Int, Item>>> { it.value.first }.thenByDescending { it.index })
            .forEach { (_, p) -> merged.add(p.first, p.second) }

        // Characters: the merged cast, keeping old ones still spoken, played or customised by the user.
        val used = merged.flatMap(::characterRefs).toSet()
        val keptOld = chars.oldKept.filter { c -> c.id in chars.matchedOld || c.id in used || c.isMine || c.customised }
        val castAfter = (keptOld + chars.added).mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) }

        // Review entries from the new import, pointing at the IDs that survived.
        val itemIds = HashMap<ItemId, ItemId>()
        newItems.forEachIndexed { n, item ->
            oldFor[n]?.let { o ->
                itemIds[item.id] = oldItems[o].id
                itemIds.putAll(laneLineIds(oldItems[o], carried[n], item))
            }
        }
        for (e in new.review) review += remapEntry(e, itemIds, chars.idMap)

        val after = merged.mapIndexed { i, item -> Placed(i.toDouble(), item) }
        val edit = Edit(
            EditKind.REIMPORT,
            before = old.items, after = after,
            charactersBefore = old.characters, charactersAfter = castAfter,
            count = after.size,
            groupsBefore = if (addedGroups.isEmpty()) emptyList() else old.groups,
            groupsAfter = if (addedGroups.isEmpty()) emptyList() else
                old.groups + addedGroups.mapIndexed { i, g -> tech.dukedigital.linewise.edit.PlacedGroup((old.groups.maxOfOrNull { it.position } ?: -1) + 1 + i, g) },
        )
        val lines = merged.count { it is Item.Line }
        return ReimportPlan(edit, review, ReimportStats(pairs.size, keptEdits, keptUnmatched, lines))
    }

    // --- Items ---

    // A block counts as edited when any line in it is (blocks edited before 2026-11-28 carry the flag only on the line).
    private val Item.edited: Boolean get() = ImportFlag.EDITED in import.flags ||
        (this is Item.ParallelBlock && lanes.any { l -> l.lines.any { ImportFlag.EDITED in it.import.flags } })

    /** Added by the user: no place in the source file and no imported original. */
    private val Item.userCreated: Boolean get() = import.source.isEmpty() && when (this) {
        is Item.Line -> original == null
        is Item.Direction -> original == null
        else -> false
    }

    /** The new parse, keeping the old ID and the user's choices that are not edits of the text. */
    private fun carryOver(old: Item, new: Item): Item = when (new) {
        is Item.Line -> new.copy(id = old.id, skipped = (old as? Item.Line)?.skipped ?: false)
        is Item.Direction -> new.copy(id = old.id)
        is Item.Heading -> new.copy(id = old.id)
        is Item.Unclassified -> new.copy(id = old.id)
        is Item.ParallelBlock -> carryLanes(old as? Item.ParallelBlock, new).copy(id = old.id)
    }

    /**
     * A block's lines keep their IDs and skip choices across a re-import, so whatever points at them (review
     * entries, a rehearsal position) still does. Lanes pair by label, then by position; lines in a lane by
     * position when the counts agree, otherwise by text.
     */
    private fun carryLanes(old: Item.ParallelBlock?, new: Item.ParallelBlock): Item.ParallelBlock {
        if (old == null) return new
        val unusedOld = old.lanes.toMutableList()
        val lanes = new.lanes.mapIndexed { k, lane ->
            val o = unusedOld.firstOrNull { it.label == lane.label } ?: old.lanes.getOrNull(k)?.takeIf { it in unusedOld } ?: return@mapIndexed lane
            unusedOld.remove(o)
            val pairs: List<Item.Line?> = if (o.lines.size == lane.lines.size) o.lines else {
                val left = o.lines.toMutableList()
                lane.lines.map { l -> left.firstOrNull { norm(it.text) == norm(l.text) }?.also { left.remove(it) } }
            }
            val ids = HashMap<ItemId, ItemId>()
            val lines = lane.lines.mapIndexed { i, l ->
                val ol = pairs.getOrNull(i) ?: return@mapIndexed l
                ids[l.id] = ol.id
                l.copy(id = ol.id, skipped = ol.skipped)
            }
            lane.copy(lines = lines, rowOf = lane.rowOf.mapKeys { (id, _) -> ids[id] ?: id })
        }
        return new.copy(lanes = lanes)
    }

    /** New lane-line ID to the old one it took, for review entries. */
    private fun laneLineIds(old: Item, carried: Item, fresh: Item): Map<ItemId, ItemId> {
        if (carried !is Item.ParallelBlock || fresh !is Item.ParallelBlock || old.edited) return emptyMap()
        return fresh.lanes.zip(carried.lanes).flatMap { (f, c) -> f.lines.zip(c.lines).map { (a, b) -> a.id to b.id } }.toMap()
    }

    /**
     * What an old item looked like when it was imported, so edits do not stop it matching. Unedited items
     * still have their imported text. (Scripts imported before 2026-11-24 kept only the first page of a
     * speech that ran across a page break as its original; the containment test in [similarity] covers them.)
     */
    private fun importedKey(item: Item): String = if (!item.edited) key(item) else when (item) {
        is Item.Line -> norm(item.original?.text ?: item.text)
        is Item.Direction -> norm(item.original?.text ?: item.text)
        is Item.ParallelBlock -> norm(item.lanes.flatMap { it.lines }.joinToString(" ") { it.original?.text ?: it.text })
        else -> key(item)
    }

    private fun key(item: Item): String = norm(Editor.textOf(item))

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    // --- Alignment ---

    /**
     * Pairs of (old index, new index) in order. Texts found exactly once on both sides anchor the alignment
     * (as in patience diff, which copes with long scripts); the gaps between anchors are filled by exact
     * matches, then by close ones, so a reworded line still lines up.
     */
    internal fun align(old: List<String>, new: List<String>): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        fill(old, new, 0, old.size, 0, new.size, out)
        return out.sortedBy { it.second }
    }

    private fun fill(old: List<String>, new: List<String>, o0: Int, o1: Int, n0: Int, n1: Int, out: MutableList<Pair<Int, Int>>) {
        if (o0 >= o1 || n0 >= n1) return
        val anchors = uniqueAnchors(old, new, o0, o1, n0, n1)
        if (anchors.isNotEmpty()) {
            var po = o0; var pn = n0
            for ((o, n) in anchors) {
                fill(old, new, po, o, pn, n, out)
                out += o to n
                po = o + 1; pn = n + 1
            }
            fill(old, new, po, o1, pn, n1, out)
            return
        }
        // One old text and one new between the same neighbours: the same line reworded, with a lower bar than
        // [SIMILAR], since its place confirms it (a short line with one word changed shares only half its words).
        if (o1 - o0 == 1 && n1 - n0 == 1) {
            if (old[o0] == new[n0] || similarity(old[o0], new[n0]) >= SIMILAR_IN_PLACE) out += o0 to n0
            return
        }
        // No unique anchors: an ordered best-effort pass, exact matches first, then close ones.
        val exact = lcs(old, new, o0, o1, n0, n1)
        var po = o0; var pn = n0
        for ((o, n) in exact + (o1 to n1)) {
            fuzzy(old, new, po, o, pn, n, out)
            if (o < o1) out += o to n
            po = o + 1; pn = n + 1
        }
    }

    private fun uniqueAnchors(old: List<String>, new: List<String>, o0: Int, o1: Int, n0: Int, n1: Int): List<Pair<Int, Int>> {
        fun counts(l: List<String>, a: Int, b: Int) = HashMap<String, Int>().also { m -> for (i in a until b) if (l[i].isNotEmpty()) m[l[i]] = (m[l[i]] ?: 0) + 1 }
        val co = counts(old, o0, o1); val cn = counts(new, n0, n1)
        val newAt = HashMap<String, Int>().also { m -> for (i in n0 until n1) if (cn[new[i]] == 1) m[new[i]] = i }
        val cands = (o0 until o1).filter { co[old[it]] == 1 && cn[old[it]] == 1 }.map { it to newAt.getValue(old[it]) }
        return longestIncreasing(cands)
    }

    /** The longest run of pairs increasing in both indexes (old order is already increasing). */
    private fun longestIncreasing(pairs: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        if (pairs.isEmpty()) return emptyList()
        val tails = IntArray(pairs.size); val prev = IntArray(pairs.size) { -1 }; var len = 0
        for (i in pairs.indices) {
            var lo = 0; var hi = len
            while (lo < hi) { val mid = (lo + hi) / 2; if (pairs[tails[mid]].second < pairs[i].second) lo = mid + 1 else hi = mid }
            if (lo > 0) prev[i] = tails[lo - 1]
            tails[lo] = i; if (lo == len) len++
        }
        val out = ArrayList<Pair<Int, Int>>(len); var k = tails[len - 1]
        while (k >= 0) { out += pairs[k]; k = prev[k] }
        return out.asReversed()
    }

    /** Exact longest common subsequence; only used on the small gaps between anchors. */
    private fun lcs(old: List<String>, new: List<String>, o0: Int, o1: Int, n0: Int, n1: Int): List<Pair<Int, Int>> {
        val a = o1 - o0; val b = n1 - n0
        if (a * b > MAX_DP) return emptyList()
        val dp = Array(a + 1) { IntArray(b + 1) }
        for (i in a - 1 downTo 0) for (j in b - 1 downTo 0) {
            // Empty texts match here (in order, between anchors), though they never anchor on their own.
            dp[i][j] = if (old[o0 + i] == new[n0 + j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = mutableListOf<Pair<Int, Int>>(); var i = 0; var j = 0
        while (i < a && j < b) {
            when {
                old[o0 + i] == new[n0 + j] -> { out += (o0 + i) to (n0 + j); i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        return out
    }

    /** Pairs close texts in order: each new item takes the first similar old item after the last one used. */
    private fun fuzzy(old: List<String>, new: List<String>, o0: Int, o1: Int, n0: Int, n1: Int, out: MutableList<Pair<Int, Int>>) {
        var from = o0
        for (n in n0 until n1) {
            val o = (from until o1).firstOrNull { similarity(old[it], new[n]) >= SIMILAR } ?: continue
            out += o to n
            from = o + 1
        }
    }

    /**
     * Shared words over all words (Jaccard), which tolerates small wording changes. A text of at least
     * [MIN_CONTAINED] words found almost whole inside the other also counts, so the first part of a speech
     * still matches the whole of it.
     */
    internal fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val x = a.split(' ').toSet(); val y = b.split(' ').toSet()
        val shared = (x intersect y).size.toDouble()
        val jaccard = shared / (x union y).size
        val smaller = minOf(x.size, y.size)
        val contained = if (smaller >= MIN_CONTAINED) shared / smaller * 0.9 else 0.0
        return maxOf(jaccard, contained)
    }

    private const val MIN_CONTAINED = 8

    private const val SIMILAR = 0.6
    private const val SIMILAR_IN_PLACE = 0.34
    private const val MAX_DP = 4_000_000

    // --- Characters ---

    private class CharacterMatch(
        /** New import's character ID to the ID it has in the merged script. */
        val idMap: Map<CharacterId, CharacterId>,
        /** Old characters, updated with names the new import printed for them. */
        val oldKept: List<Character>,
        val matchedOld: Set<CharacterId>,
        /** New characters with no old match. */
        val added: List<Character>,
    )

    private fun matchCharacters(old: List<Character>, new: List<Character>): CharacterMatch {
        fun names(c: Character) = (c.aliases + c.name).map { it.trim().uppercase() }.toSet()
        val byName = HashMap<String, Character>()
        old.forEach { c -> names(c).forEach { n -> byName.putIfAbsent(n, c) } }
        val idMap = HashMap<CharacterId, CharacterId>()
        val extraAliases = HashMap<CharacterId, MutableSet<String>>()
        val added = mutableListOf<Character>()
        for (c in new) {
            val match = names(c).firstNotNullOfOrNull { byName[it] }
            if (match != null) {
                idMap[c.id] = match.id
                extraAliases.getOrPut(match.id) { mutableSetOf() } += (c.aliases + c.name)
            } else {
                idMap[c.id] = c.id
                added += c
            }
        }
        val oldKept = old.map { c ->
            val extra = extraAliases[c.id] ?: return@map c
            // A provisional character the new import found with confidence becomes confirmed.
            val confirmed = new.any { idMap[it.id] == c.id && it.status == CharacterStatus.CONFIRMED }
            c.copy(
                aliases = (c.aliases + extra) - c.name,
                status = if (confirmed) CharacterStatus.CONFIRMED else c.status,
            )
        }
        return CharacterMatch(idMap, oldKept, extraAliases.keys, added)
    }

    private val Character.customised: Boolean
        get() = color != null || voiceId != null || phoneVoiceId != null || gender != null || highlight != null || speedOffset != 0f || pitchOffset != 0f || description != null

    private fun remap(item: Item, ids: Map<CharacterId, CharacterId>): Item {
        fun ref(r: SpeakerRef): SpeakerRef {
            val res = when (val x = r.resolution) {
                is SpeakerRef.Resolution.Single -> SpeakerRef.Resolution.Single(ids[x.character] ?: x.character)
                is SpeakerRef.Resolution.ListOf -> SpeakerRef.Resolution.ListOf(x.characters.map { ids[it] ?: it })
                else -> x
            }
            return r.copy(resolution = res, members = r.members.map { ids[it] ?: it }.toSet())
        }
        return when (item) {
            is Item.Line -> item.copy(speaker = ref(item.speaker))
            is Item.Direction -> item.copy(mentions = item.mentions.map { ids[it] ?: it }.toSet())
            is Item.ParallelBlock -> item.copy(lanes = item.lanes.map { l -> l.copy(lines = l.lines.map { it.copy(speaker = ref(it.speaker)) }) })
            else -> item
        }
    }

    private fun characterRefs(item: Item): Set<CharacterId> = when (item) {
        is Item.Line -> item.speaker.members
        is Item.Direction -> item.mentions
        is Item.ParallelBlock -> item.lanes.flatMap { l -> l.lines.flatMap { it.speaker.members } }.toSet()
        else -> emptySet()
    }

    private fun remapEntry(e: ReviewEntry, items: Map<ItemId, ItemId>, chars: Map<CharacterId, CharacterId>): ReviewEntry {
        fun i(id: ItemId) = items[id] ?: id
        fun c(id: CharacterId) = chars[id] ?: id
        return when (e) {
            is ReviewEntry.ProvisionalCharacter -> e.copy(character = c(e.character), firstItem = e.firstItem?.let(::i))
            is ReviewEntry.LowConfidenceCue -> e.copy(item = i(e.item), resolvedTo = c(e.resolvedTo))
            is ReviewEntry.UnsureWhoSpeaks -> e.copy(item = i(e.item))
            is ReviewEntry.UnplacedText -> e.copy(item = i(e.item))
            is ReviewEntry.KeptFromBefore -> e.copy(item = i(e.item))
            is ReviewEntry.PageOrderIssue, is ReviewEntry.PagesWithoutText, is ReviewEntry.MusicPagesSkipped -> e
        }
    }
}
