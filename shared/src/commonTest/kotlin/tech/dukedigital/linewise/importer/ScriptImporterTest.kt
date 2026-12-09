package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.InfoBlockKind
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.model.SpeakerRef
import tech.dukedigital.linewise.model.SungState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** End-to-end parser tests on a synthetic play in the inline-cue layout (bold "NAME." cues, italic directions). */
class ScriptImporterTest {
    private val front = listOf(
        Row("Copyright 2026 by Nobody. ALL RIGHTS RESERVED. Royalty arrangements and licenses must be secured.", x = 185f),
        Row("CHARACTERS", x = 380f, gapBefore = 3, boldWords = -1),
        Row("NORA BLAKE – Stage manager; brisk", x = 185f, gapBefore = 1, boldWords = 2),
        Row("THEO – Her brother", x = 185f, gapBefore = 1, boldWords = 1),
        Row("WILL ASHER – A retired director", x = 185f, gapBefore = 1, boldWords = 2),
        Row("STAGEHAND #1 – Burly", x = 185f, gapBefore = 1, boldWords = 2),
    )
    private val page1 = listOf(
        Row("ACT I", gapBefore = 2, boldWords = -1),
        Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
        dir("(SETTING: A rehearsal room. A piano, a clock.)", gap = 2),
        dir("(AT RISE: NORA sorts scripts. THEO enters", gap = 1),
        Row("with coffee.)", x = 274f, italic = true),
        cue("NORA", "(not looking up) You’re late."),
        cue("THEO", "The bus was late. I was on"),
        cont("time."),
        dir("(He sets down the coffee.)", gap = 2),
        cue("NORA", "Ten minutes to places."),
        dir("(to THEO)", gap = 2),
        Row("Do you know the second verse?", x = 274f, gapBefore = 1),
        cue("THEO", "Mostly. I know it. I just don’t know it", gap = 1),
        cont("yet. And the bridge is a"),
    )
    private val page2 = listOf(
        cont("disaster."),
        dir("(NORA turns away. A long pause.", gap = 1),
        dir("THEO waits.)", gap = 1),
        Row("THEO (cont’d) Fine. I’ll run it again.", gapBefore = 2, boldWords = 1),
        Row("THEO (cont’d) And again.", gapBefore = 1, boldWords = 1),
        cue("ASHER", "Places, everyone!"),
        cue("STAGEHAND 1", "Curtain’s stuck."),
        dir("(An unclosed bracket here", gap = 2),
        cue("NORA", "This line must survive the bracket above."),
        cue("GROUP", "(a chorus) We’re ready!"),
        cue("STAGE MANAGR", "Nobody else is here."),
        Row("The End", x = 480f, gapBefore = 3, boldWords = -1),
    )
    private val back = listOf(
        Row("ABOUT THE AUTHOR", gapBefore = 1, boldWords = -1),
        Row("Nobody wrote many plays.", x = 185f, gapBefore = 1),
    )

    private val result = ScriptImporter(IdGenerator.sequential("t")).import(document(true, front, page1, page2, back))
    private val lines = result.items.filterIsInstance<Item.Line>()
    private fun who(l: Item.Line) = l.speaker.members.joinToString("+") { m -> result.characters.first { it.id == m }.name }

    @Test fun charactersComeFromCastTableAndCues() {
        val names = result.characters.associateBy { it.name }
        assertEquals(setOf("NORA", "THEO", "ASHER", "STAGEHAND 1", "STAGE MANAGR"), names.keys)
        assertTrue("NORA BLAKE" in names.getValue("NORA").aliases)
        assertEquals("Stage manager; brisk", names.getValue("NORA").description)
        assertEquals(CharacterStatus.PROVISIONAL, names.getValue("STAGE MANAGR").status)
        assertTrue(result.review.any { it is ReviewEntry.ProvisionalCharacter && it.character == names.getValue("STAGE MANAGR").id })
    }

    @Test fun speakersInOrder() {
        assertEquals(
            listOf("NORA", "THEO", "NORA", "NORA", "THEO", "THEO", "ASHER", "STAGEHAND 1", "NORA", "THEO+NORA+ASHER+STAGEHAND 1", "STAGE MANAGR"),
            lines.map(::who),
        )
    }

    @Test fun speechJoinsAcrossLinesAndPages() {
        assertEquals("The bus was late. I was on time.", lines[1].text)
        assertEquals("Mostly. I know it. I just don’t know it yet. And the bridge is a disaster.", lines[4].text)
        assertEquals(listOf("1", "2"), lines[4].import.source.map { it.page }.drop(0).distinct().map { (it.toInt() - 1).toString() })
    }

    @Test fun speakerResumesAfterABeat() {
        assertEquals("Do you know the second verse?", lines[3].text)
        assertEquals("NORA", who(lines[3]))
    }

    @Test fun continuedCuesMergeOnlyWithNothingBetween() {
        // First "(cont’d)" follows a direction: a new line. The second follows THEO directly: merged.
        assertEquals("Fine. I’ll run it again. And again.", lines[5].text)
    }

    @Test fun directionsSpanBlankLinesButNotCues() {
        val dirs = result.items.filterIsInstance<Item.Direction>().map { it.text }
        assertTrue("(NORA turns away. A long pause. THEO waits.)" in dirs)
        assertTrue("(AT RISE: NORA sorts scripts. THEO enters with coffee.)" in dirs)
        assertTrue("(An unclosed bracket here" in dirs)
        assertEquals("This line must survive the bracket above.", lines[8].text)
    }

    @Test fun directionsRecordMentionedCharacters() {
        val atRise = result.items.filterIsInstance<Item.Direction>().first { it.text.startsWith("(AT RISE") }
        val ids = result.characters.filter { it.name in setOf("NORA", "THEO") }.map { it.id }.toSet()
        assertEquals(ids, atRise.mentions)
    }

    @Test fun inlineParentheticalsAreSpans() {
        val l = lines[0]
        assertEquals("(not looking up) You’re late.", l.text)
        assertEquals(1, l.parentheticals.size)
        assertEquals("(not looking up)", l.text.substring(l.parentheticals[0].start, l.parentheticals[0].end))
    }

    @Test fun collectiveCueResolvesToWhoIsOnStageNotAnInventedCharacter() {
        val group = lines.first { it.speaker.printed == "GROUP" }
        // The tracker has all four on stage (THEO entered in the opening direction, the others spoke).
        assertTrue(group.speaker.resolution is SpeakerRef.Resolution.OnStage)
        assertEquals(4, group.speaker.members.size)
        assertTrue(result.characters.none { it.name == "GROUP" })
        assertTrue(result.review.none { it is ReviewEntry.UnsureWhoSpeaks && it.item == group.id })
    }

    @Test fun structureAndMetadata() {
        val headings = result.items.filterIsInstance<Item.Heading>()
        assertEquals(listOf(HeadingLevel.ACT, HeadingLevel.SCENE), headings.map { it.level })
        val kinds = result.infoBlocks.map { it.kind }
        assertTrue(InfoBlockKind.LICENSING_NOTICE in kinds)
        assertTrue(InfoBlockKind.CAST_TABLE in kinds)
        assertTrue(result.infoBlocks.any { it.title == "ABOUT THE AUTHOR" })
        assertTrue(result.items.none { it is Item.Unclassified })
    }

    @Test fun formatAndSungState() {
        assertEquals(ScriptFormat.PLAY, result.format)
        assertTrue(lines.all { it.sung == SungState.SPOKEN })
        assertEquals("Synthetic Play", result.title)
    }

    @Test fun originalLabelIsKept() {
        assertEquals("STAGEHAND 1", lines[7].speaker.printed)
        assertEquals("STAGEHAND 1", lines[7].original?.label)
    }

    @Test fun everyReviewEntryPointsAtAnItem() {
        val ids = result.items.map { it.id }.toSet()
        for (e in result.review) {
            val ref = when (e) {
                is ReviewEntry.LowConfidenceCue -> e.item
                is ReviewEntry.UnsureWhoSpeaks -> e.item
                is ReviewEntry.UnplacedText -> e.item
                else -> null
            }
            if (ref != null) assertTrue(ref in ids, "review entry $e points at a missing item")
        }
    }

    /** With no end marker, back matter's heading ends the script (Newsies JR's glossary after the last scene). */
    @Test fun aGlossaryAfterTheScriptIsBackMatter() {
        val noEnd = page2.dropLast(1)
        val glossary = listOf(
            Row("ACTOR'S GLOSSARY", x = 380f, gapBefore = 1, boldWords = -1),
            Row("actor: A person who performs as a character.", gapBefore = 2, boldWords = 1),
            Row("blocking: The actors' movements around the stage.", gapBefore = 1, boldWords = 1),
            Row("cast: The performers in a show.", gapBefore = 1, boldWords = 1),
        )
        val r = ScriptImporter(IdGenerator.sequential("t")).import(document(true, front, page1, noEnd, glossary))
        assertTrue(r.characters.none { "GLOSSARY" in it.name }, r.characters.map { it.name }.toString())
        assertTrue(r.items.none { it is Item.Line && "performs" in it.text })
        assertTrue(r.infoBlocks.any { it.title?.contains("GLOSSARY") == true }, r.infoBlocks.map { it.title }.toString())
    }

    /**
     * A script of centred whole-line cues with a song intro set tight, no gaps: a direction, then "NAME: speech"
     * lines at the speech margin (Newsies JR). Each cue line is a speech of its own.
     */
    @Test fun inlineCuesSetTightAfterADirection() {
        val rows = mutableListOf(Row("ACT I", boldWords = -1))
        repeat(6) {
            rows += Row("NORA", x = 380f, gapBefore = 1); rows += Row("You are late again.")
            rows += Row("THEO", x = 380f, gapBefore = 1); rows += Row("The bus was late.")
        }
        repeat(2) {
            rows += Row("(RACE enters and calls to the others.)", x = 260f, gapBefore = 1, italic = true)
            rows += Row("RACE: Hey, Albert, Nancy!", x = 260f, boldWords = 1)
            rows += Row("ALBERT: Hey, Race! Papes ain't movin'.", x = 260f, boldWords = 1)
            rows += Row("JACK: Morning, Miss.", boldWords = 1)
        }
        val r = ScriptImporter(IdGenerator.sequential("t")).import(document(true, rows))
        val byName = r.characters.associate { it.id to it.name }
        val lines = r.items.filterIsInstance<Item.Line>().map { (it.speaker.resolution as? SpeakerRef.Resolution.Single)?.character?.let(byName::get) to it.text }
        assertTrue(("RACE" to "Hey, Albert, Nancy!") in lines, lines.toString())
        assertTrue(("ALBERT" to "Hey, Race! Papes ain't movin'.") in lines, lines.toString())
        assertTrue(("JACK" to "Morning, Miss.") in lines, lines.toString())
    }

    /**
     * A song announced in a direction, then its title set large (Newsies JR): a numbered song heading with the
     * direction's title, once, and never a cue.
     */
    @Test fun anAnnouncedSongsDisplayTitleIsItsHeading() {
        val rows = mutableListOf(Row("ACT I", boldWords = -1))
        repeat(6) {
            rows += Row("NORA", x = 380f, gapBefore = 1); rows += Row("You are late again.")
            rows += Row("THEO", x = 380f, gapBefore = 1); rows += Row("The bus was late.")
        }
        rows += Row("(#4 – THE BUS SONG – REPRISE. NORA and THEO sit.)", x = 260f, gapBefore = 1, italic = true)
        rows += Row("THE BUS SONG", x = 300f, gapBefore = 2, boldWords = -1, scale = 2.5f)
        rows += Row("THE BUS SONG", x = 300f, gapBefore = 2, boldWords = -1, scale = 2.5f)
        rows += Row("NORA", x = 380f, gapBefore = 2); rows += Row("Here it comes.")
        val r = ScriptImporter(IdGenerator.sequential("t")).import(document(true, rows))
        val songs = r.items.filterIsInstance<Item.Heading>().filter { it.level == HeadingLevel.SONG }
        assertEquals(listOf("4. THE BUS SONG – REPRISE"), songs.map { it.title }, r.items.toString())
        assertTrue(r.characters.none { "BUS" in it.name })
    }

    @Test fun importIsDeterministic() {
        val again = ScriptImporter(IdGenerator.sequential("t")).import(document(true, front, page1, page2, back))
        assertEquals(result.items, again.items)
    }

    /**
     * A scan (no style information) that indents its directions well in from the speech, with some printed without
     * brackets: those at the direction indent are directions, and so is a sentence naming characters in capitals
     * where no speech is due, even one run into the speech before it. Lyrics at that indent are in capitals and
     * stay lines.
     */
    @Test fun unbracketedDirectionsInAScan() {
        val rows = mutableListOf(Row("ACT I", boldWords = -1))
        repeat(6) {
            rows += cue("NORA", "You are late again."); rows += dir("(SHE checks her watch)")
            rows += cue("THEO", "The bus was late."); rows += dir("(HE shrugs)")
        }
        rows += cue("NORA", "Well then.")
        rows += dir("a pause while the lights change")
        rows += cue("THEO", "Sing it.")
        rows += Row("LA LA LA THE BUS WAS LATE", x = 274f, gapBefore = 1)
        rows += Row("The lights fade. Back to the STUDY where NORA and THEO wait.", gapBefore = 2)
        rows += cue("NORA", "Done.")
        // Run into the speech at the margin (Jekyll MTI p20).
        rows += cue("THEO", "I did try to warn you.")
        rows += Row("HE leaves. NORA sits.")
        val r = ScriptImporter(IdGenerator.sequential("t")).import(document(false, rows))
        val directions = r.items.filterIsInstance<Item.Direction>().map { it.text }
        assertTrue("a pause while the lights change" in directions, directions.toString())
        assertTrue(directions.any { it.startsWith("The lights fade.") }, directions.toString())
        val lines = r.items.filterIsInstance<Item.Line>().map { it.text }
        assertTrue(lines.any { it.startsWith("LA LA LA") }, lines.toString())
        assertTrue("Done." in lines)
        assertTrue("HE leaves. NORA sits." in directions, directions.toString())
        assertTrue("I did try to warn you." in lines, lines.toString())
    }
}
