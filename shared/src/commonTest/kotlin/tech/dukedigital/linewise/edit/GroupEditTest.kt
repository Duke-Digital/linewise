package tech.dukedigital.linewise.edit

import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SpeakerRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupEditTest {
    private val frog = Character(CharacterId("frog"), "FROG")
    private val three = Character(CharacterId("three"), "THREE BIRDS", aliases = setOf("3 BIRDS"))
    private val man = Character(CharacterId("man"), "MAN BIRD")
    private val lady1 = Character(CharacterId("l1"), "LADY BIRD 1")
    private val lady2 = Character(CharacterId("l2"), "LADY BIRD 2")
    private val birds = setOf(man.id, lady1.id, lady2.id)
    private val doc = ScriptDocument(
        listOf(
            Item.Line(ItemId("a"), SpeakerRef("THREE BIRDS", SpeakerRef.Resolution.Single(three.id), setOf(three.id)), "WE FLEW SOUTH"),
            Item.Line(ItemId("b"), SpeakerRef("FROG, THREE BIRDS", SpeakerRef.Resolution.ListOf(listOf(frog.id, three.id)), setOf(frog.id, three.id)), "SPRING"),
            Item.Direction(ItemId("c"), "(THREE BIRDS enter.)", mentions = setOf(three.id)),
            Item.Line(ItemId("d"), Editor.userSpeaker(frog), "Hello."),
        ).mapIndexed { i, it -> Placed(i.toDouble(), it) },
        listOf(frog, three, man, lady1, lady2).mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) },
    )
    private val editor = Editor(IdGenerator.sequential("g"))

    @Test fun aCharacterBecomesAGroupOfOthers() {
        val e = editor.characterToGroup(doc, three.id, birds)!!
        val after = doc.apply(e)
        assertNull(after.character(three.id))
        val g = after.groups.single().group
        assertEquals("THREE BIRDS", g.name); assertEquals(birds, g.members); assertEquals(setOf("3 BIRDS"), g.aliases)
        val a = after.item(ItemId("a")) as Item.Line
        assertEquals(birds, a.speaker.members)
        assertEquals(SpeakerRef.Resolution.NamedGroup(g.id), a.speaker.resolution)
        assertEquals("THREE BIRDS", a.speaker.printed)
        val b = after.item(ItemId("b")) as Item.Line
        assertEquals(birds + frog.id, b.speaker.members)
        assertEquals(birds, (after.item(ItemId("c")) as Item.Direction).mentions)
        assertEquals(3, e.count)
        // Undo puts everything back.
        assertEquals(doc, after.apply(e.inverse()))
    }

    @Test fun changingMembersMovesTheGroupsLines() {
        val made = doc.apply(editor.characterToGroup(doc, three.id, birds)!!)
        val g = made.groups.single().group
        val after = made.apply(editor.setGroupMembers(made, g.id, setOf(man.id, lady1.id))!!)
        assertEquals(setOf(man.id, lady1.id), (after.item(ItemId("a")) as Item.Line).speaker.members)
        // A list line that named the group directly is not a group line: it keeps its members.
        assertEquals(birds + frog.id, (after.item(ItemId("b")) as Item.Line).speaker.members)
    }

    @Test fun aGroupCanBecomeACharacterAgain() {
        val made = doc.apply(editor.characterToGroup(doc, three.id, birds)!!)
        val after = made.apply(editor.groupToCharacter(made, made.groups.single().group.id)!!)
        assertTrue(after.groups.isEmpty())
        val c = after.characters.single { it.character.name == "THREE BIRDS" }.character
        assertEquals(setOf(c.id), (after.item(ItemId("a")) as Item.Line).speaker.members)
    }

    @Test fun aGroupNeedsOtherMembers() {
        assertNull(editor.characterToGroup(doc, three.id, emptySet()))
        assertNull(editor.characterToGroup(doc, three.id, setOf(three.id)))
    }
}
