package tech.dukedigital.linewise.rehearsal

import kotlinx.serialization.Serializable
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.linesInRowOrder
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SungState

/**
 * Rehearsal modes. CUE_ONLY plays only the line before each of the user's lines (their cue), then
 * waits on the user's line, masked as in HIDDEN. Read-through arrives later.
 */
@Serializable
enum class RehearsalMode { LISTEN, RUN_LINES, HIDDEN, CUE_ONLY }

/** How much of the user's own line shows in Hidden mode before it is revealed. */
@Serializable
enum class MaskLevel { FIRST_WORDS, FIRST_LETTERS, BLANK }

/** Rehearsal settings. Speeds are 0.5..2, applied at playback. */
@Serializable
data class RehearsalSettings(
    val mode: RehearsalMode = RehearsalMode.RUN_LINES,
    val partnerSpeed: Float = 1f,
    val mySpeed: Float = 1f,
    /** Wait on the user's line as a multiple of its expected spoken length (the default wait). */
    val waitMultiplier: Float = 1.5f,
    val minWaitMillis: Long = 2_000,
    val mask: MaskLevel = MaskLevel.FIRST_LETTERS,
    /** By default shared lines wait for the user; this lets a partner voice say them. */
    val partnersSayShared: Boolean = false,
    val readDirections: Boolean = false,
    /** With [readDirections] off: still read directions that name one of the user's characters (their blocking). */
    val readMyDirections: Boolean = false,
    /** Asides inside a line, such as "(smiles)", are not spoken unless turned on. */
    val readAsides: Boolean = false,
    val skipSung: Boolean = false,
    /** How side-by-side lanes are played (parallel blocks). */
    val lanes: LaneOrder = LaneOrder.ROWS,
    /** The user's turn listens for the line (where the platform can), else it is timed. */
    val voiceDetection: Boolean = true,
    val strictness: tech.dukedigital.linewise.speech.Strictness = tech.dukedigital.linewise.speech.Strictness.NORMAL,
    /** While listening, a stall brings the next words, then the whole line. */
    val hints: Boolean = true,
    /** Hints are also spoken, for rehearsing hands-free; the microphone is closed while they play. */
    val speakHints: Boolean = true,
    /**
     * Spoken commands while listening: "line", "again", "skip", "back", "hold" and "go on". Mostly for a
     * headset whose taps stop working while its microphone is in use.
     */
    val voiceCommands: Boolean = true,
    /**
     * A pause before each spoken line, as between speakers in a real scene (generated voices start at
     * once, and lines ran together). Shortened by the speed of the line it comes before; none before a line that cuts
     * in on the one before it, or before the first line of a run.
     */
    val lineGapMillis: Long = 600,
    /**
     * Lines several characters say together that are not a named group ("ALL", "FARMER, WIFE") are spoken as a chorus
     *. A group's own setting wins for its lines.
     */
    val chorusShared: Boolean = false,
) {
    fun clamped() = copy(partnerSpeed = partnerSpeed.coerceIn(0.5f, 2f), mySpeed = mySpeed.coerceIn(0.5f, 2f))
}

/**
 * Playing side-by-side lanes with one voice at a time (generated clips could mix them).
 * ROWS: printed row by printed row, lanes in turn within a row, so lines printed together come together.
 * LANES: each lane through, then the next. MY_LANE: only the lanes the user is in; others' lanes are left out
 * (as if backing), and a block the user is not in plays by rows.
 */
@Serializable
enum class LaneOrder { ROWS, LANES, MY_LANE }

/** What part of the script to run. A heading scope runs to the next heading of the same or higher level. */
@Serializable
sealed interface RehearsalScope {
    @Serializable data object WholeScript : RehearsalScope
    @Serializable data class FromHeading(val heading: ItemId) : RehearsalScope
    /** A user-defined section, carried whole so a remembered scope still runs if the section list changes. */
    @Serializable data class InSection(val section: tech.dukedigital.linewise.model.Section) : RehearsalScope
}

/** A named group's voice for its lines: a chosen natural voice (null: its first member's) and whether several members say them at once. */
data class GroupVoice(val voiceId: String?, val chorus: Boolean)

/** One step of a rehearsal. */
data class Cue(
    val item: ItemId,
    val kind: Kind,
    val text: String,
    val speakers: List<CharacterId>,
    /** Which of [speakers] the user plays. */
    val mySpeakers: Set<CharacterId>,
    val sung: Boolean,
    /** Asides inside the line, as character ranges of [text]: "(changing the subject)". */
    val asides: List<IntRange> = emptyList(),
    /** A direction that names one of the user's characters. Kept apart from [mine], which means "the user's line". */
    val aboutMe: Boolean = false,
    /**
     * The line is cut off: it ends in a dash or "...", or the next line interrupts it. Spoken, it stops near its
     * last word and the next cue follows at once.
     */
    val cutShort: Boolean = false,
    /** For a named group's line, the group's voice setting (null: not a group line). */
    val group: GroupVoice? = null,
    /** Said by several at once, each a different sentence ([Item.Line.split]). */
    val split: Boolean = false,
) {
    /**
     * The text to speak, and for each of its characters the matching position in [text], so the spoken word
     * can be highlighted in the displayed line.
     */
    fun spoken(includeAsides: Boolean): Pair<String, IntArray> {
        if (includeAsides || asides.isEmpty()) return text to IntArray(text.length) { it }
        val sb = StringBuilder()
        val map = ArrayList<Int>(text.length)
        var i = 0
        for (r in asides.sortedBy { it.first }) {
            if (r.first < i || r.last >= text.length) continue
            for (k in i until r.first) { sb.append(text[k]); map += k }
            i = r.last + 1
        }
        for (k in i until text.length) { sb.append(text[k]); map += k }
        // Collapse the doubled spaces an aside leaves behind.
        val out = StringBuilder(); val outMap = ArrayList<Int>(map.size)
        for (k in sb.indices) {
            if (sb[k] == ' ' && (out.isEmpty() || out.last() == ' ')) continue
            out.append(sb[k]); outMap += map[k]
        }
        while (out.isNotEmpty() && out.last() == ' ') { out.setLength(out.length - 1); outMap.removeAt(outMap.lastIndex) }
        return out.toString() to outMap.toIntArray()
    }

    /** The user says this line (any of their characters is in it). */
    val mine: Boolean get() = mySpeakers.isNotEmpty()

    /** The user says it along with others. */
    val shared: Boolean get() = mine && speakers.any { it !in mySpeakers }

    /** Who a partner voice should be for this line: the first speaker the user does not play. */
    val partner: CharacterId? get() = speakers.firstOrNull { it !in mySpeakers } ?: speakers.firstOrNull()

    enum class Kind { LINE, DIRECTION, HEADING }

    /** About 2.7 words a second at normal speed, asides left out, with a floor for short lines. */
    val expectedMillis: Long get() = (spoken(false).first.split(Regex("\\s+")).count { it.isNotBlank() } / 2.7 * 1000).toLong().coerceAtLeast(800)
}

object RehearsalPlan {
    /** The items to run, in order. Parallel lanes are played as [LaneOrder] says. */
    fun cues(doc: ScriptDocument, scope: RehearsalScope, mine: Set<CharacterId>, lanes: LaneOrder = LaneOrder.ROWS): List<Cue> {
        return interruptions(plainCues(doc, scope, mine, lanes))
    }

    /**
     * The cue to start "Rehearse from here" at for [id]: its own cue, or for a side-by-side block (whose lines
     * are the cues) the first of its lines in playing order. 0 when it has none.
     */
    fun startIndex(cues: List<Cue>, doc: ScriptDocument, id: ItemId): Int {
        cues.indexOfFirst { it.item == id }.takeIf { it >= 0 }?.let { return it }
        val block = doc.item(id) as? Item.ParallelBlock ?: return 0
        val inside = block.lanes.flatMap { it.lines }.map { it.id }.toSet()
        return cues.indexOfFirst { it.item in inside }.coerceAtLeast(0)
    }

    /** A parallel block's lines in the order [order] plays them. */
    fun laneLines(block: Item.ParallelBlock, mine: Set<CharacterId>, order: LaneOrder): List<Item.Line> {
        val lanes = if (order == LaneOrder.MY_LANE) {
            block.lanes.filter { lane -> lane.lines.any { l -> l.speaker.members.any { it in mine } } }.ifEmpty { block.lanes }
        } else block.lanes
        if (order == LaneOrder.LANES) return lanes.flatMap { it.lines }
        return block.linesInRowOrder(lanes)
    }

    /**
     * Which cues Cue-only mode plays: the user's lines, and each partner line that comes straight before one (with
     * only directions between). Headings are kept, so a scene change still shows; a scene's first line has no cue
     * from the scene before. Everything else is passed over. With [lines], only those of the user's lines (and their
     * cues) are kept: the weak spots run.
     */
    fun cueOnly(cues: List<Cue>, lines: (Cue) -> Boolean = { it.mine }): BooleanArray {
        val keep = BooleanArray(cues.size)
        fun target(c: Cue?) = c != null && c.kind == Cue.Kind.LINE && c.mine && lines(c)
        for ((i, c) in cues.withIndex()) {
            if (c.kind == Cue.Kind.HEADING || target(c)) keep[i] = true
            if (c.kind != Cue.Kind.LINE || c.mine) continue
            var j = i + 1
            while (j < cues.size && cues[j].kind == Cue.Kind.DIRECTION) j++
            if (target(cues.getOrNull(j))) keep[i] = true
        }
        return keep
    }

    /**
     * Everything a run of the whole script could ask a voice to say, whoever the user plays and however the settings
     * are: each line in each of its speakers' voices (and its group's, when the group has one), with and without its
     * asides, and each direction in the narrator's.
     * Stored lines outside this are no longer needed (pruning).
     */
    fun everySpoken(doc: ScriptDocument): List<Upcoming> = plainCues(doc, RehearsalScope.WholeScript, emptySet(), LaneOrder.ROWS).flatMap { c ->
        val texts = listOf(c.spoken(true).first, c.spoken(false).first).distinct()
        when (c.kind) {
            Cue.Kind.LINE -> {
                // A split line's parts, for every way it can be dealt out (2 or 3 voices) and whoever says each.
                val parts = if (!c.split) emptyList() else texts.flatMap { t -> (2..MAX_VOICES).flatMap { n -> tech.dukedigital.linewise.voices.Together.parts(t, n) } }.distinct()
                val all = texts + parts
                c.speakers.ifEmpty { listOf(null) }.flatMap { who -> all.map { Upcoming(it, who) } } +
                    (c.group?.voiceId?.let { v -> all.map { Upcoming(it, c.speakers.firstOrNull(), voiceId = v) } } ?: emptyList())
            }
            Cue.Kind.DIRECTION -> texts.map { Upcoming(it, null) }
            Cue.Kind.HEADING -> emptyList()
        }
    }

    /** Most voices a line said by several is given at once. */
    const val MAX_VOICES = 3

    private fun plainCues(doc: ScriptDocument, scope: RehearsalScope, mine: Set<CharacterId>, lanes: LaneOrder): List<Cue> {
        val items = doc.items.map { it.item }
        val (from, to) = if (scope is RehearsalScope.InSection) {
            tech.dukedigital.linewise.model.Sections.range(doc, scope.section)?.let { it.first to it.last + 1 } ?: (0 to items.size)
        } else range(items, scope)
        return items.subList(from, to).flatMap { item ->
            when (item) {
                is Item.Line -> if (item.skipped) emptyList() else listOf(line(item, mine, doc))
                is Item.ParallelBlock -> laneLines(item, mine, lanes).filterNot { it.skipped }.map { line(it, mine, doc) }
                is Item.Direction -> listOf(Cue(item.id, Cue.Kind.DIRECTION, item.text, emptyList(), emptySet(), false, aboutMe = item.mentions.any { it in mine }))
                is Item.Heading -> listOf(Cue(item.id, Cue.Kind.HEADING, item.title, emptyList(), emptySet(), false))
                is Item.Unclassified -> emptyList()
            }
        }
    }

    /** Phrases in an aside or direction that mean the line cuts in on the one before. */
    private val INTERRUPTS = Regex(
        """\b(interrupt\w*|overlap\w*|cut(s|ting)?\s+(\w+\s+)?off|cut(s|ting)?\s+in|break(s|ing)?\s+in|jump(s|ing)?\s+in|talk(s|ing)?\s+over|over\s+(him|her|them))\b""",
        RegexOption.IGNORE_CASE,
    )
    /** A line broken off with a dash. Not an ellipsis: that is a line trailing away, not cut off. */
    private val TRAILS_OFF = Regex("""(-|–|—)["”’']?\s*$""")

    /** True when a line opens with an aside such as "(cutting him off)". */
    internal fun opensInterrupting(c: Cue): Boolean {
        val first = c.asides.firstOrNull() ?: return false
        if (c.text.substring(0, first.first).isNotBlank()) return false
        return INTERRUPTS.containsMatchIn(c.text.substring(first.first, first.last + 1))
    }

    /**
     * Marks lines that are cut off (interruption-aware timing). A line is cut short when it ends in a dash,
     * or when the next line opens by interrupting, or a direction between them says so.
     */
    internal fun interruptions(cues: List<Cue>): List<Cue> = cues.mapIndexed { i, c ->
        if (c.kind != Cue.Kind.LINE) return@mapIndexed c
        val after = cues.subList(i + 1, cues.size).takeWhile { it.kind != Cue.Kind.LINE }
        val next = cues.getOrNull(i + 1 + after.size)
        val interrupted = next != null && (opensInterrupting(next) || after.any { it.kind == Cue.Kind.DIRECTION && INTERRUPTS.containsMatchIn(it.text) })
        if (interrupted || TRAILS_OFF.containsMatchIn(c.text)) c.copy(cutShort = true) else c
    }

    private fun line(l: Item.Line, mine: Set<CharacterId>, doc: ScriptDocument): Cue {
        val speakers = l.speaker.members.toList()
        val asides = l.parentheticals.filter { it.start in 0 until it.end && it.end <= l.text.length }.map { it.start until it.end }
        val group = (l.speaker.resolution as? tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup)?.let { doc.group(it.group) }
            ?.let { g -> GroupVoice(g.voiceId, g.voiceMode == tech.dukedigital.linewise.model.GroupVoiceMode.CHORUS) }
        return Cue(l.id, Cue.Kind.LINE, l.text, speakers, speakers.filter { it in mine }.toSet(), l.sung == SungState.SUNG, asides, group = group, split = l.split)
    }

    private fun range(items: List<Item>, scope: RehearsalScope): Pair<Int, Int> = when (scope) {
        RehearsalScope.WholeScript, is RehearsalScope.InSection -> 0 to items.size
        is RehearsalScope.FromHeading -> {
            val start = items.indexOfFirst { it.id == scope.heading }
            if (start < 0) 0 to items.size else {
                val level = (items[start] as Item.Heading).level
                val end = (start + 1 until items.size).firstOrNull { i ->
                    val h = items[i] as? Item.Heading
                    h != null && rank(h.level) <= rank(level)
                } ?: items.size
                start to end
            }
        }
    }

    private fun rank(l: HeadingLevel) = when (l) { HeadingLevel.ACT -> 0; HeadingLevel.SCENE -> 1; HeadingLevel.SONG -> 2 }

    /** The text shown for the user's line in Hidden mode. */
    fun mask(text: String, level: MaskLevel): String = when (level) {
        MaskLevel.BLANK -> text.map { if (it.isLetterOrDigit()) '_' else it }.joinToString("").replace(Regex("_+"), "___")
        MaskLevel.FIRST_LETTERS -> Regex("""([\p{L}\p{N}])([\p{L}\p{N}'’]*)""").replace(text) { m -> m.groupValues[1] + "_".repeat(m.groupValues[2].length.coerceAtMost(1)) }
        MaskLevel.FIRST_WORDS -> {
            val words = text.split(' ')
            val keep = (words.size / 4).coerceIn(1, 3)
            words.take(keep).joinToString(" ") + if (words.size > keep) " …" else ""
        }
    }
}
