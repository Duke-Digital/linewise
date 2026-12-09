package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.model.SungState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fountain read exactly, through laid-out pages. */
class FountainTest {
    private val screenplay = """
        Title: **The Rain**
        Credit: Written by
        Author: A. Writer
        Draft date: 1/1/2026

        FADE IN:

        INT. KITCHEN - DAY #1#
        = Anna waits.

        Rain against the window. ANNA stirs a pot.

        ANNA
        (without turning)
        You're *late*. [[Try it angrier.]]

        BEN (O.S.)
        The bus broke down.

        /* A cut scene.

        INT. HALL - NIGHT

        Gone. */

        @McCLANE
        Yippee.

        Ben comes in, soaked.
        !LOUD NOISES OUTSIDE

        ANNA
        Again?

        BEN ^
        Again.

        > CUT TO:

        .FLASHBACK

        > THE END <

        ===

        EXT. STREET - NIGHT

        BEN
        Anna?
    """.trimIndent()

    private val musical = """
        # Act One

        ## The Kitchen

        ### Rainy Days

        ANNA
        ~Rain, rain,
        ~go away.

        BEN
        No.
    """.trimIndent()

    private fun import(text: String, name: String = "x.fountain") =
        ScriptImporter(IdGenerator.sequential("t")).import(TextImport.layout(text.encodeToByteArray(), name).words())

    private val r = import(screenplay)
    private val names = r.characters.associate { it.id to it.name }
    private fun who(l: Item.Line) = l.speaker.members.joinToString("+") { names[it]!! }

    @Test fun titleAndFormat() {
        assertEquals("The Rain", r.title)
        assertEquals(ScriptFormat.SCREENPLAY, r.format)
    }

    @Test fun speakersAsWritten() {
        val lines = r.items.filterIsInstance<Item.Line>()
        // The dual dialogue in between is a parallel block of its own.
        assertEquals(listOf("ANNA", "BEN", "MCCLANE", "BEN"), lines.map(::who))
        assertEquals("(without turning) You're late.", lines[0].text)
        assertEquals(setOf("ANNA", "BEN", "MCCLANE"), r.characters.map { it.name }.toSet())
    }

    @Test fun dualDialogueIsAParallelBlock() {
        val block = r.items.filterIsInstance<Item.ParallelBlock>().single()
        assertEquals(listOf("ANNA", "BEN"), block.lanes.map { l -> who(l.lines.single()) })
        assertEquals(listOf("Again?", "Again."), block.lanes.map { it.lines.single().text })
    }

    @Test fun scenesDirectionsAndTheBoneyard() {
        val scenes = r.items.filterIsInstance<Item.Heading>().map { it.level to it.title }
        assertEquals(listOf(HeadingLevel.SCENE to "INT. KITCHEN - DAY", HeadingLevel.SCENE to "FLASHBACK", HeadingLevel.SCENE to "EXT. STREET - NIGHT"), scenes)
        val directions = r.items.filterIsInstance<Item.Direction>().map { it.text }
        assertTrue("Rain against the window. ANNA stirs a pot." in directions, "$directions")
        assertTrue(directions.any { it.startsWith("Ben comes in, soaked.") && it.endsWith("LOUD NOISES OUTSIDE") }, "$directions")
        assertTrue("CUT TO:" in directions && "THE END" in directions && "FADE IN:" in directions, "$directions")
        // The boneyard is gone, scene and all.
        assertFalse(r.items.any { it is Item.Heading && it.title.contains("HALL") })
    }

    @Test fun notesAndSynopsesBecomeNotes() {
        val byText = r.notes.values.toSet()
        assertEquals(setOf("Anna waits.", "Try it angrier."), byText)
        val heading = r.items.first { it is Item.Heading }
        assertEquals("Anna waits.", r.notes[heading.id])
        val first = r.items.filterIsInstance<Item.Line>().first()
        assertEquals("Try it angrier.", r.notes[first.id])
    }

    @Test fun emphasisBecomesStyle() {
        val words = TextImport.layout(screenplay.encodeToByteArray(), "x.fountain").words().pages.flatMap { it.words }
        assertTrue(words.single { it.text == "late." }.italic == true)
        assertTrue(words.first { it.text == "Rain" }.bold == true) // the title page's **The Rain**
    }

    @Test fun pageBreaksAreKept() {
        val doc = TextImport.layout(screenplay.encodeToByteArray(), "x.fountain").words()
        // The title page, the script, then "===" before the street.
        assertEquals(3, doc.pages.size)
        assertTrue(doc.pages.last().words.any { it.text == "STREET" })
    }

    @Test fun sectionsAreActsScenesAndSongs() {
        val m = import(musical)
        assertEquals(ScriptFormat.MUSICAL, m.format)
        assertEquals(
            listOf(HeadingLevel.ACT to "Act One", HeadingLevel.SCENE to "The Kitchen", HeadingLevel.SONG to "Rainy Days"),
            m.items.filterIsInstance<Item.Heading>().map { it.level to it.title },
        )
        val lines = m.items.filterIsInstance<Item.Line>()
        assertEquals("Rain, rain,\ngo away.", lines[0].text)
        assertEquals(SungState.SUNG, lines[0].sung)
        assertEquals(SungState.SPOKEN, lines[1].sung)
    }

    @Test fun aSectionWithoutLyricsIsNoSong() {
        val m = import("### A thought\n= Its synopsis.\n\nANNA\nHello.\n")
        assertTrue(m.items.none { it is Item.Heading })
        // Its synopsis moves on to what follows.
        assertEquals(listOf("Its synopsis."), m.notes.values.toList())
    }

    @Test fun fountainSavedAsTxtIsRecognised() {
        assertEquals(TextFormat.FOUNTAIN, TextImport.format("rain.txt", screenplay))
        val typed = "INT. KITCHEN - DAY\n\n" + (1..4).joinToString("\n\n") { "               ANNA\n     Line $it." }
        assertEquals(TextFormat.PLAIN, TextImport.format("rain.txt", typed))
        val bare = (1..4).joinToString("\n\n") { "ANNA\nLine $it." }
        // Cues at the margin alone are how many typed plays are set too: Fountain needs a sign of its own.
        assertEquals(TextFormat.PLAIN, TextImport.format("rain.txt", "\n" + bare))
        assertEquals(TextFormat.FOUNTAIN, TextImport.format("rain.txt", "\nEXT. ROOF - NIGHT\n\n" + bare))
        assertEquals(TextFormat.FOUNTAIN, TextImport.format("rain.txt", "\n# Act One\n\n" + bare))
    }
}
