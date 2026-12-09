package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sound effects in brackets and music-cue headings are not characters (White Christmas: RING, KNOCK, MUSIC 2). */
class SilentCharacterTest {
    private val result = ScriptImporter(IdGenerator.sequential("t")).import(
        document(
            true,
            listOf(
                Row("ACT I", boldWords = -1),
                dir("(An office.)", gap = 2),
                cue("NORA", "Good morning, the show."),
                Row("(RING.)", gapBefore = 2, italic = true),
                cue("NORA", "Good morning again."),
                Row("MUSIC 2: Happy Holiday", gapBefore = 2, boldWords = 2),
                cue("THEO", "Hello."),
                Row("(KNOCK.)", gapBefore = 2),
                cue("NORA", "Who is it?"),
                cue("THEO", "Me."),
            ),
        ),
    )

    @Test fun onlyRealSpeakersAreCharacters() {
        assertEquals(setOf("NORA", "THEO"), result.characters.map { it.name }.toSet())
        assertTrue(result.review.none { it is ReviewEntry.ProvisionalCharacter })
    }

    @Test fun theSoundsAreDirectionsAndTheSpeechStaysWithItsSpeaker() {
        assertTrue(result.items.filterIsInstance<Item.Direction>().map { it.text }.containsAll(listOf("(RING.)", "(KNOCK.)")))
        val nora = result.characters.first { it.name == "NORA" }.id
        assertEquals(3, result.items.filterIsInstance<Item.Line>().count { nora in it.speaker.members })
    }
}
