package tech.dukedigital.linewise.rehearsal

import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Lane
import kotlin.test.Test
import kotlin.test.assertEquals

/** Side-by-side lanes played with one voice at a time (parallel blocks). */
class LaneOrderTest {
    private val emma = Character(CharacterId("emma"), "EMMA")
    private val danvers = Character(CharacterId("danvers"), "DANVERS")
    private fun say(id: String, who: Character) = Item.Line(ItemId(id), Editor.userSpeaker(who), id)

    // EMMA sings on printed rows 1 and 4; DANVERS on rows 1, 2 and 5.
    private val block = Item.ParallelBlock(
        ItemId("block"),
        listOf(
            Lane("EMMA", listOf(say("e1", emma), say("e4", emma)), mapOf(ItemId("e1") to 1, ItemId("e4") to 4)),
            Lane("DANVERS", listOf(say("d1", danvers), say("d2", danvers), say("d5", danvers)),
                mapOf(ItemId("d1") to 1, ItemId("d2") to 2, ItemId("d5") to 5)),
        ),
    )
    private fun order(o: LaneOrder, mine: Set<CharacterId> = emptySet()) = RehearsalPlan.laneLines(block, mine, o).map { it.id.value }

    @Test fun rowByRowFollowsThePrintedRows() = assertEquals(listOf("e1", "d1", "d2", "e4", "d5"), order(LaneOrder.ROWS))

    @Test fun columnByColumnPlaysEachLaneThrough() = assertEquals(listOf("e1", "e4", "d1", "d2", "d5"), order(LaneOrder.LANES))

    @Test fun myColumnOnlyLeavesTheOthersOut() {
        assertEquals(listOf("e1", "e4"), order(LaneOrder.MY_LANE, setOf(emma.id)))
        // Not in the block: everything, row by row.
        assertEquals(order(LaneOrder.ROWS), order(LaneOrder.MY_LANE))
    }

    @Test fun lanesWithoutPrintedRowsPlayInTurn() {
        val handMade = block.copy(lanes = block.lanes.map { it.copy(rowOf = emptyMap()) })
        assertEquals(listOf("e1", "e4", "d1", "d2", "d5"), RehearsalPlan.laneLines(handMade, emptySet(), LaneOrder.ROWS).map { it.id.value })
    }

    @Test fun thePlanUsesTheSetting() {
        val doc = ScriptDocument(listOf(Placed(0.0, block)), listOf(PlacedCharacter(0, emma), PlacedCharacter(1, danvers)))
        val cues = RehearsalPlan.cues(doc, RehearsalScope.WholeScript, setOf(danvers.id), LaneOrder.MY_LANE).map { it.item.value }
        assertEquals(listOf("d1", "d2", "d5"), cues)
    }

    @Test fun rehearseFromABlockStartsAtItsFirstLine() {
        val doc = ScriptDocument(
            listOf(say("x", emma), block, say("y", danvers)).mapIndexed { i, it -> Placed(i.toDouble(), it) },
            listOf(PlacedCharacter(0, emma), PlacedCharacter(1, danvers)),
        )
        val cues = RehearsalPlan.cues(doc, RehearsalScope.WholeScript, emptySet(), LaneOrder.ROWS)
        assertEquals("e1", cues[RehearsalPlan.startIndex(cues, doc, ItemId("block"))].item.value)
        assertEquals("d2", cues[RehearsalPlan.startIndex(cues, doc, ItemId("d2"))].item.value)
        assertEquals("y", cues[RehearsalPlan.startIndex(cues, doc, ItemId("y"))].item.value)
    }
}
