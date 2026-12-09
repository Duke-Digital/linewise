package tech.dukedigital.linewise.ui.reader

import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Lane
import tech.dukedigital.linewise.model.SpeakerRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReaderSearchTest {
    private fun line(id: String, text: String) = Item.Line(ItemId(id), SpeakerRef("C", SpeakerRef.Resolution.Single(CharacterId("c")), setOf(CharacterId("c"))), text)

    @Test fun findsEveryMatchInScriptOrderIgnoringCaseAndAccents() {
        val items = listOf(
            Item.Heading(ItemId("h"), HeadingLevel.SONG, "Café Song"),
            Item.Direction(ItemId("d"), "(She enters the CAFE.)"),
            line("l1", "A cafe, a café, another cafe’s door."),
            Item.ParallelBlock(ItemId("b"), listOf(Lane("A", listOf(line("a1", "no match"))), Lane("B", listOf(line("b1", "the cafe"))))),
        )
        val doc = ScriptDocument(items.mapIndexed { i, it -> Placed(i.toDouble(), it) }, emptyList())
        val hits = ReaderSearch.find(doc, " Cafe ")
        assertEquals(listOf("h", "d", "l1", "l1", "l1", "b1"), hits.map { it.item.value })
        assertEquals(0..3, hits[0].range)
        assertEquals("CAFE", (items[1] as Item.Direction).text.substring(hits[1].range))
        // The curly apostrophe after the third match does not shift where matches fall.
        assertEquals(listOf(2..5, 10..13, 24..27), hits.filter { it.item.value == "l1" }.map { it.range })
        assertTrue(ReaderSearch.find(doc, "  ").isEmpty())
        // Whole words: not inside "cafes" or "cafe's", but beside punctuation and quotes.
        val words = ScriptDocument(listOf(line("w", "cafe, cafes, cafe's, \"cafe\" (cafe) decafe cafe")).mapIndexed { i, it -> Placed(i.toDouble(), it) }, emptyList())
        assertEquals(listOf(0..3, 22..25, 29..32, 42..45), ReaderSearch.find(words, "cafe", wholeWords = true).map { it.range })
        assertEquals(7, ReaderSearch.find(words, "cafe").size)
        val drawn = ReaderSearch.byItem(hits, 3)
        assertEquals(listOf(false, true, false), drawn.getValue(ItemId("l1")).map { it.second })
    }
}
