package tech.dukedigital.linewise.edit

import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Lane
import tech.dukedigital.linewise.model.SungState
import tech.dukedigital.linewise.model.allLines
import tech.dukedigital.linewise.rehearsal.LaneOrder
import tech.dukedigital.linewise.rehearsal.RehearsalPlan
import tech.dukedigital.linewise.rehearsal.RehearsalScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Editing side-by-side lanes: lines inside them, and blocks made and taken apart. */
class LaneEditTest {
    private val emma = Character(CharacterId("emma"), "EMMA")
    private val danvers = Character(CharacterId("danvers"), "DANVERS")
    private val lucy = Character(CharacterId("lucy"), "LUCY")
    private fun say(id: String, who: Character, text: String = id) = Item.Line(ItemId(id), Editor.userSpeaker(who), text)
    private val editor = Editor(IdGenerator.sequential("new"))

    private val block = Item.ParallelBlock(
        ItemId("block"),
        listOf(
            Lane("EMMA", listOf(say("e1", emma), say("e4", emma)), mapOf(ItemId("e1") to 1, ItemId("e4") to 4)),
            Lane("DANVERS", listOf(say("d1", danvers), say("d2", danvers)), mapOf(ItemId("d1") to 1, ItemId("d2") to 2)),
        ),
    )
    private val doc = ScriptDocument(
        listOf(say("before", lucy), block, say("after", lucy)).mapIndexed { i, it -> Placed(i.toDouble(), it) },
        listOf(emma, danvers, lucy).mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) },
    )
    private fun ids(d: ScriptDocument) = d.items.map { it.item.id.value }
    private fun laneOf(d: ScriptDocument, id: String) = (d.item(ItemId("block")) as Item.ParallelBlock).lanes.first { l -> l.lines.any { it.id.value == id } }

    @Test fun aLineInsideALaneIsFoundAndEdited() {
        assertEquals("EMMA", (doc.item(ItemId("e4")) as Item.Line).speaker.printed)
        assertEquals("block", doc.blockOf(ItemId("e4"))?.item?.id?.value)
        val d = doc.apply(editor.editText(doc, ItemId("e4"), "I ask no more")!!)
        assertEquals("I ask no more", (d.item(ItemId("e4")) as Item.Line).text)
        assertEquals(ids(doc), ids(d))
    }

    @Test fun speakerSungAndSkipWorkInsideLanes() {
        var d = doc.apply(editor.changeSpeaker(doc, listOf(ItemId("d2"), ItemId("before")), Editor.userSpeaker(lucy))!!)
        assertEquals(lucy.id, (d.item(ItemId("d2")) as Item.Line).speaker.members.single())
        assertEquals(lucy.id, (d.item(ItemId("before")) as Item.Line).speaker.members.single())
        d = d.apply(editor.setSung(d, listOf(ItemId("e1")), SungState.SUNG)!!)
        assertEquals(SungState.SUNG, (d.item(ItemId("e1")) as Item.Line).sung)
        d = d.apply(editor.setSkipped(d, listOf(ItemId("e1")), true)!!)
        assertTrue((d.item(ItemId("e1")) as Item.Line).skipped)
    }

    @Test fun deletingALaneLineKeepsTheBlockUntilOneLaneIsLeft() {
        val one = doc.apply(editor.delete(doc, listOf(ItemId("d1")))!!)
        assertEquals(listOf("d2"), laneOf(one, "d2").lines.map { it.id.value })
        // Emptying the DANVERS lane leaves one lane: the block turns back into ordinary lines, in row order.
        val last = editor.delete(one, listOf(ItemId("d2")))!!
        val flat = one.apply(last)
        assertEquals(listOf("before", "e1", "e4", "after"), ids(flat))
        // Undo puts the block back as it was.
        assertEquals(ids(one), ids(flat.apply(last.inverse())))
        assertEquals(listOf("d2"), laneOf(flat.apply(last.inverse()), "d2").lines.map { it.id.value })
    }

    @Test fun separateLanesGivesLinesInPrintedRowOrder() {
        val e = editor.separateLanes(doc, ItemId("block"))!!
        val d = doc.apply(e)
        assertEquals(listOf("before", "e1", "d1", "d2", "e4", "after"), ids(d))
        assertEquals(ids(doc), ids(d.apply(e.inverse())))
    }

    @Test fun selectedLinesGoSideBySideOneLanePerSpeaker() {
        val flat = doc.apply(editor.separateLanes(doc, ItemId("block"))!!)
        val sel = listOf("e1", "d1", "d2", "e4").map { ItemId(it) }
        val d = flat.apply(editor.toLanes(flat, sel)!!)
        assertEquals(3, d.items.size)
        val made = d.items[1].item as Item.ParallelBlock
        assertEquals(listOf("EMMA", "DANVERS"), made.lanes.map { it.label })
        // Row by row plays them in the order they were in.
        val cues = RehearsalPlan.cues(d, RehearsalScope.WholeScript, emptySet(), LaneOrder.ROWS).map { it.item.value }
        assertEquals(listOf("before", "e1", "d1", "d2", "e4", "after"), cues)
        // One speaker only: nothing to put side by side.
        assertNull(editor.toLanes(flat, listOf(ItemId("before"), ItemId("after"))))
    }

    @Test fun allLinesStillCountsEveryLine() {
        assertEquals(6, doc.items.map { it.item }.allLines().count())
    }
}
