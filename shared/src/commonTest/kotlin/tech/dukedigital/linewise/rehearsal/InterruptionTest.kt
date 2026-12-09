package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Interruption-aware timing: cut-off lines stop near their last word and the next cue comes straight in. */
@OptIn(ExperimentalCoroutinesApi::class)
class InterruptionTest {
    private val nora = Character(CharacterId("nora"), "NORA")
    private val theo = Character(CharacterId("theo"), "THEO")
    private fun say(id: String, text: String, who: Character, aside: String? = null): Item.Line {
        val full = if (aside != null) "$aside $text" else text
        return Item.Line(ItemId(id), Editor.userSpeaker(who), full, parentheticals = if (aside != null) listOf(Span(0, aside.length)) else emptyList())
    }
    private fun doc(vararg items: Item) = ScriptDocument(items.mapIndexed { i, it -> Placed(i.toDouble(), it) }, listOf(PlacedCharacter(0, nora), PlacedCharacter(1, theo)))
    private fun cutShort(d: ScriptDocument) = RehearsalPlan.cues(d, RehearsalScope.WholeScript, setOf(theo.id)).filter { it.cutShort }.map { it.item.value }

    @Test fun dashesAreCutOffButAnEllipsisIsNot() {
        val d = doc(say("a", "I never said that you—", nora), say("b", "Then what…", theo), say("c", "Fine.", nora), say("d", "Well -", nora), say("e", "And so...", theo))
        // A dash breaks a line off; an ellipsis only trails away, so it is spoken in full.
        assertEquals(listOf("a", "d"), cutShort(d))
    }

    @Test fun anInterruptingAsideCutsOffTheLineBefore() {
        val d = doc(
            say("a", "I was only going to say", nora), say("b", "Don't.", theo, "(cutting her off)"),
            say("c", "Listen to me", nora), say("d", "No.", theo, "(smiles)"),
        )
        assertEquals(listOf("a"), cutShort(d))
    }

    @Test fun anInterruptingDirectionBetweenLinesCountsToo() {
        val d = doc(say("a", "And another thing", nora), Item.Direction(ItemId("x"), "(THEO interrupts.)"), say("b", "Enough.", theo))
        assertEquals(listOf("a"), cutShort(d))
        assertFalse(RehearsalPlan.opensInterrupting(RehearsalPlan.cues(d, RehearsalScope.WholeScript, emptySet()).last()))
    }

    /** Reports each word as it starts, 300 ms per word, and can be cut off. */
    private class WordVoice : Voice {
        val stopped = mutableListOf<String>()
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) {
            for (m in Regex("""\S+""").findAll(text)) { onWord(m.range); delay(300) }
        }
        override fun stop() {}
    }

    private fun TestScope.engine(d: ScriptDocument): RehearsalEngine {
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), WordVoice())
        e.load(RehearsalPlan.cues(d, RehearsalScope.WholeScript, setOf(theo.id)), RehearsalSettings(mode = RehearsalMode.RUN_LINES))
        return e
    }

    @Test fun theUsersInterruptionStartsTheirWaitNearThePartnersLastWord() = runTest {
        // Five words: the last starts at 1200 ms; cut 200 ms in, so the user's turn starts at 1400, not 1500.
        val e = engine(doc(say("a", "I never said that you—", nora), say("b", "Don't.", theo, "(cutting her off)")))
        e.play()
        var waitingAt = -1L
        while (waitingAt < 0 && currentTime < 5000) {
            testScheduler.advanceTimeBy(50); runCurrent()
            if (e.state.value.phase == Phase.WAITING) waitingAt = currentTime
        }
        assertTrue(waitingAt in 1400..1450, "waiting began at $waitingAt")
        advanceUntilIdle()
    }

    @Test fun aLineThatIsNotCutOffPlaysToTheEnd() = runTest {
        val e = engine(doc(say("a", "I never said that you.", nora), say("b", "Good.", theo)))
        e.play()
        var waitingAt = -1L
        while (waitingAt < 0 && currentTime < 5000) {
            testScheduler.advanceTimeBy(50); runCurrent()
            if (e.state.value.phase == Phase.WAITING) waitingAt = currentTime
        }
        assertTrue(waitingAt >= 1500, "waiting began at $waitingAt")
        advanceUntilIdle()
    }
}
