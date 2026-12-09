package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SungState
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class CueOnlyTest {
    private val nora = Character(CharacterId("nora"), "NORA")
    private val theo = Character(CharacterId("theo"), "THEO")
    private val vera = Character(CharacterId("vera"), "VERA")
    private fun say(id: String, text: String, who: Character) = Item.Line(ItemId(id), Editor.userSpeaker(who), text, SungState.SPOKEN)

    // THEO is the user.
    private val doc = ScriptDocument(
        listOf(
            Item.Heading(ItemId("s1"), HeadingLevel.SCENE, "Scene 1"),
            say("a", "Not a cue.", nora),
            say("b", "Also not a cue.", vera),
            say("c", "Your cue.", nora),
            Item.Direction(ItemId("d"), "(She turns.)"),
            say("t1", "My first line.", theo),
            say("t2", "My second line, straight after.", theo),
            say("e", "Not a cue either.", vera),
            say("f", "End of the scene.", nora),
            Item.Heading(ItemId("s2"), HeadingLevel.SCENE, "Scene 2"),
            say("t3", "I open the scene.", theo),
            say("g", "After you.", nora),
        ).mapIndexed { i, it -> Placed(i.toDouble(), it) },
        listOf(nora, theo, vera).mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) },
    )

    private class FakeVoice : Voice {
        val said = mutableListOf<String>()
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) {
            said += text
            delay(text.split(' ').size * 100L)
        }
        override fun stop() {}
    }

    private fun TestScope.engine(mode: RehearsalMode): Pair<RehearsalEngine, FakeVoice> {
        val voice = FakeVoice()
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice)
        e.load(RehearsalPlan.cues(doc, RehearsalScope.WholeScript, setOf(theo.id)), RehearsalSettings(mode = mode, readDirections = true))
        return e to voice
    }

    @Test fun keepsTheUsersLinesAndTheLineBeforeEach() {
        val cues = RehearsalPlan.cues(doc, RehearsalScope.WholeScript, setOf(theo.id))
        val keep = RehearsalPlan.cueOnly(cues)
        assertEquals(listOf("s1", "c", "t1", "t2", "s2", "t3"), cues.filterIndexed { i, _ -> keep[i] }.map { it.item.value })
    }

    @Test fun speaksOnlyCuesAndWaitsOnTheUsersLines() = runTest {
        val (e, voice) = engine(RehearsalMode.CUE_ONLY)
        val waitedOn = mutableListOf<String>()
        e.play()
        while (e.state.value.phase != Phase.DONE) {
            runCurrent()
            val s = e.state.value
            if (s.phase == Phase.WAITING) { waitedOn += s.current!!.item.value; e.skipWait(); runCurrent() } else advanceTimeBy(50)
        }
        // Directions are passed over too, even with "read directions" on: only cues are spoken.
        assertEquals(listOf("Your cue."), voice.said)
        assertEquals(listOf("t1", "t2", "t3"), waitedOn)
    }

    @Test fun nextAndPreviousStepOverTheLinesItPasses() = runTest {
        val (e, _) = engine(RehearsalMode.CUE_ONLY)
        e.next()
        assertEquals("c", e.state.value.current?.item?.value)
        e.next(); e.next(); e.next()
        assertEquals("t3", e.state.value.current?.item?.value)
        e.previous()
        assertEquals("t2", e.state.value.current?.item?.value)
    }

    @Test fun otherModesStillPlayEverything() = runTest {
        val (e, voice) = engine(RehearsalMode.LISTEN)
        e.play(); advanceUntilIdle()
        assertEquals(10, voice.said.size)
    }

    @Test fun aWeakSpotsRunPlaysOnlyThoseLinesWithTheirCues() = runTest {
        val voice = FakeVoice()
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice)
        // In Listen mode, so every line played is spoken and can be counted.
        e.load(RehearsalPlan.cues(doc, RehearsalScope.WholeScript, setOf(theo.id)), RehearsalSettings(mode = RehearsalMode.LISTEN), only = setOf(ItemId("t2"), ItemId("t3")))
        // It starts at the first weak line: t2 follows t1, so it has no partner cue.
        assertEquals("t2", e.state.value.current?.item?.value)
        e.play(); advanceUntilIdle()
        assertEquals(listOf("My second line, straight after.", "I open the scene."), voice.said)
    }
}
