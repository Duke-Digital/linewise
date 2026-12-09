package tech.dukedigital.linewise.model

import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.rehearsal.RehearsalPlan
import tech.dukedigital.linewise.rehearsal.RehearsalScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SectionsTest {
    private val nora = Character(CharacterId("nora"), "NORA")
    private fun say(id: String, text: String) = Item.Line(ItemId(id), Editor.userSpeaker(nora), text)
    private val items = listOf(
        Item.Heading(ItemId("act"), HeadingLevel.ACT, "Act One"),
        Item.Heading(ItemId("s1"), HeadingLevel.SCENE, "Scene 1"),
        say("a", "One."),
        Item.Direction(ItemId("d"), "(She goes.)"),
        say("b", "Two."),
        Item.Heading(ItemId("s2"), HeadingLevel.SCENE, "Scene 2"),
        say("c", "Three."),
        Item.Heading(ItemId("act2"), HeadingLevel.ACT, "Act Two"),
        say("e", "Four."),
    )
    private val doc = ScriptDocument(items.mapIndexed { i, it -> Placed(i * 10.0, it) }, listOf(PlacedCharacter(0, nora)))
    private fun ids(r: IntRange?) = r?.map { doc.items[it].item.id.value }

    @Test fun anyKindOfItemCanStartOrEndASection() {
        val s = Sections.between(doc, SectionId("x"), "Kite", ItemId("d"), ItemId("s2"))!!
        assertEquals(listOf("d", "b", "s2"), ids(Sections.range(doc, s)))
    }

    @Test fun endsPickedBackwardsAreSwapped() {
        val s = Sections.between(doc, SectionId("x"), "Kite", ItemId("c"), ItemId("a"))!!
        assertEquals(ItemId("a"), s.start)
        assertEquals(listOf("a", "d", "b", "s2", "c"), ids(Sections.range(doc, s)))
    }

    @Test fun aDeletedEndFallsBackToWhereItWas() {
        val s = Sections.between(doc, SectionId("x"), "Kite", ItemId("a"), ItemId("b"))!!
        val without = ScriptDocument(doc.items.filter { it.item.id.value !in setOf("a", "b") }, doc.characters)
        assertEquals(listOf("d"), Sections.range(without, s)?.map { without.items[it].item.id.value })
        val empty = ScriptDocument(emptyList(), doc.characters)
        assertNull(Sections.range(empty, s))
    }

    @Test fun movingOneEnd() {
        val s = Sections.between(doc, SectionId("x"), "Kite", ItemId("a"), ItemId("b"))!!
        assertEquals(listOf("a", "d", "b", "s2", "c"), ids(Sections.range(doc, Sections.withEnd(doc, s, ItemId("c"), start = false)!!)))
        // Moving the start past the end swaps them.
        assertEquals(listOf("b", "s2", "c", "act2", "e"), ids(Sections.range(doc, Sections.withEnd(doc, s, ItemId("e"), start = true)!!)))
    }

    @Test fun headingsCoverTheirScenes() {
        assertEquals(listOf("s1", "a", "d", "b"), ids(Sections.headingRange(doc, ItemId("s1"))))
        assertEquals(listOf("act", "s1", "a", "d", "b", "s2", "c"), ids(Sections.headingRange(doc, ItemId("act"))))
        assertNull(Sections.headingRange(doc, ItemId("a")))
    }

    @Test fun namesComeFromTheNearestHeading() {
        assertEquals("Scene 1", Sections.suggestName(doc, doc.indexOf(ItemId("b"))))
        assertEquals("Act Two", Sections.suggestName(doc, doc.indexOf(ItemId("e"))))
    }

    @Test fun rehearsingASectionRunsOnlyItsItems() {
        val s = Sections.between(doc, SectionId("x"), "Kite", ItemId("b"), ItemId("c"))!!
        val cues = RehearsalPlan.cues(doc, RehearsalScope.InSection(s), setOf(nora.id))
        assertEquals(listOf("b", "s2", "c"), cues.map { it.item.value })
    }
}
