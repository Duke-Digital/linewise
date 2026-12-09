package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.Box
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.Group
import tech.dukedigital.linewise.model.GroupId
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.ImportFlag
import tech.dukedigital.linewise.model.ImportInfo
import tech.dukedigital.linewise.model.InfoBlock
import tech.dukedigital.linewise.model.InfoBlockKind
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.model.SourceRef
import tech.dukedigital.linewise.model.Span
import tech.dukedigital.linewise.model.SpeakerRef
import tech.dukedigital.linewise.model.SungState

/** A block of lines printed together, separated from its neighbours by extra space or an indent change. */
class Paragraph(
    val lines: List<TextLine>,
    val firstOnPage: Boolean,
    /** Side-by-side lanes: the whole block is one paragraph, read lane by lane (see [Lanes]). */
    val lanes: LaneBlock? = null,
    /** Split off the speech before it as an unbracketed direction (see [DirectionIndent.splitTrailingDirection]). */
    val splitDirection: Boolean = false,
    /** Notes a marked source attaches to this element (Fountain's notes and synopses), kept out of its text. */
    val notes: List<String> = emptyList(),
) {
    val page: PageWords get() = lines.first().page
    val text: String = joinLines(lines.map { it.text })
    val italicShare: Float? = share { it.italicShare }
    val boldShare: Float? = share { it.boldShare }

    private fun share(pick: (TextLine) -> Float?): Float? {
        val v = lines.map(pick)
        if (v.any { it == null }) return null
        return v.filterNotNull().average().toFloat()
    }

    fun sources(): List<SourceRef> = lines.groupBy { it.page.id }.map { (id, ls) ->
        SourceRef(id, Box(ls.minOf { it.x0 }, ls.minOf { it.y0 }, ls.maxOf { it.x1 }, ls.maxOf { it.y1 }), ls.first().page.skew)
    }
}

/** Joins printed lines into running text, rejoining words hyphenated across a line break. */
internal fun joinLines(lines: List<String>): String = buildString {
    for (l in lines) {
        val t = l.trim()
        if (t.isEmpty()) continue
        if (isEmpty()) { append(t); continue }
        val hyphenated = endsWith("-") && !endsWith(" -") && t.first().isLowerCase()
        if (!hyphenated) append(' ')
        append(t)
    }
}

/**
 * The import pipeline in shared code: word boxes in, structured script out.
 */
class ScriptImporter(private val ids: IdGenerator = IdGenerator.Random) {

    fun import(raw: DocumentWords): ImportResult {
        val doc = cleanOcr(raw)
        val textPages = doc.pages.filter { it.kind == PageKind.TEXT || it.kind == PageKind.OCR }
        // A marked source (Fountain) says what each word is: no headers to remove, no paragraphs or cues to guess.
        val marked = Marked.isMarked(textPages)
        val furniture = if (marked) FurnitureResult(emptyList(), emptyMap(), emptyMap()) else Furniture.remove(textPages.map { Layout.lines(it) })
        val order = PageOrder.check(doc.pages.map { it.id }, furniture.printedNumbers)
        val paragraphs = if (marked) Marked.paragraphs(textPages) else paragraphs(furniture.pages)

        val conventions = when {
            marked -> Conventions.marked(screenplay = paragraphs.any { Marked.mark(it)?.role == Role.SCENE })
            else -> Conventions.detect(paragraphs, Screenplay.detect(paragraphs))
        }
        val bounds = if (marked) Marked.bounds(paragraphs) else Bounds.find(paragraphs, conventions)

        val front = if (bounds != null) paragraphs.subList(0, bounds.first) else paragraphs
        val body = if (bounds != null) paragraphs.subList(bounds.first, bounds.last + 1) else emptyList()
        val back = if (bounds != null) paragraphs.subList(bounds.last + 1, paragraphs.size) else emptyList()

        val frontBlocks = Metadata.blocks(front)
        // A cast list printed as bare names runs together into paragraphs: read those a line at a time.
        val tableLines = frontBlocks.firstOrNull { it.kind == InfoBlockKind.CAST_TABLE }?.paragraphs?.flatMap { p ->
            // Side by side on a line ("FROG    SQUIRREL 1": a role and the role its actor doubles), each name is an entry.
            if (p.lines.all { l -> l.segments.all { Cues.isCapsName(it.text.trimEnd(':')) } }) p.lines.flatMap { l -> l.segments.map { it.text to it.x0 } }
            else listOf(p.text to p.lines.first().x0)
        }.orEmpty()
        val table = Cast.parseTable(tableLines.map { it.first }) ?: emptyList()
        val tableGroups = Cast.tableGroups(tableLines)

        val cueCounts = HashMap<String, Int>()
        for (p in body) {
            // A heading ("MUSIC 2: Happy Holiday") is not a cue, as the walker will find.
            if (Structure.headingLevel(p.text.trim()) != null || (p.lines.size == 1 && Structure.isQuotedTitle(p.lines[0]))) continue
            // A bracketed cue ("(ALMA)") says who carries on: it names someone who speaks elsewhere, never a new character.
            conventions.cue(p)?.takeIf { it.style != CueStyle.PAREN }?.let { cueCounts[it.name] = (cueCounts[it.name] ?: 0) + 1 }
        }
        // Each lane's cue names its own speaker.
        for (p in body) p.lanes?.lanes?.forEach { l -> val n = Cues.normaliseName(l.label); cueCounts[n] = (cueCounts[n] ?: 0) + 1 }
        // Mostly OCR'd: allow for names misread many times over.
        val ocr = body.count { it.page.kind == PageKind.OCR } * 2 > body.size
        val cast = Cast.discover(table, cueCounts, ocr)
        val characters = cast.characters.map {
            Character(
                id = CharacterId(ids.next()), name = it.name, aliases = it.aliases,
                // A marked source names its characters outright: none is a guess.
                description = it.description, status = if (marked) CharacterStatus.CONFIRMED else it.status,
            )
        }

        val format = if (marked) markedFormat(body) else detectFormat(body, doc, conventions.screenplay)
        val directionIndent = if (marked) null else DirectionIndent.learn(body)
        val walker = BodyWalker(ids, conventions, cast, characters, format, directionIndent)
        val walkedBody = if (directionIndent == null) body else body.flatMap { directionIndent.splitTrailingDirection(it, characters) }
        walkedBody.forEach(walker::accept)

        // A character who never speaks was a misread cue ("MUSIC 2:", a sound effect) unless a cast list names them.
        val tableNames = table.map { it.name }.toSet()
        val silent = characters.filterIndexed { i, c ->
            walker.lineCount(i) == 0 && c.name !in tableNames && c.aliases.none { it in tableNames }
        }.map { it.id }.toSet()
        val kept = characters.filter { it.id !in silent }
        val walked = if (silent.isEmpty()) walker.items else walker.items.map { item ->
            if (item is Item.Direction && item.mentions.any { it in silent }) item.copy(mentions = item.mentions - silent) else item
        }
        // Groups the cast list defines ("THE QUARTET:" over its members): their cue is spoken by the members, as
        // "Change to…" would make it, and the group's own name leaves the cast.
        val groups = mutableListOf<Group>()
        var grouped = walked
        var castAfter = kept
        for ((name, memberNames) in tableGroups) {
            val holder = cast.find(name)?.let { characters[it.first] }?.takeIf { it in castAfter } ?: continue
            val members = memberNames.mapNotNull { m -> cast.find(m)?.let { characters[it.first] } }.filter { it in castAfter && it != holder }
            if (members.size < 2) continue
            val g = Group(GroupId(ids.next()), holder.name, members.map { it.id }.toSet(), aliases = (holder.aliases + name) - holder.name)
            groups += g
            grouped = grouped.map { Editor.toGroupItem(it, holder.id, g) ?: it }
            castAfter = castAfter - holder
        }
        val gone = (characters - castAfter.toSet()).map { it.id }.toSet()
        val songTitles = cleanSongTitles(grouped, paragraphs, castAfter)
        val infoBlocks = (frontBlocks + Metadata.blocks(back)).map { it.toInfoBlock() }
        val review = buildList {
            characters.forEachIndexed { i, c ->
                if (c.status == CharacterStatus.PROVISIONAL && c.id !in gone) {
                    add(ReviewEntry.ProvisionalCharacter(c.id, walker.lineCount(i), walker.firstLine(i)))
                }
            }
            addAll(walker.review.filterNot { e -> e is ReviewEntry.LowConfidenceCue && e.resolvedTo in gone })
            if (order.reordered || order.missingNumbers.isNotEmpty() || order.duplicateNumbers.isNotEmpty()) {
                add(ReviewEntry.PageOrderIssue(order))
            }
            doc.pages.filter { it.kind == PageKind.BLANK }.map { it.id }.takeIf { it.isNotEmpty() }
                ?.let { add(ReviewEntry.PagesWithoutText(it)) }
            doc.pages.filter { it.kind == PageKind.MUSIC }.map { it.id }.takeIf { it.isNotEmpty() }
                ?.let { add(ReviewEntry.MusicPagesSkipped(it)) }
        }
        val bodyPages = if (body.isEmpty()) null else
            (body.first().page.fileIndex + 1)..(body.last().lines.last().page.fileIndex + 1)
        return ImportResult(
            title = doc.title ?: titleFrom(doc.sourceName),
            format = format,
            characters = castAfter,
            groups = groups,
            // A line's "as imported" text is its final text: speeches joined across page breaks are kept
            // whole, so reverting an edit restores all of it and a re-import can match it.
            items = songTitles.map { if (it is Item.Line && it.original != null) it.copy(original = it.original.copy(text = it.text)) else it },
            infoBlocks = infoBlocks,
            review = review,
            notes = walker.notes.filterKeys { id -> songTitles.any { it.id == id } },
            report = ImportReport(
                pages = doc.pages.size,
                pagesWithText = textPages.count { it.words.isNotEmpty() },
                bodyPages = bodyPages,
                cueStyles = conventions.styleCounts,
                boldCues = conventions.requireBold,
                furnitureRemoved = furniture.removed,
            ),
        )
    }

    /** Tidies song heading titles against the script's own words (see [SongHeadings]). */
    private fun cleanSongTitles(items: List<Item>, paragraphs: List<Paragraph>, characters: List<Character>): List<Item> {
        val songs = items.filterIsInstance<Item.Heading>().filter { it.level == HeadingLevel.SONG }
        if (songs.isEmpty()) return items
        val vocab = paragraphs.flatMap { SongHeadings.words(it.text) }.groupingBy { it }.eachCount()
        val headingWords = songs.flatMap { SongHeadings.words(it.title) }.groupingBy { it }.eachCount()
        val names = characters.flatMap { SongHeadings.words(it.name) }.toSet()
        val cleaned = SongHeadings.agree(songs.map { SongHeadings.clean(it.title, vocab, headingWords, names) }, vocab)
        val byId = songs.map { it.id }.zip(cleaned).toMap()
        return items.map { if (it is Item.Heading && it.id in byId) it.copy(title = byId.getValue(it.id)) else it }
    }

    /** OCR text clean-up that needs no image: stray letters the recogniser invents (see [OcrWords.plainLetters]). */
    private fun cleanOcr(doc: DocumentWords): DocumentWords {
        if (doc.pages.none { it.kind == PageKind.OCR }) return doc
        return doc.copy(pages = doc.pages.map { p ->
            if (p.kind != PageKind.OCR) p else p.copy(words = p.words.map { w -> w.copy(text = OcrWords.plainLetters(w.text)) })
        })
    }

    /** Paragraphs and conventions as the importer sees them, for the harness. */
    fun debugParagraphs(raw: DocumentWords): Pair<List<Paragraph>, Conventions> {
        val doc = cleanOcr(raw)
        val textPages = doc.pages.filter { it.kind == PageKind.TEXT || it.kind == PageKind.OCR }
        val paragraphs = paragraphs(Furniture.remove(textPages.map { Layout.lines(it) }).pages)
        return paragraphs to Conventions.detect(paragraphs, Screenplay.detect(paragraphs))
    }

    /** Splits each page's lines into paragraphs at extra vertical space, an outdent, or a line opening a bracket. */
    private fun paragraphs(pages: List<List<TextLine>>): List<Paragraph> {
        val pitch = linePitch(pages)
        // Names printed often enough on lines of their own to be cues: a lane can hand over to one of them
        // mid-column (Jekyll and Hyde: "EMMA" under DANVERS's lines).
        // Not repeated lyric lines ("RELAX,", "HAPPY HOLIDAY!"): names end without punctuation and are short.
        val names = pages.flatten().filter { l ->
            l.segments.size == 1 && Cues.isCapsName(l.text) && !Regex("""[,.!?;:]$""").containsMatchIn(l.text.trim()) && l.text.trim().split(' ').size <= 3
        }
            .groupingBy { it.text.trim() }.eachCount().filterValues { it >= 4 }.keys
        // Names that open lines as "NAME. speech": typed plays run one-line exchanges together with no gap (as in
        // a typed copy of The Man from Earth). Only where the script is written that way, and only names seen twice.
        val periodCounts = pages.flatten().mapNotNull { periodCue(it.text) }.groupingBy { it }.eachCount()
        val periodCues = if (periodCounts.values.sum() < 8) emptySet() else periodCounts.filterValues { it >= 2 }.keys
        val out = mutableListOf<Paragraph>()
        for (lines in pages) {
            var cur = mutableListOf<TextLine>()
            var first = true
            fun flush() {
                if (cur.isNotEmpty()) out += Paragraph(cur, first)
                first = false
                cur = mutableListOf()
            }
            for (part in Lanes.carve(lines, pitch, names)) {
                if (part is LaneBlock) {
                    flush()
                    out += Paragraph(part.rows, first, part)
                    first = false
                    continue
                }
                val l = part as TextLine
                val prev = cur.lastOrNull()
                if (prev != null) {
                    val gap = l.y1 - prev.y1
                    val outdent = l.x0 < prev.x0 - 10f
                    // A big step in (speech at the margin, then lyrics at the lyric indent) is a new paragraph.
                    // Hanging indents of a speech's continuation lines are much smaller (about 25).
                    val stepIn = l.x0 > prev.x0 + 60f
                    val opensBracket = (l.text.startsWith("(") || l.text.startsWith("[")) && kotlin.math.abs(l.x0 - prev.x0) > 15f
                    // And the other way: a whole direction on one line ("(A cappella a la chorale)"), then lyrics at
                    // their own indent. Scans carry no italics to tell them apart.
                    val closedBracket = cur.size == 1 && Regex("""^[(\[].*[)\]]$""").matches(prev.text.trim()) &&
                        kotlin.math.abs(l.x0 - prev.x0) > 15f
                    // OCR boxes grow with apostrophes and commas ("CAN'T" 15.3 tall over a 10.2 line), so scans need more.
                    val ratio = if (l.italicShare == null) 1.6f else 1.35f
                    val sizeChange = l.height > prev.height * ratio || prev.height > l.height * ratio
                    // 1.3: lyrics are often spaced a little wider than speech (Frog and Toad: 22.3 against 18.6).
                    // An unnumbered song title ("“In His Eyes”") is a paragraph of its own, even with the cue right under it.
                    // Set tight with no gap between them (Newsies JR's song intros: "(RACE … enters …)" / "RACE: Hey,
                    // Albert…" / "ALBERT: Hey, Race!"): a line opening with an inline cue after a finished one.
                    val cueOpens = (startsInlineCue(l.text) || periodCue(l.text) in periodCues) && ENDS_SENTENCE.containsMatchIn(prev.text.trim())
                    if (gap > pitch * 1.3f || outdent || stepIn || opensBracket || closedBracket || sizeChange || cueOpens || Structure.isQuotedTitle(prev) || Structure.isQuotedTitle(l)) flush()
                }
                cur += l
            }
            flush()
        }
        return out
    }

    private val INLINE_CUE = Regex("""^([A-Z][A-Z0-9 .'’&-]{1,30}):\s+\S""")
    private val PERIOD_CUE = Regex("""^([A-Z][A-Z0-9 '’&-]{1,30}?)(?:\.| \(cont[’']?d\.?\))\s+\S""")
    /** "DR. GRUBER enters": a title, not a cue. */
    private val TITLES = setOf("MR", "MRS", "MS", "MISS", "DR", "ST", "PROF", "REV", "SGT", "CAPT", "LT", "COL", "GEN", "MME", "MLLE", "MT")
    private val ENDS_SENTENCE = Regex("""[.!?…)\]”"]$""")

    /** The name opening "NAME. speech" or "NAME (cont'd) speech", if it could be a cue. */
    private fun periodCue(t: String): String? =
        PERIOD_CUE.find(t.trim())?.groupValues?.get(1)?.trim()?.takeIf { Cues.isCapsName(it) && Cues.normaliseName(it) !in Cues.notNames && it !in TITLES }

    private fun startsInlineCue(t: String): Boolean =
        INLINE_CUE.find(t.trim())?.groupValues?.get(1)?.let { Cues.isCapsName(it) && Cues.normaliseName(it) !in Cues.notNames } ?: false

    /**
     * The normal distance between lines inside a paragraph: the smallest gap that occurs often.
     * A percentile is not enough: a page of one-line exchanges has more paragraph gaps than line gaps.
     */
    private fun linePitch(pages: List<List<TextLine>>): Float {
        val height = pages.flatten().map { it.height }.median().takeIf { it > 0f } ?: 10f
        val gaps = pages.flatMap { ls -> ls.zipWithNext { a, b -> b.y1 - a.y1 } }.filter { it >= 0.9f * height }.sorted()
        // Lines inside a paragraph are at most about 2.5 text-heights apart (OCR boxes are short, so not less).
        // The cap matters when a document has no wrapped lines at all, where the most common gap is the one
        // between speeches.
        val cap = 2.5f * height
        if (gaps.isEmpty()) return cap
        val needed = maxOf(3, (gaps.size * 0.1).toInt())
        // The middle of the first frequent cluster, not its lower edge.
        val start = gaps.firstOrNull { g -> gaps.count { kotlin.math.abs(it - g) <= g * 0.1f } >= needed } ?: gaps[gaps.size / 5]
        val frequent = gaps.filter { it >= start && it <= start * 1.2f }.median()
        return minOf(frequent, cap)
    }

    /** A marked source's format: lyrics make a musical, scene headings a screenplay. */
    private fun markedFormat(body: List<Paragraph>): ScriptFormat {
        val roles = body.flatMap { p -> p.lines.mapNotNull { it.words.first().mark?.role } }.toSet()
        return when {
            Role.LYRIC in roles || Role.SONG in roles -> ScriptFormat.MUSICAL
            Role.SCENE in roles -> ScriptFormat.SCREENPLAY
            else -> ScriptFormat.PLAY
        }
    }

    private fun detectFormat(body: List<Paragraph>, doc: DocumentWords, screenplay: Boolean): ScriptFormat {
        if (doc.pages.any { it.kind == PageKind.MUSIC }) return ScriptFormat.MUSICAL
        val sings = body.count { Regex("""\b(sings?|singing|sung)\b""", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
        if (sings >= 3) return ScriptFormat.MUSICAL
        // Numbered songs (Jekyll and Hyde, MTI edition: "4. I Need to Know", and no stage direction says "sings").
        val songs = body.count { Structure.headingLevel(it.text.trim()) == HeadingLevel.SONG || (it.lines.size == 1 && Structure.isQuotedTitle(it.lines[0])) }
        if (songs >= 3) return ScriptFormat.MUSICAL
        val sluglines = body.count { Regex("""^(INT|EXT)\.\s""").containsMatchIn(it.text) }
        if (sluglines >= 3 || screenplay) return ScriptFormat.SCREENPLAY
        return ScriptFormat.PLAY
    }

    private fun titleFrom(sourceName: String): String {
        val small = setOf("a", "an", "and", "as", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "with")
        val words = sourceName.substringBeforeLast('.').replace(Regex("[_\\-]+"), " ").trim().split(Regex("\\s+"))
        return words.mapIndexed { i, w ->
            val lw = w.lowercase()
            if (i > 0 && lw in small) lw else lw.replaceFirstChar { it.uppercase() }
        }.joinToString(" ")
    }
}

/** Document-wide cue conventions. */
class Conventions private constructor(
    val styleCounts: Map<CueStyle, Int>,
    /** Cues in this document are bold: a non-bold candidate is not a cue. */
    val requireBold: Boolean,
    /** Whole-line cues are the main convention, so a lone caps name is a cue. */
    val wholeLine: Boolean,
    val geometry: CueGeometry?,
    /** Sung text is printed in capitals: a speech in capitals is sung, one in mixed case spoken. */
    val capsSung: Boolean,
    /** Names that open two or more paragraphs as cues. */
    private val recurring: Set<String> = emptySet(),
    /** The usual height of a line of text. */
    private val textHeight: Float = 0f,
    /** The document is a screenplay ([Screenplay]): cues on their own lines, extensions allowed, action at the margin. */
    val screenplay: Boolean = false,
    /**
     * In a screenplay, paragraphs starting left of this are action, not speech: halfway between the action margin and
     * the dialogue's indent. Null when the two are not clearly apart.
     */
    val actionLimit: Float? = null,
    /** A marked source (Fountain): cues are its CHARACTER lines and nothing else. */
    val marked: Boolean = false,
    /** Names cued inline ("TOM: …") two or more times: alone on a line, such a name is a cue even where inline cues rule. */
    private val inlineNames: Set<String> = emptySet(),
) {
    /** The paragraph goes on under its first line as speech does: mixed case or a parenthetical, not another name. */
    private fun speechBelow(p: Paragraph): Boolean {
        val next = p.lines.getOrNull(1)?.text?.trim() ?: return false
        return next.startsWith("(") || !isCaps(next)
    }

    /** Set far larger than the text around it: a display title ("CARRYING THE BANNER" at 28.7 against 11). */
    fun isDisplay(l: TextLine): Boolean = textHeight > 0f && l.height > textHeight * 1.8f

    fun cue(p: Paragraph): CueMatch? {
        if (p.lanes != null) return null
        if (marked) return Marked.cue(p)
        var first = p.lines.first()
        var m = Cues.parse(first.text, first.words, screenplay)
        if (m == null) {
            // "oe          YOUNG FROG": a short fragment far out in the margin, then the name. Judge the name alone.
            val trimmed = withoutSpeck(first) ?: return null
            m = Cues.parse(trimmed.text, trimmed.words, screenplay) ?: return null
            first = trimmed
        }
        if (requireBold && m.bold == false) return null
        if (m.style == CueStyle.WHOLE_LINE) {
            if (!wholeLine && !m.continued && !(Cues.normaliseName(m.name) in inlineNames && speechBelow(p))) return null
            // Cues are printed at text size; a title in capitals is not one.
            if (isDisplay(first)) return null
            // A lyric line in capitals looks like a name; it is not where cues are printed.
            if (geometry != null && !geometry.accepts(first)) return null
        } else if (wholeLine && geometry != null && geometry.startsAtBodyIndent(first) && !colonThenSpeech(first.text, m)) {
            // In a script with cues on their own lines, "I LOOK FUNNY IN. A BATHING SUIT" is a lyric with a stray period.
            return null
        }
        return m
    }

    /**
     * "JACK: Morning, Miss.": a colon after the name and speech in mixed case is no caps lyric, even at the speech
     * margin of a script whose cues are mostly on their own lines (Newsies JR's scenes inside songs). Only a name
     * printed as a cue more than once: "(TIME: … / SCRIM RISES: The interior…" is a direction (The Music Man).
     */
    private fun colonThenSpeech(t: String, m: CueMatch): Boolean =
        m.name in recurring && t.trim().startsWith(m.printed.trim() + ":") && m.rest.any { it.isLowerCase() } && !isCaps(m.rest)

    private fun withoutSpeck(l: TextLine): TextLine? {
        if (l.segments.size < 2 || l.segments.first().text.length > 3) return null
        val rest = l.segments.drop(1)
        return TextLine(l.page, rest.flatMap { it.words }, rest)
    }

    companion object {
        /** The conventions of a marked source: whole-line cues, named outright. */
        fun marked(screenplay: Boolean) = Conventions(emptyMap(), requireBold = false, wholeLine = true, geometry = null, capsSung = false, screenplay = screenplay, marked = true)

        fun detect(all: List<Paragraph>, screenplay: Boolean = false): Conventions {
            val paragraphs = all.filter { it.lanes == null }
            val firsts = paragraphs.map { it.lines.first() }
            val parsed = firsts.map { Cues.parse(it.text, it.words, screenplay) }
            val inline = parsed.filterNotNull().filter { it.style == CueStyle.INLINE || it.style == CueStyle.INLINE_CONTINUED }
            val withStyle = inline.filter { it.bold != null }
            val requireBold = withStyle.size >= 10 && withStyle.count { it.bold == true } >= 0.8 * withStyle.size

            val wholeCandidates = firsts.filterIndexed { i, _ -> parsed[i]?.style == CueStyle.WHOLE_LINE }
            val allLines = paragraphs.flatMap { it.lines }
            val geometry = CueGeometry.learn(wholeCandidates, allLines)
            val whole = wholeCandidates.count { geometry?.accepts(it) ?: true }
            val wholeLine = whole > inline.size

            // Speech paragraphs right after a whole-line cue: is a minority of them printed in capitals?
            val speech = (0 until paragraphs.size - 1).filter { i ->
                val c = parsed[i]
                c != null && c.style == CueStyle.WHOLE_LINE && (geometry?.accepts(firsts[i]) ?: true) &&
                    !paragraphs[i + 1].text.startsWith("(")
            }.map { paragraphs[it + 1].text }
            val capsShare = speech.count(::isCaps).toFloat() / speech.size.coerceAtLeast(1)
            val capsSung = wholeLine && speech.size >= 10 && capsShare in 0.08f..0.9f

            val counts = buildMap {
                parsed.filterNotNull().groupingBy { it.style }.eachCount().forEach { (k, v) -> put(k, v) }
                put(CueStyle.WHOLE_LINE, whole)
            }
            val recurring = parsed.filterNotNull().groupingBy { it.name }.eachCount().filterValues { it >= 2 }.keys
            // Where speech starts after a cue, against where the page's text starts: action sits at the margin.
            val actionLimit = if (!screenplay) null else {
                val speechStarts = (0 until paragraphs.size - 1).filter { i ->
                    parsed[i]?.style == CueStyle.WHOLE_LINE && (geometry?.accepts(firsts[i]) ?: true) && paragraphs[i].lines.size == 1
                }.mapNotNull { i -> paragraphs[i + 1].lines.firstOrNull { !it.text.trimStart().startsWith("(") }?.x0 }
                val margin = firsts.map { it.x0 }.sorted().let { xs -> xs.getOrNull((xs.size - 1) / 10) }
                val speechX = speechStarts.takeIf { it.size >= 2 }?.median()
                if (margin == null || speechX == null || speechX - margin < 25f) null else (margin + speechX) / 2
            }
            val inlineNames = inline.groupingBy { Cues.normaliseName(it.name) }.eachCount().filterValues { it >= 2 }.keys
            return Conventions(counts, requireBold, wholeLine, geometry, capsSung, recurring, allLines.map { it.height }.median(), screenplay, actionLimit, inlineNames = inlineNames)
        }

        fun isCaps(t: String): Boolean {
            val letters = t.filter { it.isLetter() }
            return letters.length >= 4 && letters.count { it.isUpperCase() } >= 0.9 * letters.length
        }
    }
}

/**
 * Where whole-line cues sit on the page (cues have consistent geometry).
 *
 * Positions are measured from each page's left margin, because scans shift from page to page. The margin
 * guess (the 10th-percentile line start) is wrong on pages without speech, such as a page of lyrics, so
 * where names of different widths share a centre on a page, that centre is used directly: centred names
 * share a centre whatever their length, while left-aligned lyrics do not.
 */
class CueGeometry private constructor(
    private val margins: Map<String, Float>,
    private val useCentre: Boolean,
    private val ref: Float,
    /** Left indents shared by many non-cue lines (speech, lyrics), relative to the margin. */
    private val bodyIndents: List<Float>,
    /** Pages whose cue centre was measured directly. */
    private val measuredCentres: Map<String, Float>,
) {
    /** One line's measurements, for the harness's cue-debugging output. */
    fun explain(l: TextLine): String {
        val m = margins[l.page.id]
        return "margin=%.0f measured=%s ref=%.0f indents=%s x0rel=%.0f centre=%.0f".format(
            m ?: -1f, measuredCentres[l.page.id]?.let { "%.0f".format(it) } ?: "-", ref,
            bodyIndents.map { it.toInt() }, l.x0 - (m ?: 0f), (l.x0 + l.x1) / 2,
        )
    }

    fun accepts(l: TextLine): Boolean {
        val margin = margins[l.page.id] ?: return true
        if (!useCentre) return kotlin.math.abs(l.x0 - margin - ref) <= TOLERANCE
        val measured = measuredCentres[l.page.id]
        val (x0, x1) = core(l)
        val centre = (x0 + x1) / 2
        val ok = if (measured != null) kotlin.math.abs(centre - measured) <= MEASURED_TOLERANCE
        else kotlin.math.abs(centre - margin - ref) <= TOLERANCE
        if (!ok) return false
        // A long lyric line can land on the centre by chance; it still starts at a lyric indent.
        return !startsAtBodyIndent(l)
    }

    /** Horizontal extent without OCR specks, which would shift the centre of "TOAD |". */
    private fun core(l: TextLine): Pair<Float, Float> {
        val ws = l.words.filterNot { Cues.isNoise(it.text) }.ifEmpty { l.words }
        return ws.first().x0 to ws.maxOf { it.x1 }
    }

    /** The line starts where speech or lyrics start, checked against the margin guess and the margin implied by a measured centre. */
    fun startsAtBodyIndent(l: TextLine): Boolean {
        if (!useCentre) return false
        val margin = margins[l.page.id] ?: return false
        val x0 = core(l).first
        val lefts = listOfNotNull(margin, measuredCentres[l.page.id]?.let { it - ref })
        return lefts.any { left -> bodyIndents.any { kotlin.math.abs(x0 - left - it) <= 12f } }
    }

    companion object {
        private const val TOLERANCE = 30f
        // List cues ("TOAD, M. FROG, F. FROG & Y. FROG") wander more than single names; lyrics are still
        // stopped by the indent check.
        private const val MEASURED_TOLERANCE = 25f

        fun learn(candidates: List<TextLine>, allLines: List<TextLine>): CueGeometry? {
            if (candidates.size < 10) return null
            val guesses = allLines.groupBy { it.page.id }.mapValues { (_, ls) ->
                ls.map { it.x0 }.sorted().let { it[it.size / 10] }
            }
            val margins = settleMargins(guesses)
            fun rel(l: TextLine, centre: Boolean): Float {
                val left = margins.getValue(l.page.id)
                return if (centre) (l.x0 + l.x1) / 2 - left else l.x0 - left
            }
            fun mode(vs: List<Float>): Pair<Float, Int> {
                val best = vs.groupingBy { (it / 8f).toInt() }.eachCount().maxBy { it.value }
                val centre = vs.filter { kotlin.math.abs(it - (best.key * 8f + 4f)) <= TOLERANCE }.median()
                return centre to vs.count { kotlin.math.abs(it - centre) <= TOLERANCE }
            }
            val (c, cHits) = mode(candidates.map { rel(it, true) })
            val (x, xHits) = mode(candidates.map { rel(it, false) })
            // Prefer centring: lyrics share a left indent, so a left-indent mode can be the lyrics, not the cues.
            // But short names ("BOB", "PHIL") put flush-left cues' centres close together too, so also ask which
            // edge really lines up: flush-left names share a left edge to the point, centred ones a centre. Lyrics
            // are kept out of the left count because they start where speech starts.
            val speechStarts = allLines.filter { !isCapsLine(it.text) }
                .map { ((it.x0 - margins.getValue(it.page.id)) / 10f).toInt() }
                .groupingBy { it }.eachCount().let { m -> m.filter { it.value * 20 >= m.values.sum() }.keys }
            val lefts = candidates.map { rel(it, false) }.filter { v -> speechStarts.none { kotlin.math.abs(v - (it * 10f + 5f)) <= 10f } }
            val xTight = tight(lefts)
            val cTight = tight(candidates.map { rel(it, true) })
            // Most direct of all: names that recur (cues repeat; stray lyric lines mostly do not), each taken once at its
            // usual position. Flush-left names share a left edge while their centres move with their length; centred
            // names the other way round. Decides when one spread is clearly the smaller (Jekyll and Hyde: speech
            // starts at the cue edge, so the left count above has nothing to go on).
            val byEdge = edgeSpreads(candidates, margins)
            val useCentre = when {
                byEdge != null && byEdge.first * 2 < byEdge.second -> false
                byEdge != null && byEdge.second * 2 < byEdge.first -> true
                else -> cHits * 3 >= xHits * 2 && xTight <= cTight * 2
            }
            val ref = if (useCentre) c else x

            // Indents of lines that are clearly not cues, relative to the margin guess on pages with speech.
            val failing = allLines.filter { l ->
                val left = margins.getValue(l.page.id)
                val v = if (useCentre) (l.x0 + l.x1) / 2 - left else l.x0 - left
                kotlin.math.abs(v - ref) > TOLERANCE
            }.map { it.x0 - margins.getValue(it.page.id) }
            val indents = failing.groupingBy { (it / 10f).toInt() }.eachCount()
                .filter { it.value >= maxOf(5, failing.size / 20) }.keys.map { it * 10f + 5f }
            val measured = HashMap<String, Float>()
            if (useCentre) {
                for ((page, all) in candidates.groupBy { it.page.id }) {
                    val margin = margins.getValue(page)
                    // Lyrics start at a lyric indent; they must not vote on where the names are centred.
                    val cs = all.filter { c -> indents.none { kotlin.math.abs(c.x0 - margin - it) <= 12f } }
                    if (cs.isEmpty()) continue
                    val predicted = margin + ref
                    val best = cs.map { cand ->
                        val centre = (cand.x0 + cand.x1) / 2
                        val support = cs.filter { kotlin.math.abs((it.x0 + it.x1) / 2 - centre) <= 6f }
                        val widths = support.map { ((it.x1 - it.x0) / 15f).toInt() }.distinct().size
                        // Two names taking turns ("EMMA", "DANVERS", four or more cues between them) are as sure as three.
                        Triple(centre, if (widths == 2 && support.size >= 4) 3 else widths, -kotlin.math.abs(centre - predicted))
                    }.maxWith(compareBy({ it.second }, { it.third }))
                    // Three names of different widths on one centre: certain enough to override the margin guess.
                    if (best.second >= 3) measured[page] = support(cs, best.first)
                }
            }
            return CueGeometry(margins, useCentre, ref, if (useCentre) indents else emptyList(), measured)
        }

        /**
         * A page of nothing but lyrics has its margin guess at the lyric indent, which lines the lyrics up with
         * the cues. A text layer does not drift from page to page as a scan does, so when most pages agree on
         * their margin, a page whose guess sits further right is given the shared margin. Scans keep their own.
         */
        private fun settleMargins(guesses: Map<String, Float>): Map<String, Float> {
            if (guesses.size < 5) return guesses
            val bins = guesses.values.groupingBy { (it / 3f).toInt() }.eachCount()
            val common = bins.filter { it.value * 7 >= guesses.size }.keys.map { b ->
                guesses.values.filter { (it / 3f).toInt() == b }.median()
            }
            val covered = guesses.values.count { g -> common.any { kotlin.math.abs(g - it) <= 3f } }
            if (common.isEmpty() || covered * 10 < guesses.size * 7) return guesses
            return guesses.mapValues { (_, g) ->
                if (common.any { kotlin.math.abs(g - it) <= 3f }) g
                else common.filter { it < g }.minOrNull() ?: g
            }
        }

        /**
         * Spread of left edges and of centres across distinct recurring names (each name at its median position,
         * relative to its page's margin), or null with fewer than three such names.
         */
        private fun edgeSpreads(candidates: List<TextLine>, margins: Map<String, Float>): Pair<Float, Float>? {
            val named = candidates.groupBy { Cues.normaliseName(it.text) }.filterValues { it.size >= 3 }
            if (named.size < 3) return null
            val lefts = named.values.map { ls -> ls.map { it.x0 - margins.getValue(it.page.id) }.median() }
            val centres = named.values.map { ls -> ls.map { (it.x0 + it.x1) / 2 - margins.getValue(it.page.id) }.median() }
            fun spread(vs: List<Float>): Float { val m = vs.median(); return vs.map { kotlin.math.abs(it - m) }.median() + 1f }
            return spread(lefts) to spread(centres)
        }

        /** The most values within a few points of one another. */
        private fun tight(vs: List<Float>): Int {
            val sorted = vs.sorted()
            var best = 0; var j = 0
            for (i in sorted.indices) { while (sorted[i] - sorted[j] > 6f) j++; best = maxOf(best, i - j + 1) }
            return best
        }

        private fun isCapsLine(t: String): Boolean {
            val letters = t.filter { it.isLetter() }
            return letters.isNotEmpty() && letters.count { it.isUpperCase() } >= 0.9 * letters.length
        }

        private fun support(cs: List<TextLine>, centre: Float) =
            cs.map { (it.x0 + it.x1) / 2 }.filter { kotlin.math.abs(it - centre) <= 6f }.median()
    }
}

/** Finds where the script body starts and ends. */
internal object Bounds {
    private val END = Regex("""^(the end|end of (the )?play|final curtain|curtain\.?)\.?$""", RegexOption.IGNORE_CASE)

    fun isEnd(p: Paragraph) = END.matches(p.text.trim())

    /** Headings that start back matter after the script: Newsies JR's "ACTOR'S GLOSSARY", author notes. */
    private val BACK_MATTER = Regex(
        """^(?:(?:(?:ACTOR['’]?S|SHOW|THEATRE|THEATER)\s+)?GLOSSARY|ABOUT THE (?:AUTHORS?|CREATORS|WRITERS|PLAYWRIGHTS?)|""" +
            """BIOGRAPHIES|AUTHORS?['’]? NOTES?|PRODUCTION NOTES|PROP(?:ERTY|S)? LIST|COSTUME PLOT|ACKNOWLEDG(?:E)?MENTS|APPENDIX)$""",
    )

    /** A short heading in capitals that opens back matter. */
    fun isBackMatter(p: Paragraph): Boolean {
        val t = p.text.trim()
        return p.lines.size == 1 && t.length <= 40 && BACK_MATTER.matches(t)
    }

    fun find(paragraphs: List<Paragraph>, conventions: Conventions): IntRange? {
        val cues = paragraphs.map { conventions.cue(it) }
        val counts = cues.filterNotNull().groupingBy { it.name }.eachCount()
        // The first cue whose name recurs: a one-off caps line in the front matter is not the start.
        val firstCue = cues.indices.firstOrNull { i ->
            val c = cues[i]
            c != null && (counts[c.name] ?: 0) >= 2 && !Contents.isContents(paragraphs.getOrNull(i + 1))
        } ?: -1
        if (firstCue < 0) return null
        var start = firstCue
        while (start > 0) {
            val p = paragraphs[start - 1]
            val t = p.text.trim()
            val direction = t.startsWith("(") || t.startsWith("[") || (p.italicShare ?: 0f) >= 0.8f
            if (Structure.headingLevel(t) != null || direction) { start--; continue }
            // A typed play's opening direction has no brackets or italics ("SCENE 1 / The lamp room. Night."):
            // a heading just above one or two plain paragraphs starts the script.
            // Only an act or scene heading, over prose: never a song list's last title above its page number.
            val heading = (start - 1 downTo maxOf(0, start - 3)).firstOrNull {
                Structure.headingLevel(paragraphs[it].text.trim()) in setOf(HeadingLevel.ACT, HeadingLevel.SCENE)
            }
            val prose = heading != null && (heading + 1 until start).all { i ->
                val pt = paragraphs[i].text.trim()
                cues[i] == null && !Contents.isEntry(pt) && pt.count { it.isLowerCase() } >= 10
            }
            if (prose) start = heading!! else break
        }
        // A screenplay starts at "FADE IN:" or its first scene heading, with the action before the first cue.
        if (conventions.screenplay) {
            val opening = (0 until start).firstOrNull { i ->
                val t = paragraphs[i].lines.first().text.trim()
                Screenplay.isSceneHeading(t) || t.uppercase().startsWith("FADE IN")
            }
            if (opening != null) start = opening
        }
        // Front matter can hold cue-like names (song lists by character: "MOUSE / 13. Getta Loada Toad ... 91").
        // If contents entries sit between that start and the first act heading followed by dialogue, the
        // script really begins at the act heading.
        val actStart = paragraphs.indices.firstOrNull { i ->
            i > start && Structure.headingLevel(paragraphs[i].text.trim()) == HeadingLevel.ACT &&
                (i + 1 until minOf(paragraphs.size, i + 16)).count { cues[it] != null } >= 2
        }
        // Only when little real dialogue comes before it: a whole act before it (the first act's heading missed by
        // OCR, say) is script, not front matter.
        if (actStart != null && (start until actStart).count { Contents.isEntry(paragraphs[it].text) } >= 3 &&
            (start until actStart).count { cues[it] != null } < 25
        ) start = actStart
        // An end marker ends the script only when little dialogue follows it: "Curtain" also closes Act One.
        val totalCues = cues.count { it != null }
        val after = IntArray(paragraphs.size + 1).also { a -> for (i in paragraphs.indices.reversed()) a[i] = a[i + 1] + if (cues[i] != null) 1 else 0 }
        val fewAfter = { i: Int -> after[i + 1] < maxOf(5, totalCues / 30) }
        val end = (firstCue until paragraphs.size).firstOrNull { isEnd(paragraphs[it]) && fewAfter(it) } ?: paragraphs.size
        // Back matter's heading is not part of the script; its glossary or notes can look like cues ("actor: A person…").
        val back = (firstCue + 1 until paragraphs.size).firstOrNull { isBackMatter(paragraphs[it]) && after[it + 1] < totalCues / 10 }
        if (back != null && back <= end) return start until back
        // Include the end marker itself in the body so it is not mistaken for back matter.
        return start..minOf(end, paragraphs.size - 1)
    }
}

/** Contents pages and song lists: "12. Getta Loada Toad Part 1 ........ 17". */
internal object Contents {
    private val LEADER = Regex("""(\.{3,}|(\s\.){3,}|…{2,})""")
    private val ENTRY = Regex("""^\d{1,3}[A-Z]?[.,]\s.+\s\d{1,3}$""")

    /** A title ending "Part 2" or "#3" is numbered, not followed by a page number. */
    private val NUMBERED_END = Regex("""\b(Part|No\.?|Number|#)\s*\d{1,3}$""", RegexOption.IGNORE_CASE)

    fun isEntry(t: String) = LEADER.containsMatchIn(t) || (ENTRY.matches(t.trim()) && !NUMBERED_END.containsMatchIn(t.trim()))

    fun isContents(p: Paragraph?): Boolean {
        if (p == null) return false
        return p.lines.count { isEntry(it.text) } * 2 >= p.lines.size
    }
}

/** Act, scene and song headings. */
internal object Structure {
    private val ACT = Regex("""^ACT\s+([IVX]+|\d+|ONE|TWO|THREE|FOUR|FIVE)\b.{0,40}$""", RegexOption.IGNORE_CASE)
    private val SCENE = Regex("""^SCENE\s+([IVX]+|\d+|ONE|TWO|THREE|FOUR|FIVE|SIX|SEVEN|EIGHT|NINE|TEN)\b.{0,40}$""", RegexOption.IGNORE_CASE)
    private val PART = Regex("""^(PROLOGUE|EPILOGUE|ENTR['’]?ACTE|INTERMISSION)\.?$""", RegexOption.IGNORE_CASE)
    /** Numbered music cues in librettos: "1. Opening", "12A. Getta Loada Toad Part 2". */
    private val MUSIC_CUE = Regex("""^(?:Music|MUSIC|Song|SONG|No\.?|Number)\s+#?\d{1,3}[A-Z]?(?:\s*,\s*[A-Z](?:\s*[-–]\s*[A-Z])?)?\s*[:.–-]\s+\S.{0,100}$""")
    private val SONG = Regex("""^#?\d{1,2}[A-Z]?[.,):]\s+[A-Za-z’'“"].{2,70}$""")
    /**
     * "# 12 – Seventy-Six Trombones – Ballet (Orchestra)", "#7- Piano Lesson", "# 11 Seventy-Six Trombones (Harold,
     * Townspeople)" (The Music Man): the hash makes a dash or a bare space after the number as distinctive as "Music N:".
     */
    private val HASH_SONG = Regex("""^#\s?\d{1,3}[A-Z]?(?:\s*[-–—:.]\s*|\s+)(?:[A-Z’'“"]|l(?=[a-z])).{2,110}$""")

    private val QUOTED = Regex("^[“\"]([^“”\"]{2,50})[”\"]$")

    /** A bold line that is nothing but a quoted title: an unnumbered song heading (Jekyll and Hyde: "“In His Eyes”"). */
    fun isQuotedTitle(l: TextLine): Boolean = (l.boldShare ?: 0f) >= 0.8f && QUOTED.matches(l.text.trim())

    /** The title inside the quotes. */
    fun unquoted(t: String): String = QUOTED.matchEntire(t.trim())?.groupValues?.get(1)?.trim() ?: t

    fun headingLevel(t: String): HeadingLevel? = when {
        // The "Music N:" prefix is distinctive enough for a long medley title.
        MUSIC_CUE.matches(t) || HASH_SONG.matches(t) -> HeadingLevel.SONG
        t.length > 60 -> null
        ACT.matches(t) -> HeadingLevel.ACT
        SCENE.matches(t) || PART.matches(t) -> HeadingLevel.SCENE
        SONG.matches(t) && !Regex("""[.!?,]$""").containsMatchIn(t) && !Contents.isEntry(t) -> HeadingLevel.SONG
        else -> null
    }
}

/**
 * Where a script indents its stage directions, relative to each page's speech margin, when that is consistent
 * and well clear of speech (Jekyll and Hyde, MTI edition: speech at the margin, directions about 90 points in,
 * many of them without brackets). Learned from the bracketed ones.
 */
internal class DirectionIndent private constructor(private val margins: Map<String, Float>, val offset: Float) {
    /** [p] starts at the direction indent. */
    fun at(p: Paragraph): Boolean {
        val m = margins[p.page.id] ?: return false
        return kotlin.math.abs(p.lines.first().x0 - m - offset) <= TOLERANCE
    }

    /**
     * A scan that loses the italics can run an unbracketed direction printed at the speech margin into the speech
     * before it (Jekyll MTI p20: "…I did try to warn you. / HE leaves. UTTERSON appears next to JEKYLL."). Splits
     * speech [p] before a line that starts a new sentence with a character or pronoun in capitals and a word in lower
     * case, the way these directions open. Only scans: a text layer's italics already separate them.
     */
    fun splitTrailingDirection(p: Paragraph, characters: List<Character>): List<Paragraph> {
        // Only speech, which starts at the margin: a direction (indented) is left whole.
        val m = margins[p.page.id] ?: return listOf(p)
        if (p.lanes != null || p.lines.size < 2 || p.italicShare != null || kotlin.math.abs(p.lines.first().x0 - m) > TOLERANCE) return listOf(p)
        // A page with little speech puts its margin at the directions ("HYDE's caresses become more violent…").
        if (opensDirection(p.lines.first().text, characters)) return listOf(p)
        val i = (1 until p.lines.size).firstOrNull { i ->
            endsSentence(p.lines[i - 1].text) && opensDirection(p.lines[i].text, characters)
        } ?: return listOf(p)
        return listOf(Paragraph(p.lines.subList(0, i), p.firstOnPage), Paragraph(p.lines.subList(i, p.lines.size), false, splitDirection = true))
    }

    companion object {
        private const val TOLERANCE = 18f

        fun learn(body: List<Paragraph>): DirectionIndent? {
            val margins = body.filter { it.lanes == null }.flatMap { it.lines }.groupBy { it.page.id }
                .mapValues { (_, ls) -> ls.map { it.x0 }.sorted().let { it[it.size / 10] } }
            val bracketed = body.filter { it.lanes == null && it.text.trimStart().startsWith("(") }
            if (bracketed.size < 10) return null
            val rel = bracketed.map { it.lines.first().x0 - margins.getValue(it.page.id) }
            val d = rel.median()
            // Most of them in one place, and well in from the speech.
            if (d < 50f || rel.count { kotlin.math.abs(it - d) <= TOLERANCE } * 10 < rel.size * 6) return null
            return DirectionIndent(margins, d)
        }

        private fun endsSentence(line: String): Boolean = line.trimEnd().trimEnd('"', '”', '’', '\'').lastOrNull() in setOf('.', '!', '?')

        private val opening = Regex("""^((?:[A-Z][A-Z'’.]+ )+)[a-z]|^([A-Z][A-Z.]+)['’]s [a-z]""")

        private fun opensDirection(line: String, characters: List<Character>): Boolean {
            val g = opening.find(line.trim())?.groupValues ?: return false
        val subject = g[1].ifEmpty { g[2] }.trim()
            if (subject in setOf("HE", "SHE", "THEY")) return true
            return characters.any { c -> subject == c.name || subject in c.aliases || subject in c.name.split(' ').filter { it.length > 2 } }
        }
    }
}

/** A song announced in a direction: "(#4 – CARRYING THE BANNER. …" gives 4 and the title ("… – REPRISE" kept). */
private val ANNOUNCED_SONG = Regex("""^\(#\s?(\d{1,3}[A-Z]?)\s*[–—-]\s*([A-Z][A-Z0-9 ,'’!?&–—-]*?[A-Z0-9!?])\s*[.)]""")

/** Turns body paragraphs into items, keeping the speaker state between them. */
private class BodyWalker(
    private val ids: IdGenerator,
    private val conventions: Conventions,
    private val cast: CastIndex,
    private val characters: List<Character>,
    private val format: ScriptFormat,
    private val directionIndent: DirectionIndent?,
) {
    val items = mutableListOf<Item>()
    val review = mutableListOf<ReviewEntry>()
    /** Notes from a marked source, by the item they belong to. */
    val notes = LinkedHashMap<ItemId, String>()
    private val lineCounts = IntArray(characters.size)
    private val firstLines = arrayOfNulls<ItemId>(characters.size)

    private var speaker: SpeakerRef? = null
    /** A cue stood alone on its line, so the next paragraph is its speech. */
    private var awaitingSpeech = false
    /** ID reserved by a cue on its own line; the speech that follows takes it, so review entries stay valid. */
    private var pendingId: ItemId? = null
    private var openDirectionDepth = 0
    private var lastIndent: Float? = null
    /** Where the last cue started ("TOM: …", or "TOM" on its own line). */
    private var cueX: Float? = null
    private var ended = false
    private val sceneSpeakers = LinkedHashSet<CharacterId>()
    private val recent = ArrayDeque<CharacterId>()
    private val stage = OnStage()
    /** Characters named by the directions since the last line, for counted cues. */
    private var lastDirectionNamed: Set<CharacterId> = emptySet()
    private val CAPS_NAME_THEN_VERB = Regex("""\b[A-Z][A-Z'’]{1,}(?: [A-Z][A-Z'’]+)? [a-z]{2,}""")
    private val BARE_DIRECTION = Regex("""^([A-Z][A-Z'’.]+(?: [A-Z][A-Z'’.]+)?) [a-z]{2,}""")
    /** The last song number seen, for recovering headings whose number OCR garbled. */
    private var lastSong = 0

    /** The heading text and level for [t], including song headings recovered from a garbled number. */
    /** The song a direction last announced: "(#4 – CARRYING THE BANNER. JACK and CRUTCHIE exit…)". */
    private var announced: Pair<String, String>? = null

    private fun heading(t: String, p: Paragraph): Pair<HeadingLevel, String>? {
        if (p.lines.size == 1 && Structure.isQuotedTitle(p.lines[0])) return HeadingLevel.SONG to Structure.unquoted(t)
        // The announced song's title set large (Newsies JR): its heading, numbered as announced.
        // The direction's title, not the display type's: that is often letter-spaced ("C a r ry in g").
        if (announcedTitle(t, p)) announced?.let { (n, title) -> return HeadingLevel.SONG to "$n. $title" }
        if (conventions.screenplay && Screenplay.isSceneHeading(t)) return HeadingLevel.SCENE to t
        Structure.headingLevel(t)?.let { return it to t }
        if (p.lines.size > 1) return null
        return SongHeadings.recover(t, lastSong)?.let { HeadingLevel.SONG to it.second }
    }

    /**
     * A line that is nothing but a confirmed character's name is their cue even off the cue position: on a page of
     * lyrics the margin guess is off, and the position check rejects it ("UTTERSON" over a page of his song). Not
     * when it starts at a lyric indent: songs call out names ("FROG", sung by Frog).
     */
    private fun knownName(p: Paragraph): CueMatch? {
        if (p.lanes != null || p.lines.size != 1) return null
        if (conventions.geometry?.startsAtBodyIndent(p.lines[0]) == true) return null
        val m = Cues.parse(p.lines[0].text, p.lines[0].words, conventions.screenplay)?.takeIf { it.style == CueStyle.WHOLE_LINE } ?: return null
        return m.takeIf { characters.any { c -> c.status == CharacterStatus.CONFIRMED && c.name == m.name } }
    }

    private fun letters(t: String) = t.filter { it.isLetterOrDigit() }.lowercase()

    private fun announcedTitle(t: String, p: Paragraph): Boolean {
        val title = announced?.second ?: return false
        // The display title leaves off a part after a dash: "CARRYING THE BANNER – REPRISE" is set as the title alone.
        return p.lines.size == 1 && conventions.isDisplay(p.lines[0]) &&
            (letters(t) == letters(title) || letters(t) == letters(title.split(Regex("\\s[–—-]\\s")).first()))
    }

    /** The number of the announced song whose heading has been placed. */
    private var announcedPlaced: String? = null

    fun lineCount(i: Int) = lineCounts[i]
    fun firstLine(i: Int) = firstLines[i]

    fun accept(p: Paragraph) {
        if (ended) return
        if (conventions.marked) {
            val before = items.size
            p.lanes?.let { acceptLanes(p, it) } ?: acceptMarked(p)
            if (p.notes.isNotEmpty()) items.drop(before).lastOrNull()?.let { notes[it.id] = p.notes.joinToString("\n") }
            return
        }
        p.lanes?.let { acceptLanes(p, it); return }
        val t = p.text.trim()
        if (t.startsWith("(")) ANNOUNCED_SONG.find(t)?.let { announced = it.groupValues[1] to it.groupValues[2].trim() }
        // The same title set large again on a repeated page (Newsies JR prints some pages twice): one heading is enough.
        if (announcedTitle(t, p)) {
            if (announcedPlaced == announced?.first) return
            announcedPlaced = announced?.first
        }
        val last = items.lastOrNull()

        val parsedCue = conventions.cue(p) ?: knownName(p)
        // "(He gestures …, making a wolf-whistle toward / SANDY. Some laughs… )": a name opening a line inside an open
        // direction looks like an inline cue, but its "speech" closes the bracket. Speech never does: it is the direction.
        val closesOpen = last is Item.Direction && openDirectionDepth > 0 && parsedCue != null &&
            parsedCue.style != CueStyle.WHOLE_LINE && depth(parsedCue.rest) < 0
        val cue = if (closesOpen) null else parsedCue
        val heading = heading(t, p)
        // A bracketed direction is still open: it continues across a blank line or a page break, but never
        // past a cue or heading, so an unclosed bracket cannot swallow the rest of the page.
        if (last is Item.Direction && openDirectionDepth > 0 && cue == null && heading == null &&
            !t.startsWith("(") && ((p.italicShare ?: 1f) >= 0.5f || t.contains(')') || t.contains(']'))
        ) {
            // Closing the bracket counts even without italics: OCR'd text layers carry no style.
            replaceLast(last.copy(text = joinLines(listOf(last.text, Cues.clean(t))), import = last.import.plusSources(p)))
            openDirectionDepth = (openDirectionDepth + depth(t)).coerceAtLeast(0)
            return
        }
        if (p.firstOnPage && last is Item.Line && cue == null && !t.startsWith("(") && heading == null) {
            val indent = lastIndent
            val sameIndent = indent != null && kotlin.math.abs(p.lines.first().x0 - indent) <= 12f
            val unfinished = !Regex("""[.!?…”"—–)]$""").containsMatchIn(last.text)
            if (sameIndent || unfinished) {
                val joined = if ('\n' in last.text) last.text + "\n" + speech(p.lines.map { it.text }) else joinLines(listOf(last.text, t))
                replaceLast(withSpans(last.copy(text = joined, import = last.import.plusSources(p))))
                return
            }
        }
        openDirectionDepth = 0

        if (Bounds.isEnd(p)) { ended = true; return }
        if (Regex("""^\(\s*MORE\s*\)$""", RegexOption.IGNORE_CASE).matches(t)) return

        heading?.let { (level, text) ->
            dropPending()
            if (level == HeadingLevel.SONG) SongHeadings.number(text)?.let { lastSong = it.first }
            items += Item.Heading(ItemId(ids.next()), level, text, ImportInfo(source = p.sources()))
            // Songs happen mid-scene: the singer is usually whoever was speaking. Acts and scenes start fresh.
            if (level != HeadingLevel.SONG) { sceneSpeakers.clear(); recent.clear(); stage.clear(); speaker = null }
            return
        }

        if (cue != null && cue.style == CueStyle.PAREN && cast.find(cue.name) != null) {
            speaker = resolve(cue, null)
            awaitingSpeech = true
            return
        }

        if (cue == null && isAction(p, t)) {
            stage.direction(t, ::stageMentions)
            lastDirectionNamed = lastDirectionNamed + mentions(t)
            items += Item.Direction(ItemId(ids.next()), t, mentions(t), import = ImportInfo(source = p.sources()))
            // A screenplay's speech follows its cue directly: after action, nobody carries on.
            dropPending()
            speaker = null
            awaitingSpeech = false
            return
        }

        if (isBracketed(t, p) && !parentheticalThenSpeech(t)) {
            stage.direction(t, ::stageMentions)
            lastDirectionNamed = lastDirectionNamed + mentions(t)
            items += Item.Direction(ItemId(ids.next()), t, mentions(t), import = ImportInfo(source = p.sources()))
            openDirectionDepth = depth(t).coerceAtLeast(0)
            return
        }

        if (cue == null && heading == null && (isBareDirection(t, p, last) || isUnbracketedDirection(t, p))) {
            stage.direction(t, ::stageMentions)
            lastDirectionNamed = lastDirectionNamed + mentions(t)
            items += Item.Direction(ItemId(ids.next()), t, mentions(t), import = ImportInfo(source = p.sources()))
            return
        }

        if (cue != null) {
            dropPending()
            val id = ItemId(ids.next())
            val ref = resolve(cue, id)
            speaker = ref
            val text = speech(listOf(cue.rest) + p.lines.drop(1).map { it.text }).let { if (Cues.isNoise(it)) "" else it }
            lastIndent = p.lines.getOrNull(1)?.x0 ?: lastIndent
            cueX = p.lines.first().x0
            if (text.isBlank()) { awaitingSpeech = true; pendingId = id; return } // the speech follows in the next paragraph
            val prev = items.lastOrNull()
            if (cue.continued && prev is Item.Line && prev.speaker.members == ref.members) {
                replaceLast(withSpans(prev.copy(text = joinLines(listOf(prev.text, text)), import = prev.import.plusSources(p))))
                retarget(id, prev.id)
                return
            }
            addLine(id, ref, text, p, cue)
            return
        }

        val current = speaker
        if (current != null && (p.italicShare ?: 0f) < 0.8f) {
            // Whole-line cue's speech, or the same speaker resuming after a beat such as "(to JOHN)".
            awaitingSpeech = false
            val id = pendingId ?: ItemId(ids.next())
            pendingId = null
            addLine(id, current, speech(p.lines.map { it.text }), p, null)
            return
        }
        awaitingSpeech = false
        // Or, with nobody speaking, a sentence naming characters in capitals as directions do ("MARGARET polishes the
        // great lens. TOM enters."): a typed play's directions carry no brackets or italics.
        if ((p.italicShare ?: 0f) >= 0.8f || (!Conventions.isCaps(t) && mentions(t).isNotEmpty() && CAPS_NAME_THEN_VERB.containsMatchIn(t))) {
            stage.direction(t, ::stageMentions)
            lastDirectionNamed = lastDirectionNamed + mentions(t)
            items += Item.Direction(ItemId(ids.next()), t, mentions(t), import = ImportInfo(source = p.sources()))
            return
        }
        val id = ItemId(ids.next())
        items += Item.Unclassified(id, t, ImportInfo(confidence = 0f, source = p.sources()))
        review += ReviewEntry.UnplacedText(id)
    }

    /** One element of a marked source (Fountain): what it is was stated, so it is placed as it says. */
    private fun acceptMarked(p: Paragraph) {
        val mark = Marked.mark(p) ?: return
        val t = p.text.trim()
        fun heading(level: HeadingLevel) {
            dropPending()
            items += Item.Heading(ItemId(ids.next()), level, t, ImportInfo(source = p.sources()))
            if (level != HeadingLevel.SONG) { sceneSpeakers.clear(); recent.clear(); stage.clear(); speaker = null }
        }
        fun direction() {
            stage.direction(t, ::stageMentions)
            lastDirectionNamed = lastDirectionNamed + mentions(t)
            items += Item.Direction(ItemId(ids.next()), t, mentions(t), import = ImportInfo(source = p.sources()))
        }
        when (mark.role) {
            Role.TITLE, Role.NOTE -> {}
            Role.SCENE, Role.SECTION_SCENE -> heading(HeadingLevel.SCENE)
            Role.ACT -> heading(HeadingLevel.ACT)
            Role.SONG -> heading(HeadingLevel.SONG)
            Role.ACTION, Role.CENTERED, Role.TRANSITION -> {
                direction()
                // Speech follows its cue: after action, nobody carries on.
                speaker = null
            }
            Role.CHARACTER -> {
                val cue = Marked.cue(p) ?: return
                val id = ItemId(ids.next())
                val ref = resolve(cue, id)
                speaker = ref
                val body = p.lines.drop(1)
                if (body.isEmpty()) return
                val (text, sung) = markedSpeech(body)
                addLine(id, ref, text, p, cue)
                if (sung != null) (items.last() as? Item.Line)?.let { replaceLast(it.copy(sung = sung)) }
            }
            Role.LYRIC, Role.DIALOGUE, Role.PARENTHETICAL -> {
                // Lyrics on their own: sung by whoever spoke last, or a direction when no one has.
                val current = speaker ?: run { direction(); return }
                val (text, sung) = markedSpeech(p.lines)
                addLine(ItemId(ids.next()), current, text, p, null)
                if (sung != null) (items.last() as? Item.Line)?.let { replaceLast(it.copy(sung = sung)) }
            }
        }
    }

    /** A speech's lines as its text (parentheticals inline, lyric lines kept as lines) and whether it is sung. */
    private fun markedSpeech(lines: List<TextLine>): Pair<String, SungState?> {
        val groups = mutableListOf<Pair<Role, MutableList<String>>>()
        for (l in lines) {
            val role = l.words.first().mark?.role ?: Role.DIALOGUE
            if (groups.lastOrNull()?.first == role) groups.last().second += l.text else groups += role to mutableListOf(l.text)
        }
        val text = buildString {
            for ((i, g) in groups.withIndex()) {
                val (role, ls) = g
                val part = if (role == Role.LYRIC) ls.joinToString("\n") { it.trim() } else joinLines(ls.map { it.trim() })
                if (i > 0) append(if (role == Role.LYRIC || groups[i - 1].first == Role.LYRIC) "\n" else " ")
                append(part)
            }
        }
        val spoken = groups.filter { it.first != Role.PARENTHETICAL }
        val sung = when {
            spoken.isEmpty() -> null
            spoken.all { it.first == Role.LYRIC } -> SungState.SUNG
            spoken.none { it.first == Role.LYRIC } -> if (format == ScriptFormat.MUSICAL) SungState.SPOKEN else null
            else -> SungState.UNKNOWN
        }
        return text to sung
    }

    /** Side-by-side lanes become one parallel block; each lane's header cue is resolved like any other cue. */
    private fun acceptLanes(p: Paragraph, block: LaneBlock) {
        dropPending()
        openDirectionDepth = 0
        awaitingSpeech = false
        val page = p.lines.first().page
        val built = block.lanes.filter { it.chunks.isNotEmpty() }.map { lane ->
            val cue = CueMatch(lane.label, Cues.normaliseName(lane.label), CueStyle.WHOLE_LINE, false, "", null)
            val lines = mutableListOf<Item.Line>()
            val rowOf = HashMap<ItemId, Int>()
            var ref: SpeakerRef? = null
            var printed: String? = null
            for (c in lane.chunks) {
                val id = ItemId(ids.next())
                // A cue inside the lane ("EMMA" taking over DANVERS's column) changes who sings from here on.
                val chunkCue = c.label?.let { CueMatch(it, Cues.normaliseName(it), CueStyle.WHOLE_LINE, false, "", null) } ?: cue
                val fresh = chunkCue.printed != printed
                val r = if (ref == null || fresh) resolve(chunkCue, id).also { ref = it; printed = chunkCue.printed } else ref!!
                val words = c.rows.flatten()
                val source = SourceRef(page.id, Box(words.minOf { it.x0 }, words.minOf { it.y0 }, words.maxOf { it.x1 }, words.maxOf { it.y1 }), page.skew)
                lines += makeLine(id, r, speech(c.text), listOf(source), if (lines.isEmpty() || fresh) chunkCue else null)
                rowOf[id] = c.row
            }
            tech.dukedigital.linewise.model.Lane(lane.label, lines, rowOf) to ref!!
        }
        if (built.size >= 2) {
            val all = built.flatMap { it.first.lines }
            items += Item.ParallelBlock(
                ItemId(ids.next()), built.map { it.first },
                ImportInfo(confidence = all.minOf { it.import.confidence }, flags = all.flatMap { it.import.flags }.toSet(), source = p.sources()),
            )
        } else {
            built.flatMap { it.first.lines }.forEach { items += it }
        }
        // Text after the block with no cue of its own most likely carries on the first lane.
        speaker = built.firstOrNull()?.second
    }

    private fun addLine(id: ItemId, ref: SpeakerRef, text: String, p: Paragraph, cue: CueMatch?) {
        items += makeLine(id, ref, text, p.sources(), cue)
    }

    /** A line, counted towards its speakers' line totals. */
    private fun makeLine(id: ItemId, given: SpeakerRef, text: String, source: List<SourceRef>, cue: CueMatch?): Item.Line {
        lastDirectionNamed = emptySet()
        val ref = withoutAddressed(given, text)
        val flags = buildSet {
            if (ref.confidence < 0.9f) add(ImportFlag.LOW_CONFIDENCE_CUE)
            if (ref.members.any { m -> characters.first { it.id == m }.status == CharacterStatus.PROVISIONAL }) add(ImportFlag.PROVISIONAL_SPEAKER)
            if (unsureWho(ref)) add(ImportFlag.UNSURE_ON_STAGE)
        }
        val line = Item.Line(
            id = id, speaker = ref, text = text,
            sung = when {
                format != ScriptFormat.MUSICAL -> SungState.SPOKEN
                conventions.capsSung -> if (Conventions.isCaps(text.replace(Regex("""\([^()]*\)"""), ""))) SungState.SUNG else SungState.SPOKEN
                else -> SungState.UNKNOWN
            },
            original = Item.Original(text, cue?.printed),
            import = ImportInfo(confidence = ref.confidence, flags = flags, source = source),
        )
        for (m in ref.members) {
            val i = characters.indexOfFirst { it.id == m }
            if (i >= 0) { lineCounts[i]++; if (firstLines[i] == null) firstLines[i] = id }
        }
        return withSpans(line)
    }

    /**
     * Resolves a cue to a speaker reference. "ALL" and counted cues use the on-stage tracker;
     * when it has no confident answer they fall back to everyone who has spoken in the scene, or the last few
     * speakers, and go to the review queue.
     */
    private fun resolve(cue: CueMatch, item: ItemId?): SpeakerRef {
        val name = cue.name
        val count = Cues.countOf(name)
        val allThe = Cues.allThe(name)?.let { cast.find(it) }
        val ref = when {
            allThe != null -> single(cue, allThe, item)
            count != null -> {
                val on = stage.now
                val named = lastDirectionNamed
                when {
                    // "A curtain call ends with BOB, BETTY, PHIL, JUDY, WAVERLY, MARTHA and SUSAN. They sing:" then ALL SEVEN.
                    named.size == count -> SpeakerRef(cue.printed, SpeakerRef.Resolution.Counted(count), named, confidence = SURE_ON_STAGE)
                    on.size == count -> SpeakerRef(cue.printed, SpeakerRef.Resolution.Counted(count), on, confidence = SURE_ON_STAGE)
                    // The last few speakers, those still on stage first: SUSAN has just gone, so ALL THREE is the other three.
                    else -> {
                        val ordered = recent.distinct().filter { it in on } + recent.distinct().filter { it !in on }
                        SpeakerRef(cue.printed, SpeakerRef.Resolution.Counted(count), ordered.take(count).toSet(), confidence = 0.5f)
                    }
                }
            }
            name in Cues.ON_STAGE_WORDS -> {
                // "THE OTHERS": everyone present but the one who just spoke.
                val others = name == "OTHERS" || name == "THE OTHERS"
                // "ALL (but Toad)": everyone present except those named after "but" or "except".
                val except = Regex("\\((?:all )?(?:but|except)\\s+([^)]*)\\)", RegexOption.IGNORE_CASE).find(cue.printed)
                    ?.groupValues?.get(1)?.let { mentions(it.uppercase()) }.orEmpty()
                val on = stage.now.let { if (others) it - setOfNotNull(recent.firstOrNull()) else it } - except
                if (on.size >= 2) SpeakerRef(cue.printed, SpeakerRef.Resolution.OnStage, on, confidence = SURE_ON_STAGE)
                else SpeakerRef(cue.printed, SpeakerRef.Resolution.InScene, sceneSpeakers.toSet(), confidence = 0.4f)
            }
            Cues.splitList(name) != null && cast.find(name) == null -> {
                val parts = Cues.splitList(name)!!.mapNotNull { part -> cast.find(part)?.first?.let { characters[it].id } }
                SpeakerRef(cue.printed, SpeakerRef.Resolution.ListOf(parts), parts.toSet(), confidence = if (parts.size == Cues.splitList(name)!!.size) 1f else 0.5f)
            }
            else -> cast.find(name)?.let { single(cue, it, item) }
                ?: SpeakerRef(cue.printed, SpeakerRef.Resolution.Unresolved, emptySet(), confidence = 0f)
        }
        if (item != null && unsureWho(ref)) review += ReviewEntry.UnsureWhoSpeaks(item, cue.printed)
        // Only named speakers move the tracker: an "ALL" line names nobody new.
        if (ref.resolution is SpeakerRef.Resolution.Single || ref.resolution is SpeakerRef.Resolution.ListOf) {
            stage.spoke(ref.members)
            for (m in ref.members) {
                sceneSpeakers += m
                recent.remove(m); recent.addFirst(m)
            }
        }
        return ref
    }

    private fun single(cue: CueMatch, hit: Pair<Int, MatchKind>, item: ItemId?): SpeakerRef {
        val id = characters[hit.first].id
        val fuzzy = hit.second == MatchKind.FUZZY
        if (fuzzy && item != null) review += ReviewEntry.LowConfidenceCue(item, cue.printed, id)
        return SpeakerRef(cue.printed, SpeakerRef.Resolution.Single(id), setOf(id), confidence = if (fuzzy) 0.7f else 1f)
    }

    /**
     * Everyone on stage, less anyone the line speaks to: "GROUP: No skipping! Come on, John! Tell us!" is not said
     * by JOHN. Only direct address in speech ("…, John!"): a lyric naming someone ("A YEAR WITH FROG AND TOAD")
     * may well be sung by them.
     */
    private fun withoutAddressed(ref: SpeakerRef, text: String): SpeakerRef {
        if (ref.resolution != SpeakerRef.Resolution.OnStage && ref.resolution != SpeakerRef.Resolution.InScene) return ref
        if (Conventions.isCaps(text)) return ref
        val upper = text.uppercase()
        val named = ref.members.filter { m ->
            val c = characters.first { it.id == m }
            (c.aliases + c.name).any { form ->
                Regex("(?:^|[,;—–]\\s*)" + Regex.escape(form) + "(?=\\s*[!?,.;—–])").containsMatchIn(upper)
            }
        }.toSet()
        val rest = ref.members - named
        return if (named.isEmpty() || rest.isEmpty()) ref else ref.copy(members = rest)
    }

    /** A collective cue the tracker could not answer with confidence: shown as "unsure who" and reviewed. */
    private fun unsureWho(ref: SpeakerRef) = ref.confidence < SURE_ON_STAGE && when (ref.resolution) {
        is SpeakerRef.Resolution.OnStage, is SpeakerRef.Resolution.InScene, is SpeakerRef.Resolution.Counted -> true
        else -> false
    }

    /** Characters named in capitals inside a direction ("DAN grabs the other end"), for the on-stage tracker. */
    private fun mentions(t: String): Set<CharacterId> = buildSet {
        for ((form, i) in cast.forms) {
            val re = Regex("(?<![A-Z])" + Regex.escape(form.replace('\'', '’')) + "(?![A-Z])")
            val re2 = Regex("(?<![A-Z])" + Regex.escape(form) + "(?![A-Z])")
            if (re.containsMatchIn(t) || re2.containsMatchIn(t)) add(characters[i].id)
        }
    }

    /**
     * Characters a direction clause moves on or off: those it names, and every numbered role a plural names
     * ("THE MOVING MEN leave" is MOVING MAN #1 and #2).
     */
    private fun stageMentions(t: String): Set<CharacterId> = mentions(t) + plurals.filter { (form, _) ->
        Regex("(?<![A-Z])" + Regex.escape(form) + "(?![A-Z])").containsMatchIn(t)
    }.flatMap { it.second }

    /** Plural of each numbered role ("MOVING MEN") with the characters it covers. */
    private val plurals: List<Pair<String, List<CharacterId>>> by lazy {
        characters.groupBy { c -> c.name.replace(Regex("\\s*#?\\s*\\d+$"), "") }
            .filter { (base, cs) -> cs.size >= 2 || cs.single().name != base }
            .map { (base, cs) ->
                val plural = when {
                    base.endsWith("MAN") -> base.dropLast(3) + "MEN"
                    base.endsWith("S") -> base
                    else -> base + "S"
                }
                plural to cs.map { it.id }
            }
            .filter { (plural, _) -> characters.none { it.name == plural } }
    }

    private fun replaceLast(item: Item) { items[items.lastIndex] = item }

    private companion object {
        /** The tracker's answer when the on-stage set fits the cue: not flagged as unsure. */
        const val SURE_ON_STAGE = 0.9f
    }

    /** Speech text from printed lines. Lyrics in a musical keep one line per printed line, as they are sung. */
    private fun speech(lines: List<String>): String {
        val parts = lines.map { Cues.clean(it.trim()) }.filter { it.isNotEmpty() && !Cues.isNoise(it) }
        val joined = Cues.clean(joinLines(parts))
        return if (format == ScriptFormat.MUSICAL && parts.size > 1 && Conventions.isCaps(joined)) parts.joinToString("\n") else joined
    }

    /**
     * A direction opens with a bracket. "[" only counts when it closes or the text is italic: OCR reads
     * "I'M" as "['M", and a lyric in capitals is not a direction.
     */
    /**
     * A stage direction printed without brackets (Jekyll and Hyde, MTI edition: "THEY leave."): a pronoun or a
     * character's name in capitals, then a word in lower case, indented from the speech before it.
     */
    private fun isBareDirection(t: String, p: Paragraph, last: Item?): Boolean {
        if (last !is Item.Line || t.length > 200 || p.lines.size > 3) return false
        val m = BARE_DIRECTION.find(t) ?: return false
        val who = m.groupValues[1]
        // "DR. GRUBER enters": the name after a title counts too.
        val names = setOf(Cues.normaliseName(who), Cues.normaliseName(who.substringAfterLast(' ')))
        if (who !in setOf("HE", "SHE", "THEY", "ALL", "BOTH", "EVERYONE") && characters.none { it.name in names }) return false
        // A typed play sets it at the margin its cues start at ("TOM: …", or "TOM" over the speech): a name and a
        // verb there is no speech. Centred cues leave this to the indent below.
        val x = cueX
        if (x != null && kotlin.math.abs(p.lines.first().x0 - x) <= 12f && (p.italicShare ?: 0f) < 0.5f) return true
        val speechX = last.import.source.lastOrNull()?.box?.x0 ?: return false
        return p.lines.first().x0 > speechX + 20f
    }

    /**
     * A direction printed without brackets in a script that indents its directions (see [DirectionIndent]): mixed
     * case at the direction indent ("a pallor sets on him", "POOLE leaves. JEKYLL collects himself"), or a sentence
     * that names characters in capitals the way directions do, where no speech is expected ("The light fades. Back
     * to the STUDY JEKYLL and POOLE now alone."). Lyrics at that indent are in capitals and stay lyrics.
     */
    private fun isUnbracketedDirection(t: String, p: Paragraph): Boolean {
        val indent = directionIndent ?: return false
        if (t.startsWith("(") || !t.any { it.isLetter() } || Conventions.isCaps(t)) return false
        // Where the page says what is italic, that settles it: speech after a parenthetical can start at the
        // direction indent (The Man from Earth). Only scans need the guess.
        p.italicShare?.let { if (it < 0.5f) return false }
        if (indent.at(p) || p.splitDirection) return true
        if (awaitingSpeech) return false
        val capsNames = Regex("""\b[A-Z][A-Z'’]{2,}\b""").findAll(t).map { it.value }.toList()
        return capsNames.size >= 2 && capsNames.any { w -> w in setOf("HE", "SHE", "THEY") || characters.any { it.name == w || w in it.name.split(' ') } }
    }

    /**
     * In a screenplay, "(to himself) Pull my string!" under a cue: a parenthetical opening the speech, which goes on
     * after it. The speech keeps the parenthetical, as a play's line keeps an inline direction.
     */
    private fun parentheticalThenSpeech(t: String): Boolean {
        if (!conventions.screenplay || speaker == null || !t.startsWith("(")) return false
        var depth = 0
        for ((i, c) in t.withIndex()) {
            if (c == '(') depth++
            if (c == ')' && --depth == 0) return t.substring(i + 1).any { it.isLetter() }
        }
        return false
    }

    /** Screenplay action: a transition, or a paragraph starting at the margin, left of where dialogue is set. */
    private fun isAction(p: Paragraph, t: String): Boolean {
        if (!conventions.screenplay) return false
        if (Screenplay.isTransition(t)) return true
        val limit = conventions.actionLimit ?: return false
        return p.lines.first().x0 < limit
    }

    private fun isBracketed(t: String, p: Paragraph): Boolean = t.startsWith("(") ||
        (t.startsWith("[") && (t.contains(']') || (p.italicShare ?: 0f) >= 0.5f || !Conventions.isCaps(t)))

    /** A reserved ID that no speech claimed: its review entries have nothing to point at. */
    private fun dropPending() {
        val id = pendingId ?: return
        pendingId = null
        review.removeAll { (it is ReviewEntry.LowConfidenceCue && it.item == id) || (it is ReviewEntry.UnsureWhoSpeaks && it.item == id) }
    }

    /** Review entries raised for a line that was merged into the previous one now point at that line. */
    private fun retarget(from: ItemId, to: ItemId) {
        review.replaceAll { e ->
            when {
                e is ReviewEntry.LowConfidenceCue && e.item == from -> e.copy(item = to)
                e is ReviewEntry.UnsureWhoSpeaks && e.item == from -> e.copy(item = to)
                else -> e
            }
        }
    }

    private fun depth(t: String) = t.count { it == '(' || it == '[' } - t.count { it == ')' || it == ']' }

    private fun withSpans(line: Item.Line): Item.Line =
        line.copy(parentheticals = Regex("""\([^()]*\)""").findAll(line.text).map { Span(it.range.first, it.range.last + 1) }.toList())
}

private fun ImportInfo.plusSources(p: Paragraph) = copy(source = source + p.sources())

/** Front and back matter split into info blocks by their headings. */
internal object Metadata {
    class Block(val kind: InfoBlockKind, val title: String?, val paragraphs: List<Paragraph>) {
        fun toInfoBlock() = InfoBlock(
            kind = kind, title = title,
            text = paragraphs.joinToString("\n") { it.text },
            sourcePages = paragraphs.flatMap { p -> p.lines.map { it.page.fileIndex + 1 } }.distinct(),
        )
    }

    fun isHeading(p: Paragraph): Boolean {
        if (p.lines.size > 3 || p.text.length > 90) return false
        val bold = p.boldShare
        if (bold != null) return bold >= 0.8f
        val letters = p.text.filter { it.isLetter() }
        return letters.isNotEmpty() && letters.all { it.isUpperCase() } && p.text.split(' ').size <= 8
    }

    fun blocks(paragraphs: List<Paragraph>): List<Block> {
        val out = mutableListOf<Block>()
        var title: String? = null
        var cur = mutableListOf<Paragraph>()
        fun flush() {
            if (cur.isNotEmpty() || title != null) out += Block(kindOf(title, cur), title, cur)
            cur = mutableListOf()
        }
        // A cast heading run together with the first names under it ("CHA RA CTERS / TRAVELING SALESMEN / …").
        val split = paragraphs.flatMap { p ->
            if (p.lanes == null && p.lines.size > 1 && isCastHeading(p.lines[0].text)) listOf(Paragraph(p.lines.take(1), p.firstOnPage), Paragraph(p.lines.drop(1), false)) else listOf(p)
        }
        for (p in split) {
            if (Bounds.isEnd(p)) continue
            // Under a cast heading, names in capitals are its entries, not more heading.
            if (isHeading(p) && !(title != null && isCastHeading(title) && !isCastHeading(p.text) && (cur + p).all(::namesOnly))) {
                if (cur.isEmpty() && title != null) title = title + " " + p.text.trim() else { flush(); title = p.text.trim() }
            } else cur += p
        }
        flush()
        return out.filter { it.paragraphs.isNotEmpty() || it.title != null }
    }

    /** Nothing but names in capitals, one or more to a line. */
    private fun namesOnly(p: Paragraph) = p.lines.all { l -> l.segments.all { Cues.isCapsName(it.text.trim().trimEnd(':')) } }

    private fun isCastHeading(t: String): Boolean {
        val h = t.lowercase()
        return Regex("""\b(characters|cast of characters|dramatis personae)\b""").containsMatchIn(h) ||
            // OCR spaces out letter-spaced headings: "CHA RA CTERS".
            Regex("""^(thecharacters|characters|castofcharacters|dramatispersonae)$""").matches(h.replace(Regex("""[\s.:]"""), ""))
    }

    private fun kindOf(title: String?, ps: List<Paragraph>): InfoBlockKind {
        val head = (title ?: "").lowercase()
        if (Regex("""\bcontents\b""").containsMatchIn(head)) return InfoBlockKind.OTHER
        val body = ps.joinToString(" ") { it.text }.lowercase()
        return when {
            isCastHeading(head) -> InfoBlockKind.CAST_TABLE
            Regex("""^(scene|setting|time|place|the setting|time and place)$""").containsMatchIn(head) -> InfoBlockKind.SETTING
            Regex("""synopsis""").containsMatchIn(head) -> InfoBlockKind.SYNOPSIS
            Regex("""copyright|royalt|rights reserved|licens|billing|credit requirement""").containsMatchIn(head + " " + body) &&
                !Regex("""credits$""").containsMatchIn(head) -> InfoBlockKind.LICENSING_NOTICE
            Regex("""credits|presents|directed by|produced by""").containsMatchIn(head + " " + body) -> InfoBlockKind.CREDITS
            else -> if (title == null) InfoBlockKind.FRONT_MATTER else InfoBlockKind.OTHER
        }
    }
}
