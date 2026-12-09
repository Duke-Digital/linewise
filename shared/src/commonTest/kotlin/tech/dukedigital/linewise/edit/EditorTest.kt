package tech.dukedigital.linewise.edit

import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.ImportFlag
import tech.dukedigital.linewise.model.ImportInfo
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SpeakerRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorTest {
    private val nora = Character(CharacterId("nora"), "NORA")
    private val theo = Character(CharacterId("theo"), "THEO")
    private val noraTypo = Character(CharacterId("nora2"), "N0RA", status = CharacterStatus.PROVISIONAL)
    private fun say(id: String, who: Character, text: String) = Item.Line(ItemId(id), Editor.userSpeaker(who), text)

    private val doc = ScriptDocument(
        items = listOf(
            Item.Heading(ItemId("h"), HeadingLevel.SCENE, "Scene 1"),
            say("a", nora, "Ten minutes to places."),
            Item.Direction(ItemId("d"), "(He sets down the coffee.)"),
            say("b", theo, "I know it. I just don’t know it yet."),
            Item.Line(ItemId("c"), Editor.userSpeaker(noraTypo).copy(confidence = 0.5f), "Then learn it.", import = ImportInfo(0.5f, setOf(ImportFlag.LOW_CONFIDENCE_CUE))),
            Item.Unclassified(ItemId("u"), "stray text"),
        ).mapIndexed { i, it -> Placed(i.toDouble(), it) },
        characters = listOf(nora, theo, noraTypo).mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) },
    )
    private val editor = Editor(IdGenerator.sequential("new"))
    private fun ids(vararg s: String) = s.map { ItemId(it) }
    private fun lines(d: ScriptDocument) = d.items.map { it.item }.filterIsInstance<Item.Line>()

    @Test fun changeSpeakerClearsImportDoubts() {
        val e = editor.changeSpeaker(doc, ids("c"), Editor.userSpeaker(nora))!!
        val c = doc.apply(e).item(ItemId("c")) as Item.Line
        assertEquals(setOf(nora.id), c.speaker.members)
        assertTrue(ImportFlag.LOW_CONFIDENCE_CUE !in c.import.flags && ImportFlag.EDITED in c.import.flags)
        assertEquals(1f, c.import.confidence)
    }

    @Test fun changeSpeakerOnManyLinesSkipsDirections() {
        val e = editor.changeSpeaker(doc, ids("a", "d", "b"), Editor.userSpeaker(theo))!!
        assertEquals(2, e.count)
        assertTrue(lines(doc.apply(e)).filter { it.id.value in setOf("a", "b") }.all { it.speaker.members == setOf(theo.id) })
    }

    @Test fun splitKeepsIdOnFirstHalf() {
        val text = "I know it. I just don’t know it yet."
        val e = editor.split(doc, ItemId("b"), text.indexOf("I just"), Editor.userSpeaker(nora))!!
        val after = doc.apply(e)
        val i = after.indexOf(ItemId("b"))
        assertEquals("I know it.", (after.items[i].item as Item.Line).text)
        val second = after.items[i + 1].item as Item.Line
        assertEquals("I just don’t know it yet.", second.text)
        assertEquals(setOf(nora.id), second.speaker.members)
        assertTrue(after.items[i + 1].position < after.items[i + 2].position, "second half sits before the next item")
    }

    @Test fun splitAtAnEdgeDoesNothing() {
        assertNull(editor.split(doc, ItemId("b"), 0))
    }

    @Test fun mergeKeepsFirstIdAndJoinsInScriptOrder() {
        val e = editor.merge(doc, ids("b", "a"))!!
        val after = doc.apply(e)
        val a = after.item(ItemId("a")) as Item.Line
        assertEquals("Ten minutes to places. I know it. I just don’t know it yet.", a.text)
        assertNull(after.item(ItemId("b")))
    }

    @Test fun missedHeadingsCanBeMadeAndInserted() {
        // A direction the import took for stage business is really a scene heading; it keeps its ID.
        val made = doc.apply(editor.toHeading(doc, ids("d"), HeadingLevel.SCENE)!!)
        assertEquals(Item.Heading(ItemId("d"), HeadingLevel.SCENE, "(He sets down the coffee.)", made.item(ItemId("d"))!!.import), made.item(ItemId("d")))
        // A heading changes level; one already at that level is left alone.
        assertNull(editor.toHeading(doc, ids("h"), HeadingLevel.SCENE))
        assertEquals(HeadingLevel.ACT, (doc.apply(editor.toHeading(doc, ids("h"), HeadingLevel.ACT)!!).item(ItemId("h")) as Item.Heading).level)
        // And back to a direction.
        assertTrue(doc.apply(editor.toDirection(doc, ids("h"))!!).item(ItemId("h")) is Item.Direction)
        // Inserted after a line.
        val ins = doc.apply(editor.insert(doc, ItemId("b"), " Scene 2 ", null, HeadingLevel.SCENE)!!)
        val i = ins.indexOf(ItemId("b"))
        assertEquals(Item.Heading(ItemId("new-1"), HeadingLevel.SCENE, "Scene 2"), ins.items[i + 1].item)
        assertEquals(ItemId("new-1"), ins.sceneOf(ItemId("c")))
    }

    @Test fun convertToDirectionAndBack() {
        val toDir = editor.toDirection(doc, ids("a"))!!
        val d1 = doc.apply(toDir)
        assertTrue(d1.item(ItemId("a")) is Item.Direction)
        val toLine = editor.toLine(d1, ids("a", "u"), Editor.userSpeaker(theo))!!
        val d2 = d1.apply(toLine)
        assertTrue(d2.item(ItemId("a")) is Item.Line && d2.item(ItemId("u")) is Item.Line)
    }

    @Test fun mergeCharactersReResolvesTheirLines() {
        val e = editor.mergeCharacters(doc, noraTypo.id, nora.id)!!
        val after = doc.apply(e)
        assertNull(after.character(noraTypo.id))
        assertTrue("N0RA" in after.character(nora.id)!!.aliases)
        assertEquals(setOf(nora.id), (after.item(ItemId("c")) as Item.Line).speaker.members)
    }

    @Test fun moveSwapsWithTheNeighbour() {
        val e = editor.move(doc, ids("b"), -1)!!
        val order = doc.apply(e).items.map { it.item.id.value }
        assertEquals(listOf("h", "a", "b", "d", "c", "u"), order)
        assertNull(editor.move(doc, ids("h"), -1))
    }

    @Test fun insertPlacesTheNewItemAfterTheAnchor() {
        val e = editor.insert(doc, ItemId("d"), "A new line.", Editor.userSpeaker(nora))!!
        val order = doc.apply(e).items.map { it.item.id.value }
        assertEquals(listOf("h", "a", "d", "new-1", "b", "c", "u"), order)
    }

    @Test fun renameCharacterKeepsOldNameAsAlias() {
        val e = editor.renameCharacter(doc, theo.id, "THEODORE")!!
        val t = doc.apply(e).character(theo.id)!!
        assertEquals("THEODORE", t.name)
        assertTrue("THEO" in t.aliases)
    }

    /** Any sequence of edits followed by undoing them returns to the original. */
    @Test fun anySequenceOfEditsUndoesToTheOriginal() {
        repeat(300) { seed ->
            val rnd = Random(seed)
            val ed = Editor(IdGenerator.sequential("s$seed"))
            var d = doc
            val applied = mutableListOf<Edit>()
            repeat(rnd.nextInt(1, 12)) {
                val itemIds = d.items.map { it.item.id }
                val chars = d.characters.map { it.character }
                fun pick(n: Int) = itemIds.shuffled(rnd).take(n)
                val e = when (rnd.nextInt(11)) {
                    0 -> if (chars.isEmpty()) null else ed.changeSpeaker(d, pick(rnd.nextInt(1, 4)), Editor.userSpeaker(chars.random(rnd)))
                    1 -> itemIds.randomOrNull(rnd)?.let { ed.editText(d, it, "edited ${rnd.nextInt()}") }
                    2 -> itemIds.randomOrNull(rnd)?.let { id ->
                        val t = Editor.textOf(d.item(id)!!)
                        if (t.length > 2) ed.split(d, id, rnd.nextInt(1, t.length - 1)) else null
                    }
                    3 -> ed.merge(d, pick(rnd.nextInt(2, 4)))
                    4 -> ed.toDirection(d, pick(2))
                    5 -> if (chars.isEmpty()) null else ed.toLine(d, pick(2), Editor.userSpeaker(chars.random(rnd)))
                    6 -> ed.delete(d, pick(rnd.nextInt(1, 3)))
                    7 -> ed.insert(d, itemIds.randomOrNull(rnd), "inserted", chars.randomOrNull(rnd)?.let(Editor::userSpeaker))
                    8 -> ed.move(d, pick(rnd.nextInt(1, 3)), if (rnd.nextBoolean()) 1 else -1)
                    9 -> if (chars.size < 2) null else chars.shuffled(rnd).let { ed.mergeCharacters(d, it[0].id, it[1].id) }
                    else -> ed.createCharacter(d, "NEW ${rnd.nextInt(100)}")?.first
                }
                if (e != null && !e.isEmpty) { d = d.apply(e); applied += e }
            }
            for (e in applied.asReversed()) d = d.apply(e.inverse())
            assertEquals(doc, d, "seed $seed: undoing ${applied.map { it.kind }} did not restore the original")
        }
    }

    // --- Cast screen ---

    @Test fun highlightFollowsMineUntilTheUserChooses() {
        val mine = doc.apply(editor.setMine(doc, nora.id, true)!!)
        assertTrue(mine.character(nora.id)!!.highlighted)
        assertTrue(!mine.character(theo.id)!!.highlighted)
        // Turned off for the user's own role, on for a partner: both stick, whatever "mine" says later.
        val chosen = mine.apply(editor.setHighlight(mine, nora.id, false)!!).let { it.apply(editor.setHighlight(it, theo.id, true)!!) }
        assertTrue(!chosen.character(nora.id)!!.highlighted)
        assertTrue(chosen.character(theo.id)!!.highlighted)
        val later = chosen.apply(editor.setMine(chosen, theo.id, false) ?: Edit(EditKind.SET_MINE))
        assertTrue(later.character(theo.id)!!.highlighted)
    }

    @Test fun colourAndVoiceEditsUndoExactly() {
        val e1 = editor.setColor(doc, nora.id, 0xFF146C2E)!!
        val e2 = editor.setVoice(doc.apply(e1), nora.id, "voice-a", speedOffset = 2f, pitchOffset = -0.2f)!!
        val after = doc.apply(e1).apply(e2).character(nora.id)!!
        assertEquals(0xFF146C2E, after.color)
        assertEquals("voice-a", after.voiceId)
        assertEquals(0.5f, after.speedOffset) // clamped
        assertEquals(doc, doc.apply(e1).apply(e2).apply(e2.inverse()).apply(e1.inverse()))
        assertNull(editor.setColor(doc, nora.id, null), "no change, no edit")
    }

    @Test fun mergingKeepsTheTargetsChoicesAndTakesTheOthers() {
        val d = doc.apply(editor.setColor(doc, noraTypo.id, 0xFFB3261E)!!).let { it.apply(editor.setHighlight(it, noraTypo.id, true)!!) }
        val merged = d.apply(editor.mergeCharacters(d, noraTypo.id, nora.id)!!).character(nora.id)!!
        assertEquals(0xFFB3261E, merged.color)
        assertEquals(true, merged.highlight)
    }
}
