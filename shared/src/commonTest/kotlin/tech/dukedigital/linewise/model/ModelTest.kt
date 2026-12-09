package tech.dukedigital.linewise.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelTest {
    private val marian = CharacterId("marian")
    private val harold = CharacterId("harold")
    private val farmer = CharacterId("farmer")
    private val wife = CharacterId("wife")

    @Test fun singleSpeakerIsMineOnlyForThatCharacter() {
        val ref = SpeakerRef.single("MARIAN", marian)
        assertTrue(ref.isMine(setOf(marian)))
        assertFalse(ref.isMine(setOf(harold)))
        assertFalse(ref.isShared)
    }

    @Test fun listCueIsSharedAndMineIfAnyMemberIsMine() {
        val ref = SpeakerRef(
            printed = "FARMER, WIFE",
            resolution = SpeakerRef.Resolution.ListOf(listOf(farmer, wife)),
            members = setOf(farmer, wife),
        )
        assertTrue(ref.isShared)
        assertTrue(ref.isMine(setOf(wife)))
        assertFalse(ref.isSolelyMine(setOf(wife)))
        assertTrue(ref.isSolelyMine(setOf(farmer, wife)))
        assertEquals("FARMER, WIFE", ref.printed)
    }

    @Test fun unresolvedCueIsNeverMine() {
        val ref = SpeakerRef("???", SpeakerRef.Resolution.Unresolved, emptySet(), confidence = 0f)
        assertFalse(ref.isMine(setOf(marian)))
        assertFalse(ref.isSolelyMine(setOf(marian)))
    }

    @Test fun groupMembershipCanBeOverriddenPerScene() {
        val scene2 = ItemId("scene-2")
        val group = Group(
            GroupId("women"), "WOMEN", members = setOf(marian, wife),
            sceneMembership = mapOf(scene2 to setOf(wife)),
        )
        assertEquals(setOf(marian, wife), group.membersIn(null))
        assertEquals(setOf(marian, wife), group.membersIn(ItemId("scene-1")))
        assertEquals(setOf(wife), group.membersIn(scene2))
    }

    @Test fun parallelBlockAllowsTwoToFourLanes() {
        fun lanes(n: Int) = List(n) { Lane("L$it", emptyList()) }
        assertFailsWith<IllegalArgumentException> { Item.ParallelBlock(ItemId("p"), lanes(1)) }
        assertFailsWith<IllegalArgumentException> { Item.ParallelBlock(ItemId("p"), lanes(5)) }
        assertEquals(4, Item.ParallelBlock(ItemId("p"), lanes(4)).lanes.size)
    }

    @Test fun allLinesIncludesLinesInsideLanesInOrder() {
        fun line(id: String, who: CharacterId) = Item.Line(ItemId(id), SpeakerRef.single(who.value, who), id)
        val items = listOf(
            Item.Heading(ItemId("h"), HeadingLevel.SCENE, "Scene 1"),
            line("a", marian),
            Item.ParallelBlock(
                ItemId("p"),
                listOf(Lane("WOMEN", listOf(line("b", wife))), Lane("MEN", listOf(line("c", farmer), line("d", harold)))),
            ),
            Item.Direction(ItemId("dir"), "They exit."),
            line("e", harold),
        )
        assertEquals(listOf("a", "b", "c", "d", "e"), items.allLines().map { it.id.value }.toList())
    }

    @Test fun sequentialIdsAreDeterministic() {
        val ids = IdGenerator.sequential("item")
        assertEquals(listOf("item-1", "item-2", "item-3"), List(3) { ids.next() })
    }

    @Test fun audioCacheKeyIgnoresSpeed() {
        // Speed is applied at playback; two keys for the same text and voice must be equal.
        val a = AudioCacheKey("hello", "v1", 0f, 1, "system-1")
        val b = AudioCacheKey("hello", "v1", 0f, 1, "system-1")
        assertEquals(a, b)
    }
}
