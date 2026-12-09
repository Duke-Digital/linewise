package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.PlacedGroup
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Group
import tech.dukedigital.linewise.model.GroupId
import tech.dukedigital.linewise.model.GroupVoiceMode
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals

/** How lines said by several characters are voiced. */
class GroupVoiceTest {
    private val me = Character(CharacterId("me"), "ME", isMine = true)
    private val nora = Character(CharacterId("nora"), "NORA")
    private val theo = Character(CharacterId("theo"), "THEO")
    private val cast = listOf(me, nora, theo)

    private fun doc(group: Group, vararg items: Item) = ScriptDocument(
        items.mapIndexed { i, it -> Placed(i.toDouble(), it) }, cast.mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) },
        groups = listOf(PlacedGroup(0L, group)),
    )
    private fun lines(d: ScriptDocument, settings: RehearsalSettings) = runTest {
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), object : Voice {
            override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) {}
            override fun stop() {}
        }, null)
        e.load(RehearsalPlan.cues(d, RehearsalScope.WholeScript, setOf(me.id)), settings)
        result = e.spokenLines()
    }
    private var result: List<Upcoming> = emptyList()

    @Test fun aGroupUsesItsOwnVoiceAndChorus() {
        val g = Group(GroupId("g"), "BOTH", setOf(nora.id, theo.id), voiceMode = GroupVoiceMode.CHORUS, voiceId = "supertonic:F2")
        lines(doc(g, Item.Line(ItemId("a"), Editor.groupSpeaker(g), "Hello!")), RehearsalSettings())
        assertEquals(listOf(Upcoming("Hello!", nora.id, "supertonic:F2", together = listOf(theo.id))), result)
    }

    @Test fun otherSharedLinesFollowTheChorusSettingAndOneVoiceIsNeverAChorus() {
        val g = Group(GroupId("g"), "BOTH", setOf(nora.id, theo.id))
        val d = doc(
            g,
            Item.Line(ItemId("a"), Editor.userSpeakers(listOf(nora, theo))!!, "Together."),
            Item.Line(ItemId("b"), Editor.groupSpeaker(g), "Single."),
            Item.Line(ItemId("c"), Editor.userSpeakers(listOf(me, nora))!!, "With me."),
        )
        lines(d, RehearsalSettings(chorusShared = true, partnersSayShared = true))
        assertEquals(
            listOf(Upcoming("Together.", nora.id, together = listOf(theo.id)), Upcoming("Single.", nora.id), Upcoming("With me.", nora.id)),
            result,
        )
        lines(d, RehearsalSettings(partnersSayShared = true))
        assertEquals(listOf(true, true, true), result.map { it.together.isEmpty() })
    }

    @Test fun aLineMarkedAsDifferentSentencesAlwaysUsesSeveralVoices() {
        val g = Group(GroupId("g"), "BOTH", setOf(nora.id, theo.id))
        val split = Item.Line(ItemId("a"), Editor.userSpeakers(listOf(nora, theo))!!, "Where were you? We waited.", split = true)
        val d = doc(g, split)
        lines(d, RehearsalSettings())
        assertEquals(listOf(Upcoming("Where were you? We waited.", nora.id, together = listOf(theo.id), split = true)), result)
        // Pruning keeps each sentence in each speaker's voice.
        val kept = RehearsalPlan.everySpoken(d).map { it.text to it.speaker }.toSet()
        assertEquals(true, ("Where were you?" to theo.id) in kept && ("We waited." to nora.id) in kept)
    }

    @Test fun aGroupsLinesFollowItsMembersInEachScene() {
        val g = Group(GroupId("g"), "BOTH", setOf(nora.id, theo.id))
        val s1 = Item.Heading(ItemId("s1"), level = tech.dukedigital.linewise.model.HeadingLevel.SCENE, title = "Scene 1")
        val s2 = Item.Heading(ItemId("s2"), level = tech.dukedigital.linewise.model.HeadingLevel.SCENE, title = "Scene 2")
        val d = doc(g, s1, Item.Line(ItemId("a"), Editor.groupSpeaker(g), "One."), s2, Item.Line(ItemId("b"), Editor.groupSpeaker(g), "Two."))
        val editor = Editor()
        val after = d.apply(editor.setSceneMembers(d, g.id, s2.id, setOf(theo.id))!!)
        fun members(doc: ScriptDocument, id: String) = (doc.item(ItemId(id)) as Item.Line).speaker.members
        assertEquals(setOf(nora.id, theo.id), members(after, "a"))
        assertEquals(setOf(theo.id), members(after, "b"))
        // Changing the usual members leaves the scene with its own.
        val after2 = after.apply(editor.setGroupMembers(after, g.id, setOf(nora.id))!!)
        assertEquals(setOf(nora.id), members(after2, "a"))
        assertEquals(setOf(theo.id), members(after2, "b"))
        // Back to the usual members.
        val after3 = after2.apply(editor.setSceneMembers(after2, g.id, s2.id, null)!!)
        assertEquals(setOf(nora.id), members(after3, "b"))
        // A line given to the group in scene 2 gets that scene's members.
        val plain = after.apply(editor.changeSpeaker(after, listOf(ItemId("b")), Editor.userSpeaker(nora))!!)
        val back = plain.apply(editor.changeSpeaker(plain, listOf(ItemId("b")), Editor.groupSpeaker(plain.group(g.id)!!))!!)
        assertEquals(setOf(theo.id), members(back, "b"))
    }
}
