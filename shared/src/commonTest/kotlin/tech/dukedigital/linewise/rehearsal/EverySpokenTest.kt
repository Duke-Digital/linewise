package tech.dukedigital.linewise.rehearsal

import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Span
import tech.dukedigital.linewise.model.SpeakerRef
import kotlin.test.Test
import kotlin.test.assertEquals

/** What pruning keeps: everything any run of the script could say, in every voice that could say it. */
class EverySpokenTest {
    private val nora = Character(CharacterId("nora"), "NORA")
    private val theo = Character(CharacterId("theo"), "THEO")
    private fun doc(vararg items: Item) = ScriptDocument(items.mapIndexed { i, it -> Placed(i.toDouble(), it) }, listOf(PlacedCharacter(0, nora), PlacedCharacter(1, theo)))

    @Test fun linesInEachSpeakersVoiceWithAndWithoutAsidesAndDirectionsInTheNarrators() {
        val both = SpeakerRef("NORA, THEO", SpeakerRef.Resolution.ListOf(listOf(nora.id, theo.id)), setOf(nora.id, theo.id))
        val d = doc(
            Item.Heading(ItemId("h"), level = tech.dukedigital.linewise.model.HeadingLevel.SCENE, title = "Scene 1"),
            Item.Line(ItemId("a"), Editor.userSpeaker(nora), "(softly) Hello.", parentheticals = listOf(Span(0, 8))),
            Item.Direction(ItemId("x"), "THEO enters."),
            Item.Line(ItemId("b"), both, "Together!"),
        )
        assertEquals(
            listOf(
                Upcoming("(softly) Hello.", nora.id), Upcoming("Hello.", nora.id),
                Upcoming("THEO enters.", null),
                Upcoming("Together!", nora.id), Upcoming("Together!", theo.id),
            ),
            RehearsalPlan.everySpoken(d),
        )
    }
}
