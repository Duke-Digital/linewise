package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ScriptFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Screenplay conventions. */
class ScreenplayTest {
    @Test fun sceneHeadings() {
        for (t in listOf("INT. KITCHEN - DAY", "EXT. ROOF - NIGHT", "INT./EXT. CAR - MOVING", "I/E VAN", "EST. CITY", "12 INT. HALL - DAY", "12A. EXT. PARK")) {
            assertTrue(Screenplay.isSceneHeading(t), t)
        }
        for (t in listOf("INTERCUT", "Interior shots follow", "EXTRA! EXTRA!", "INTO THE NIGHT")) assertFalse(Screenplay.isSceneHeading(t), t)
    }

    @Test fun transitions() {
        for (t in listOf("CUT TO:", "DISSOLVE TO:", "MATCH CUT TO:", "SMASH CUT TO:", "FADE IN:", "FADE OUT.", "FADE TO BLACK.", "BACK TO SCENE")) {
            assertTrue(Screenplay.isTransition(t), t)
        }
        assertFalse(Screenplay.isTransition("WOODY"))
    }

    @Test fun cuesKeepTheirExtensionsOutOfTheName() {
        fun cue(t: String) = Cues.parse(t, emptyList(), screenplay = true)
        assertEquals("ANDY", cue("ANDY (AS WOODY)")?.name)
        assertEquals("JOR-EL", cue("JOR-EL (V.O.)")?.name)
        assertEquals("BUZZ", cue("BUZZ (O.S.) (CONT'D)")?.name)
        assertTrue(cue("WOODY (CONT'D)")!!.continued)
        assertEquals("ANNA", cue("ANNA (into phone)")?.name)
        // Never an inline cue in a screenplay: "INT. HALL" is no one called INT.
        assertNull(cue("INT. ANDY'S BEDROOM"))
        assertNull(cue("CUT TO:"))
        assertNull(cue("MRS. DAVIS. Hello."))
    }

    private val script = """
        FADE IN:

        INT. KITCHEN - DAY

        Rain against the window. ANNA stirs a pot.

                       ANNA
                 (without turning)
                 You're late.

                       BEN (O.S.)
                 The bus broke down.

        Ben comes in, soaked.

                       BEN
                 Don't look at me like that.
                 (beat)
                 Please.

                                                   CUT TO:

        EXT. STREET - NIGHT

        Empty. A cat crosses.

                       ANNA (V.O.)
                 He was always late.

        INT. HALL - LATER

                       BEN
                 Anna?
    """.trimIndent()

    private val result = ScriptImporter(IdGenerator.sequential("t")).import(PlainText.layout(script, "Rain.txt").words())
    private val names = result.characters.associate { it.id to it.name }

    @Test fun aTypedScreenplayImports() {
        assertEquals(ScriptFormat.SCREENPLAY, result.format)
        assertEquals(setOf("ANNA", "BEN"), result.characters.map { it.name }.toSet())
        val lines = result.items.filterIsInstance<Item.Line>()
        assertEquals(listOf("ANNA", "BEN", "BEN", "ANNA", "BEN"), lines.map { names[it.speaker.members.single()] })
        // The opening parenthetical stays with the speech, as does one in the middle.
        assertTrue(lines[0].text.startsWith("(without turning)") && lines[0].text.endsWith("You're late."), lines[0].text)
        assertTrue("(beat)" in lines[2].text && lines[2].text.endsWith("Please."), lines[2].text)
    }

    @Test fun sceneHeadingsAreScenes() {
        val scenes = result.items.filterIsInstance<Item.Heading>().filter { it.level == HeadingLevel.SCENE }.map { it.title }
        assertEquals(listOf("INT. KITCHEN - DAY", "EXT. STREET - NIGHT", "INT. HALL - LATER"), scenes)
    }

    @Test fun actionAndTransitionsAreDirections() {
        val directions = result.items.filterIsInstance<Item.Direction>().map { it.text }
        assertTrue(directions.any { it.startsWith("Rain against the window") }, "$directions")
        assertTrue(directions.any { it == "Ben comes in, soaked." }, "$directions")
        assertTrue(directions.any { it == "CUT TO:" }, "$directions")
        // Action right after a speech is not more of the speech.
        assertTrue(result.items.filterIsInstance<Item.Line>().none { "soaked" in it.text || "cat" in it.text })
    }
}
