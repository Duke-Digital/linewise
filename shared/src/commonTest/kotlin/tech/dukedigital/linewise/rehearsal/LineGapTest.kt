package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals

/** A pause before each spoken line, as between speakers (generated voices start at once). */
class LineGapTest {
    private val nora = CharacterId("nora")
    private val theo = CharacterId("theo")
    private fun line(id: String, who: CharacterId, cutShort: Boolean = false) =
        Cue(ItemId(id), Cue.Kind.LINE, "Line $id.", listOf(who), emptySet(), sung = false, cutShort = cutShort)

    /** Each line takes one second; records when each starts. */
    private class Clock(val scope: TestScope) : Voice {
        val starts = mutableListOf<Long>()
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) { starts += scope.currentTime; delay(1_000) }
        override fun stop() {}
    }

    private fun TestScope.run(cues: List<Cue>, settings: RehearsalSettings): List<Long> {
        val voice = Clock(this)
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice, null).apply { load(cues, settings) }
        e.play(); runCurrent(); advanceTimeBy(10_000); runCurrent()
        e.stop()
        return voice.starts.map { it - voice.starts.first() }
    }

    @Test fun aPauseBeforeEachLineButTheFirst() = runTest {
        assertEquals(listOf(0L, 1_600L, 3_200L), run(listOf(line("a", nora), line("b", theo), line("c", nora)), RehearsalSettings()))
    }

    @Test fun noPauseBeforeALineThatCutsIn() = runTest {
        assertEquals(listOf(0L, 1_000L), run(listOf(line("a", nora), line("b", theo, cutShort = true)), RehearsalSettings()))
    }

    @Test fun thePauseFollowsTheSpeedAndCanBeTurnedOff() = runTest {
        assertEquals(listOf(0L, 1_300L), run(listOf(line("a", nora), line("b", theo)), RehearsalSettings(partnerSpeed = 2f)))
        assertEquals(listOf(0L, 1_000L), run(listOf(line("a", nora), line("b", theo)), RehearsalSettings(lineGapMillis = 0)))
    }
}
