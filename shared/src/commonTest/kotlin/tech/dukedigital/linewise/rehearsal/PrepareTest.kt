package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals

/** A generating voice is told which lines come next. */
class PrepareTest {
    private val me = CharacterId("me")
    private val nora = CharacterId("nora")
    private fun line(id: String, text: String, who: CharacterId) =
        Cue(ItemId(id), Cue.Kind.LINE, text, listOf(who), if (who == me) setOf(me) else emptySet(), sung = false)
    private fun direction(id: String, text: String) = Cue(ItemId(id), Cue.Kind.DIRECTION, text, emptyList(), emptySet(), sung = false)

    private class Recording : Voice {
        val prepared = mutableListOf<List<Upcoming>>()
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) { delay(1_000) }
        override fun stop() {}
        override fun prepare(upcoming: List<Upcoming>) { prepared += upcoming }
    }

    private val scene = listOf(
        line("a", "Ten minutes.", nora),
        line("b", "I know.", me),
        direction("c", "(She sits.)"),
        line("d", "Then go.", nora),
        line("e", "Fine.", me),
        line("f", "Good.", nora),
        line("g", "Bye.", nora),
        line("h", "Wait.", nora),
    )

    @Test fun theNextSpokenLinesArePassedOn() = runTest {
        val voice = Recording()
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice, null).apply { load(scene, RehearsalSettings(voiceDetection = false)) }
        e.play(); runCurrent()
        // The user's lines and an unread direction are left out; four lines at most.
        assertEquals(
            listOf(Upcoming("Ten minutes.", nora), Upcoming("Then go.", nora), Upcoming("Good.", nora), Upcoming("Bye.", nora)),
            voice.prepared.first(),
        )
        e.stop()
    }

    @Test fun listenModeIncludesTheUsersLinesAndReadDirectionsAreIncluded() = runTest {
        val voice = Recording()
        val e = RehearsalEngine(CoroutineScope(StandardTestDispatcher(testScheduler)), voice, null)
            .apply { load(scene, RehearsalSettings(mode = RehearsalMode.LISTEN, readDirections = true)) }
        e.play(); runCurrent()
        assertEquals(listOf("Ten minutes.", "I know.", "(She sits.)", "Then go."), voice.prepared.first().map { it.text })
        assertEquals(me, voice.prepared.first()[1].speaker)
        e.stop()
    }
}
