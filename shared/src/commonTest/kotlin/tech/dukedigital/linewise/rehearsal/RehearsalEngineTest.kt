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
import tech.dukedigital.linewise.model.SpeakerRef
import tech.dukedigital.linewise.model.SungState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RehearsalEngineTest {
    private val nora = Character(CharacterId("nora"), "NORA")
    private val theo = Character(CharacterId("theo"), "THEO")
    private fun say(id: String, text: String, vararg who: Character, sung: Boolean = false) = Item.Line(
        ItemId(id),
        if (who.size == 1) Editor.userSpeaker(who[0]) else SpeakerRef("X", SpeakerRef.Resolution.ListOf(who.map { it.id }), who.map { it.id }.toSet()),
        text, if (sung) SungState.SUNG else SungState.SPOKEN,
    )
    private val doc = ScriptDocument(
        listOf(
            Item.Heading(ItemId("s1"), HeadingLevel.SCENE, "Scene 1"),
            say("a", "Ten minutes to places.", nora),
            Item.Direction(ItemId("d"), "(He sets down the coffee.)"),
            say("b", "I know it.", theo),
            say("c", "Then go.", nora),
            say("both", "Places!", nora, theo),
            Item.Heading(ItemId("s2"), HeadingLevel.SCENE, "Scene 2"),
            say("e", "A new scene.", theo),
        ).mapIndexed { i, it -> Placed(i.toDouble(), it) },
        listOf(nora, theo).mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) },
    )

    /** Speaks for 100 ms per word and records what it said, with whose voice and at what speed. */
    private class FakeVoice : Voice {
        val said = mutableListOf<Triple<String, CharacterId?, Float>>()
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) {
            said += Triple(text, speaker, speed)
            onWord(0 until text.indexOf(' ').let { if (it < 0) text.length else it })
            delay((text.split(' ').size * 100 / speed).toLong())
        }
        override fun stop() {}
    }

    private fun TestScope.engine(settings: RehearsalSettings, scope: RehearsalScope = RehearsalScope.WholeScript, mine: Set<CharacterId> = setOf(theo.id)): Pair<RehearsalEngine, FakeVoice> {
        val voice = FakeVoice()
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice)
        e.load(RehearsalPlan.cues(doc, scope, mine), settings)
        return e to voice
    }

    /** Again (car and drive mode): on the user's line, back to its cue; elsewhere, the same line. Next scene: the next heading. */
    @Test fun againAndNextScene() = runTest {
        val (e, _) = engine(RehearsalSettings(mode = RehearsalMode.RUN_LINES))
        val items = e.state.value.cues.map { it.item.value }
        e.jumpTo(items.indexOf("b"))
        e.again()
        assertEquals("a", e.state.value.current?.item?.value)
        e.again()
        assertEquals("a", e.state.value.current?.item?.value)
        // Pressed while paused, it plays as well.
        assertTrue(e.state.value.playing)
        e.pause()
        e.nextScene()
        assertEquals("s2", e.state.value.current?.item?.value)
        e.nextScene()
        assertEquals("s2", e.state.value.current?.item?.value)
    }

    @Test fun runLinesSpeaksPartnersAndWaitsOnMine() = runTest {
        val (e, voice) = engine(RehearsalSettings(mode = RehearsalMode.RUN_LINES))
        e.play(); advanceUntilIdle()
        // THEO is the user: NORA's lines are spoken; THEO's are waits; the shared line waits too (spec default).
        assertEquals(listOf("Ten minutes to places.", "Then go."), voice.said.map { it.first }.filter { it != "A new scene." })
        assertEquals(Phase.DONE, e.state.value.phase)
    }

    @Test fun waitIsSizedToTheLineAndTheUsersSpeed() = runTest {
        val (e, _) = engine(RehearsalSettings(mode = RehearsalMode.RUN_LINES, mySpeed = 0.5f, minWaitMillis = 0, waitMultiplier = 1f))
        e.jumpTo(3); e.play(); runCurrent()
        assertEquals(Phase.WAITING, e.state.value.phase)
        // "I know it." is 3 words: 3 / 2.7 s = 1111 ms, floor 800 ms, doubled at half speed.
        assertEquals(2222, e.state.value.waitTotalMillis)
        advanceTimeBy(1000); runCurrent()
        assertTrue(e.state.value.waitLeftMillis in 1100..1300)
    }

    @Test fun tapToSkipEndsTheWait() = runTest {
        val (e, voice) = engine(RehearsalSettings(mode = RehearsalMode.RUN_LINES))
        e.jumpTo(3); e.play(); runCurrent()
        assertEquals(Phase.WAITING, e.state.value.phase)
        e.skipWait(); runCurrent()
        assertEquals("c", e.state.value.current?.item?.value)
        advanceTimeBy(50); runCurrent()
        assertEquals("Then go.", voice.said.last().first)
    }

    @Test fun listenSpeaksEveryoneAtTheirSpeeds() = runTest {
        val (e, voice) = engine(RehearsalSettings(mode = RehearsalMode.LISTEN, partnerSpeed = 1.5f, mySpeed = 0.75f))
        e.play(); advanceUntilIdle()
        val speeds = voice.said.associate { it.first to it.third }
        assertEquals(1.5f, speeds["Ten minutes to places."])
        assertEquals(0.75f, speeds["I know it."])
    }

    @Test fun sharedLineCanBeSaidByAPartner() = runTest {
        val (e, voice) = engine(RehearsalSettings(partnersSayShared = true))
        e.jumpTo(5); e.play(); runCurrent()
        assertEquals(Triple("Places!", nora.id, 1f), voice.said.first())
    }

    @Test fun narratorReadsDirectionsOnlyWhenOn() = runTest {
        val (off, v1) = engine(RehearsalSettings(mode = RehearsalMode.LISTEN))
        off.play(); advanceUntilIdle()
        assertTrue(v1.said.none { it.first.startsWith("(") })
        val (on, v2) = engine(RehearsalSettings(mode = RehearsalMode.LISTEN, readDirections = true))
        on.play(); advanceUntilIdle()
        assertTrue(v2.said.any { it.first.startsWith("(") && it.second == null })
    }

    @Test fun sceneScopeStopsAtTheNextScene() = runTest {
        val (e, voice) = engine(RehearsalSettings(mode = RehearsalMode.LISTEN), RehearsalScope.FromHeading(ItemId("s1")))
        e.play(); advanceUntilIdle()
        assertTrue("A new scene." !in voice.said.map { it.first })
    }

    @Test fun pauseStopsAndPlayResumesTheSameLine() = runTest {
        val (e, voice) = engine(RehearsalSettings(mode = RehearsalMode.LISTEN))
        e.jumpTo(1); e.play(); runCurrent()
        e.pause(); advanceTimeBy(5000)
        assertEquals("a", e.state.value.current?.item?.value)
        e.play(); runCurrent()
        assertEquals(2, voice.said.count { it.first == "Ten minutes to places." })
    }

    @Test fun nextAndPreviousSkipDirectionsAndHeadings() = runTest {
        val (e, _) = engine(RehearsalSettings())
        e.jumpTo(1); e.next()
        assertEquals("b", e.state.value.current?.item?.value)
        e.previous()
        assertEquals("a", e.state.value.current?.item?.value)
    }

    @Test fun asidesAreNotSpokenButHighlightLinesUp() = runTest {
        val line = Item.Line(ItemId("x"), Editor.userSpeaker(nora), "(changing the subject) Is George taking over?",
            parentheticals = listOf(tech.dukedigital.linewise.model.Span(0, 22)))
        val d = ScriptDocument(listOf(Placed(0.0, line)), listOf(PlacedCharacter(0, nora)))
        val voice = FakeVoice()
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice)
        e.load(RehearsalPlan.cues(d, RehearsalScope.WholeScript, emptySet()), RehearsalSettings(mode = RehearsalMode.LISTEN))
        e.play(); runCurrent()
        assertEquals("Is George taking over?", voice.said.single().first)
        // The fake voice reports the first spoken word ("Is"); it maps back to "Is" in the displayed line.
        assertEquals("Is", line.text.substring(e.state.value.word!!.first, e.state.value.word!!.last + 1))
        val (spoken, _) = RehearsalPlan.cues(d, RehearsalScope.WholeScript, emptySet()).single().spoken(true)
        assertEquals(line.text, spoken)
    }

    @Test fun skippedLinesAreLeftOut() {
        val ed = Editor()
        val e = ed.setSkipped(doc, listOf(ItemId("a"), ItemId("both")), true)!!
        val cues = RehearsalPlan.cues(doc.apply(e), RehearsalScope.WholeScript, setOf(theo.id)).map { it.item.value }
        assertTrue("a" !in cues && "both" !in cues && "b" in cues)
        assertEquals(doc, doc.apply(e).apply(e.inverse()))
    }

    @Test fun masks() {
        assertEquals("T_ m_ t_ p_.", RehearsalPlan.mask("Ten minutes to places.", MaskLevel.FIRST_LETTERS))
        assertEquals("Ten …", RehearsalPlan.mask("Ten minutes to places.", MaskLevel.FIRST_WORDS))
        assertEquals("___ ___ ___ ___.", RehearsalPlan.mask("Ten minutes to places.", MaskLevel.BLANK))
    }

    @Test fun directionsNamingTheUsersCharactersAreFlagged() {
        val d = ScriptDocument(
            listOf(
                Item.Direction(ItemId("d1"), "(NORA crosses.)", mentions = setOf(nora.id)),
                Item.Direction(ItemId("d2"), "(THEO sits.)", mentions = setOf(theo.id)),
            ).mapIndexed { i, it -> Placed(i.toDouble(), it) },
            listOf(PlacedCharacter(0, nora), PlacedCharacter(1, theo)),
        )
        val cues = RehearsalPlan.cues(d, RehearsalScope.WholeScript, setOf(nora.id))
        assertEquals(listOf(true, false), cues.map { it.aboutMe })
        // About the user is not the user's line: nothing waits for them on a direction.
        assertTrue(cues.none { it.mine })
    }
}
